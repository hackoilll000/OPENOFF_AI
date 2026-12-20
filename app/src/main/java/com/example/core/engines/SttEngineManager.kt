package com.example.core.engines

import com.example.core.nativebridge.NativeCapabilities
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModelSlot
import com.example.domain.model.MultiModelSlotSnapshot
import com.example.domain.model.SecondaryLoadAction
import com.example.domain.model.SlotRuntimeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Independent Offline Speech-to-Text (STT) Manager for Whisper (`ggml-*.bin`/`.gguf`) & ONNX ASR models.
 *
 * Strictly isolated from both `llama.cpp` and Google's `RecognizerIntent` / `SpeechRecognizer`
 * unless the user explicitly enables `useSystemDefaultStt`.
 */
class SttEngineManager {
    private var assignedModel: InstalledModelEntity? = null
    @Volatile
    private var sessionWarmInRam: Boolean = false
    @Volatile
    private var useSystemDefaultStt: Boolean = false

    private val _state = MutableStateFlow(
        SlotRuntimeState(
            slot = ModelSlot.SPEECH_STT,
            assignedModelName = "Offline Mic (Unassigned)",
            engineLabel = "Offline AudioRecord",
            residency = EngineResidencyState.UNASSIGNED,
            statusDetail = "Assign an ONNX/Whisper STT model or enable System Default STT.",
        ),
    )
    val state: StateFlow<SlotRuntimeState> = _state.asStateFlow()

    data class CapturePrepResult(
        val canRecordOffline: Boolean,
        val allowSystemFallback: Boolean,
        val statusMessage: String,
    )

    fun configureLifecycle(explicitSystemStt: Boolean) {
        useSystemDefaultStt = explicitSystemStt
        if (assignedModel == null) {
            _state.value = _state.value.copy(
                assignedModelName = if (explicitSystemStt) "System SpeechRecognizer (Opt-in)" else "Offline Mic (Unassigned)",
                engineLabel = if (explicitSystemStt) "System SpeechRecognizer" else "Offline AudioRecord",
                residency = if (explicitSystemStt) EngineResidencyState.UNLOADED_LOW_RAM else EngineResidencyState.UNASSIGNED,
                statusDetail = if (explicitSystemStt) {
                    "System Default STT explicitly enabled."
                } else {
                    "Assign an offline Whisper or ONNX STT model."
                },
            )
        }
    }

    fun assignModel(model: InstalledModelEntity?, nativeCaps: NativeCapabilities) {
        unload("STT slot updated")
        assignedModel = model
        if (model == null) {
            _state.value = SlotRuntimeState(
                slot = ModelSlot.SPEECH_STT,
                assignedModelId = null,
                assignedModelName = if (useSystemDefaultStt) "System SpeechRecognizer (Opt-in)" else "Offline Mic (Unassigned)",
                engineLabel = if (useSystemDefaultStt) "System SpeechRecognizer" else "Offline AudioRecord",
                residency = if (useSystemDefaultStt) EngineResidencyState.UNLOADED_LOW_RAM else EngineResidencyState.UNASSIGNED,
                estimatedRamBytes = 0L,
                statusDetail = if (useSystemDefaultStt) {
                    "System Default STT explicitly enabled."
                } else {
                    "No offline STT model assigned."
                },
            )
            return
        }

        val isOnnx = model.fileName.endsWith(".onnx", ignoreCase = true)
        val fileExists = File(model.localPath).exists()
        val (residency, engineNote) = when {
            !fileExists -> EngineResidencyState.ERROR to "STT file missing on disk (${model.fileName})"
            isOnnx -> EngineResidencyState.IDLE_LAZY to "ONNX ASR ready · lazy-loads 16 kHz AudioRecord pipeline"
            nativeCaps.hasWhisper -> EngineResidencyState.IDLE_LAZY to "Whisper native ready · lazy-loads 16 kHz AudioRecord pipeline"
            else -> EngineResidencyState.ERROR to "Whisper native decoder missing in this APK — use .onnx ASR or System STT opt-in"
        }

        _state.value = SlotRuntimeState(
            slot = ModelSlot.SPEECH_STT,
            assignedModelId = model.id,
            assignedModelName = model.displayName,
            engineLabel = if (isOnnx) "ONNX STT Engine" else "Whisper Audio Engine",
            residency = residency,
            estimatedRamBytes = 0L,
            statusDetail = engineNote,
        )
    }

    fun prepareCaptureDecision(
        profile: HardwareProfile,
        snapshot: MultiModelSlotSnapshot,
        nativeCaps: NativeCapabilities,
        unloadOtherSecondary: (ModelSlot) -> Unit,
    ): CapturePrepResult {
        if (useSystemDefaultStt) {
            return CapturePrepResult(
                canRecordOffline = false,
                allowSystemFallback = true,
                statusMessage = "System Default STT (opt-in) active.",
            )
        }
        val model = assignedModel ?: return CapturePrepResult(
            canRecordOffline = false,
            allowSystemFallback = false,
            statusMessage = "No offline STT model assigned. Assign an ONNX/Whisper model in Monitor or enable 'Use System Default STT'.",
        )

        val file = File(model.localPath)
        if (!file.exists() || !file.isFile) {
            val err = "Offline STT failed: weight file missing (${model.fileName})."
            _state.value = _state.value.copy(residency = EngineResidencyState.ERROR, statusDetail = err)
            return CapturePrepResult(false, false, err)
        }

        val isOnnx = file.extension.equals("onnx", ignoreCase = true)
        if (!isOnnx && !nativeCaps.hasWhisper) {
            val err = "Offline STT failed: native whisper.cpp decoder is not compiled in this APK for ${file.name}. Use an ONNX ASR model or enable 'Use System Default STT'."
            _state.value = _state.value.copy(residency = EngineResidencyState.ERROR, statusDetail = err)
            return CapturePrepResult(false, false, err)
        }

        val estBytes = MultiModelCoordinator.estimateSecondaryRamBytes(model)
        val decision = MultiModelCoordinator.evaluateSecondaryLoad(
            targetSlot = ModelSlot.SPEECH_STT,
            targetModelBytes = estBytes,
            profile = profile,
            snapshot = snapshot,
        )

        if (decision.action == SecondaryLoadAction.UNLOAD_OTHER_SECONDARY_THEN_LOAD) {
            decision.slotsToUnloadFirst.forEach(unloadOtherSecondary)
        }

        sessionWarmInRam = true
        _state.value = _state.value.copy(
            residency = EngineResidencyState.ACTIVE_IN_RAM,
            estimatedRamBytes = estBytes,
            statusDetail = "${model.displayName} listening at 16 kHz Mono PCM16",
        )
        return CapturePrepResult(
            canRecordOffline = true,
            allowSystemFallback = false,
            statusMessage = "Offline AudioRecord active (${model.displayName}).",
        )
    }

    /**
     * Backward-compatible summary wrapper returning human-readable diagnostic status.
     */
    fun prepareForVoiceCapture(
        profile: HardwareProfile,
        snapshot: MultiModelSlotSnapshot,
        nativeCaps: NativeCapabilities,
        unloadOtherSecondary: (ModelSlot) -> Unit,
    ): String = prepareCaptureDecision(profile, snapshot, nativeCaps, unloadOtherSecondary).statusMessage

    fun unload(reason: String = "Unloaded after transcription") {
        sessionWarmInRam = false
        if (assignedModel != null) {
            _state.value = _state.value.copy(
                residency = EngineResidencyState.IDLE_LAZY,
                estimatedRamBytes = 0L,
                statusDetail = reason,
            )
        }
    }

    fun isLoadedInRam(): Boolean = sessionWarmInRam
}
