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
 * Independent Speech-to-Text (STT) Manager for Whisper (`ggml-*.bin`) & ONNX ASR models.
 *
 * Strictly isolated from `llama.cpp`: assigning or activating a Whisper STT model never
 * unloads the user's active Chat LLM, and lazy-loads only when voice transcription runs.
 */
class SttEngineManager {
    private var assignedModel: InstalledModelEntity? = null
    @Volatile
    private var sessionWarmInRam: Boolean = false

    private val _state = MutableStateFlow(
        SlotRuntimeState(
            slot = ModelSlot.SPEECH_STT,
            assignedModelName = "Android System Mic (Fallback)",
            engineLabel = "System SpeechRecognizer",
            residency = EngineResidencyState.LOW_RAM_FALLBACK,
            statusDetail = "Uses on-device OS speech recognition (~0 MB extra).",
        ),
    )
    val state: StateFlow<SlotRuntimeState> = _state.asStateFlow()

    fun assignModel(model: InstalledModelEntity?, nativeCaps: NativeCapabilities) {
        unload("STT slot updated")
        assignedModel = model
        if (model == null) {
            _state.value = SlotRuntimeState(
                slot = ModelSlot.SPEECH_STT,
                assignedModelId = null,
                assignedModelName = "Android System Mic (Fallback)",
                engineLabel = "System SpeechRecognizer",
                residency = EngineResidencyState.LOW_RAM_FALLBACK,
                estimatedRamBytes = 0L,
                statusDetail = "System Mic active · 0 MB idle.",
            )
            return
        }

        val engineNote = if (nativeCaps.hasWhisper) {
            "Whisper native ready · lazy-loads on mic capture (0 MB idle)"
        } else {
            "Whisper model assigned · OS Mic fallback active until native Whisper binary is compiled"
        }

        _state.value = SlotRuntimeState(
            slot = ModelSlot.SPEECH_STT,
            assignedModelId = model.id,
            assignedModelName = model.displayName,
            engineLabel = if (model.fileName.endsWith(".onnx", ignoreCase = true)) "ONNX STT Engine" else "Whisper Audio Engine",
            residency = EngineResidencyState.IDLE_LAZY,
            estimatedRamBytes = 0L,
            statusDetail = engineNote,
        )
    }

    /**
     * Evaluates RAM headroom before voice capture so a 6 GB device never OOM-kills the Chat LLM
     * when opening Whisper STT.
     */
    fun prepareForVoiceCapture(
        profile: HardwareProfile,
        snapshot: MultiModelSlotSnapshot,
        nativeCaps: NativeCapabilities,
        unloadOtherSecondary: (ModelSlot) -> Unit,
    ): String {
        val model = assignedModel
            ?: return "Voice input using Android System SpeechRecognizer."

        val file = File(model.localPath)
        if (!file.exists()) {
            _state.value = _state.value.copy(
                residency = EngineResidencyState.ERROR,
                statusDetail = "Whisper file missing (${model.fileName}) — using System Mic.",
            )
            return "Assigned STT file missing — fell back to Android System Mic."
        }

        val estBytes = MultiModelCoordinator.estimateSecondaryRamBytes(model)
        val decision = MultiModelCoordinator.evaluateSecondaryLoad(
            targetSlot = ModelSlot.SPEECH_STT,
            targetModelBytes = estBytes,
            profile = profile,
            snapshot = snapshot,
        )

        if (decision.action == SecondaryLoadAction.USE_LOW_RAM_FALLBACK) {
            unload("Low RAM headroom — using System Mic")
            _state.value = _state.value.copy(
                residency = EngineResidencyState.LOW_RAM_FALLBACK,
                statusDetail = decision.reason,
                lastUsedEpochMs = System.currentTimeMillis(),
            )
            return "Low-RAM Guard: kept Chat LLM active and used System Mic (${decision.reason})."
        }

        if (decision.action == SecondaryLoadAction.UNLOAD_OTHER_SECONDARY_THEN_LOAD) {
            decision.slotsToUnloadFirst.forEach(unloadOtherSecondary)
        }

        return if (nativeCaps.hasWhisper) {
            sessionWarmInRam = true
            _state.value = _state.value.copy(
                residency = EngineResidencyState.ACTIVE_IN_RAM,
                estimatedRamBytes = estBytes,
                statusDetail = "Whisper STT ready (${estBytes / (1024 * 1024)} MB est.) · Chat LLM intact",
                lastUsedEpochMs = System.currentTimeMillis(),
            )
            "Whisper STT ready alongside active Chat LLM."
        } else {
            _state.value = _state.value.copy(
                residency = EngineResidencyState.LOW_RAM_FALLBACK,
                estimatedRamBytes = 0L,
                statusDetail = "System Mic fallback active (Chat LLM intact)",
                lastUsedEpochMs = System.currentTimeMillis(),
            )
            "Using System SpeechRecognizer alongside active Chat LLM."
        }
    }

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
