package com.wangzan101.mika.localai

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ListedModel
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.connect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class LocalDownloadState(
    val modelId: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
}

data class LocalAiState(
    val downloadedIds: Set<String> = emptySet(),
    val activeModelId: String? = null,
    val activeBackendLabel: String = "",
    val loadingModelId: String? = null,
    val download: LocalDownloadState? = null,
    val error: String? = null,
    val serverRunning: Boolean = false,
)

/**
 * Manages on-device .litertlm model downloads, single-threaded LiteRT-LM Engine lifecycle,
 * and 1-tap registration into Nayef's ProviderStore.
 */
class LocalModelManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val modelsDir = File(appContext.filesDir, "nayef-models").apply { mkdirs() }
    private val cacheDir = File(appContext.cacheDir, "litertlm-cache").apply { mkdirs() }
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val engineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "nayef-mika-litertlm").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engineMutex = Mutex()

    private val downloadHttp = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private var engine: Engine? = null
    private var loadedModelId: String? = null
    private var downloadJob: Job? = null

    private val server = LocalOpenAiServer(
        port = LocalOpenAiServer.PORT,
        activeModelId = { loadedModelId ?: _state.value.activeModelId ?: LocalModelCatalog.models.first().id },
        listedModelIds = {
            val dl = scanDownloadedIds()
            if (dl.isNotEmpty()) dl.toList() else listOfNotNull(loadedModelId)
        },
        generateStream = { systemPrompt, userPrompt, onDelta ->
            generateWithLoadedEngine(systemPrompt, userPrompt, onDelta)
        },
    )

    private val _state = MutableStateFlow(
        LocalAiState(
            downloadedIds = scanDownloadedIds(),
            activeModelId = prefs.getString(KEY_ACTIVE_MODEL, null),
        ),
    )
    val state: StateFlow<LocalAiState> = _state.asStateFlow()

    fun modelFile(spec: LocalModelSpec): File = File(modelsDir, spec.fileName)

    fun refreshDownloaded() {
        _state.value = _state.value.copy(downloadedIds = scanDownloadedIds())
    }

    private fun scanDownloadedIds(): Set<String> =
        LocalModelCatalog.models.filter { spec ->
            val file = modelFile(spec)
            file.exists() && file.length() > 10 * 1024 * 1024L
        }.map { it.id }.toSet()

    fun startDownload(spec: LocalModelSpec) {
        if (downloadJob?.isActive == true) return
        _state.value = _state.value.copy(error = null, download = LocalDownloadState(spec.id, 0L, 0L))
        downloadJob = managerScope.launch {
            val target = modelFile(spec)
            val tmp = File(modelsDir, "${spec.fileName}.part")
            try {
                val request = Request.Builder().url(spec.downloadUrl).build()
                downloadHttp.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("Download failed (HTTP ${response.code})")
                    val body = response.body ?: error("Empty download body")
                    val total = body.contentLength()
                    var written = 0L
                    var lastEmit = 0L
                    body.byteStream().use { input ->
                        FileOutputStream(tmp).use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                out.write(buffer, 0, read)
                                written += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 200L) {
                                    lastEmit = now
                                    _state.value = _state.value.copy(download = LocalDownloadState(spec.id, written, total))
                                }
                            }
                            out.flush()
                        }
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    _state.value = _state.value.copy(
                        downloadedIds = scanDownloadedIds(),
                        download = null,
                        error = null,
                    )
                }
            } catch (e: CancellationException) {
                tmp.delete()
                _state.value = _state.value.copy(download = null)
                throw e
            } catch (e: Exception) {
                tmp.delete()
                MikaLog.w(TAG, "Local model download failed for ${spec.id}", e)
                _state.value = _state.value.copy(download = null, error = e.message ?: "Download failed")
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _state.value = _state.value.copy(download = null)
    }

    suspend fun deleteModel(spec: LocalModelSpec) {
        if (loadedModelId == spec.id) unloadEngine()
        withContext(Dispatchers.IO) {
            modelFile(spec).delete()
            File(modelsDir, "${spec.fileName}.part").delete()
        }
        if (prefs.getString(KEY_ACTIVE_MODEL, null) == spec.id) {
            prefs.edit().remove(KEY_ACTIVE_MODEL).apply()
        }
        _state.value = _state.value.copy(
            downloadedIds = scanDownloadedIds(),
            activeModelId = if (_state.value.activeModelId == spec.id) null else _state.value.activeModelId,
        )
    }

    suspend fun activateModel(spec: LocalModelSpec, providers: ProviderStore): Result<Unit> = runCatching {
        val file = modelFile(spec)
        require(file.exists() && file.length() > 10 * 1024 * 1024L) { "Download the model first" }
        _state.value = _state.value.copy(loadingModelId = spec.id, error = null)
        try {
            val backendUsed = loadEngine(spec, file)
            require(server.ensureStarted()) { "Failed to bind local OpenAI server" }
            prefs.edit().putString(KEY_ACTIVE_MODEL, spec.id).apply()

            val listed = scanDownloadedIds().mapNotNull { id ->
                val item = LocalModelCatalog.byId(id) ?: return@mapNotNull null
                ListedModel(
                    id = item.id,
                    displayName = item.name,
                    toolCalls = true,
                    vision = false,
                    contextTokens = 8192,
                    reasoning = false,
                    chat = true,
                )
            }
            val provider = providers.connect(
                name = "Nayef Local AI",
                kind = ProviderConfig.Kind.OpenAiCompat,
                baseUrl = server.baseUrl,
                apiKey = "local",
                models = listed,
                verified = setOf(spec.id),
            )
            providers.use(
                role = ModelRole.Main,
                providerId = provider.id,
                model = spec.id,
                caps = Capabilities(toolCalls = true, vision = false, contextTokens = 8192, reasoning = false),
            )

            _state.value = _state.value.copy(
                activeModelId = spec.id,
                activeBackendLabel = backendUsed,
                loadingModelId = null,
                serverRunning = true,
                error = null,
            )
        } catch (e: Exception) {
            _state.value = _state.value.copy(loadingModelId = null, error = e.message ?: "Failed to load model")
            throw e
        }
    }

    fun restoreServerIfNeeded() {
        val savedId = prefs.getString(KEY_ACTIVE_MODEL, null) ?: return
        val spec = LocalModelCatalog.byId(savedId) ?: return
        val file = modelFile(spec)
        if (file.exists() && file.length() > 10 * 1024 * 1024L) {
            if (server.ensureStarted()) {
                _state.value = _state.value.copy(serverRunning = true, activeModelId = savedId)
            }
        }
    }

    private suspend fun loadEngine(spec: LocalModelSpec, file: File): String = engineMutex.withLock {
        if (loadedModelId == spec.id && engine != null) {
            return@withLock _state.value.activeBackendLabel.ifBlank { "LiteRT-LM" }
        }
        withContext(engineDispatcher) {
            closeEngineUnlocked()
            val backends = if (spec.preferGpu) listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU()) else listOf("CPU" to Backend.CPU())
            var lastError: Throwable? = null
            for ((label, backend) in backends) {
                try {
                    val candidate = Engine(
                        EngineConfig(
                            modelPath = file.absolutePath,
                            backend = backend,
                            cacheDir = cacheDir.absolutePath,
                        ),
                    )
                    candidate.initialize()
                    engine = candidate
                    loadedModelId = spec.id
                    return@withContext label
                } catch (t: Throwable) {
                    lastError = t
                    MikaLog.w(TAG, "LiteRT-LM init failed on $label for ${spec.id}", t)
                }
            }
            throw (lastError ?: IllegalStateException("LiteRT-LM initialization failed"))
        }
    }

    private suspend fun unloadEngine() = engineMutex.withLock {
        withContext(engineDispatcher) { closeEngineUnlocked() }
    }

    private fun closeEngineUnlocked() {
        val current = engine
        engine = null
        loadedModelId = null
        if (current != null) {
            runCatching { current.close() }.onFailure { MikaLog.w(TAG, "Engine close failed", it) }
        }
    }

    private suspend fun generateWithLoadedEngine(
        systemPrompt: String?,
        userPrompt: String,
        onDelta: (String) -> Unit,
    ) = engineMutex.withLock {
        val activeSpec = LocalModelCatalog.byId(_state.value.activeModelId.orEmpty())
            ?: LocalModelCatalog.models.firstOrNull { modelFile(it).exists() }
            ?: error("No local model downloaded")

        withContext(engineDispatcher) {
            if (engine == null || loadedModelId != activeSpec.id) {
                val file = modelFile(activeSpec)
                require(file.exists()) { "Model file missing" }
                closeEngineUnlocked()
                val backends = if (activeSpec.preferGpu) listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU()) else listOf("CPU" to Backend.CPU())
                var initialized = false
                var lastErr: Throwable? = null
                for ((label, backend) in backends) {
                    try {
                        val candidate = Engine(
                            EngineConfig(
                                modelPath = file.absolutePath,
                                backend = backend,
                                cacheDir = cacheDir.absolutePath,
                            ),
                        )
                        candidate.initialize()
                        engine = candidate
                        loadedModelId = activeSpec.id
                        _state.value = _state.value.copy(activeBackendLabel = label)
                        initialized = true
                        break
                    } catch (t: Throwable) {
                        lastErr = t
                    }
                }
                if (!initialized) throw (lastErr ?: IllegalStateException("Model load failed"))
            }

            val eng = engine ?: error("Engine unavailable")
            val convConfig = ConversationConfig(
                systemInstruction = systemPrompt?.takeIf { it.isNotBlank() }?.let {
                    Contents.of(listOf(Content.Text(it)))
                },
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.7),
            )
            val conv = eng.createConversation(convConfig)
            try {
                conv.sendMessageAsync(userPrompt).collect { msg ->
                    val chunk = msg.toString()
                    if (chunk.isNotEmpty()) onDelta(chunk)
                }
            } finally {
                runCatching { conv.close() }
            }
        }
    }

    companion object {
        private const val TAG = "NayefLocalAI"
        private const val PREFS = "nayef_mika_local_ai"
        private const val KEY_ACTIVE_MODEL = "active_model_id"

        @Volatile
        private var instance: LocalModelManager? = null

        fun get(context: Context): LocalModelManager =
            instance ?: synchronized(this) {
                instance ?: LocalModelManager(context).also { instance = it }
            }
    }
}
