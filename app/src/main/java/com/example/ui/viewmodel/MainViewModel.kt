package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.audio.SpeechCaptureState
import com.example.core.audio.UiSoundEffects
import com.example.core.audio.UiSoundEngine
import com.example.core.diagnostics.LocalDiagnosticLogger
import com.example.core.engines.CompanionDependencyManager
import com.example.core.engines.CompanionPreflightReport
import com.example.core.engines.CompanionStatusKind
import com.example.core.engines.EngineLoadOutcome
import com.example.core.engines.EngineLoadRequest
import com.example.core.engines.LocalModelManager
import com.example.core.engines.ModelExecutionRouter
import com.example.core.engines.MultiModalEngineHub
import com.example.core.feedback.FeedbackController
import com.example.core.hardware.DeviceProfiler
import com.example.core.hardware.MemoryPolicyManager
import com.example.core.hardware.MmapTelemetryStatus
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.nativebridge.LlamaEngine
import com.example.core.performance.UiPerformanceProfile
import com.example.core.nativebridge.LlamaMetrics
import com.example.core.nativebridge.LlamaStreamCallback
import com.example.core.nativebridge.NativeCapabilities
import com.example.core.nativebridge.NativeEngineBridge
import com.example.core.pipeline.PipelineExecutionMode
import com.example.core.pipeline.PipelineManager
import com.example.core.pipeline.PipelinePreset
import com.example.core.pipeline.PipelineUiState
import com.example.core.security.KeystoreManager
import com.example.core.security.VaultNetworkLock
import com.example.core.thermal.ThermalMonitor
import com.example.core.update.ApkUpdateInstaller
import com.example.core.update.ApkVerificationResult
import com.example.core.update.AppUpdateScheduler
import com.example.core.update.AppUpdateUiState
import com.example.core.update.GitHubUpdateManager
import com.example.core.update.InstallHandoffResult
import com.example.core.update.PackageInstallerEvent
import com.example.core.update.UpdateCheckOutcome
import com.example.core.update.UpdateDownloadOutcome
import com.example.core.update.UpdateDownloadStage
import com.example.core.update.UpdateHistoryOutcome
import com.example.core.update.UpdateInstallEvents
import com.example.core.watchdog.CrashLoopWatchdog
import com.example.data.download.DownloadTaskState
import com.example.data.download.ModelDownloadManager
import com.example.data.hub.GgufHeaderParser
import com.example.data.hub.HubModelFile
import com.example.data.hub.HuggingFaceRepository
import com.example.data.hub.ModelMetadataParser
import com.example.data.hub.ModelRegistryPairing
import com.example.data.hub.RecommendedModelPreset
import com.example.data.hub.RecommendedModels
import com.example.data.hub.dto.HfModelSummaryDto
import com.example.data.local.AppSettings
import com.example.data.local.InstalledModelEntity
import com.example.data.local.LocalVaultDatabase
import com.example.data.local.SettingsPreferences
import com.example.data.local.StudioArtifactEntity
import com.example.data.repository.ChatMessage
import com.example.data.repository.ChatSession
import com.example.data.repository.LocalVaultRepository
import com.example.data.saf.SafModelImporter
import com.example.domain.model.AppAppearanceConfig
import com.example.domain.model.ChatTemplateFormat
import com.example.domain.model.EnginePreference
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.DeviceTier
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.GgufMetadata
import com.example.domain.model.GgufModelRole
import com.example.domain.model.GraphicsMode
import com.example.domain.model.HardwareProfile
import com.example.domain.model.InferenceConfig
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelArchEstimate
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelSlot
import com.example.domain.model.MultiModelSlotSnapshot
import com.example.domain.model.PowerMode
import com.example.domain.model.RamGuardrailDecision
import com.example.domain.model.SecondaryLoadAction
import com.example.domain.model.ThemeMode
import com.example.domain.model.ThermalLevel
import com.example.domain.model.WatchdogQuarantine
import com.example.ui.components.DEVELOPER_INFO_MARKDOWN
import com.example.ui.components.isDeveloperInfoCommand
import com.example.ui.components.stripMarkdownToPlainText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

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
    val resolvingPresetKey: String? = null,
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

data class StudioUiState(
    val isGenerating: Boolean = false,
    val isVideo: Boolean = false,
    val currentStep: Int = 0,
    val totalSteps: Int = 0,
    val statusMessage: String = "",
    val lastError: String? = null,
    val activeModelName: String? = null,
)

internal fun parseStudioDimensions(aspectRatio: String): Pair<Int, Int> {
    val clean = aspectRatio.trim().lowercase(Locale.US)
    val match = Regex("""(\d{3,4})\s*[x×]\s*(\d{3,4})""").find(clean)
    if (match != null) {
        val w = match.groupValues[1].toIntOrNull()?.coerceIn(256, 768) ?: 384
        val h = match.groupValues[2].toIntOrNull()?.coerceIn(256, 768) ?: 384
        return w to h
    }
    return when {
        "16:9" in clean -> 512 to 288
        "9:16" in clean -> 288 to 512
        "4:3" in clean -> 512 to 384
        "3:4" in clean -> 384 to 512
        else -> 384 to 384
    }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val profiler = DeviceProfiler(context)
    private val thermalMonitor = ThermalMonitor(context)
    private val watchdog = CrashLoopWatchdog(context)
    private val prefs = SettingsPreferences(context)
    private val db = LocalVaultDatabase.getInstance(context)
    private val repository = LocalVaultRepository(db.installedModelDao(), db.chatDao(), db.studioDao())
    private val safImporter = SafModelImporter(context)
    private val engineHub = MultiModalEngineHub(context)
    private val localModelManager = LocalModelManager(context, engineHub)
    private val pipelineManager = PipelineManager(engineHub)
    private val updateManager = GitHubUpdateManager(context, prefs)
    private val _appUpdateState = MutableStateFlow(AppUpdateUiState())
    val appUpdateState: StateFlow<AppUpdateUiState> = _appUpdateState.asStateFlow()
    private var appUpdateCheckJob: Job? = null
    private var appUpdateDownloadJob: Job? = null
    private var hasRunStartupUpdateCheck: Boolean = false

    val slotSnapshot: StateFlow<MultiModelSlotSnapshot> = engineHub.slotSnapshot
    val speechCaptureState: StateFlow<SpeechCaptureState> = localModelManager.captureState
    private val _voiceErrorBanner = MutableStateFlow<String?>(null)
    val voiceErrorBanner: StateFlow<String?> = _voiceErrorBanner.asStateFlow()
    private val _studioState = MutableStateFlow(StudioUiState())
    val studioState: StateFlow<StudioUiState> = _studioState.asStateFlow()
    private var studioJob: Job? = null
    val pipelineState: StateFlow<PipelineUiState> = pipelineManager.state
    val pipelineLifecycleLog: StateFlow<List<String>> = pipelineManager.lifecycleLog
    val mmapTelemetry: StateFlow<MmapTelemetryStatus> = MemoryPolicyManager.mmapTelemetry

    private var cachedToken: String = ""
    private val hfRepo = HuggingFaceRepository(tokenProvider = { cachedToken.ifBlank { null } })
    private val downloadManager = ModelDownloadManager(
        context = context,
        okHttpClient = hfRepo.downloadClient,
        tokenProvider = { cachedToken.ifBlank { null } },
        companionTreeProvider = { repoId, primaryFile, bundleDirName ->
            hfRepo.listCompanionFilesFor(repoId, primaryFile, bundleDirName)
        },
        onCompleted = { task, file, meta ->
            if (task.file?.isCompanion == true) {
                val isProjector = file.name.contains("mmproj", ignoreCase = true) &&
                    file.name.endsWith(".gguf", ignoreCase = true)
                if (isProjector) {
                    val parsed = withContext(Dispatchers.IO) {
                        ModelMetadataParser.parse(
                            file = file,
                            repoIdHint = task.repoId,
                            expectedSizeBytes = task.expectedSizeBytes,
                        )
                    }
                    val entity = InstalledModelEntity(
                        id = "${task.repoId}::${task.fileName}",
                        repoId = task.repoId,
                        displayName = task.repoId.substringAfterLast('/'),
                        fileName = task.fileName,
                        localPath = file.absolutePath,
                        sizeBytes = file.length(),
                        quantLabel = parsed.quantLabel.takeIf { it.isNotBlank() } ?: task.quantLabel,
                        architecture = parsed.architecture,
                        contextLength = parsed.contextLength,
                        blockCount = parsed.blockCount,
                        kvHeadCount = parsed.kvHeadCount,
                        headCount = parsed.headCount,
                        embeddingLength = parsed.embeddingLength,
                        chatTemplate = parsed.chatTemplate,
                        modality = parsed.category.badgeLabel,
                        modelRole = GgufModelRole.VISION_PROJECTOR.key,
                        expectedSizeBytes = task.expectedSizeBytes,
                        isEmbeddingModel = false,
                        modelCategory = parsed.category.name,
                        modelFormat = parsed.format.name,
                        engineType = parsed.engineType.name,
                    )
                    repository.upsertModel(entity)
                    runAutoPairingPass(installedModels.value + entity)
                } else {
                    runAutoPairingPass(installedModels.value)
                }
                _companionRefreshTrigger.update { it + 1 }
                val activePreflight = _preflightMissingCompanions.value
                if (activePreflight != null && activePreflight.model.repoId.equals(task.repoId, ignoreCase = true)) {
                    val refreshed = withContext(Dispatchers.IO) {
                        CompanionDependencyManager.preflightCheck(
                            model = activePreflight.model,
                            allInstalled = installedModels.value,
                            repoBundleFiles = hfRepo.getCachedBundleFiles(activePreflight.model.repoId).orEmpty(),
                        )
                    }
                    if (refreshed.missingRequired.isEmpty()) {
                        _preflightMissingCompanions.value = null
                        _toastMessage.value = "All required configs downloaded for ${activePreflight.model.displayName}"
                    } else {
                        _preflightMissingCompanions.value = refreshed
                    }
                }
                return@ModelDownloadManager
            }

            val parsed = withContext(Dispatchers.IO) {
                ModelMetadataParser.parse(
                    file = file,
                    repoIdHint = task.repoId,
                    expectedSizeBytes = task.expectedSizeBytes,
                )
            }
            val entity = InstalledModelEntity(
                id = task.id,
                repoId = task.repoId,
                displayName = task.repoId.substringAfterLast('/'),
                fileName = task.fileName,
                localPath = file.absolutePath,
                sizeBytes = file.length(),
                quantLabel = parsed.quantLabel.takeIf { it.isNotBlank() } ?: task.quantLabel,
                architecture = parsed.architecture,
                contextLength = parsed.contextLength,
                blockCount = parsed.blockCount,
                kvHeadCount = parsed.kvHeadCount,
                headCount = parsed.headCount,
                embeddingLength = parsed.embeddingLength,
                chatTemplate = parsed.chatTemplate,
                modality = parsed.category.badgeLabel,
                modelRole = parsed.role.key,
                expectedSizeBytes = task.expectedSizeBytes,
                isEmbeddingModel = parsed.isEmbedding,
                modelCategory = parsed.category.name,
                modelFormat = parsed.format.name,
                engineType = parsed.engineType.name,
            )
            repository.upsertModel(entity)
            runAutoPairingPass(installedModels.value + entity)
            _companionRefreshTrigger.update { it + 1 }
            UiSoundEffects.playCompleteChime(context)
            _toastMessage.value = when {
                parsed.role == GgufModelRole.VISION_PROJECTOR ->
                    "Vision projector downloaded & auto-paired with matching VLM."
                parsed.role == GgufModelRole.SPLIT_SHARD ->
                    "Split GGUF shard saved. Download remaining shards into the same folder."
                parsed.category == ModelCategory.TEXT_EMBEDDINGS ->
                    "Embedding model ready (embeddings=true; chat disabled)."
                else -> "Downloaded (${parsed.category.badgeLabel} · ${parsed.engineType.shortLabel}): ${entity.fileName}"
            }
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

    private val _companionRefreshTrigger = MutableStateFlow(0)
    private val _preflightMissingCompanions = MutableStateFlow<CompanionPreflightReport?>(null)
    val preflightMissingCompanions: StateFlow<CompanionPreflightReport?> = _preflightMissingCompanions.asStateFlow()

    val preflightReports: StateFlow<Map<String, CompanionPreflightReport>> = combine(
        installedModels,
        _companionRefreshTrigger,
    ) { models, _ ->
        models.associate { model ->
            model.id to CompanionDependencyManager.preflightCheck(
                model = model,
                allInstalled = models,
                repoBundleFiles = hfRepo.getCachedBundleFiles(model.repoId).orEmpty(),
            )
        }
    }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val studioArtifacts: StateFlow<List<StudioArtifactEntity>> = repository.studioArtifacts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadTasks: StateFlow<Map<String, DownloadTaskState>> = downloadManager.tasks

    private val _hubState = MutableStateFlow(HubUiState())
    val hubState: StateFlow<HubUiState> = _hubState.asStateFlow()

    private val _chatState = MutableStateFlow(ChatUiState())
    val chatState: StateFlow<ChatUiState> = _chatState.asStateFlow()

    val chatSessions: StateFlow<List<ChatSession>> = repository.chatSessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(ExperimentalCoroutinesApi::class)
    val chatMessages: StateFlow<List<ChatMessage>> = _chatState
        .map { it.sessionId }
        .distinctUntilChanged()
        .flatMapLatest { sid -> repository.observeMessages(sid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeGgufMetadata = MutableStateFlow<GgufMetadata?>(null)
    val activeGgufMetadata: StateFlow<GgufMetadata?> = _activeGgufMetadata.asStateFlow()

    private val _activeStopSequences = MutableStateFlow<List<String>>(emptyList())
    val activeStopSequences: StateFlow<List<String>> = _activeStopSequences.asStateFlow()

    private val _quarantinedAlert = MutableStateFlow<WatchdogQuarantine?>(null)
    val quarantinedAlert: StateFlow<WatchdogQuarantine?> = _quarantinedAlert.asStateFlow()

    private val _quarantinedIds = MutableStateFlow<Set<String>>(emptySet())
    val quarantinedIds: StateFlow<Set<String>> = _quarantinedIds.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _lastGuardrailDecision = MutableStateFlow<Pair<String, RamGuardrailDecision>?>(null)
    val lastGuardrailDecision: StateFlow<Pair<String, RamGuardrailDecision>?> = _lastGuardrailDecision.asStateFlow()

    @Volatile
    private var pendingOverrideModel: InstalledModelEntity? = null

    private val _isBenchmarking = MutableStateFlow(false)
    val isBenchmarking: StateFlow<Boolean> = _isBenchmarking.asStateFlow()

    private val _sharedIncomingText = MutableStateFlow<String?>(null)
    val sharedIncomingText: StateFlow<String?> = _sharedIncomingText.asStateFlow()

    private val _quickVoiceTrigger = MutableStateFlow(false)
    val quickVoiceTrigger: StateFlow<Boolean> = _quickVoiceTrigger.asStateFlow()

    data class PendingDeletedChat(
        val sessionId: String,
        val title: String,
        val modelId: String?,
        val messages: List<ChatMessage>,
        val wasPinned: Boolean,
    )

    private val _undoDeletedChat = MutableStateFlow<PendingDeletedChat?>(null)
    val undoDeletedChat: StateFlow<PendingDeletedChat?> = _undoDeletedChat.asStateFlow()

    private var generationJob: Job? = null
    @Volatile
    private var lastSyncedTtsId: String? = null
    @Volatile
    private var lastSyncedSttId: String? = null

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
            settings.map { it.appearance.graphicsMode }
                .distinctUntilChanged()
                .collect { mode ->
                    UiPerformanceProfile.evaluate(context, mode)
                    val s = settings.value
                    FeedbackController.hapticsEnabled = s.hapticsEnabled && UiPerformanceProfile.current.allowHaptics
                    UiSoundEngine.configure(
                        context,
                        s.soundEnabled && UiPerformanceProfile.current.allowSoundPreload,
                        s.soundVolume,
                    )
                }
        }
        viewModelScope.launch {
            settings.map { Triple(it.hapticsEnabled, it.soundEnabled, it.soundVolume) }
                .distinctUntilChanged()
                .collect { (haptics, sound, vol) ->
                    val perf = UiPerformanceProfile.current
                    FeedbackController.hapticsEnabled = haptics && perf.allowHaptics
                    UiSoundEngine.configure(context, sound && perf.allowSoundPreload, vol)
                }
        }
        viewModelScope.launch {
            settings.map { s ->
                listOf(
                    s.hfTokenPlain,
                    s.vaultLocked,
                    s.disableRamGuardrail,
                    s.executionMemoryPolicy,
                    s.ttsAutoUnload,
                    s.lowRamAutoFallback,
                    s.activeModelId,
                    s.activeTtsModelId,
                    s.activeSttModelId,
                    s.activeVisionModelId,
                )
            }.distinctUntilChanged().collect {
                val s = settings.value
                cachedToken = s.hfTokenPlain
                VaultNetworkLock.setLocked(s.vaultLocked)
                MemoryPolicyManager.setDisableRamGuardrail(s.disableRamGuardrail)
                MemoryPolicyManager.setExecutionPolicy(s.executionMemoryPolicy)
                localModelManager.syncPolicySettings(s)
                refreshSlotStates(s, installedModels.value)
            }
        }
        viewModelScope.launch {
            installedModels.collect { list ->
                refreshSlotStates(settings.value, list)
                syncSavedVoiceSlotsIfNeeded(settings.value, list)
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
        // Populate initial Hub listing only if not Vault-locked, then check GitHub Releases for app updates
        viewModelScope.launch {
            delay(650L)
            if (!settings.value.vaultLocked) {
                searchHub()
            }
            if (!hasRunStartupUpdateCheck) {
                hasRunStartupUpdateCheck = true
                if (!settings.value.vaultLocked && settings.value.autoUpdateEnabled) {
                    checkForAppUpdates(manual = false, openDialogIfAvailable = true)
                }
            }
        }
        viewModelScope.launch {
            val loadedHistory = updateManager.loadHistory()
            val curSettings = settings.value
            _appUpdateState.update {
                it.copy(
                    autoUpdateEnabled = curSettings.autoUpdateEnabled,
                    lastCheckedAtMs = curSettings.lastUpdateCheckAtMs,
                    history = loadedHistory,
                )
            }
            settings.map { Triple(it.autoUpdateEnabled, it.lastUpdateCheckAtMs, it.updateHistoryJson) }
                .distinctUntilChanged()
                .collect { (autoEn, lastAt, histJson) ->
                    _appUpdateState.update {
                        it.copy(
                            autoUpdateEnabled = autoEn,
                            lastCheckedAtMs = lastAt,
                            history = updateManager.parseHistory(histJson),
                        )
                    }
                }
        }
        viewModelScope.launch {
            UpdateInstallEvents.events.collect { ev ->
                when (ev) {
                    is PackageInstallerEvent.PendingUserConfirmation -> {
                        val u = _appUpdateState.value.availableUpdate
                        updateManager.recordHistory(
                            outcome = UpdateHistoryOutcome.INSTALL_HANDOFF,
                            targetVersionName = u?.versionName,
                            targetVersionCode = u?.remoteVersionCode?.toLong(),
                            detail = "Android Package Installer confirmation shown.",
                        )
                        _appUpdateState.update {
                            it.copy(
                                stage = UpdateDownloadStage.READY_FOR_INSTALLER,
                                statusMessage = "Confirm update in Android Package Installer.",
                                errorMessage = null,
                            )
                        }
                    }

                    is PackageInstallerEvent.Succeeded -> {
                        val u = _appUpdateState.value.availableUpdate
                        updateManager.recordHistory(
                            outcome = UpdateHistoryOutcome.INSTALL_COMPLETED,
                            targetVersionName = u?.versionName,
                            targetVersionCode = u?.remoteVersionCode?.toLong(),
                            detail = "Package Installer completed update.",
                        )
                        _appUpdateState.update {
                            it.copy(
                                stage = UpdateDownloadStage.UP_TO_DATE,
                                showUpdateDialog = false,
                                stagedApkPath = null,
                                statusMessage = "Update installed successfully.",
                                errorMessage = null,
                            )
                        }
                    }

                    is PackageInstallerEvent.Cancelled -> {
                        _appUpdateState.update {
                            it.copy(
                                stage = UpdateDownloadStage.UPDATE_AVAILABLE,
                                statusMessage = ev.message,
                                errorMessage = null,
                            )
                        }
                    }

                    is PackageInstallerEvent.Failed -> {
                        updateManager.recordHistory(
                            outcome = UpdateHistoryOutcome.VERIFICATION_FAILED,
                            targetVersionName = _appUpdateState.value.availableUpdate?.versionName,
                            targetVersionCode = _appUpdateState.value.availableUpdate?.remoteVersionCode?.toLong(),
                            detail = ev.message,
                        )
                        _appUpdateState.update {
                            it.copy(
                                stage = UpdateDownloadStage.FAILED,
                                statusMessage = ev.message,
                                errorMessage = ev.message,
                            )
                        }
                    }
                }
            }
        }
    }

    fun consumeToast() {
        _toastMessage.value = null
    }

    fun dismissGuardrailDialog() {
        _lastGuardrailDecision.value = null
        pendingOverrideModel = null
    }

    fun confirmLoadAnyway() {
        val target = pendingOverrideModel
        _lastGuardrailDecision.value = null
        pendingOverrideModel = null
        if (target != null) {
            loadModel(target, bypassGuardrail = true)
        }
    }

    fun inspectModelCompanions(model: InstalledModelEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val cached = hfRepo.getCachedBundleFiles(model.repoId)
                ?: if (!VaultNetworkLock.isLocked.value && model.repoId.contains('/')) {
                    hfRepo.listRepoBundleFiles(model.repoId).getOrNull()
                } else null
            val report = CompanionDependencyManager.preflightCheck(
                model = model,
                allInstalled = installedModels.value,
                repoBundleFiles = cached.orEmpty(),
            )
            _preflightMissingCompanions.value = report
        }
    }

    fun dismissPreflightDialog() {
        _preflightMissingCompanions.value = null
    }

    fun downloadMissingCompanions(report: CompanionPreflightReport) {
        if (VaultNetworkLock.isLocked.value) {
            _toastMessage.value = "Vault Mode is ON — switch to 'Hub On' to download missing configs, or attach local files."
            return
        }
        viewModelScope.launch {
            val repoBundle = withContext(Dispatchers.IO) {
                hfRepo.getCachedBundleFiles(report.model.repoId)
                    ?: if (report.model.repoId.contains('/')) {
                        hfRepo.listRepoBundleFiles(report.model.repoId).getOrNull()
                    } else null
            }.orEmpty()
            val toDownload = CompanionDependencyManager.buildDownloadRequestsForMissing(report, repoBundle)
            if (toDownload.isEmpty()) {
                _toastMessage.value = "No remote Hugging Face URL found for missing files — use 'Attach Local File'."
                return@launch
            }
            UiSoundEffects.playStepChime(context)
            toDownload.forEach { companion ->
                downloadManager.startOrResume(companion)
            }
            _toastMessage.value = "Downloading ${toDownload.size} missing companion file(s) into ${report.bundleDir.name}/…"
        }
    }

    fun attachLocalCompanionFile(
        report: CompanionPreflightReport,
        targetRelativePath: String,
        uri: Uri,
    ) {
        viewModelScope.launch {
            val res = safImporter.importCompanionFileToFolder(
                uri = uri,
                bundleDir = report.bundleDir,
                targetRelativePath = targetRelativePath,
            )
            res.onSuccess { importedFile ->
                runAutoPairingPass(installedModels.value)
                _companionRefreshTrigger.update { it + 1 }
                val updated = withContext(Dispatchers.IO) {
                    CompanionDependencyManager.preflightCheck(
                        model = report.model,
                        allInstalled = installedModels.value,
                        repoBundleFiles = hfRepo.getCachedBundleFiles(report.model.repoId).orEmpty(),
                    )
                }
                if (updated.missingRequired.isEmpty()) {
                    _preflightMissingCompanions.value = null
                    _toastMessage.value = "Attached ${importedFile.name} — bundle verified & ready!"
                } else {
                    _preflightMissingCompanions.value = updated
                    _toastMessage.value = "Attached ${importedFile.name}."
                }
            }.onFailure { err ->
                _toastMessage.value = err.message ?: "Failed to attach companion file"
            }
        }
    }

    fun dismissNativeDiagnostic() {
        _nativeDiagnosticError.value = null
    }

    fun showNativeDiagnostic() {
        val localLog = LocalDiagnosticLogger.readLog(context)
        val loadErr = LlamaEngine.loadErrorTrace
        val ringBuf = LlamaEngine.getRecentLogBuffer()
        _nativeDiagnosticError.value = buildString {
            if (!loadErr.isNullOrBlank()) {
                appendLine("=== Native Library Load Diagnostic ===")
                appendLine(loadErr.trim())
                appendLine()
            }
            if (ringBuf.isNotBlank()) {
                appendLine("=== Native llama.cpp Log Ring Buffer ===")
                appendLine(ringBuf)
                appendLine()
            }
            appendLine("=== Local Diagnostic Log (filesDir/localvault_diagnostics.log) ===")
            append(localLog)
        }
    }

    fun refreshHardwareProfile() {
        viewModelScope.launch(Dispatchers.IO) {
            val hw = profiler.captureProfile()
            _hardwareProfile.value = hw
            _liveNativeMetrics.value = LlamaEngine.getMetrics()
            val zramCredit = RamBudgetCalculator.computeZramCreditBytes(hw.swapTotalBytes, hw.tier)
            val effectiveBudget = RamBudgetCalculator.computeEffectiveAvailableWithZram(
                hw.availableRamBytes,
                hw.swapTotalBytes,
                hw.tier,
            )
            MemoryPolicyManager.updateMmapTelemetry(
                useMmap = true,
                estimatedResidentBytes = engineHub.slotSnapshot.value.totalActiveAiRamBytes,
                zramCreditBytes = zramCredit,
                effectiveBudgetBytes = effectiveBudget,
            )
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

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            val next = settings.value.appearance.copy(themeMode = mode)
            prefs.updateAppearance(next)
        }
    }

    fun updateAppearance(config: AppAppearanceConfig) {
        viewModelScope.launch {
            prefs.updateAppearance(config)
            UiPerformanceProfile.applyOverride(config.graphicsMode)
        }
    }

    fun resetAppearanceToDefault() {
        viewModelScope.launch {
            val def = AppAppearanceConfig()
            prefs.updateAppearance(def)
            UiPerformanceProfile.applyOverride(def.graphicsMode)
            _toastMessage.value = "Restored signature Gunmetal Cream theme"
        }
    }

    fun setGraphicsMode(mode: GraphicsMode) {
        viewModelScope.launch {
            val next = settings.value.appearance.copy(graphicsMode = mode)
            prefs.updateAppearance(next)
            val snap = UiPerformanceProfile.applyOverride(mode)
            FeedbackController.hapticsEnabled = settings.value.hapticsEnabled && snap.allowHaptics
            UiSoundEngine.configure(context, settings.value.soundEnabled && snap.allowSoundPreload, settings.value.soundVolume)
        }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        FeedbackController.hapticsEnabled = enabled && UiPerformanceProfile.current.allowHaptics
        viewModelScope.launch { prefs.setHapticsEnabled(enabled) }
    }

    fun setSoundSettings(enabled: Boolean, volume: Float) {
        UiSoundEngine.configure(context, enabled && UiPerformanceProfile.current.allowSoundPreload, volume)
        viewModelScope.launch { prefs.setSoundSettings(enabled, volume) }
    }

    /**
     * One-tap Zero-FX optimizer: removes all animations, sound effects, haptics, blur,
     * shimmer, releases SoundPool memory, and unloads idle secondary model engines.
     */
    fun optimizeAppNow() {
        viewModelScope.launch {
            val nextAppearance = settings.value.appearance.copy(graphicsMode = GraphicsMode.OPTIMIZE)
            prefs.updateAppearance(nextAppearance)
            prefs.setHapticsEnabled(false)
            prefs.setSoundSettings(false, 0f)
            UiPerformanceProfile.applyOverride(GraphicsMode.OPTIMIZE)
            FeedbackController.hapticsEnabled = false
            UiSoundEngine.release()
            engineHub.unloadNonPrimaryEngines("Optimize Zero-FX cleanup")
            _toastMessage.value = "Optimize mode active: animations, sound & vibration disabled; idle engines cleared."
        }
    }

    fun markWhatsNewSeen(versionCode: Int) {
        viewModelScope.launch { prefs.setLastSeenVersionCode(versionCode) }
    }

    fun togglePinSession(sessionId: String) {
        viewModelScope.launch {
            val current = settings.value.pinnedSessionIds
            val next = if (sessionId in current) current - sessionId else current + sessionId
            prefs.setPinnedSessionIds(next)
            _toastMessage.value = if (sessionId in next) "Chat pinned" else "Chat unpinned"
        }
    }

    fun saveDraft(sessionId: String, text: String) {
        viewModelScope.launch {
            prefs.saveSessionDraft(sessionId, text)
        }
    }

    fun setSharedIncomingText(text: String?) {
        _sharedIncomingText.value = text?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun consumeSharedIncomingText() {
        _sharedIncomingText.value = null
    }

    fun triggerQuickVoice() {
        _quickVoiceTrigger.value = true
    }

    fun consumeQuickVoiceTrigger() {
        _quickVoiceTrigger.value = false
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

    fun createNewChat() {
        if (_chatState.value.isGenerating) stopGeneration()
        val newId = "session_${UUID.randomUUID().toString().take(12)}"
        _chatState.update {
            it.copy(
                sessionId = newId,
                streamingText = "",
                attachedImageUri = null,
                liveTokenCount = 0,
                liveTokensPerSec = 0.0,
            )
        }
        _toastMessage.value = "New private chat started"
    }

    fun selectChatSession(sessionId: String) {
        if (_chatState.value.sessionId == sessionId) return
        if (_chatState.value.isGenerating) stopGeneration()
        _chatState.update {
            it.copy(
                sessionId = sessionId,
                streamingText = "",
                attachedImageUri = null,
            )
        }
    }

    fun renameChatSession(sessionId: String, newTitle: String) {
        viewModelScope.launch {
            repository.renameSession(sessionId, newTitle)
            _toastMessage.value = "Chat renamed"
        }
    }

    fun deleteChatSession(sessionId: String) {
        viewModelScope.launch {
            val existingSession = chatSessions.value.firstOrNull { it.id == sessionId }
            val snapshotMsgs = withContext(Dispatchers.IO) { repository.getMessagesSnapshot(sessionId) }
            val wasPinned = sessionId in settings.value.pinnedSessionIds
            val wasActive = _chatState.value.sessionId == sessionId
            if (wasActive && _chatState.value.isGenerating) stopGeneration()
            repository.deleteSession(sessionId)
            if (wasPinned) {
                prefs.setPinnedSessionIds(settings.value.pinnedSessionIds - sessionId)
            }
            if (wasActive) {
                val next = chatSessions.value.firstOrNull { it.id != sessionId }?.id ?: "session_${UUID.randomUUID().toString().take(12)}"
                _chatState.update { it.copy(sessionId = next, streamingText = "", attachedImageUri = null) }
            }
            _undoDeletedChat.value = PendingDeletedChat(
                sessionId = sessionId,
                title = existingSession?.title ?: "Deleted Chat",
                modelId = existingSession?.modelId,
                messages = snapshotMsgs,
                wasPinned = wasPinned,
            )
        }
    }

    fun restoreDeletedChat() {
        val pending = _undoDeletedChat.value ?: return
        _undoDeletedChat.value = null
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                repository.ensureSession(pending.sessionId, pending.title, pending.modelId)
                pending.messages.forEach { m ->
                    repository.addMessage(
                        sessionId = pending.sessionId,
                        role = m.role,
                        content = m.content,
                        imageUri = m.imageUri,
                        tokensPerSec = m.tokensPerSec,
                        latencyMs = m.latencyMs,
                    )
                }
            }
            if (pending.wasPinned) {
                prefs.setPinnedSessionIds(settings.value.pinnedSessionIds + pending.sessionId)
            }
            _chatState.update { it.copy(sessionId = pending.sessionId) }
            _toastMessage.value = "Chat restored"
        }
    }

    fun dismissUndoDeletedChat() {
        _undoDeletedChat.value = null
    }

    fun exportChatSession(sessionId: String, onReady: (String) -> Unit) {
        viewModelScope.launch {
            val md = withContext(Dispatchers.IO) { repository.exportSessionAsMarkdown(sessionId) }
            if (md.isBlank()) {
                _toastMessage.value = "Nothing to export yet"
            } else {
                onReady(md)
            }
        }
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

    fun openHubForRecommendation(categoryHubKey: String, query: String) {
        _hubState.update {
            it.copy(
                selectedCategory = categoryHubKey,
                query = query,
                expandedRepoId = null,
            )
        }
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
        enqueueRepoBundleCompanions(file)
    }

    private fun enqueueRepoBundleCompanions(primaryFile: HubModelFile) {
        if (primaryFile.isCompanion || primaryFile.fileName.contains("mmproj", ignoreCase = true)) return
        val bundleDirName = downloadManager.bundleDirNameFor(primaryFile)

        viewModelScope.launch {
            val repoBundle = hfRepo.getCachedBundleFiles(primaryFile.repoId)
                ?: hfRepo.listRepoBundleFiles(primaryFile.repoId).getOrNull()
                ?: return@launch

            val companions = CompanionDependencyManager.planBundleCompanions(
                primaryFile = primaryFile,
                repoBundleFiles = repoBundle,
                bundleDirName = bundleDirName,
            )
            if (companions.isEmpty()) return@launch

            var queuedCount = 0
            for (comp in companions) {
                val targetFile = downloadManager.targetFileFor(comp)
                if (targetFile.exists() && targetFile.length() > 0L) continue
                val alreadyQueued = downloadManager.tasks.value.values.any { t ->
                    t.repoId == comp.repoId && t.fileName == comp.fileName && t.isActive
                }
                if (!alreadyQueued) {
                    downloadManager.startOrResume(comp)
                    queuedCount++
                }
            }
            if (queuedCount > 0) {
                _toastMessage.value = "Bundled $queuedCount companion config/weight file(s) with ${primaryFile.fileName}"
            }
        }
    }

    /**
     * Downloads any recommended preset directly inside the app.
     * Pre-verified direct presets start immediately; other curated presets first resolve
     * the exact real file inside the Hugging Face repo tree (with an in-app search fallback)
     * so users never get bounced to a browser or hit a 404.
     */
    fun downloadRecommendedPreset(preset: RecommendedModelPreset) {
        if (VaultNetworkLock.isLocked.value) {
            _toastMessage.value = "Vault Mode is ON — tap 'Offline' in the top bar to switch to 'Hub On' and download."
            return
        }
        if (preset.isDirectDownload) {
            startDownload(preset.file)
            return
        }
        val presetKey = "${preset.file.repoId}::${preset.file.fileName}"
        if (_hubState.value.resolvingPresetKey == presetKey) return

        UiSoundEffects.playSoftTick(context)
        viewModelScope.launch {
            _hubState.update { it.copy(resolvingPresetKey = presetKey) }
            try {
                // Step 1: Use cached repo tree if already fetched, else query Hugging Face API directly in-app.
                var resolvedFile: HubModelFile? = _hubState.value.repoFiles[preset.file.repoId]
                    ?.let { RecommendedModels.selectBestFileForPreset(it, preset) }

                var lastError: String? = null
                if (resolvedFile == null) {
                    val primaryTree = hfRepo.listDownloadableFiles(preset.file.repoId)
                    primaryTree.onSuccess { files ->
                        _hubState.update { it.copy(repoFiles = it.repoFiles + (preset.file.repoId to files)) }
                        resolvedFile = RecommendedModels.selectBestFileForPreset(files, preset)
                    }.onFailure { err ->
                        lastError = err.message
                    }
                }

                // Step 2: If repo renamed/missing, search Hugging Face in-app for the closest matching repo.
                if (resolvedFile == null) {
                    val fallbackSearch = hfRepo.searchModels(
                        query = preset.searchQuery,
                        categoryFilter = preset.category.hubKey,
                        limit = 5,
                    )
                    val candidates = fallbackSearch.getOrNull().orEmpty()
                    for (repo in candidates) {
                        val repoTree = hfRepo.listDownloadableFiles(repo.id).getOrNull().orEmpty()
                        if (repoTree.isNotEmpty()) {
                            val best = RecommendedModels.selectBestFileForPreset(repoTree, preset)
                            if (best != null) {
                                _hubState.update { it.copy(repoFiles = it.repoFiles + (repo.id to repoTree)) }
                                resolvedFile = best
                                break
                            }
                        }
                    }
                }

                val finalFile = resolvedFile
                if (finalFile != null) {
                    UiSoundEffects.playStepChime(context)
                    downloadManager.startOrResume(finalFile)
                    enqueueRepoBundleCompanions(finalFile)
                    _toastMessage.value = "Downloading inside app: ${finalFile.fileName}"
                } else {
                    _toastMessage.value = lastError
                        ?: "Could not locate a downloadable file for ${preset.title}. Try searching in Hub."
                }
            } finally {
                _hubState.update {
                    if (it.resolvingPresetKey == presetKey) it.copy(resolvingPresetKey = null) else it
                }
            }
        }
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
                val parsed = withContext(Dispatchers.IO) {
                    ModelMetadataParser.parse(
                        file = imported.localFile,
                        repoIdHint = "local-import",
                        expectedSizeBytes = 0L,
                    )
                }
                val entity = InstalledModelEntity(
                    id = "local::${imported.localFile.name}",
                    repoId = "local-import",
                    displayName = imported.displayName.substringBeforeLast('.'),
                    fileName = imported.displayName,
                    localPath = imported.localFile.absolutePath,
                    sizeBytes = imported.sizeBytes,
                    quantLabel = parsed.quantLabel.ifBlank { imported.quantLabel },
                    architecture = parsed.architecture,
                    contextLength = parsed.contextLength,
                    blockCount = parsed.blockCount,
                    kvHeadCount = parsed.kvHeadCount,
                    headCount = parsed.headCount,
                    embeddingLength = parsed.embeddingLength,
                    chatTemplate = parsed.chatTemplate,
                    modality = parsed.category.badgeLabel,
                    modelRole = parsed.role.key,
                    isEmbeddingModel = parsed.isEmbedding,
                    modelCategory = parsed.category.name,
                    modelFormat = parsed.format.name,
                    engineType = parsed.engineType.name,
                )
                repository.upsertModel(entity)
                runAutoPairingPass(installedModels.value + entity)
                _toastMessage.value = when {
                    parsed.role == GgufModelRole.VISION_PROJECTOR ->
                        "Imported vision projector & checked VLM auto-pairing."
                    parsed.category == ModelCategory.TEXT_EMBEDDINGS ->
                        "Imported embedding model (chat disabled; embeddings=true)."
                    parsed.role == GgufModelRole.SPLIT_SHARD ->
                        "Imported split shard — download a merged single-file GGUF."
                    else -> "Imported (${parsed.category.badgeLabel} · ${parsed.engineType.shortLabel}): ${imported.displayName}"
                }
                refreshHardwareProfile()
            }.onFailure { err ->
                _toastMessage.value = err.message ?: "Import failed"
            }
        }
    }

    private suspend fun runAutoPairingPass(models: List<InstalledModelEntity>) {
        val pairings = ModelRegistryPairing.computeAutoPairings(models)
        for ((baseId, projector) in pairings) {
            runCatching { repository.updateMmprojPairing(baseId, projector.id, projector.localPath) }
        }
    }

    fun evaluateModelFit(sizeBytes: Long, arch: ModelArchEstimate? = null): RamGuardrailDecision {
        val profile = _hardwareProfile.value
        val s = settings.value
        val cfg = s.inferenceConfig
        val effectiveArch = arch ?: RamBudgetCalculator.estimateArchitectureFromSize(sizeBytes)
        return RamBudgetCalculator.evaluateWithPolicy(
            modelFileBytes = sizeBytes,
            availableRamBytes = profile.availableRamBytes,
            swapTotalBytes = profile.swapTotalBytes,
            tier = profile.tier,
            requestedCtx = cfg.nCtx,
            requestedKvType = cfg.kvCacheType,
            arch = effectiveArch,
            requestedGpuOffload = cfg.nGpuLayers > 0 && profile.hasVulkan,
            useMmap = true,
            disableGuardrail = s.disableRamGuardrail,
        )
    }

    fun loadModel(model: InstalledModelEntity, bypassGuardrail: Boolean = false) {
        viewModelScope.launch {
            loadModelAwait(model, bypassGuardrail)
        }
    }

    private suspend fun loadModelAwait(model: InstalledModelEntity, bypassGuardrail: Boolean = false): Boolean {
        var preflight = withContext(Dispatchers.IO) {
            CompanionDependencyManager.preflightCheck(
                model = model,
                allInstalled = installedModels.value,
                repoBundleFiles = hfRepo.getCachedBundleFiles(model.repoId).orEmpty(),
            )
        }
        if (preflight.missingRequired.isNotEmpty() &&
            preflight.statusKind != CompanionStatusKind.INVALID_FILE &&
            model.repoId.contains('/')
        ) {
            val repairedReport = withContext(Dispatchers.IO) {
                val repoFiles = hfRepo.listRepoBundleFiles(model.repoId).getOrNull().orEmpty()
                val repairCandidates = CompanionDependencyManager
                    .buildDownloadRequestsForMissing(preflight, repoFiles)
                    .filter { it.sizeBytes <= 0L || it.sizeBytes <= 64L * 1024L * 1024L }
                if (repairCandidates.isEmpty()) return@withContext null
                val result = downloadManager.repairMissingCompanions(repairCandidates, preflight.bundleDir)
                if (result.repairedCount <= 0) return@withContext null
                CompanionDependencyManager.preflightCheck(
                    model = model,
                    allInstalled = installedModels.value,
                    repoBundleFiles = repoFiles,
                )
            }
            if (repairedReport != null) {
                preflight = repairedReport
                _companionRefreshTrigger.update { it + 1 }
            }
        }
        if (preflight.missingRequired.isNotEmpty() || preflight.statusKind == CompanionStatusKind.INVALID_FILE) {
            _preflightMissingCompanions.value = preflight
            _toastMessage.value = preflight.summaryMessage
            return false
        }

        val routePlan = ModelExecutionRouter.resolveExecutionPlan(model, installedModels.value)
        val cat = routePlan.category
        // Smart-route non-chat models (Diffusion, TTS, ASR, Detection, Depth, Upscaling, Music) into their dedicated engine slots!
        if (cat != ModelCategory.TEXT_GENERATION &&
            cat != ModelCategory.SUMMARIZATION &&
            cat != ModelCategory.TEXT_EMBEDDINGS &&
            cat != ModelCategory.VISION_VLM
        ) {
            return assignAndLoadSlotModel(routePlan.targetSlot, model, bypassGuardrail)
        }

        if (cat == ModelCategory.VISION_VLM && routePlan.companionStatus.companionPath != null && !routePlan.companionStatus.isValid) {
            _preflightMissingCompanions.value = preflight
            _toastMessage.value = routePlan.companionStatus.diagnosticMessage
            return false
        }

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
        if (!decision.canLoad && !bypassGuardrail && !settings.value.disableRamGuardrail) {
            pendingOverrideModel = model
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
        val maxCtx = LlamaEngine.recommendedMaxCtx(profile.totalRamBytes, profile.availableRamBytes)
        val safeCtx = decision.adjustedCtx.coerceIn(512, maxCtx)
        val cfgNow = settings.value.inferenceConfig
        val threads = LlamaEngine.optimalThreads(
            profile = profile,
            powerMode = settings.value.powerMode,
            configuredThreads = if (settings.value.proMode) cfgNow.nThreads else 0,
        )
        val effectiveBatch = (if (settings.value.proMode) cfgNow.nBatch else settings.value.powerMode.batchCap).coerceIn(64, safeCtx)
        val wantVulkan = settings.value.useVulkanGpu
        val effectiveGpuLayers = if (wantVulkan) {
            if (settings.value.proMode && cfgNow.nGpuLayers > 0) cfgNow.nGpuLayers else 99
        } else 0

        val enginePref = EnginePreference.fromKey(model.enginePreference)
        val resolvedMmprojPath = routePlan.companionStatus.companionPath?.takeIf { File(it).exists() }
            ?: model.pairedMmprojPath?.takeIf { File(it).exists() }

        watchdog.beginModelLoad(model.id, model.displayName)
        val status = withContext(Dispatchers.IO) {
            LlamaEngine.initModel(
                modelPath = model.localPath,
                nCtx = safeCtx,
                nThreads = threads,
                nBatch = effectiveBatch,
                nGpuLayers = effectiveGpuLayers,
                useMmap = true,
                useVulkanGpu = wantVulkan,
                flashAttn = cfgNow.flashAttention,
                enginePreference = enginePref,
                mmprojPath = resolvedMmprojPath,
                expectedSizeBytes = model.expectedSizeBytes,
            )
        }
        watchdog.endModelLoadSuccess()
        val metrics = LlamaEngine.getMetrics()
        _liveNativeMetrics.value = metrics
        _activeGgufMetadata.value = LlamaEngine.getActiveMetadata()
        _activeStopSequences.value = LlamaEngine.getActiveStopSequences()

        val loadErrDetail = if (status != LlamaEngine.STATUS_OK) {
            LlamaEngine.getLastLoadError()?.let { " | $it" }.orEmpty()
        } else ""
        LocalDiagnosticLogger.logEvent(
            context = context,
            tag = when (status) {
                LlamaEngine.STATUS_OK -> "MODEL_READY"
                LlamaEngine.STATUS_UNSUPPORTED_MODEL -> "MODEL_UNSUPPORTED"
                else -> "MODEL_LOAD_FAIL"
            },
            message = "status=$status$loadErrDetail",
            modelFile = model.fileName,
            nCtx = if (metrics.activeCtx > 0) metrics.activeCtx else safeCtx,
            threads = threads,
            backend = metrics.activeBackend,
        )

        return when (status) {
            LlamaEngine.STATUS_OK -> {
                prefs.setActiveModelId(model.id)
                val isEmbedLoaded = LlamaEngine.isActiveModelEmbedding()
                val roleLoaded = LlamaEngine.getActiveModelRole()
                _chatState.update {
                    it.copy(
                        isModelLoading = false,
                        loadedModelId = model.id,
                        statusBanner = if (isEmbedLoaded) {
                            "Embedding mode active (embeddings=true) — chat completion disabled."
                        } else null,
                    )
                }
                if (roleLoaded == GgufModelRole.VISION_LANGUAGE_MODEL || LlamaEngine.isActiveVisionProjectorLoaded()) {
                    engineHub.syncSlotState(
                        slot = ModelSlot.VISION,
                        model = model,
                        residency = EngineResidencyState.ACTIVE_IN_RAM,
                        note = if (LlamaEngine.isActiveVisionProjectorLoaded()) "VLM + mmproj active" else "VLM text active",
                        safeBudgetBytes = profile.usableBudgetBytes,
                    )
                }
                val loadedMeta = LlamaEngine.getActiveMetadata()
                val tmplSuffix = if (isEmbedLoaded) " · Embedding" else loadedMeta?.chatTemplate?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                val engLabel = LlamaEngine.getActiveEngine()?.shortLabel?.let { " · $it" }.orEmpty()
                val visionTag = if (LlamaEngine.isActiveVisionProjectorLoaded()) " · +Vision" else ""
                _toastMessage.value = "${model.displayName} ready (${metrics.activeCtx.takeIf { it > 0 } ?: safeCtx} ctx · ${threads}T$engLabel$visionTag$tmplSuffix)"
                runCatching {
                    repository.updateModelClassification(
                        model.id,
                        roleLoaded.key,
                        isEmbedLoaded,
                        when (roleLoaded) {
                            GgufModelRole.VISION_LANGUAGE_MODEL -> "Vision"
                            GgufModelRole.EMBEDDING -> "Embedding"
                            GgufModelRole.AUDIO_TTS -> "Audio"
                            else -> model.modality
                        },
                    )
                }
                true
            }
            LlamaEngine.STATUS_UNSUPPORTED_MODEL -> {
                _chatState.update { it.copy(isModelLoading = false) }
                val detail = LlamaEngine.getLastLoadError()
                    ?: "This file cannot be loaded directly into the chat inference engine."
                _toastMessage.value = "Smart Route stopped load — tap dialog for details."
                _nativeDiagnosticError.value = buildString {
                    appendLine("Smart Route Diagnostic")
                    appendLine("Model: ${model.fileName}")
                    appendLine("Engine: ${LlamaEngine.engineLabel}")
                    appendLine()
                    appendLine(detail)
                    appendLine()
                    appendLine("Recommended Fixes:")
                    appendLine("• For Vision projectors (mmproj-*.gguf): keep paired with its base VLM model.")
                    appendLine("• For split shards (-00001-of-00002.gguf): download a single merged GGUF.")
                    appendLine("• For unsupported quants/architectures: pick Q4_K_M, Q4_0, Q5_K_M, Q8_0, or IQ4_XS.")
                }
                false
            }
            LlamaEngine.STATUS_FILE_NOT_FOUND -> {
                _chatState.update { it.copy(isModelLoading = false) }
                val detail = LlamaEngine.getLastLoadError()
                    ?: "Corrupted, incomplete, or invalid GGUF file (bad header or missing file)."
                _toastMessage.value = "Invalid or incomplete GGUF file."
                _nativeDiagnosticError.value = buildString {
                    appendLine("GGUF Integrity Check Failed")
                    appendLine("Model: ${model.fileName}")
                    appendLine()
                    appendLine(detail)
                }
                false
            }
            LlamaEngine.STATUS_OUT_OF_MEMORY -> {
                _chatState.update { it.copy(isModelLoading = false) }
                _toastMessage.value = "Out of memory while loading context. Lower n_ctx to 1024 or use a smaller quant (Q4_K_M)."
                false
            }
            else -> {
                _chatState.update { it.copy(isModelLoading = false) }
                val reason = LlamaEngine.getLastLoadError() ?: "Native engine returned error code $status."
                _toastMessage.value = "Model load failed (code $status) — showing native error log."
                _nativeDiagnosticError.value = buildString {
                    appendLine("Model Load Failed (code $status)")
                    appendLine("Model: ${model.fileName}")
                    appendLine("Engine: ${LlamaEngine.engineLabel} (pref: ${enginePref.label})")
                    appendLine()
                    appendLine(reason)
                }
                false
            }
        }
    }

    fun unloadModel() {
        LlamaEngine.unload()
        _liveNativeMetrics.value = LlamaEngine.getMetrics()
        _activeGgufMetadata.value = null
        _activeStopSequences.value = emptyList()
        viewModelScope.launch {
            if (settings.value.activeVisionModelId == null) {
                engineHub.unloadSlot(ModelSlot.VISION, "Chat VLM unloaded")
            }
            prefs.setActiveModelId(null)
        }
        _chatState.update { it.copy(loadedModelId = null, statusBanner = null) }
    }

    fun updateModelSystemPrompt(model: InstalledModelEntity, prompt: String) {
        viewModelScope.launch {
            repository.upsertModel(model.copy(systemPromptEncrypted = KeystoreManager.encrypt(prompt)))
            _toastMessage.value = "System prompt saved (encrypted)"
        }
    }

    fun updateModelEnginePreference(model: InstalledModelEntity, preference: EnginePreference) {
        viewModelScope.launch {
            repository.updateModelEnginePreference(model.id, preference.key)
            _toastMessage.value = if (_chatState.value.loadedModelId == model.id) {
                "Engine set to ${preference.shortLabel} — reload model to apply"
            } else {
                "Engine set to ${preference.shortLabel} for ${model.displayName}"
            }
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
        val currentSessionId = _chatState.value.sessionId

        // Built-in instant offline command: `/about` or `/developer` (works even without a loaded model)
        if (isDeveloperInfoCommand(trimmed)) {
            viewModelScope.launch {
                val sessionModelId = _chatState.value.loadedModelId ?: settings.value.activeModelId ?: "localvault"
                repository.ensureSession(currentSessionId, trimmed.take(42), sessionModelId)
                repository.addMessage(currentSessionId, "user", trimmed, imageUri = imageUri)
                repository.addMessage(currentSessionId, "assistant", DEVELOPER_INFO_MARKDOWN)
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
            val activeModel = installedModels.value.firstOrNull { it.id == activeId }
            if (!LlamaEngine.isModelLoaded()) {
                if (activeModel == null) {
                    _toastMessage.value = "Selected model file was removed. Pick another in Vault."
                    return@launch
                }
                val loaded = loadModelAwait(activeModel)
                if (!loaded) return@launch
            }

            val recentHistory = chatMessages.value
                .takeLast(8)
                .map { it.role to it.content }

            repository.ensureSession(currentSessionId, trimmed.take(42), activeId)
            repository.addMessage(currentSessionId, "user", trimmed, imageUri = imageUri)
            _chatState.update { it.copy(attachedImageUri = null) }

            startAssistantGeneration(
                sessionId = currentSessionId,
                prompt = trimmed,
                recentHistory = recentHistory,
                activeModel = activeModel,
                imageUri = imageUri,
            )
        }
    }

    fun regenerateLastResponse() {
        if (_chatState.value.isGenerating) return
        val sessionId = _chatState.value.sessionId
        val snapshot = chatMessages.value
        val lastUserIdx = snapshot.indexOfLast { it.role == "user" }
        if (lastUserIdx == -1) {
            _toastMessage.value = "No user message to regenerate"
            return
        }
        val promptText = snapshot[lastUserIdx].content
        val lastImageUri = snapshot[lastUserIdx].imageUri
        val historyBefore = snapshot.take(lastUserIdx).takeLast(8).map { it.role to it.content }
        val activeId = _chatState.value.loadedModelId ?: settings.value.activeModelId ?: return

        viewModelScope.launch {
            val activeModel = installedModels.value.firstOrNull { it.id == activeId }
            if (!LlamaEngine.isModelLoaded()) {
                if (activeModel == null) return@launch
                if (!loadModelAwait(activeModel)) return@launch
            }
            // Delete assistant message(s) after the last user message
            if (lastUserIdx + 1 < snapshot.size) {
                repository.deleteMessagesFromId(sessionId, snapshot[lastUserIdx + 1].id)
            }
            startAssistantGeneration(
                sessionId = sessionId,
                prompt = promptText,
                recentHistory = historyBefore,
                activeModel = activeModel,
                imageUri = lastImageUri,
            )
        }
    }

    fun editAndResendMessage(msg: ChatMessage, newText: String) {
        val trimmed = newText.trim()
        if (trimmed.isEmpty() || _chatState.value.isGenerating) return
        val sessionId = _chatState.value.sessionId
        viewModelScope.launch {
            repository.deleteMessagesFromId(sessionId, msg.id)
            sendMessage(trimmed)
        }
    }

    private fun prepareVlmImageTempFile(imageUriString: String): File? = runCatching {
        val uri = Uri.parse(imageUriString)
        val rawStream = context.contentResolver.openInputStream(uri) ?: return null
        val decoded = rawStream.use { stream ->
            android.graphics.BitmapFactory.decodeStream(stream)
        } ?: return null
        val maxSide = 1024
        val scale = minOf(1.0f, maxSide.toFloat() / maxOf(decoded.width, decoded.height).coerceAtLeast(1))
        val target = if (scale < 0.99f) {
            android.graphics.Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(64),
                (decoded.height * scale).toInt().coerceAtLeast(64),
                true,
            )
        } else decoded
        val outFile = File.createTempFile("vlm_input_", ".jpg", context.cacheDir)
        outFile.outputStream().use { fos ->
            target.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, fos)
        }
        if (target != decoded) target.recycle()
        decoded.recycle()
        outFile
    }.getOrNull()

    private fun startAssistantGeneration(
        sessionId: String,
        prompt: String,
        recentHistory: List<Pair<String, String>>,
        activeModel: InstalledModelEntity?,
        imageUri: String? = null,
    ) {
        if (LlamaEngine.isActiveModelEmbedding() || activeModel?.isEmbeddingModel == true) {
            _toastMessage.value = "Embedding/Reranker model active — chat completion is disabled. Switch to a chat LLM."
            return
        }
        val cfg = settings.value.inferenceConfig
        // Per-model encrypted system prompt takes priority over global default (fixes earlier unused field)
        val modelPrompt = activeModel?.systemPromptEncrypted
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { KeystoreManager.decrypt(it) }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
        val effectiveSystemPrompt = buildString {
            val base = modelPrompt ?: cfg.systemPrompt
            if (base.isNotBlank()) append(base.trim())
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

            val coalescer = launch {
                var lastEmittedCount = -1
                while (true) {
                    delay(40L)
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

            var tempImageFile: File? = null
            try {
                val imagePaths = withContext(Dispatchers.IO) {
                    if (!imageUri.isNullOrBlank()) {
                        if (!LlamaEngine.isActiveVisionProjectorLoaded()) {
                            _toastMessage.value = "Image attached — load a Vision VLM + mmproj projector for direct image inspection."
                        }
                        tempImageFile = prepareVlmImageTempFile(imageUri)
                        tempImageFile?.let { listOf(it.absolutePath) } ?: emptyList()
                    } else emptyList()
                }
                withContext(Dispatchers.IO) {
                    LlamaEngine.generateStream(
                        prompt = prompt,
                        systemPrompt = effectiveSystemPrompt,
                        temperature = cfg.temperature,
                        topP = cfg.topP,
                        maxTokens = cfg.maxTokens,
                        history = recentHistory,
                        repeatPenalty = cfg.repeatPenalty,
                        topK = cfg.topK,
                        minP = cfg.minP,
                        chatTemplateOverride = cfg.chatTemplateOverride,
                        imagePaths = imagePaths,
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
                tempImageFile?.let { runCatching { it.delete() } }
                coalescer.cancel()
                withContext(NonCancellable) {
                    val nativeMetrics = LlamaEngine.getMetrics()
                    _liveNativeMetrics.value = nativeMetrics
                    val stops = LlamaEngine.getActiveStopSequences()
                    val finalText = LlamaEngine.stripStopTokens(
                        synchronized(lock) { rawBuffer.toString() },
                        stops,
                    ).trim()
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
                            sessionId,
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
                        _toastMessage.value = "Model returned an empty response — try increasing Max Tokens or switching Chat Template."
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
        val clean = stripMarkdownToPlainText(text)
        if (clean.isBlank()) return
        viewModelScope.launch {
            val res = localModelManager.speakOffline(
                cleanText = clean,
                settings = settings.value,
                profile = _hardwareProfile.value,
            )
            if (!res.success) {
                _voiceErrorBanner.value = res.message
                _toastMessage.value = res.message
                LocalDiagnosticLogger.logEvent(context, "OFFLINE_TTS_ERR", res.message)
            } else {
                _voiceErrorBanner.value = null
            }
        }
    }

    fun startOrToggleOfflineVoiceInput(onLaunchSystemFallback: () -> Unit = {}) {
        localModelManager.startOrToggleOfflineVoiceCapture(
            settings = settings.value,
            profile = _hardwareProfile.value,
            nativeCaps = _nativeCapabilities.value,
            onLaunchSystemFallback = onLaunchSystemFallback,
        ).fold(
            onSuccess = {
                _voiceErrorBanner.value = null
            },
            onFailure = { err ->
                val msg = err.message ?: "Offline STT failed to start microphone capture."
                _voiceErrorBanner.value = msg
                _toastMessage.value = msg
                LocalDiagnosticLogger.logEvent(context, "OFFLINE_STT_ERR", msg)
            },
        )
    }

    fun stopOfflineVoiceInput() {
        localModelManager.stopOfflineVoiceCapture()
    }

    fun consumeVoiceTranscript() {
        localModelManager.consumeVoiceTranscript()
    }

    fun dismissVoiceError() {
        _voiceErrorBanner.value = null
        localModelManager.clearCaptureError()
    }

    fun cancelStudioGeneration() {
        engineHub.diffusionEngine.cancelActive()
        studioJob?.cancel()
        studioJob = null
        _studioState.update {
            it.copy(
                isGenerating = false,
                statusMessage = "Cancelled by user",
                currentStep = 0,
            )
        }
        _toastMessage.value = "Studio generation cancelled"
    }

    fun dismissStudioError() {
        _studioState.update { it.copy(lastError = null) }
    }

    fun requestStudioGeneration(prompt: String, negative: String, aspectRatio: String, steps: Int, seed: Long, isVideo: Boolean) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isBlank()) {
            _studioState.update { it.copy(lastError = "Enter a prompt before generating.") }
            _toastMessage.value = "Prompt cannot be empty."
            return
        }
        val profile = _hardwareProfile.value
        if (isVideo && profile.tier.code < 2) {
            val msg = "Video generation is blocked on ${profile.tier.label} (${profile.tier.ramRange}) to prevent OOM kills."
            _studioState.update { it.copy(lastError = msg, isGenerating = false) }
            _toastMessage.value = msg
            return
        }

        val nativeCaps = NativeEngineBridge.capabilities()
        if (!nativeCaps.hasStableDiffusion) {
            val msg = "Native stable-diffusion.cpp backend is not compiled in this APK. Download/build with vendored stable-diffusion.cpp (-PenableNativeBuild=true) to generate real offline images."
            _studioState.update { it.copy(lastError = msg, isGenerating = false, statusMessage = "Native diffusion unavailable") }
            _toastMessage.value = msg
            LocalDiagnosticLogger.logEvent(context, "STUDIO_GEN_UNAVAILABLE", msg)
            return
        }

        val candidateModel = installedModels.value.firstOrNull { model ->
            val cat = runCatching { ModelCategory.valueOf(model.modelCategory) }.getOrNull()
            cat == ModelCategory.IMAGE_GENERATION ||
                model.modality.equals("IMAGE", ignoreCase = true) ||
                model.fileName.contains("sd", ignoreCase = true) ||
                model.fileName.contains("diffusion", ignoreCase = true) ||
                model.fileName.contains("flux", ignoreCase = true) ||
                model.fileName.contains("wan", ignoreCase = true) ||
                model.fileName.contains("ltx", ignoreCase = true)
        }
        if (candidateModel == null) {
            val msg = "No offline image/video diffusion model installed. Download a real Stable Diffusion .gguf/.safetensors model in Hub first."
            _studioState.update { it.copy(lastError = msg, isGenerating = false, activeModelName = null) }
            _toastMessage.value = msg
            return
        }

        val modelFile = File(candidateModel.localPath)
        val validation = com.example.core.engines.ModelCapabilityValidator.validate(modelFile, ModelCategory.IMAGE_GENERATION, nativeCaps)
        if (!validation.isValid) {
            val msg = validation.errorMessage ?: "Installed diffusion model is invalid or incompatible."
            _studioState.update { it.copy(lastError = msg, isGenerating = false, activeModelName = candidateModel.displayName) }
            _toastMessage.value = msg
            return
        }

        val (w, h) = parseStudioDimensions(aspectRatio)
        val safeSteps = steps.coerceIn(1, 50)
        val ramBudget = RamBudgetCalculator.evaluate(
            modelFileBytes = modelFile.length(),
            usableBudgetBytes = profile.usableBudgetBytes,
            tier = profile.tier,
            requestedCtx = 512,
        )
        if (!ramBudget.canLoad && !settings.value.disableRamGuardrail) {
            val msg = "Insufficient free RAM for ${candidateModel.displayName} (${RamBudgetCalculator.formatBytes(modelFile.length())}). Unload other models or disable RAM Guardrail in Monitor."
            _studioState.update { it.copy(lastError = msg, isGenerating = false) }
            _toastMessage.value = msg
            return
        }

        studioJob?.cancel()
        studioJob = viewModelScope.launch(Dispatchers.IO) {
            _studioState.value = StudioUiState(
                isGenerating = true,
                isVideo = isVideo,
                currentStep = 0,
                totalSteps = safeSteps,
                statusMessage = "Unloading active LLM to free RAM…",
                lastError = null,
                activeModelName = candidateModel.displayName,
            )
            try {
                // Free Chat LLM & secondary engines before heavy diffusion load on mobile RAM.
                if (LlamaEngine.isModelLoaded()) {
                    withContext(Dispatchers.Main) { unloadModel() }
                }
                engineHub.unloadNonPrimaryEngines("Freeing RAM for Studio Diffusion")

                _studioState.update { it.copy(statusMessage = "Loading ${candidateModel.displayName}…") }
                val loadOutcome = engineHub.diffusionEngine.load(
                    EngineLoadRequest(
                        model = candidateModel,
                        category = ModelCategory.IMAGE_GENERATION,
                        nThreads = settings.value.inferenceConfig.nThreads.coerceIn(2, 6),
                        useMmap = true,
                        guardrailDecision = ramBudget,
                        bypassGuardrail = settings.value.disableRamGuardrail,
                    ),
                )
                if (loadOutcome !is EngineLoadOutcome.Loaded) {
                    val errMsg = when (loadOutcome) {
                        is EngineLoadOutcome.Failed -> listOfNotNull(loadOutcome.reason, loadOutcome.suggestedFix).joinToString(" ")
                        is EngineLoadOutcome.NeedsGuardrailOverride -> loadOutcome.decision.explanation.ifBlank { "RAM guardrail blocked diffusion model load." }
                        is EngineLoadOutcome.Loaded -> "Failed to load diffusion model."
                    }
                    _studioState.update { it.copy(isGenerating = false, lastError = errMsg, statusMessage = "Load failed") }
                    _toastMessage.value = errMsg
                    return@launch
                }

                _studioState.update { it.copy(statusMessage = if (isVideo) "Generating video frames…" else "Running diffusion step 0/$safeSteps…") }
                val outFile = File(context.filesDir, "studio_${System.currentTimeMillis()}.png")
                val result = engineHub.diffusionEngine.inferWithProgress(
                    input = ModalityData.Text(cleanPrompt),
                    category = ModelCategory.IMAGE_GENERATION,
                    params = com.example.core.engines.EngineInferParams(width = w, height = h, steps = safeSteps),
                    outputFile = outFile,
                    negativePrompt = negative.trim(),
                    seed = seed,
                    isVideo = isVideo,
                    deviceTier = profile.tier.code,
                    onProgress = { step, total ->
                        _studioState.update {
                            it.copy(
                                currentStep = step,
                                totalSteps = total.coerceAtLeast(safeSteps),
                                statusMessage = if (isVideo) "Rendering frame $step/$total…" else "Diffusion step $step/$total…",
                            )
                        }
                    },
                )

                when (result) {
                    is com.example.core.engines.EngineInferResult.Success -> {
                        val bmp = (result.output as? ModalityData.ImageBitmap)?.bitmap
                        if (bmp != null && (!outFile.exists() || outFile.length() == 0L)) {
                            outFile.outputStream().use { out ->
                                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                            }
                        }
                        if (!outFile.exists() || outFile.length() <= 0L) {
                            val err = "Diffusion returned empty output file."
                            _studioState.update { it.copy(isGenerating = false, lastError = err, statusMessage = "Failed") }
                            _toastMessage.value = err
                            return@launch
                        }
                        db.studioDao().insert(
                            StudioArtifactEntity(
                                kind = if (isVideo) "video" else "image",
                                promptEncrypted = KeystoreManager.encrypt(cleanPrompt),
                                negativePromptEncrypted = KeystoreManager.encrypt(negative.trim()),
                                aspectRatio = "${w}x${h}",
                                steps = safeSteps,
                                seed = seed,
                                filePath = outFile.absolutePath,
                            ),
                        )
                        _studioState.update {
                            it.copy(
                                isGenerating = false,
                                currentStep = safeSteps,
                                statusMessage = "Saved (${w}x${h})",
                                lastError = null,
                            )
                        }
                        _toastMessage.value = "Generated and saved (${w}x${h})!"
                    }
                    is com.example.core.engines.EngineInferResult.Failure -> {
                        if (outFile.exists() && outFile.length() == 0L) runCatching { outFile.delete() }
                        _studioState.update { it.copy(isGenerating = false, lastError = result.message, statusMessage = "Failed") }
                        _toastMessage.value = result.message
                    }
                }
            } catch (ce: CancellationException) {
                _studioState.update { it.copy(isGenerating = false, statusMessage = "Cancelled") }
                throw ce
            } catch (t: Throwable) {
                val msg = "Studio generation error: ${t.message ?: t.javaClass.simpleName}"
                LocalDiagnosticLogger.logEvent(context, "STUDIO_GEN_ERR", msg)
                _studioState.update { it.copy(isGenerating = false, lastError = msg, statusMessage = "Error") }
                _toastMessage.value = msg
            } finally {
                withContext(NonCancellable) {
                    engineHub.diffusionEngine.unload("Generation finished")
                    _studioState.update { it.copy(isGenerating = false) }
                }
            }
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
        UiSoundEngine.release()
        localModelManager.release()
    }

    fun setDisableRamGuardrail(disabled: Boolean) {
        viewModelScope.launch {
            prefs.setDisableRamGuardrail(disabled)
            MemoryPolicyManager.setDisableRamGuardrail(disabled)
            _toastMessage.value = if (disabled) {
                "RAM Guardrail disabled — large models load directly with mmap."
            } else {
                "RAM Guardrail enabled — shows Cancel / Load Anyway warning on tight RAM."
            }
        }
    }

    fun setExecutionMemoryPolicy(policy: ExecutionMemoryPolicy) {
        viewModelScope.launch {
            prefs.setExecutionMemoryPolicy(policy)
            MemoryPolicyManager.setExecutionPolicy(policy)
            _toastMessage.value = "Execution policy: ${policy.label}"
        }
    }

    fun setTtsAutoUnload(enabled: Boolean) {
        viewModelScope.launch { prefs.setTtsAutoUnload(enabled) }
    }

    fun setLowRamAutoFallback(enabled: Boolean) {
        viewModelScope.launch { prefs.setLowRamAutoFallback(enabled) }
    }

    fun setUseSystemDefaultTts(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setUseSystemDefaultTts(enabled)
            _toastMessage.value = if (enabled) {
                "System Default TTS enabled (opt-in)."
            } else {
                "Strict Offline ONNX TTS isolation active."
            }
        }
    }

    fun setUseSystemDefaultStt(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setUseSystemDefaultStt(enabled)
            _toastMessage.value = if (enabled) {
                "System Default STT enabled (opt-in)."
            } else {
                "Strict Offline AudioRecord STT isolation active."
            }
        }
    }

    fun assignModelToSlot(slot: ModelSlot, model: InstalledModelEntity) {
        viewModelScope.launch {
            assignAndLoadSlotModel(slot, model, bypassGuardrail = settings.value.disableRamGuardrail)
        }
    }

    private suspend fun syncSavedVoiceSlotsIfNeeded(s: AppSettings, models: List<InstalledModelEntity>) {
        if (models.isEmpty()) return
        val ttsId = s.activeTtsModelId
        if (ttsId != null && ttsId != lastSyncedTtsId) {
            val m = models.firstOrNull { it.id == ttsId }
            if (m != null) {
                lastSyncedTtsId = ttsId
                localModelManager.activateTtsSlot(m, s, _hardwareProfile.value)
            }
        }
        val sttId = s.activeSttModelId
        if (sttId != null && sttId != lastSyncedSttId) {
            val m = models.firstOrNull { it.id == sttId }
            if (m != null) {
                lastSyncedSttId = sttId
                localModelManager.activateSttSlot(m, s, _hardwareProfile.value, _nativeCapabilities.value)
            }
        }
    }

    private suspend fun assignAndLoadSlotModel(
        slot: ModelSlot,
        model: InstalledModelEntity,
        bypassGuardrail: Boolean,
    ): Boolean {
        val preflight = withContext(Dispatchers.IO) {
            CompanionDependencyManager.preflightCheck(
                model = model,
                allInstalled = installedModels.value,
                repoBundleFiles = hfRepo.getCachedBundleFiles(model.repoId).orEmpty(),
            )
        }
        if (preflight.missingRequired.isNotEmpty() || preflight.statusKind == CompanionStatusKind.INVALID_FILE) {
            _preflightMissingCompanions.value = preflight
            _toastMessage.value = preflight.summaryMessage
            return false
        }

        if (slot == ModelSlot.CHAT_LLM) {
            val cat = engineHub.resolveCategory(model)
            if (cat != ModelCategory.TEXT_GENERATION &&
                cat != ModelCategory.SUMMARIZATION &&
                cat != ModelCategory.TEXT_EMBEDDINGS &&
                cat != ModelCategory.TRANSLATION &&
                cat != ModelCategory.VISION_VLM
            ) {
                val trueRoute = engineHub.classifyRoute(model)
                _toastMessage.value = "${trueRoute.diagnosticTitle}: routed to ${trueRoute.targetSlot.label} (${trueRoute.targetEngineLabel})"
                return assignAndLoadSlotModel(trueRoute.targetSlot, model, bypassGuardrail)
            }
        }

        prefs.setActiveSlotModelId(slot, model.id)
        val profile = withContext(Dispatchers.IO) { profiler.captureProfile() }
        _hardwareProfile.value = profile

        if (slot == ModelSlot.VOICE_TTS) {
            lastSyncedTtsId = model.id
            val res = localModelManager.activateTtsSlot(model, settings.value, profile)
            res.fold(
                onSuccess = { msg ->
                    _voiceErrorBanner.value = null
                    _toastMessage.value = msg
                    return true
                },
                onFailure = { err ->
                    val msg = err.message ?: "Offline TTS init failed."
                    _voiceErrorBanner.value = msg
                    _toastMessage.value = msg
                    return false
                },
            )
        }

        if (slot == ModelSlot.SPEECH_STT) {
            lastSyncedSttId = model.id
            val res = localModelManager.activateSttSlot(model, settings.value, profile, _nativeCapabilities.value)
            res.fold(
                onSuccess = { msg ->
                    _voiceErrorBanner.value = null
                    _toastMessage.value = msg
                    return true
                },
                onFailure = { err ->
                    val msg = err.message ?: "Offline STT init failed."
                    _voiceErrorBanner.value = msg
                    _toastMessage.value = msg
                    return false
                },
            )
        }

        val cat = engineHub.resolveCategory(model)
        val decision = engineHub.evaluateConcurrentLoad(profile, slot, model)
        if (decision.action == SecondaryLoadAction.UNLOAD_OTHER_SECONDARY_THEN_LOAD) {
            decision.slotsToUnloadFirst.forEach { engineHub.unloadSlot(it, "Reclaiming RAM") }
        } else if (decision.action == SecondaryLoadAction.USE_LOW_RAM_FALLBACK && !bypassGuardrail) {
            engineHub.syncSlotState(
                slot = slot,
                model = model,
                residency = EngineResidencyState.UNLOADED_LOW_RAM,
                note = "Kept on disk (Low-RAM Protection)",
                routingNotice = decision.reason,
                safeBudgetBytes = profile.usableBudgetBytes,
            )
            _toastMessage.value = "${model.displayName} assigned to ${slot.label} (Lazy Disk mode to protect Chat RAM)"
            return true
        }

        val engine = engineHub.engineFor(model)
        val fit = evaluateModelFit(model.sizeBytes, null)
        val sNow = settings.value
        val cfgNow = sNow.inferenceConfig
        val hwThreads = LlamaEngine.optimalThreads(
            profile = profile,
            powerMode = sNow.powerMode,
            configuredThreads = if (sNow.proMode) cfgNow.nThreads else 0,
        )
        val outcome = engine.load(
            EngineLoadRequest(
                model = model,
                category = cat,
                useMmap = true,
                bypassGuardrail = bypassGuardrail,
                nCtx = fit.adjustedCtx,
                nBatch = (if (sNow.proMode) cfgNow.nBatch else sNow.powerMode.batchCap).coerceIn(64, fit.adjustedCtx.coerceAtLeast(128)),
                nThreads = hwThreads,
                nGpuLayers = if (sNow.useVulkanGpu) cfgNow.nGpuLayers.coerceAtLeast(99) else 0,
                useVulkanGpu = sNow.useVulkanGpu,
                flashAttention = cfgNow.flashAttention,
                guardrailDecision = fit,
            ),
        )
        return when (outcome) {
            is EngineLoadOutcome.Loaded -> {
                engineHub.syncSlotState(
                    slot = slot,
                    model = model,
                    residency = EngineResidencyState.ACTIVE_IN_RAM,
                    note = outcome.note,
                    routingNotice = "${model.displayName} → ${slot.label} (${outcome.engineType.shortLabel})",
                    safeBudgetBytes = profile.usableBudgetBytes,
                )
                _toastMessage.value = outcome.note.ifBlank { "${model.displayName} active in ${slot.label}" }
                true
            }
            is EngineLoadOutcome.NeedsGuardrailOverride -> {
                pendingOverrideModel = model
                _lastGuardrailDecision.value = model.fileName to outcome.decision
                false
            }
            is EngineLoadOutcome.Failed -> {
                engineHub.syncSlotState(
                    slot = slot,
                    model = model,
                    residency = EngineResidencyState.IDLE_LAZY,
                    note = outcome.reason,
                    routingNotice = outcome.reason,
                    safeBudgetBytes = profile.usableBudgetBytes,
                )
                _toastMessage.value = outcome.reason
                false
            }
        }
    }

    fun unloadSlot(slot: ModelSlot) {
        viewModelScope.launch {
            when (slot) {
                ModelSlot.CHAT_LLM -> unloadModel()
                ModelSlot.VOICE_TTS -> {
                    localModelManager.unloadTts()
                    engineHub.unloadSlot(slot, "Unloaded by user")
                    _toastMessage.value = "${slot.label} unloaded from RAM"
                }
                ModelSlot.SPEECH_STT -> {
                    localModelManager.unloadStt()
                    engineHub.unloadSlot(slot, "Unloaded by user")
                    _toastMessage.value = "${slot.label} unloaded from RAM"
                }
                else -> {
                    engineHub.unloadSlot(slot, "Unloaded by user")
                    _toastMessage.value = "${slot.label} unloaded from RAM"
                }
            }
        }
    }

    private fun refreshSlotStates(s: AppSettings, models: List<InstalledModelEntity>) {
        val hw = _hardwareProfile.value
        val pairs = listOf(
            ModelSlot.CHAT_LLM to s.activeModelId,
            ModelSlot.VOICE_TTS to s.activeTtsModelId,
            ModelSlot.SPEECH_STT to s.activeSttModelId,
            ModelSlot.VISION to s.activeVisionModelId,
        )
        pairs.forEach { (slot, id) ->
            // If VISION slot is auto-driven by an active Chat VLM + mmproj, preserve its ACTIVE_IN_RAM state
            if (slot == ModelSlot.VISION && id == null && LlamaEngine.isModelLoaded() &&
                (LlamaEngine.isActiveVisionProjectorLoaded() || LlamaEngine.getActiveModelRole() == GgufModelRole.VISION_LANGUAGE_MODEL)
            ) {
                val activeChatId = _chatState.value.loadedModelId ?: s.activeModelId
                val vlmModel = activeChatId?.let { cId -> models.firstOrNull { it.id == cId } }
                if (vlmModel != null) {
                    engineHub.syncSlotState(
                        slot = ModelSlot.VISION,
                        model = vlmModel,
                        residency = EngineResidencyState.ACTIVE_IN_RAM,
                        note = if (LlamaEngine.isActiveVisionProjectorLoaded()) "VLM + mmproj active" else "VLM text active",
                        safeBudgetBytes = hw.usableBudgetBytes,
                    )
                    return@forEach
                }
            }
            val model = id?.let { mId -> models.firstOrNull { it.id == mId } }
            val current = engineHub.slotSnapshot.value.slotState(slot)
            if (current.assignedModelId != id || (model != null && current.assignedModelName != model.displayName)) {
                val res = if (model == null) {
                    EngineResidencyState.UNASSIGNED
                } else if (slot == ModelSlot.CHAT_LLM && LlamaEngine.isModelLoaded() && _chatState.value.loadedModelId == model.id) {
                    EngineResidencyState.ACTIVE_IN_RAM
                } else {
                    EngineResidencyState.IDLE_LAZY
                }
                engineHub.syncSlotState(
                    slot = slot,
                    model = model,
                    residency = res,
                    safeBudgetBytes = hw.usableBudgetBytes,
                )
            }
        }
    }

    // --- Pipeline Studio orchestration actions ---
    fun applyPipelinePreset(preset: PipelinePreset) =
        pipelineManager.applyPreset(preset, installedModels.value)

    fun setPipelineExecutionMode(mode: PipelineExecutionMode) =
        pipelineManager.setExecutionMode(mode)

    fun togglePipelineStep(stepId: String, enabled: Boolean) =
        pipelineManager.toggleStep(stepId, enabled)

    fun movePipelineStep(stepId: String, delta: Int) =
        pipelineManager.moveStep(stepId, delta)

    fun removePipelineStep(stepId: String) =
        pipelineManager.removeStep(stepId)

    fun addPipelineStep(category: ModelCategory) =
        pipelineManager.addStep(category, installedModels.value.firstOrNull { engineHub.resolveCategory(it) == category })

    fun assignModelToPipelineStep(stepId: String, model: InstalledModelEntity?) =
        pipelineManager.assignModelToStep(stepId, model)

    fun runPipeline(inputText: String) {
        viewModelScope.launch {
            val clean = inputText.trim().ifBlank { "Offline multimodal pipeline input" }
            pipelineManager.runPipeline(
                initialInput = ModalityData.Text(clean, sourceCategory = "INPUT"),
                installedModels = installedModels.value,
                profile = _hardwareProfile.value,
            )
            refreshHardwareProfile()
        }
    }

    private val _liveDetectorModelId = MutableStateFlow<String?>(null)
    val liveDetectorModelId: StateFlow<String?> = _liveDetectorModelId.asStateFlow()

    private val _liveDetectorStatus = MutableStateFlow("Select a .tflite or .onnx detector model to begin.")
    val liveDetectorStatus: StateFlow<String> = _liveDetectorStatus.asStateFlow()

    private val _liveDetectorLoading = MutableStateFlow(false)
    val liveDetectorLoading: StateFlow<Boolean> = _liveDetectorLoading.asStateFlow()

    fun loadLiveDetectorModel(model: InstalledModelEntity) {
        viewModelScope.launch {
            _liveDetectorLoading.value = true
            _liveDetectorStatus.value = "Loading ${model.displayName}…"
            val ext = File(model.localPath).extension.lowercase(Locale.US)
            val threads = LlamaEngine.optimalThreads()
            val req = EngineLoadRequest(
                model = model,
                category = ModelCategory.IMAGE_DETECTION,
                nThreads = threads,
                useMmap = true,
                bypassGuardrail = true,
            )
            val outcome = if (ext == "tflite" || ext == "litertlm") {
                engineHub.tfliteEngine.load(req)
            } else {
                engineHub.onnxEngine.load(req)
            }
            _liveDetectorLoading.value = false
            when (outcome) {
                is EngineLoadOutcome.Loaded -> {
                    _liveDetectorModelId.value = model.id
                    _liveDetectorStatus.value = outcome.note
                }
                is EngineLoadOutcome.Failed -> {
                    _liveDetectorModelId.value = null
                    _liveDetectorStatus.value = outcome.reason
                }
                is EngineLoadOutcome.NeedsGuardrailOverride -> {
                    _liveDetectorModelId.value = null
                    _liveDetectorStatus.value = outcome.decision.explanation
                }
            }
        }
    }

    fun analyzeLiveCameraFrame(bitmap: android.graphics.Bitmap, scoreThreshold: Float): Result<List<com.example.domain.model.DetectionBox>> {
        val activeId = _liveDetectorModelId.value
            ?: return Result.failure(IllegalStateException("No detection model loaded."))
        return when {
            engineHub.tfliteEngine.loadedModelId() == activeId ->
                engineHub.tfliteEngine.inferFastDetection(bitmap, scoreThreshold)
            engineHub.onnxEngine.loadedModelId() == activeId ->
                engineHub.onnxEngine.inferFastDetection(bitmap, scoreThreshold)
            else -> Result.failure(IllegalStateException("Detector engine is not resident in memory."))
        }
    }

    fun installedAppVersionInfo(): Pair<String, Long> =
        updateManager.installedVersionName() to updateManager.installedVersionCode()

    fun onMonitorSettingsOpened() {
        val state = _appUpdateState.value
        val now = System.currentTimeMillis()
        val recentlyChecked = state.lastCheckedAtMs > 0L && (now - state.lastCheckedAtMs) < 10 * 60 * 1000L
        if (!state.isBusy && !settings.value.vaultLocked && !recentlyChecked) {
            checkForAppUpdates(manual = false, openDialogIfAvailable = false)
        }
    }

    fun checkForAppUpdates(
        manual: Boolean,
        openDialogIfAvailable: Boolean = true,
    ) {
        if (_appUpdateState.value.stage == UpdateDownloadStage.DOWNLOADING ||
            _appUpdateState.value.stage == UpdateDownloadStage.VERIFYING
        ) {
            return
        }
        appUpdateCheckJob?.cancel()
        appUpdateCheckJob = viewModelScope.launch {
            _appUpdateState.update {
                it.copy(
                    stage = UpdateDownloadStage.CHECKING,
                    statusMessage = "Checking GitHub Releases…",
                    errorMessage = null,
                )
            }
            when (val res = updateManager.checkForUpdate(manual = manual)) {
                is UpdateCheckOutcome.UpdateAvailable -> {
                    val u = res.update
                    val dismissedCode = settings.value.dismissedUpdateVersionCode
                    val remoteCode = u.remoteVersionCode ?: 0
                    val shouldShowModal = when {
                        manual -> true
                        !openDialogIfAvailable -> false
                        remoteCode > 0 && dismissedCode == remoteCode -> false
                        else -> true
                    }
                    _appUpdateState.update {
                        it.copy(
                            stage = UpdateDownloadStage.UPDATE_AVAILABLE,
                            availableUpdate = u,
                            showUpdateDialog = shouldShowModal,
                            statusMessage = "v${u.versionName} available on GitHub.",
                            errorMessage = null,
                            lastCheckedAtMs = System.currentTimeMillis(),
                        )
                    }
                }

                is UpdateCheckOutcome.UpToDate -> {
                    _appUpdateState.update {
                        it.copy(
                            stage = UpdateDownloadStage.UP_TO_DATE,
                            availableUpdate = null,
                            statusMessage = "Up to date (v${updateManager.installedVersionName()}).",
                            errorMessage = null,
                            lastCheckedAtMs = System.currentTimeMillis(),
                        )
                    }
                    if (manual) {
                        _toastMessage.value = "OPENOFF AI is up to date (v${updateManager.installedVersionName()})."
                    }
                }

                is UpdateCheckOutcome.BlockedOffline -> {
                    _appUpdateState.update {
                        it.copy(
                            stage = UpdateDownloadStage.IDLE,
                            statusMessage = res.reason,
                            errorMessage = null,
                        )
                    }
                    if (manual) _toastMessage.value = res.reason
                }

                is UpdateCheckOutcome.Failed -> {
                    _appUpdateState.update {
                        it.copy(
                            stage = UpdateDownloadStage.FAILED,
                            statusMessage = if (manual) res.error else "Update check deferred (${res.error}).",
                            errorMessage = if (manual) res.error else null,
                        )
                    }
                    if (manual) _toastMessage.value = "Update check failed: ${res.error}"
                }
            }
        }
    }

    fun openUpdateDialogIfAvailable() {
        if (_appUpdateState.value.availableUpdate != null) {
            _appUpdateState.update { it.copy(showUpdateDialog = true) }
        } else {
            checkForAppUpdates(manual = true, openDialogIfAvailable = true)
        }
    }

    fun dismissUpdateDialogForLater() {
        val remoteCode = _appUpdateState.value.availableUpdate?.remoteVersionCode ?: 0
        if (remoteCode > 0) {
            viewModelScope.launch { prefs.setDismissedUpdateVersionCode(remoteCode) }
        }
        _appUpdateState.update { it.copy(showUpdateDialog = false) }
    }

    fun setShowReleaseNotesDialog(show: Boolean) {
        _appUpdateState.update { it.copy(showReleaseNotesDialog = show) }
    }

    fun setShowUpdateHistorySheet(show: Boolean) {
        _appUpdateState.update { it.copy(showHistorySheet = show) }
    }

    fun clearAppUpdateHistory() {
        viewModelScope.launch {
            val empty = updateManager.clearHistory()
            _appUpdateState.update { it.copy(history = empty) }
        }
    }

    fun setAutoUpdateEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setAutoUpdateEnabled(enabled)
            AppUpdateScheduler.schedulePeriodicChecks(context, enabled)
            _appUpdateState.update { it.copy(autoUpdateEnabled = enabled) }
        }
    }

    fun startAppUpdateDownloadAndInstall() {
        val update = _appUpdateState.value.availableUpdate ?: return
        if (_appUpdateState.value.isBusy) return
        appUpdateDownloadJob?.cancel()
        appUpdateDownloadJob = viewModelScope.launch {
            _appUpdateState.update {
                it.copy(
                    stage = UpdateDownloadStage.DOWNLOADING,
                    downloadedBytes = 0L,
                    totalBytes = update.apkSizeBytes,
                    statusMessage = "Downloading ${update.apkName}…",
                    errorMessage = null,
                )
            }
            when (
                val outcome = updateManager.downloadAndVerifyUpdate(update) { done, total ->
                    _appUpdateState.update { st ->
                        val verifyingNow = total > 0L && done >= total
                        st.copy(
                            stage = if (verifyingNow) UpdateDownloadStage.VERIFYING else UpdateDownloadStage.DOWNLOADING,
                            downloadedBytes = done,
                            totalBytes = if (total > 0L) total else st.totalBytes,
                            statusMessage = if (verifyingNow) {
                                "Verifying APK signature, package ID & checksum…"
                            } else {
                                "Downloading ${update.apkName}…"
                            },
                        )
                    }
                }
            ) {
                is UpdateDownloadOutcome.VerifiedAndReady -> {
                    _appUpdateState.update {
                        it.copy(
                            stage = UpdateDownloadStage.INSTALLING,
                            stagedApkPath = outcome.apkFile.absolutePath,
                            statusMessage = "Verified. Opening Android Package Installer…",
                            errorMessage = null,
                        )
                    }
                    handoffToPackageInstaller(outcome.apkFile)
                }

                is UpdateDownloadOutcome.Failed -> {
                    _appUpdateState.update {
                        it.copy(
                            stage = UpdateDownloadStage.FAILED,
                            statusMessage = outcome.error,
                            errorMessage = outcome.error,
                        )
                    }
                }
            }
        }
    }

    fun retryInstallerAfterPermissionGranted() {
        val stagedPath = _appUpdateState.value.stagedApkPath ?: return
        val file = File(stagedPath)
        if (!file.exists()) {
            startAppUpdateDownloadAndInstall()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val recheck = com.example.core.update.ApkVerifier.verifyDownloadedApk(
                context = context,
                apkFile = file,
                expectedSizeBytes = _appUpdateState.value.availableUpdate?.apkSizeBytes ?: 0L,
                expectedSha256 = _appUpdateState.value.availableUpdate?.expectedSha256,
            )
            if (recheck is ApkVerificationResult.Valid) {
                handoffToPackageInstaller(file)
            } else if (recheck is ApkVerificationResult.Invalid) {
                runCatching { file.delete() }
                _appUpdateState.update {
                    it.copy(
                        stage = UpdateDownloadStage.FAILED,
                        stagedApkPath = null,
                        errorMessage = recheck.reason,
                        statusMessage = recheck.reason,
                    )
                }
            }
        }
    }

    private fun handoffToPackageInstaller(apkFile: File) {
        when (val handoff = ApkUpdateInstaller.installVerifiedApk(context, apkFile)) {
            is InstallHandoffResult.SubmittedToPackageInstaller -> {
                _appUpdateState.update {
                    it.copy(
                        stage = UpdateDownloadStage.READY_FOR_INSTALLER,
                        statusMessage = "Awaiting Android Package Installer approval…",
                        errorMessage = null,
                    )
                }
            }

            is InstallHandoffResult.NeedsUnknownSourcesPermission -> {
                _appUpdateState.update {
                    it.copy(
                        stage = UpdateDownloadStage.NEEDS_UNKNOWN_SOURCES_PERMISSION,
                        statusMessage = "Allow \"Install unknown apps\" permission for LocalVault to install this verified update.",
                        errorMessage = null,
                    )
                }
            }

            is InstallHandoffResult.Rejected -> {
                _appUpdateState.update {
                    it.copy(
                        stage = UpdateDownloadStage.FAILED,
                        statusMessage = handoff.reason,
                        errorMessage = handoff.reason,
                    )
                }
            }
        }
    }

    fun buildUnknownSourcesSettingsIntent(): android.content.Intent =
        ApkUpdateInstaller.createManageUnknownSourcesIntent(context)

    private fun inferModality(repoId: String, fileName: String): String {
        return ModelMetadataParser.classifyByHint(fileName, "$repoId $fileName").category.badgeLabel
    }
}
