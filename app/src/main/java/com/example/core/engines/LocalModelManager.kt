package com.example.core.engines

import android.content.Context
import com.example.core.audio.OfflineSpeechCaptureEngine
import com.example.core.audio.SpeechCaptureState
import com.example.core.nativebridge.NativeCapabilities
import com.example.data.local.AppSettings
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.EngineType
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelSlot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Coordinates dynamic offline model execution across:
 * - Chat LLMs / VLMs / Embeddings (`llama.cpp` + paired `mmproj`)
 * - Dedicated Offline TTS (`TtsEngineManager` + `OnnxInferenceEngine` + `AudioTrack`)
 * - Dedicated Offline STT (`SttEngineManager` + `AudioWhisperEngine` + `OfflineSpeechCaptureEngine`)
 *
 * Enforces strict engine isolation so downloaded offline TTS & STT models NEVER fall back
 * silently to Android System `TextToSpeech` or Google `SpeechRecognizer` unless explicitly
 * toggled on by the user.
 */
class LocalModelManager(
    context: Context,
    private val engineHub: MultiModalEngineHub,
    private val ttsManager: TtsEngineManager = TtsEngineManager(context),
    private val sttManager: SttEngineManager = SttEngineManager(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val speechCaptureEngine = OfflineSpeechCaptureEngine { pcm16, sampleRateHz ->
        val res = engineHub.whisperEngine.transcribePcm(pcm16, sampleRateHz)
        sttManager.unload("Offline STT transcription complete")
        res
    }

    val ttsState = ttsManager.state
    val sttState = sttManager.state
    val captureState: StateFlow<SpeechCaptureState> = speechCaptureEngine.state

    @Volatile
    private var assignedTtsModel: InstalledModelEntity? = null

    fun syncPolicySettings(settings: AppSettings) {
        ttsManager.configureLifecycle(
            autoUnload = settings.ttsAutoUnload,
            lowRamFallback = settings.lowRamAutoFallback,
            explicitSystemTts = settings.useSystemDefaultTts,
        )
        sttManager.configureLifecycle(
            explicitSystemStt = settings.useSystemDefaultStt,
        )
        if (settings.useSystemDefaultTts) {
            ttsManager.warmSystemTtsDelayed(250L)
        }
    }

    suspend fun activateTtsSlot(
        model: InstalledModelEntity?,
        settings: AppSettings,
        profile: HardwareProfile,
    ): Result<String> {
        syncPolicySettings(settings)
        assignedTtsModel = model
        ttsManager.assignModel(model)
        if (model == null) {
            engineHub.syncSlotState(
                slot = ModelSlot.VOICE_TTS,
                model = null,
                residency = if (settings.useSystemDefaultTts) EngineResidencyState.UNLOADED_LOW_RAM else EngineResidencyState.UNASSIGNED,
                note = ttsManager.state.value.statusDetail,
                safeBudgetBytes = profile.usableBudgetBytes,
            )
            return Result.success(ttsManager.state.value.statusDetail)
        }

        val plan = ModelExecutionRouter.resolveExecutionPlan(model)
        if (!plan.companionStatus.isValid) {
            val err = plan.companionStatus.diagnosticMessage
            engineHub.syncSlotState(
                slot = ModelSlot.VOICE_TTS,
                model = model,
                residency = EngineResidencyState.ERROR,
                note = err,
                routingNotice = err,
                safeBudgetBytes = profile.usableBudgetBytes,
            )
            return Result.failure(IllegalStateException(err))
        }

        val warmResult = ttsManager.warmUpAssignedModel()
        warmResult.fold(
            onSuccess = { msg ->
                engineHub.syncSlotState(
                    slot = ModelSlot.VOICE_TTS,
                    model = model,
                    residency = EngineResidencyState.ACTIVE_IN_RAM,
                    note = msg,
                    routingNotice = "${model.displayName} → Voice (TTS) · Offline ONNX warm",
                    safeBudgetBytes = profile.usableBudgetBytes,
                )
            },
            onFailure = { err ->
                engineHub.syncSlotState(
                    slot = ModelSlot.VOICE_TTS,
                    model = model,
                    residency = EngineResidencyState.ERROR,
                    note = err.message ?: "Offline TTS init failed",
                    routingNotice = err.message,
                    safeBudgetBytes = profile.usableBudgetBytes,
                )
            },
        )
        return warmResult
    }

    suspend fun activateSttSlot(
        model: InstalledModelEntity?,
        settings: AppSettings,
        profile: HardwareProfile,
        nativeCaps: NativeCapabilities,
    ): Result<String> {
        syncPolicySettings(settings)
        sttManager.assignModel(model, nativeCaps)
        if (model == null) {
            engineHub.syncSlotState(
                slot = ModelSlot.SPEECH_STT,
                model = null,
                residency = if (settings.useSystemDefaultStt) EngineResidencyState.UNLOADED_LOW_RAM else EngineResidencyState.UNASSIGNED,
                note = sttManager.state.value.statusDetail,
                safeBudgetBytes = profile.usableBudgetBytes,
            )
            return Result.success(sttManager.state.value.statusDetail)
        }

        val plan = ModelExecutionRouter.resolveExecutionPlan(model)
        if (!plan.companionStatus.isValid) {
            val err = plan.companionStatus.diagnosticMessage
            engineHub.syncSlotState(
                slot = ModelSlot.SPEECH_STT,
                model = model,
                residency = EngineResidencyState.ERROR,
                note = err,
                routingNotice = err,
                safeBudgetBytes = profile.usableBudgetBytes,
            )
            return Result.failure(IllegalStateException(err))
        }

        val outcome = engineHub.whisperEngine.load(
            EngineLoadRequest(
                model = model,
                category = ModelCategory.SPEECH_TO_TEXT,
                useMmap = true,
                bypassGuardrail = true,
            ),
        )
        return when (outcome) {
            is EngineLoadOutcome.Loaded -> {
                engineHub.syncSlotState(
                    slot = ModelSlot.SPEECH_STT,
                    model = model,
                    residency = EngineResidencyState.IDLE_LAZY,
                    note = outcome.note,
                    routingNotice = "${model.displayName} → Speech (STT) · ${outcome.engineType.shortLabel}",
                    safeBudgetBytes = profile.usableBudgetBytes,
                )
                Result.success(outcome.note)
            }
            is EngineLoadOutcome.Failed -> {
                val msg = listOfNotNull(outcome.reason, outcome.suggestedFix).joinToString(" ")
                engineHub.syncSlotState(
                    slot = ModelSlot.SPEECH_STT,
                    model = model,
                    residency = EngineResidencyState.ERROR,
                    note = outcome.reason,
                    routingNotice = msg,
                    safeBudgetBytes = profile.usableBudgetBytes,
                )
                Result.failure(IllegalStateException(msg))
            }
            is EngineLoadOutcome.NeedsGuardrailOverride -> {
                Result.failure(IllegalStateException(outcome.decision.explanation.ifBlank { "RAM guardrail triggered for STT" }))
            }
        }
    }

    suspend fun speakOffline(
        cleanText: String,
        settings: AppSettings,
        profile: HardwareProfile,
    ): TtsEngineManager.SpeakResult {
        syncPolicySettings(settings)
        val res = ttsManager.speak(
            cleanText = cleanText,
            hardwareProfile = profile,
            currentLoadedSnapshot = { engineHub.slotSnapshot.value },
            unloadSlotCallback = { slot ->
                scope.launch { engineHub.unloadSlot(slot, "Reclaimed RAM for Voice TTS") }
            },
        )
        val ttsCur = ttsManager.state.value
        val model = assignedTtsModel
        if (model != null) {
            engineHub.syncSlotState(
                slot = ModelSlot.VOICE_TTS,
                model = model,
                residency = ttsCur.residency,
                note = res.message,
                routingNotice = if (!res.success) res.message else null,
                safeBudgetBytes = profile.usableBudgetBytes,
            )
        }
        return res
    }

    fun startOrToggleOfflineVoiceCapture(
        settings: AppSettings,
        profile: HardwareProfile,
        nativeCaps: NativeCapabilities,
        onLaunchSystemFallback: () -> Unit,
    ): Result<String> {
        if (speechCaptureEngine.state.value.isRecording) {
            speechCaptureEngine.stopCaptureAndTranscribe()
            return Result.success("Stopping microphone and transcribing offline audio…")
        }
        syncPolicySettings(settings)
        val prep = sttManager.prepareCaptureDecision(
            profile = profile,
            snapshot = engineHub.slotSnapshot.value,
            nativeCaps = nativeCaps,
            unloadOtherSecondary = { slot ->
                scope.launch { engineHub.unloadSlot(slot, "Reclaimed RAM for Offline STT") }
            },
        )
        if (prep.allowSystemFallback) {
            onLaunchSystemFallback()
            return Result.success(prep.statusMessage)
        }
        if (!prep.canRecordOffline) {
            return Result.failure(IllegalStateException(prep.statusMessage))
        }
        val label = sttManager.state.value.assignedModelName
        speechCaptureEngine.startCapture(engineLabel = label)
        return Result.success(prep.statusMessage)
    }

    fun stopOfflineVoiceCapture() {
        speechCaptureEngine.stopCaptureAndTranscribe()
    }

    fun consumeVoiceTranscript() {
        speechCaptureEngine.consumeTranscript()
    }

    fun clearCaptureError() {
        speechCaptureEngine.clearError()
    }

    fun unloadTts() = ttsManager.unloadOnnxSession("Unloaded by user")

    fun unloadStt() = sttManager.unload("Unloaded by user")

    fun release() {
        speechCaptureEngine.cancelCapture()
        ttsManager.release()
    }
}
