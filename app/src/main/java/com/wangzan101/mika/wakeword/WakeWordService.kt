package com.wangzan101.mika.wakeword

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.ui.MainActivity
import com.wangzan101.mika.voice.SystemSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/**
 * Always-on background foreground service that listens for Nayef's custom wake phrases
 * ("نايف", "يا نايف", "Nayef", etc.) and dispatches spoken commands directly into
 * Nayef's autonomous task execution engine ([TaskService.start]).
 */
class WakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var settings: WakeWordSettings

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var paused = false
    private var awaitingCommand = false
    private var speakingReply = false
    private var listeningActive = false
    private var backoffMs = INITIAL_RETRY_MS
    private var lastDispatchAt = 0L

    private val restartRunnable = Runnable { startRecognitionCycle() }
    private val commandTimeoutRunnable = Runnable {
        if (awaitingCommand) {
            awaitingCommand = false
            settings.publishStatus(if (paused) WakeRuntimeStatus.Paused else WakeRuntimeStatus.Listening)
            scheduleNextCycle(INITIAL_RETRY_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        settings = WakeWordSettings.get(this)
        ensureChannel()
        initTts()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                settings.update { it.copy(enabled = false) }
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                paused = true
                awaitingCommand = false
                cancelListening()
                settings.publishStatus(WakeRuntimeStatus.Paused)
                updateNotification()
                return START_STICKY
            }
            ACTION_RESUME -> {
                paused = false
                backoffMs = INITIAL_RETRY_MS
                updateNotification()
                scheduleNextCycle(250L)
                return START_STICKY
            }
            ACTION_TEST_COMMAND -> {
                val command = intent.getStringExtra(EXTRA_COMMAND)?.trim().orEmpty()
                if (command.isNotEmpty()) {
                    dispatchCommand(command, speakConfirmation = false)
                }
                if (!settings.config.value.enabled) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
        }

        if (!hasMicPermission(this)) {
            settings.publishStatus(WakeRuntimeStatus.Error(tr(R.string.wake_mic_permission_needed)))
            settings.update { it.copy(enabled = false) }
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
        } catch (t: Throwable) {
            MikaLog.w(TAG, "Failed to enter foreground microphone mode", t)
            settings.publishStatus(WakeRuntimeStatus.Error(t.message ?: "foreground service error"))
            stopSelf()
            return START_NOT_STICKY
        }

        if (!paused) {
            settings.publishStatus(WakeRuntimeStatus.Listening)
            scheduleNextCycle(300L)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        cancelListening()
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        serviceScope.cancel()
        settings.publishStatus(WakeRuntimeStatus.Stopped)
        super.onDestroy()
    }

    private fun initTts() {
        runCatching {
            tts = TextToSpeech(this) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    val locale = targetLocale()
                    tts?.language = locale
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            speakingReply = true
                        }

                        override fun onDone(utteranceId: String?) {
                            speakingReply = false
                            mainHandler.post {
                                if (!paused && settings.config.value.enabled) {
                                    scheduleNextCycle(200L)
                                }
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            speakingReply = false
                            mainHandler.post {
                                if (!paused && settings.config.value.enabled) {
                                    scheduleNextCycle(400L)
                                }
                            }
                        }
                    })
                }
            }
        }
    }

    private fun targetLocale(): Locale = when (settings.config.value.languageMode) {
        WakeLanguageMode.Arabic -> Locale.forLanguageTag("ar-JO")
        WakeLanguageMode.English -> Locale.US
        WakeLanguageMode.Auto -> AppLanguage.resolved(this).tag?.let { Locale.forLanguageTag(it) } ?: Locale.getDefault()
    }

    private fun scheduleNextCycle(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (paused || speakingReply || !settings.config.value.enabled) return
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun startRecognitionCycle() {
        if (paused || speakingReply || !settings.config.value.enabled || !hasMicPermission(this)) return
        if (listeningActive) return

        val sr = ensureRecognizer()
        if (sr == null) {
            settings.publishStatus(WakeRuntimeStatus.Error("Speech recognizer unavailable"))
            backoffMs = (backoffMs * 2).coerceAtMost(MAX_RETRY_MS)
            scheduleNextCycle(backoffMs)
            return
        }

        val localeTag = settings.config.value.languageMode.localeTag
            ?: AppLanguage.resolved(this).tag
            ?: Locale.getDefault().toLanguageTag()

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, if (awaitingCommand) 1800L else 1100L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, if (awaitingCommand) 1400L else 900L)
        }

        try {
            listeningActive = true
            settings.publishStatus(if (awaitingCommand) WakeRuntimeStatus.AwaitingCommand else WakeRuntimeStatus.Listening)
            sr.startListening(intent)
        } catch (t: Throwable) {
            listeningActive = false
            MikaLog.w(TAG, "startListening failed", t)
            destroyRecognizer()
            backoffMs = (backoffMs * 2).coerceAtMost(MAX_RETRY_MS)
            scheduleNextCycle(backoffMs)
        }
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        recognizer?.let { return it }

        // Avoid binding to our own placeholder MikaRecognitionService by selecting a real system service
        // or Android 12+ on-device recognizer whenever available.
        val created = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(this) &&
                settings.config.value.languageMode != WakeLanguageMode.Arabic
            ) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            } else {
                val external = SystemSpeech.services(this)
                    .firstOrNull { it.open && !it.component.startsWith("$packageName/") }
                if (external != null) {
                    ComponentName.unflattenFromString(external.component)?.let {
                        SpeechRecognizer.createSpeechRecognizer(this, it)
                    }
                } else {
                    SpeechRecognizer.createSpeechRecognizer(this)
                }
            }
        }.getOrNull() ?: runCatching { SpeechRecognizer.createSpeechRecognizer(this) }.getOrNull()

        return created?.also { sr ->
            sr.setRecognitionListener(listener)
            recognizer = sr
        }
    }

    private fun cancelListening() {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.removeCallbacks(commandTimeoutRunnable)
        listeningActive = false
        destroyRecognizer()
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            backoffMs = INITIAL_RETRY_MS
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() {
            listeningActive = false
        }

        override fun onError(error: Int) {
            listeningActive = false
            val retryDelay = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> INITIAL_RETRY_MS
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                SpeechRecognizer.ERROR_AUDIO -> {
                    destroyRecognizer()
                    backoffMs = (backoffMs * 2).coerceAtMost(MAX_RETRY_MS)
                    backoffMs
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    settings.publishStatus(WakeRuntimeStatus.Error(tr(R.string.wake_mic_permission_needed)))
                    stopSelf()
                    return
                }
                else -> {
                    destroyRecognizer()
                    backoffMs = (backoffMs * 2).coerceAtMost(MAX_RETRY_MS)
                    backoffMs
                }
            }
            if (!paused && settings.config.value.enabled) {
                scheduleNextCycle(retryDelay)
            }
        }

        override fun onResults(results: Bundle?) {
            listeningActive = false
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            handleUtterances(matches, isFinal = true)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (awaitingCommand) return
            val partials = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            // Fast wake detection if user only said the wake name clearly
            val phrases = settings.config.value.wakePhrases
            for (text in partials) {
                val result = WakePhraseMatcher.match(text, phrases)
                if (result is WakeMatch.WithCommand && result.command.length >= 16) {
                    // Wait for final result so the full command is not cut off prematurely.
                    return
                }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun handleUtterances(utterances: List<String>, isFinal: Boolean) {
        if (utterances.isEmpty()) {
            scheduleNextCycle(INITIAL_RETRY_MS)
            return
        }

        if (awaitingCommand && isFinal) {
            mainHandler.removeCallbacks(commandTimeoutRunnable)
            awaitingCommand = false
            val spoken = utterances.first().trim()
            if (spoken.isNotEmpty()) {
                // Strip wake phrase if user repeated it again in the follow-up.
                val cleaned = when (val m = WakePhraseMatcher.match(spoken, settings.config.value.wakePhrases)) {
                    is WakeMatch.WithCommand -> m.command
                    is WakeMatch.WakeOnly -> ""
                    WakeMatch.None -> spoken
                }
                if (cleaned.isNotEmpty()) {
                    dispatchCommand(cleaned, speakConfirmation = true)
                    return
                }
            }
            settings.publishStatus(WakeRuntimeStatus.Listening)
            scheduleNextCycle(INITIAL_RETRY_MS)
            return
        }

        val cfg = settings.config.value
        val phrases = cfg.wakePhrases
        for (text in utterances) {
            when (val match = WakePhraseMatcher.match(text, phrases, cfg.flexibleContext)) {
                is WakeMatch.WithCommand -> {
                    dispatchCommand(match.command, speakConfirmation = true)
                    return
                }
                is WakeMatch.WakeOnly -> {
                    onWakeWordTriggered()
                    return
                }
                WakeMatch.None -> continue
            }
        }
        scheduleNextCycle(INITIAL_RETRY_MS)
    }

    private fun onWakeWordTriggered() {
        val cfg = settings.config.value
        playChime()
        if (cfg.showGeminiOverlay) {
            cancelListening()
            settings.publishStatus(WakeRuntimeStatus.AwaitingCommand)
            NayefVoiceOverlayActivity.launch(this)
            scheduleNextCycle(3800L)
            return
        }
        awaitingCommand = true
        settings.publishStatus(WakeRuntimeStatus.AwaitingCommand)
        mainHandler.removeCallbacks(commandTimeoutRunnable)
        mainHandler.postDelayed(commandTimeoutRunnable, COMMAND_WINDOW_MS)

        if (cfg.spokenReply && ttsReady) {
            speak(tr(R.string.wake_reply_prompt))
        } else {
            scheduleNextCycle(300L)
        }
    }

    private fun dispatchCommand(command: String, speakConfirmation: Boolean) {
        val now = System.currentTimeMillis()
        if (now - lastDispatchAt < 1500L) return
        lastDispatchAt = now

        settings.recordLastCommand(command)
        playChime()
        android.util.Log.i(TAG, "Nayef voice command dispatched: ${command.takeWhole(80)}")

        // Hold a short partial wake lock while launching the autonomous agent run.
        val pm = getSystemService(PowerManager::class.java)
        val wakeLock = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:NayefWakeDispatch")
                ?.apply { acquire(15_000L) }
        }.getOrNull()

        serviceScope.launch {
            try {
                val app = applicationContext as? MikaApp
                val convId = app?.conversations?.newConversation()
                    ?: ConversationStore.shared(this@WakeWordService).newConversation()
                TaskService.start(
                    context = this@WakeWordService,
                    goal = command,
                    conversationId = convId,
                    messageId = UUID.randomUUID().toString(),
                )
            } catch (t: Throwable) {
                MikaLog.w(TAG, "Failed to dispatch voice command to TaskService", t)
            } finally {
                runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
            }
        }

        if (speakConfirmation && settings.config.value.spokenReply && ttsReady) {
            speak(tr(R.string.wake_reply_executing))
        } else if (!paused && settings.config.value.enabled) {
            scheduleNextCycle(1200L)
        }
    }

    private fun speak(text: String) {
        val engine = tts ?: return
        speakingReply = true
        cancelListening()
        runCatching {
            engine.language = targetLocale()
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nayef-${System.currentTimeMillis()}")
        }.onFailure {
            speakingReply = false
            scheduleNextCycle(400L)
        }
    }

    private fun playChime() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 160)
            mainHandler.postDelayed({ runCatching { tg.release() } }, 250L)
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            tr(R.string.wake_notif_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(channel)
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val primary = settings.config.value.primaryWakeName
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleAction = if (paused) ACTION_RESUME else ACTION_PAUSE
        val toggleLabel = tr(if (paused) R.string.wake_notif_action_resume else R.string.wake_notif_action_pause)
        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WakeWordService::class.java).setAction(toggleAction),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = tr(if (paused) R.string.wake_notif_paused_title else R.string.wake_notif_title)
        val body = tr(if (paused) R.string.wake_notif_paused_text else R.string.wake_notif_text, primary)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.nayef_launcher_monochrome)
            .setContentTitle(title)
            .setContentText(body)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, toggleLabel, toggleIntent)
            .addAction(0, tr(R.string.wake_notif_action_stop), stopIntent)
            .build()
    }

    companion object {
        private const val TAG = "NayefWake"
        private const val CHANNEL_ID = "nayef_wake_listener"
        private const val NOTIFICATION_ID = 47201
        private const val INITIAL_RETRY_MS = 450L
        private const val MAX_RETRY_MS = 4000L
        private const val COMMAND_WINDOW_MS = 10_000L

        const val ACTION_START = "com.wangzan101.mika.wakeword.START"
        const val ACTION_STOP = "com.wangzan101.mika.wakeword.STOP"
        const val ACTION_PAUSE = "com.wangzan101.mika.wakeword.PAUSE"
        const val ACTION_RESUME = "com.wangzan101.mika.wakeword.RESUME"
        const val ACTION_TEST_COMMAND = "com.wangzan101.mika.wakeword.TEST_COMMAND"
        const val EXTRA_COMMAND = "command"

        fun hasMicPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeWordService::class.java))
        }

        fun sync(context: Context) {
            val cfg = WakeWordSettings.get(context).config.value
            if (cfg.enabled && hasMicPermission(context)) {
                runCatching { start(context) }
            } else {
                stop(context)
            }
        }

        fun syncOnBoot(context: Context) {
            notifyBootReady(context)
        }

        /**
         * Android 14/15/16 prohibits starting FOREGROUND_SERVICE_TYPE_MICROPHONE directly from
         * BOOT_COMPLETED. Post a lightweight tap-to-resume notification instead of crashing.
         */
        fun notifyBootReady(context: Context) {
            val cfg = WakeWordSettings.get(context).config.value
            if (!cfg.enabled || !cfg.autoStartOnBoot || !hasMicPermission(context)) return
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    tr(R.string.wake_notif_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    setShowBadge(false)
                    setSound(null, null)
                }
                nm.createNotificationChannel(channel)
                val openIntent = PendingIntent.getActivity(
                    context,
                    47202,
                    Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.nayef_launcher_monochrome)
                    .setContentTitle(tr(R.string.wake_notif_paused_title))
                    .setContentText(tr(R.string.wake_notif_text, cfg.primaryWakeName))
                    .setAutoCancel(true)
                    .setContentIntent(openIntent)
                    .build()
                nm.notify(NOTIFICATION_ID, notif)
            }.onFailure { MikaLog.w(TAG, "notifyBootReady failed", it) }
        }

        fun dispatchManualTest(context: Context, command: String) {
            val clean = command.trim()
            if (clean.isEmpty()) return
            val app = context.applicationContext as? MikaApp
            val convId = app?.conversations?.newConversation()
                ?: ConversationStore.shared(context).newConversation()
            WakeWordSettings.get(context).recordLastCommand(clean)
            TaskService.start(
                context = context,
                goal = clean,
                conversationId = convId,
                messageId = UUID.randomUUID().toString(),
            )
        }
    }
}
