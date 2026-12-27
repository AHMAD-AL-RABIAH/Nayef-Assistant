package com.wangzan101.mika.wakeword

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class WakeLanguageMode(val wire: String, val localeTag: String?) {
    Arabic("ar", "ar-JO"),
    English("en", "en-US"),
    Auto("auto", null),
    ;

    companion object {
        fun fromWire(value: String?): WakeLanguageMode =
            entries.firstOrNull { it.wire == value } ?: Arabic
    }
}

data class WakeWordConfig(
    val enabled: Boolean = false,
    val wakePhrasesText: String = DEFAULT_PHRASES_TEXT,
    val languageMode: WakeLanguageMode = WakeLanguageMode.Arabic,
    val spokenReply: Boolean = true,
    val autoStartOnBoot: Boolean = true,
    val flexibleContext: Boolean = true,
    val showGeminiOverlay: Boolean = true,
) {
    val wakePhrases: List<String>
        get() = WakePhraseMatcher.parsePhraseList(wakePhrasesText)
            .ifEmpty { DEFAULT_PHRASES }

    val primaryWakeName: String
        get() = wakePhrases.firstOrNull() ?: "نايف"

    companion object {
        val DEFAULT_PHRASES = listOf(
            "يا نايف", "نايف", "ألو نايف", "اسمعني يا نايف", "ساعدني يا نايف",
            "Hey Nayef", "OK Nayef", "Nayef",
        )
        const val DEFAULT_PHRASES_TEXT = "يا نايف، نايف، ألو نايف، اسمعني يا نايف، ساعدني يا نايف، Hey Nayef، OK Nayef"
    }
}

sealed interface WakeRuntimeStatus {
    data object Stopped : WakeRuntimeStatus
    data object Listening : WakeRuntimeStatus
    data object AwaitingCommand : WakeRuntimeStatus
    data object Paused : WakeRuntimeStatus
    data class Error(val detail: String) : WakeRuntimeStatus
}

/**
 * Process-wide reactive store for Nayef's always-on wake-word preferences and live status.
 */
class WakeWordSettings private constructor(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(read())
    val config: StateFlow<WakeWordConfig> = _config.asStateFlow()

    private val _status = MutableStateFlow<WakeRuntimeStatus>(WakeRuntimeStatus.Stopped)
    val status: StateFlow<WakeRuntimeStatus> = _status.asStateFlow()

    private val _lastCommand = MutableStateFlow(prefs.getString(KEY_LAST_COMMAND, "").orEmpty())
    val lastCommand: StateFlow<String> = _lastCommand.asStateFlow()

    private fun read(): WakeWordConfig = WakeWordConfig(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        wakePhrasesText = prefs.getString(KEY_PHRASES, WakeWordConfig.DEFAULT_PHRASES_TEXT)
            ?.takeIf { it.isNotBlank() } ?: WakeWordConfig.DEFAULT_PHRASES_TEXT,
        languageMode = WakeLanguageMode.fromWire(prefs.getString(KEY_LANG, WakeLanguageMode.Arabic.wire)),
        spokenReply = prefs.getBoolean(KEY_SPOKEN_REPLY, true),
        autoStartOnBoot = prefs.getBoolean(KEY_AUTO_BOOT, true),
        flexibleContext = prefs.getBoolean(KEY_FLEXIBLE, true),
        showGeminiOverlay = prefs.getBoolean(KEY_GEMINI_OVERLAY, true),
    )

    @Synchronized
    fun update(transform: (WakeWordConfig) -> WakeWordConfig): WakeWordConfig {
        val next = transform(_config.value)
        prefs.edit()
            .putBoolean(KEY_ENABLED, next.enabled)
            .putString(KEY_PHRASES, next.wakePhrasesText)
            .putString(KEY_LANG, next.languageMode.wire)
            .putBoolean(KEY_SPOKEN_REPLY, next.spokenReply)
            .putBoolean(KEY_AUTO_BOOT, next.autoStartOnBoot)
            .putBoolean(KEY_FLEXIBLE, next.flexibleContext)
            .putBoolean(KEY_GEMINI_OVERLAY, next.showGeminiOverlay)
            .apply()
        _config.value = next
        return next
    }

    internal fun publishStatus(next: WakeRuntimeStatus) {
        _status.value = next
    }

    internal fun recordLastCommand(command: String) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        prefs.edit().putString(KEY_LAST_COMMAND, clean).apply()
        _lastCommand.value = clean
    }

    companion object {
        private const val PREFS = "nayef_wake_word"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PHRASES = "phrases"
        private const val KEY_LANG = "language"
        private const val KEY_SPOKEN_REPLY = "spoken_reply"
        private const val KEY_AUTO_BOOT = "auto_boot"
        private const val KEY_FLEXIBLE = "flexible_context"
        private const val KEY_GEMINI_OVERLAY = "gemini_overlay"
        private const val KEY_LAST_COMMAND = "last_command"

        @Volatile
        private var instance: WakeWordSettings? = null

        fun get(context: Context): WakeWordSettings =
            instance ?: synchronized(this) {
                instance ?: WakeWordSettings(context).also { instance = it }
            }
    }
}
