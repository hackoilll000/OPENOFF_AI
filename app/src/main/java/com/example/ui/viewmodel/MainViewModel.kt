package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.audio.UiSoundEffects
import com.example.core.diagnostics.LocalDiagnosticLogger
import com.example.core.hardware.DeviceProfiler
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.nativebridge.LlamaEngine
import com.example.core.nativebridge.LlamaMetrics
import com.example.core.nativebridge.LlamaStreamCallback
import com.example.core.nativebridge.NativeCapabilities
import com.example.core.nativebridge.NativeEngineBridge
import com.example.core.security.KeystoreManager
import com.example.core.security.VaultNetworkLock
import com.example.core.thermal.ThermalMonitor
import com.example.core.watchdog.CrashLoopWatchdog
import com.example.data.download.DownloadTaskState
import com.example.data.download.ModelDownloadManager
import com.example.data.hub.GgufHeaderParser
import com.example.data.hub.HubModelFile
import com.example.data.hub.HuggingFaceRepository
import com.example.data.hub.dto.HfModelSummaryDto
import com.example.data.local.AppSettings
import com.example.data.local.InstalledModelEntity
import com.example.data.local.LocalVaultDatabase
import com.example.data.local.SettingsPreferences
import com.example.data.local.StudioArtifactEntity
import com.example.data.repository.ChatMessage
import com.example.data.repository.LocalVaultRepository
import com.example.data.saf.SafModelImporter
import com.example.domain.model.DeviceTier
import com.example.domain.model.GgufMetadata
import com.example.domain.model.HardwareProfile
import com.example.domain.model.InferenceConfig
import com.example.domain.model.ModelArchEstimate
import com.example.domain.model.PowerMode
import com.example.domain.model.RamGuardrailDecision
import com.example.domain.model.ThermalLevel
import com.example.domain.model.WatchdogQuarantine
import com.example.ui.components.DEVELOPER_INFO_MARKDOWN
import com.example.ui.components.isDeveloperInfoCommand
import com.example.ui.components.stripMarkdownToPlainText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class HubUiState(
    val query: String = "",
    val selectedCategory: String = "All",
    val isSearching: Boolean = false,
    val error: String? = null,
    val models: List<HfModelSummaryDto> = emptyList(),
    val expandedRepoId: String? = null,
    val repoFiles: Map<String, List<HubModelFile>> = emptyMap(),
    val loadingRepoId: String? = null,
    val inspectingUrl: String? = null,
    val inspectedHeaders: Map<String, GgufMetadata> = emptyMap(),
)

data class ChatUiState(
    val sessionId: String = "default_session",
    val isModelLoading: Boolean = false,
    val isGenerating: Boolean = false,
    val streamingText: String = "",
    val attachedImageUri: String? = null,
    val loadedModelId: String? = null,
    val statusBanner: String? = null,
    val liveTokensPerSec: Double = 0.0,
    val liveTokenCount: Int = 0,
    val lastTtftMs: Double = 0.0,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val profiler = DeviceProfiler(context)
    private val thermalMonitor = ThermalMonitor(context)
    private val watchdog = CrashLoopWatchdog(context)
    private val prefs = SettingsPreferences(context)
    private val db = LocalVaultDatabase.getInstance(context)
    private val repository = LocalVaultRepository(db.installedModelDao(), db.chatDao(), db.studioDao())
    private val safImporter = SafModelImporter(context)

    private var cachedToken: String = ""
    private val hfRepo = HuggingFaceRepository(tokenProvider = { cachedToken.ifBlank { null } })
    private val downloadManager = ModelDownloadManager(
        context = context,
        okHttpClient = hfRepo.downloadClient,
        tokenProvider = { cachedToken.ifBlank { null } },
        onCompleted = { task, file, meta ->
            val entity = InstalledModelEntity(
                id = task.id,
                repoId = task.repoId,
                displayName = task.repoId.substringAfterLast('/'),
                fileName = task.fileName,
                localPath = file.absolutePath,
                sizeBytes = file.length(),
                quantLabel = meta?.fileTypeLabel?.takeIf { it != "GGUF" } ?: task.quantLabel,
                architecture = meta?.architecture ?: task.fileName.substringAfterLast('.', "model"),
                contextLength = meta?.contextLength ?: 4096,
                blockCount = meta?.blockCount ?: 28,
                kvHeadCount = meta?.kvHeadCount ?: 4,
                headCount = meta?.headCount ?: 32,
                embeddingLength = meta?.embeddingLength ?: 2048,
                chatTemplate = meta?.chatTemplate ?: "Auto / ChatML",
                modality = inferModality(task.repoId, task.fileName),
            )
            repository.upsertModel(entity)
            UiSoundEffects.playCompleteChime(context)
            _toastMessage.value = "Downloaded & ready: ${entity.fileName}"
            refreshHardwareProfile()
        },
    )

    private val _nativeCapabilities = MutableStateFlow(
        NativeCapabilities(
            libraryLoaded = false,
            hasLlama = false,
            hasWhisper = false,
            hasStableDiffusion = false,
            hasSherpaOnnx = false,
        ),
    )
    val nativeCapabilities: StateFlow<NativeCapabilities> = _nativeCapabilities.asStateFlow()

    private val _nativeDiagnosticError = MutableStateFlow<String?>(null)
    val nativeDiagnosticError: StateFlow<String?> = _nativeDiagnosticError.asStateFlow()

    private val _liveNativeMetrics = MutableStateFlow(LlamaMetrics())
    val liveNativeMetrics: StateFlow<LlamaMetrics> = _liveNativeMetrics.asStateFlow()

    // Instant zero-I/O baseline so MainActivity.onCreate() draws its first frame immediately
    // without blocking SurfaceSyncGroup; real /proc & SysFs telemetry replaces it on Dispatchers.IO.
    private val _hardwareProfile = MutableStateFlow(
        HardwareProfile(
            totalRamBytes = 4L * 1024L * 1024L * 1024L,
            availableRamBytes = 2L * 1024L * 1024L * 1024L,
            swapTotalBytes = 0L,
            freeStorageBytes = 0L,
            totalStorageBytes = 0L,
            logicalCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1),
            perfCores = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1),
            effCores = (Runtime.getRuntime().availableProcessors() - (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)).coerceAtLeast(0),
            primaryAbi = android.os.Build.SUPPORTED_ABIS?.firstOrNull() ?: "arm64-v8a",
            hasDotProd = false,
            hasFp16 = false,
            hasI8mm = false,
            hasBf16 = false,
            hasSve = false,
            hasVulkan = false,
            vulkanVersion = "Checking…",
            thermalLevel = ThermalLevel.NOMINAL,
            tier = DeviceTier.TIER_0_ULTRA_LOW,
            osSafetyReserveBytes = 1024L * 1024L * 1024L,
            usableBudgetBytes = 1024L * 1024L * 1024L,
        ),
    )
    val hardwareProfile: StateFlow<HardwareProfile> = _hardwareProfile.asStateFlow()

    val settings: StateFlow<AppSettings> = prefs.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val installedModels: StateFlow<List<InstalledModelEntity>> = repository.installedModels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val studioArtifacts: StateFlow<List<StudioArtifactEntity>> = repository.studioArtifacts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadTasks: StateFlow<Map<String, DownloadTaskState>> = downloadManager.tasks

    private val _hubState = MutableStateFlow(HubUiState())
    val hubState: StateFlow<HubUiState> = _hubState.asStateFlow()

    private val _chatState = MutableStateFlow(ChatUiState())
    val chatState: StateFlow<ChatUiState> = _chatState.asStateFlow()

    val chatMessages: StateFlow<List<ChatMessage>> = repository.observeMessages("default_session")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _quarantinedAlert = MutableStateFlow<WatchdogQuarantine?>(null)
    val quarantinedAlert: StateFlow<WatchdogQuarantine?> = _quarantinedAlert.asStateFlow()

    private val _quarantinedIds = MutableStateFlow<Set<String>>(emptySet())
    val quarantinedIds: StateFlow<Set<String>> = _quarantinedIds.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _lastGuardrailDecision = MutableStateFlow<Pair<String, RamGuardrailDecision>?>(null)
    val lastGuardrailDecision: StateFlow<Pair<String, RamGuardrailDecision>?> = _lastGuardrailDecision.asStateFlow()

    private val _isBenchmarking = MutableStateFlow(false)
    val isBenchmarking: StateFlow<Boolean> = _isBenchmarking.asStateFlow()

    private var generationJob: Job? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        thermalMonitor.start()

        // Run ALL disk I/O, hardware probing, and native .so dlopen() off the main UI thread
        // so MainActivity renders its first frame well inside Android's 1000ms SurfaceSyncGroup window.
        viewModelScope.launch(Dispatchers.IO) {
            val alert = watchdog.checkAndQuarantineOnLaunch()
            val qIds = watchdog.getQuarantinedModelIds()
            val hw = profiler.captureProfile()
            _quarantinedAlert.value = alert
            _quarantinedIds.value = qIds
            _hardwareProfile.value = hw

            val loaded = LlamaEngine.isLibraryLoaded
            val caps = NativeEngineBridge.capabilities().copy(
                libraryLoaded = loaded,
                hasLlama = loaded,
            )
            _nativeCapabilities.value = caps
            _liveNativeMetrics.value = LlamaEngine.getMetrics()
        }

        viewModelScope.launch {
            settings.collect { s ->
                cachedToken = s.hfTokenPlain
                VaultNetworkLock.setLocked(s.vaultLocked)
            }
        }
        viewModelScope.launch {
            thermalMonitor.thermalLevel.collect { level ->
                _hardwareProfile.update { it.copy(thermalLevel = level) }
                if (level == ThermalLevel.SEVERE || level == ThermalLevel.CRITICAL) {
                    if (_chatState.value.isGenerating) stopGeneration()
                }
            }
        }
        // Defer TTS IPC service bind until after the first frame draws.
        viewModelScope.launch {
            delay(850L)
            runCatching {
                tts = TextToSpeech(context) { status ->
                    ttsReady = status == TextToSpeech.SUCCESS
                    if (ttsReady) {
                        runCatching { tts?.language = Locale.getDefault() }
                    }
                }
            }
        }
        // Populate initial Hub listing only if not Vault-locked
        viewModelScope.launch {
            delay(650L)
            if (!settings.value.vaultLocked) {
                searchHub()
            }
        }
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    fun dismissGuardrailDialog() {
        _lastGuardrailDecision.value = null
    }

    fun dismissNativeDiagnostic() {
        _nativeDiagnosticError.value = null
    }

    fun showNativeDiagnostic() {
        val localLog = LocalDiagnosticLogger.readLog(context)
        val loadErr = LlamaEngine.loadErrorTrace
        _nativeDiagnosticError.value = buildString {
            if (!loadErr.isNullOrBlank()) {
                appendLine("=== Native Library Load Diagnostic ===")
                appendLine(loadErr.trim())
                appendLine()
            }
            appendLine("=== Local Diagnostic Log (filesDir/localvault_diagnostics.log) ===")
            append(localLog)
        }
    }

    fun refreshHardwareProfile() {
        viewModelScope.launch(Dispatchers.IO) {
            _hardwareProfile.value = profiler.captureProfile()
            _liveNativeMetrics.value = LlamaEngine.getMetrics()
        }
    }

    fun completeOnboarding() {
        viewModelScope.launch { prefs.setOnboardingDone(true) }
    }

    fun setVaultLocked(locked: Boolean) {
        VaultNetworkLock.setLocked(locked)
        viewModelScope.launch { prefs.setVaultLocked(locked) }
        _toastMessage.value = if (locked) "Vault Mode ON — all network calls blocked" else "Vault Mode OFF — Hugging Face Hub enabled"
    }

    fun setProMode(enabled: Boolean) {
        viewModelScope.launch { prefs.setProMode(enabled) }
    }

    fun setUseVulkanGpu(enabled: Boolean) {
        viewModelScope.launch { prefs.setUseVulkanGpu(enabled) }
        val label = if (enabled) "Vulkan GPU offload requested (auto-falls back to CPU if unsupported)" else "CPU backend selected (universal stability)"
        LocalDiagnosticLogger.logEvent(context, "BACKEND", label, backend = if (enabled) "Vulkan (opt-in)" else "CPU")
        _toastMessage.value = label
    }

    fun setPowerMode(mode: PowerMode) {
        viewModelScope.launch { prefs.setPowerMode(mode) }
    }

    fun saveHfToken(token: String) {
        viewModelScope.launch {
            prefs.saveHfToken(token)
            _toastMessage.value = if (token.isBlank()) "HF token cleared" else "HF token saved in Android Keystore"
        }
    }

    fun updateInferenceConfig(config: InferenceConfig) {
        viewModelScope.launch { prefs.updateInferenceConfig(config) }
    }

    fun clearWatchdogAlert(clearQuarantine: Boolean) {
        val alert = _quarantinedAlert.value
        if (clearQuarantine && alert != null) {
            watchdog.clearQuarantine(alert.modelId)
            _quarantinedIds.value = watchdog.getQuarantinedModelIds()
        }
        _quarantinedAlert.value = null
    }

    fun updateHubQuery(query: String) {
        _hubState.update { it.copy(query = query) }
    }

    fun selectHubCategory(category: String) {
        _hubState.update { it.copy(selectedCategory = category) }
        searchHub()
    }

    fun searchHub() {
        if (VaultNetworkLock.isLocked.value) {
            _hubState.update {
                it.copy(isSearching = false, error = "Vault Mode is active. Disable the Offline Lock in the top bar to browse Hugging Face.")
            }
            return
        }
        val state = _hubState.value
        viewModelScope.launch {
            _hubState.update { it.copy(isSearching = true, error = null) }
            val result = hfRepo.searchModels(state.query, state.selectedCategory)
            result.onSuccess { list ->
                _hubState.update { it.copy(isSearching = false, models = list, error = null) }
            }.onFailure { err ->
                _hubState.update {
                    it.copy(isSearching = false, error = err.message ?: "Unable to reach Hugging Face Hub.")
                }
            }
        }
    }

    fun toggleRepoExpansion(repoId: String) {
        val current = _hubState.value.expandedRepoId
        if (current == repoId) {
            _hubState.update { it.copy(expandedRepoId = null) }
            return
        }
        _hubState.update { it.copy(expandedRepoId = repoId) }
        if (_hubState.value.repoFiles.containsKey(repoId)) return
        if (VaultNetworkLock.isLocked.value) {
            _toastMessage.value = "Vault Mode blocks remote file listing"
            return
        }
        viewModelScope.launch {
            _hubState.update { it.copy(loadingRepoId = repoId) }
            val result = hfRepo.listDownloadableFiles(repoId)
            result.onSuccess { files ->
                _hubState.update {
                    it.copy(loadingRepoId = null, repoFiles = it.repoFiles + (repoId to files))
                }
            }.onFailure { err ->
                _hubState.update { it.copy(loadingRepoId = null) }
                _toastMessage.value = err.message ?: "Failed to load repo files"
            }
        }
    }

    fun inspectRemoteGguf(file: HubModelFile) {
        if (VaultNetworkLock.isLocked.value) {
            _toastMessage.value = "Disable Vault Mode to inspect remote headers"
            return
        }
        viewModelScope.launch {
            _hubState.update { it.copy(inspectingUrl = file.downloadUrl) }
            val res = hfRepo.inspectRemoteGgufHeader(file.downloadUrl)
            res.onSuccess { meta ->
                _hubState.update {
                    it.copy(
                        inspectingUrl = null,
                        inspectedHeaders = it.inspectedHeaders + (file.downloadUrl to meta),
                    )
                }
            }.onFailure { err ->
                _hubState.update { it.copy(inspectingUrl = null) }
                _toastMessage.value = err.message ?: "Header inspect failed"
            }
        }
    }

    fun startDownload(file: HubModelFile) {
        if (VaultNetworkLock.isLocked.value) {
            _toastMessage.value = "Vault Mode is ON — tap 'Offline' in the top bar to switch to 'Hub On' and download."
            return
        }
        UiSoundEffects.playStepChime(context)
        downloadManager.startOrResume(file)
        _toastMessage.value = "Starting download: ${file.fileName}"
    }

    fun retryDownload(id: String) {
        if (VaultNetworkLock.isLocked.value) {
            _toastMessage.value = "Vault Mode is ON — switch to 'Hub On' first to retry."
            return
        }
        UiSoundEffects.playStepChime(context)
        downloadManager.retry(id)
    }

    fun pauseDownload(id: String) {
        UiSoundEffects.playSoftTick(context)
        downloadManager.pause(id)
    }

    fun cancelDownload(id: String) {
        UiSoundEffects.playSoftTick(context)
        downloadManager.cancel(id)
    }

    fun dismissDownload(id: String) = downloadManager.dismiss(id)

    fun importLocalModel(uri: Uri) {
        viewModelScope.launch {
            _toastMessage.value = "Importing local model…"
            val result = safImporter.importModel(uri)
            result.onSuccess { imported ->
                val meta = imported.metadata
                val entity = InstalledModelEntity(
                    id = "local::${imported.localFile.name}",
                    repoId = "local-import",
                    displayName = imported.displayName.substringBeforeLast('.'),
                    fileName = imported.displayName,
                    localPath = imported.localFile.absolutePath,
                    sizeBytes = imported.sizeBytes,
                    quantLabel = imported.quantLabel,
                    architecture = meta?.architecture ?: "local",
                    contextLength = meta?.contextLength ?: 4096,
                    blockCount = meta?.blockCount ?: 28,
                    kvHeadCount = meta?.kvHeadCount ?: 4,
                    headCount = meta?.headCount ?: 32,
                    embeddingLength = meta?.embeddingLength ?: 2048,
                    chatTemplate = meta?.chatTemplate ?: "Auto / ChatML",
                    modality = inferModality("", imported.displayName),
                )
                repository.upsertModel(entity)
                _toastMessage.value = "Imported ${imported.displayName}"
                refreshHardwareProfile()
            }.onFailure { err ->
                _toastMessage.value = err.message ?: "Import failed"
            }
        }
    }

    fun evaluateModelFit(sizeBytes: Long, arch: ModelArchEstimate? = null): RamGuardrailDecision {
        val profile = _hardwareProfile.value
        val cfg = settings.value.inferenceConfig
        val effectiveArch = arch ?: RamBudgetCalculator.estimateArchitectureFromSize(sizeBytes)
        return RamBudgetCalculator.evaluate(
            modelFileBytes = sizeBytes,
            usableBudgetBytes = profile.usableBudgetBytes,
            tier = profile.tier,
            requestedCtx = cfg.nCtx,
            requestedKvType = cfg.kvCacheType,
            arch = effectiveArch,
            requestedGpuOffload = cfg.nGpuLayers > 0 && profile.hasVulkan,
        )
    }

    fun loadModel(model: InstalledModelEntity) {
        viewModelScope.launch {
            loadModelAwait(model)
        }
    }

    private suspend fun loadModelAwait(model: InstalledModelEntity): Boolean {
        val freshProfile = withContext(Dispatchers.IO) { profiler.captureProfile() }
        _hardwareProfile.value = freshProfile
        val arch = ModelArchEstimate(
            nLayers = model.blockCount.coerceAtLeast(1),
            nKvHeads = model.kvHeadCount.coerceAtLeast(1),
            headDim = if (model.headCount > 0 && model.embeddingLength > 0) {
                (model.embeddingLength / model.headCount).coerceAtLeast(64)
            } else 128,
            defaultCtx = model.contextLength.coerceAtLeast(1024),
        )
        val decision = evaluateModelFit(model.sizeBytes, arch)
        if (!decision.canLoad) {
            _lastGuardrailDecision.value = model.fileName to decision
            return false
        }

        val preflight = LlamaEngine.checkMemoryPreflight(context, model.sizeBytes)
        if (!preflight.allowed) {
            LocalDiagnosticLogger.logEvent(
                context = context,
                tag = "RAM_BLOCK",
                message = preflight.warning ?: "Blocked by 60% free RAM safety limit",
                modelFile = model.fileName,
                nCtx = preflight.recommendedCtx,
                backend = if (settings.value.useVulkanGpu) "Vulkan" else "CPU",
            )
            _toastMessage.value = preflight.warning ?: "Model exceeds 60% of free RAM."
            _lastGuardrailDecision.value = model.fileName to decision
            return false
        }

        if (!LlamaEngine.isLibraryLoaded) {
            val trace = LlamaEngine.loadErrorTrace ?: "Bundled llama.cpp native library failed to load."
            LocalDiagnosticLogger.logRaw(context, "LOAD_SO_ERROR", "model=${model.fileName}\n$trace")
            _nativeDiagnosticError.value = trace
            return false
        }

        _chatState.update { it.copy(isModelLoading = true) }
        val profile = _hardwareProfile.value
        val maxCtx = LlamaEngine.recommendedMaxCtx(profile.totalRamBytes)
        val safeCtx = decision.adjustedCtx.coerceIn(512, maxCtx)
        val threads = LlamaEngine.optimalThreads()
        val wantVulkan = settings.value.useVulkanGpu

        watchdog.beginModelLoad(model.id, model.displayName)
        val status = withContext(Dispatchers.IO) {
            LlamaEngine.initModel(
                modelPath = model.localPath,
                nCtx = safeCtx,
                nThreads = threads,
                useMmap = true,
                useVulkanGpu = wantVulkan,
            )
        }
        watchdog.endModelLoadSuccess()
        val metrics = LlamaEngine.getMetrics()
        _liveNativeMetrics.value = metrics

        val loadErrDetail = if (status != LlamaEngine.STATUS_OK) {
            LlamaEngine.getLastLoadError()?.let { " | $it" }.orEmpty()
        } else ""
        LocalDiagnosticLogger.logEvent(
            context = context,
            tag = if (status == LlamaEngine.STATUS_OK) "MODEL_READY" else "MODEL_LOAD_FAIL",
            message = "status=$status$loadErrDetail",
            modelFile = model.fileName,
            nCtx = if (metrics.activeCtx > 0) metrics.activeCtx else safeCtx,
            threads = threads,
            backend = metrics.activeBackend,
        )

        return when (status) {
            LlamaEngine.STATUS_OK -> {
                prefs.setActiveModelId(model.id)
                _chatState.update {
                    it.copy(
                        isModelLoading = false,
                        loadedModelId = model.id,
                        statusBanner = null,
                    )
                }
                _toastMessage.value = if (preflight.warning != null || decision.autoAdjusted) {
                    "${model.displayName} ready (${metrics.activeCtx.takeIf { it > 0 } ?: safeCtx} ctx · ${threads}T · ${metrics.activeBackend})"
                } else {
                    "${model.displayName} ready (${safeCtx} ctx · ${threads}T · ${metrics.activeBackend})"
                }
                true
            }
            LlamaEngine.STATUS_FILE_NOT_FOUND -> {
                _chatState.update { it.copy(isModelLoading = false) }
                _toastMessage.value = "Invalid GGUF file (bad 0x46554747 magic header or missing file)."
                false
            }
            LlamaEngine.STATUS_OUT_OF_MEMORY -> {
                _chatState.update { it.copy(isModelLoading = false) }
                _toastMessage.value = "Not enough RAM to initialize context. Try a smaller quant (Q4_K_M)."
                false
            }
            else -> {
                _chatState.update { it.copy(isModelLoading = false) }
                val reason = LlamaEngine.getLastLoadError()?.let { ": $it" }.orEmpty()
                _toastMessage.value = "Model load failed (code $status)$reason"
                false
            }
        }
    }

    fun unloadModel() {
        LlamaEngine.unload()
        _liveNativeMetrics.value = LlamaEngine.getMetrics()
        viewModelScope.launch { prefs.setActiveModelId(null) }
        _chatState.update { it.copy(loadedModelId = null, statusBanner = null) }
    }

    fun updateModelSystemPrompt(model: InstalledModelEntity, prompt: String) {
        viewModelScope.launch {
            repository.upsertModel(model.copy(systemPromptEncrypted = KeystoreManager.encrypt(prompt)))
            _toastMessage.value = "System prompt saved (encrypted)"
        }
    }

    fun deleteModel(model: InstalledModelEntity) {
        viewModelScope.launch {
            if (_chatState.value.loadedModelId == model.id) unloadModel()
            repository.deleteModelAndFile(model)
            _toastMessage.value = "Deleted ${model.fileName}"
            refreshHardwareProfile()
        }
    }

    fun runBenchmark(model: InstalledModelEntity) {
        if (!LlamaEngine.isLibraryLoaded) {
            showNativeDiagnostic()
            return
        }
        if (_isBenchmarking.value || _chatState.value.isModelLoading || _chatState.value.isGenerating) {
            _toastMessage.value = "Wait for the active task to finish before benchmarking."
            return
        }
        viewModelScope.launch {
            _isBenchmarking.value = true
            try {
                if (_chatState.value.loadedModelId != model.id || !LlamaEngine.isModelLoaded()) {
                    val loaded = loadModelAwait(model)
                    if (!loaded) return@launch
                }
                val code = withContext(Dispatchers.IO) { LlamaEngine.runBenchmark(64, 32) }
                val metrics = LlamaEngine.getMetrics()
                _liveNativeMetrics.value = metrics
                if (code == LlamaEngine.STATUS_OK) {
                    repository.upsertModel(
                        model.copy(
                            lastBenchmarkPrefillTps = if (metrics.ttftMs > 0.0) 64.0 / (metrics.ttftMs / 1000.0) else 0.0,
                            lastBenchmarkDecodeTps = metrics.decodeTokensPerSec,
                            lastBenchmarkTtftMs = metrics.ttftMs,
                        ),
                    )
                    _toastMessage.value = String.format(Locale.US, "Benchmark: %.1f tok/s · TTFT %.0f ms", metrics.decodeTokensPerSec, metrics.ttftMs)
                } else {
                    _toastMessage.value = "Benchmark failed (code $code)."
                }
            } finally {
                _isBenchmarking.value = false
            }
        }
    }

    fun attachImage(uri: String?) {
        _chatState.update { it.copy(attachedImageUri = uri) }
    }

    fun sendMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _chatState.value.isGenerating) return
        val imageUri = _chatState.value.attachedImageUri

        // Built-in instant offline command: `/about` or `/developer` (works even without a loaded model)
        if (isDeveloperInfoCommand(trimmed)) {
            viewModelScope.launch {
                val sessionModelId = _chatState.value.loadedModelId ?: settings.value.activeModelId ?: "localvault"
                repository.ensureSession("default_session", trimmed.take(42), sessionModelId)
                repository.addMessage("default_session", "user", trimmed, imageUri = imageUri)
                repository.addMessage("default_session", "assistant", DEVELOPER_INFO_MARKDOWN)
                _chatState.update { it.copy(attachedImageUri = null) }
            }
            return
        }

        val activeId = _chatState.value.loadedModelId ?: settings.value.activeModelId

        if (!LlamaEngine.isLibraryLoaded) {
            _nativeDiagnosticError.value = LlamaEngine.loadErrorTrace
                ?: "UnsatisfiedLinkError: Bundled llama.cpp native library could not be loaded."
            return
        }

        if (activeId == null) {
            _toastMessage.value = "Select or download a GGUF model first."
            return
        }

        viewModelScope.launch {
            // If user selected a model across app restart, wait cleanly for full native initialization.
            if (!LlamaEngine.isModelLoaded()) {
                val selected = installedModels.value.firstOrNull { it.id == activeId }
                if (selected == null) {
                    _toastMessage.value = "Selected model file was removed. Pick another in Vault."
                    return@launch
                }
                val loaded = loadModelAwait(selected)
                if (!loaded) return@launch
            }

            // Capture recent conversation history BEFORE inserting the current user message
            val recentHistory = chatMessages.value
                .takeLast(6)
                .map { it.role to it.content }

            repository.ensureSession("default_session", trimmed.take(42), activeId)
            repository.addMessage("default_session", "user", trimmed, imageUri = imageUri)
            _chatState.update { it.copy(attachedImageUri = null) }

            val cfg = settings.value.inferenceConfig
            val systemPrompt = buildString {
                if (cfg.systemPrompt.isNotBlank()) append(cfg.systemPrompt.trim())
                if (cfg.thinkingMode) {
                    if (isNotEmpty()) append("\n")
                    append("Think step by step inside <think>...</think> tags before answering.")
                }
            }

            generationJob = viewModelScope.launch {
                val startMs = System.currentTimeMillis()
                val rawBuffer = StringBuilder()
                var tokenCount = 0
                var errorFromNative: String? = null
                val lock = Any()

                _chatState.update {
                    it.copy(
                        isGenerating = true,
                        streamingText = "",
                        liveTokensPerSec = 0.0,
                        liveTokenCount = 0,
                    )
                }

                // Smooth 50ms UI coalescer: skips emitting when no new token arrived to eliminate Compose lag.
                val coalescer = launch {
                    var lastEmittedCount = -1
                    while (true) {
                        delay(50L)
                        val count = synchronized(lock) { tokenCount }
                        if (count == lastEmittedCount) continue
                        lastEmittedCount = count
                        val snapshot = synchronized(lock) { rawBuffer.toString() }
                        val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000.0).coerceAtLeast(0.05)
                        _chatState.update {
                            it.copy(
                                streamingText = snapshot,
                                liveTokensPerSec = count / elapsedSec,
                                liveTokenCount = count,
                            )
                        }
                    }
                }

                try {
                    withContext(Dispatchers.IO) {
                        LlamaEngine.generateStream(
                            prompt = trimmed,
                            systemPrompt = systemPrompt,
                            temperature = cfg.temperature,
                            topP = cfg.topP,
                            maxTokens = cfg.maxTokens,
                            history = recentHistory,
                            callback = object : LlamaStreamCallback {
                                override fun onToken(token: String) {
                                    if (token.isNotEmpty()) {
                                        synchronized(lock) {
                                            rawBuffer.append(token)
                                            tokenCount++
                                        }
                                    }
                                }

                                override fun onComplete() {
                                    // Handled below after JNI returns
                                }

                                override fun onError(message: String) {
                                    errorFromNative = message
                                }
                            },
                        )
                    }
                } finally {
                    coalescer.cancel()
                    withContext(NonCancellable) {
                        val nativeMetrics = LlamaEngine.getMetrics()
                        _liveNativeMetrics.value = nativeMetrics
                        val finalText = synchronized(lock) { rawBuffer.toString() }.trim()
                        val totalMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                        val finalTps = if (nativeMetrics.decodeTokensPerSec > 0.0) {
                            nativeMetrics.decodeTokensPerSec
                        } else {
                            tokenCount / (totalMs / 1000.0)
                        }
                        _chatState.update {
                            it.copy(
                                isGenerating = false,
                                streamingText = "",
                                liveTokensPerSec = finalTps,
                                liveTokenCount = tokenCount,
                                lastTtftMs = nativeMetrics.ttftMs,
                            )
                        }

                        if (finalText.isNotEmpty()) {
                            repository.addMessage(
                                "default_session",
                                "assistant",
                                finalText,
                                tokensPerSec = finalTps,
                                latencyMs = totalMs,
                            )
                        } else if (!errorFromNative.isNullOrBlank()) {
                            LocalDiagnosticLogger.logEvent(
                                context = context,
                                tag = "INFER_ERROR",
                                message = errorFromNative.orEmpty(),
                                nCtx = nativeMetrics.activeCtx.takeIf { it > 0 },
                                threads = nativeMetrics.activeThreads.takeIf { it > 0 },
                                backend = nativeMetrics.activeBackend,
                            )
                            _toastMessage.value = errorFromNative
                            _nativeDiagnosticError.value = errorFromNative
                        } else {
                            _toastMessage.value = "Model returned an empty response — try increasing Max Tokens or rephrasing."
                        }
                    }
                }
            }
        }
    }

    fun stopGeneration() {
        LlamaEngine.stopGeneration()
        _chatState.update { it.copy(isGenerating = false) }
        generationJob?.cancel()
    }

    fun speakText(text: String) {
        if (!ttsReady) {
            _toastMessage.value = "Android TTS engine not ready"
            return
        }
        val clean = stripMarkdownToPlainText(text)
        if (clean.isNotBlank()) {
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "lv_tts_${System.currentTimeMillis()}")
        }
    }

    fun requestStudioGeneration(prompt: String, negative: String, aspectRatio: String, steps: Int, seed: Long, isVideo: Boolean) {
        val profile = _hardwareProfile.value
        if (isVideo && profile.tier.code < 2) {
            _toastMessage.value = "Video generation is blocked on ${profile.tier.label} (${profile.tier.ramRange}) to prevent OOM kills."
            return
        }
        if (!_nativeCapabilities.value.hasStableDiffusion) {
            _toastMessage.value = "Image/Video diffusion requires liblocalvault_core.so built with stable-diffusion.cpp (-PenableNativeBuild=true)."
            return
        }
        viewModelScope.launch {
            db.studioDao().insert(
                StudioArtifactEntity(
                    kind = if (isVideo) "video" else "image",
                    promptEncrypted = KeystoreManager.encrypt(prompt),
                    negativePromptEncrypted = KeystoreManager.encrypt(negative),
                    aspectRatio = aspectRatio,
                    steps = steps,
                    seed = seed,
                    filePath = "",
                ),
            )
            _toastMessage.value = "Studio task queued for native runner"
        }
    }

    fun wipeChatsOnly() {
        viewModelScope.launch {
            repository.wipeChatsOnly()
            _toastMessage.value = "Chat history & Studio records wiped"
        }
    }

    fun fullNuclearWipe() {
        viewModelScope.launch {
            unloadModel()
            repository.fullNuclearWipe(File(context.filesDir, "models"))
            prefs.clearAll()
            watchdog.clearQuarantine(null)
            _quarantinedIds.value = emptySet()
            _toastMessage.value = "All local data, keys, and models wiped"
            refreshHardwareProfile()
        }
    }

    override fun onCleared() {
        super.onCleared()
        LlamaEngine.stopGeneration()
        LlamaEngine.unload()
        NativeEngineBridge.unloadAll()
        thermalMonitor.stop()
        runCatching { tts?.shutdown() }
    }

    private fun inferModality(repoId: String, fileName: String): String {
        val s = "$repoId $fileName".lowercase()
        return when {
            "whisper" in s -> "Audio"
            "kokoro" in s || "piper" in s || "vits" in s -> "TTS"
            "sd-" in s || "flux" in s || "sdxl" in s || "lcm" in s -> "Image"
            "vl" in s || "vision" in s || "mmproj" in s -> "Vision"
            else -> "LLM"
        }
    }
}
