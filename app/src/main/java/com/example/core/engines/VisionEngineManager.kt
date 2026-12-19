package com.example.core.engines

import com.example.data.hub.ModelRegistryPairing
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.ModelSlot
import com.example.domain.model.SlotRuntimeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Independent Vision / Multimodal Slot Manager.
 *
 * Tracks `mmproj-*.gguf` projectors, Vision-Language Models (`SmolVLM`, `Qwen2-VL`, `LFM3-VL`),
 * and optional Studio diffusion models without conflating them with standalone text LLMs.
 */
class VisionEngineManager {
    private var assignedModel: InstalledModelEntity? = null

    private val _state = MutableStateFlow(
        SlotRuntimeState(
            slot = ModelSlot.VISION,
            assignedModelName = "Not assigned (Text-only)",
            engineLabel = "Multimodal CLIP / VLM",
            residency = EngineResidencyState.UNASSIGNED,
            statusDetail = "Optional: assign an mmproj projector or VLM model.",
        ),
    )
    val state: StateFlow<SlotRuntimeState> = _state.asStateFlow()

    fun assignModel(
        model: InstalledModelEntity?,
        allInstalled: List<InstalledModelEntity>,
        isAttachedInLlama: Boolean = false,
    ) {
        assignedModel = model
        if (model == null) {
            _state.value = SlotRuntimeState(
                slot = ModelSlot.VISION,
                assignedModelId = null,
                assignedModelName = "Not assigned (Text-only)",
                engineLabel = "Multimodal CLIP / VLM",
                residency = EngineResidencyState.UNASSIGNED,
                estimatedRamBytes = 0L,
                statusDetail = "Optional: assign an mmproj projector or VLM model.",
            )
            return
        }

        val isProjector = ModelRegistryPairing.isProjector(model)
        val pairings = ModelRegistryPairing.computeAutoPairings(allInstalled)
        val pairedBase = if (isProjector) {
            allInstalled.firstOrNull { pairings[it.id]?.id == model.id }
        } else null
        val pairedProjector = if (!isProjector) {
            pairings[model.id] ?: model.pairedMmprojPath?.let { p ->
                allInstalled.firstOrNull { it.localPath == p }
            }
        } else model

        val estBytes = if (isAttachedInLlama && pairedProjector != null) {
            MultiModelCoordinator.estimateSecondaryRamBytes(pairedProjector)
        } else 0L

        val detail = when {
            isAttachedInLlama -> "Projector attached with active VLM (${estBytes / (1024 * 1024)} MB est.)"
            isProjector && pairedBase != null -> "Auto-paired with ${pairedBase.displayName} (activates when VLM loads)"
            isProjector -> "mmproj waiting for matching base VLM (never passed standalone to llama.cpp)"
            pairedProjector != null -> "VLM + ${pairedProjector.fileName} paired cleanly"
            else -> "Vision model assigned (${File(model.localPath).name})"
        }

        _state.value = SlotRuntimeState(
            slot = ModelSlot.VISION,
            assignedModelId = model.id,
            assignedModelName = model.displayName,
            engineLabel = if (isProjector) "CLIP Vision Projector" else "Vision VLM + mmproj",
            residency = if (isAttachedInLlama) EngineResidencyState.ACTIVE_IN_RAM else EngineResidencyState.IDLE_LAZY,
            estimatedRamBytes = estBytes,
            statusDetail = detail,
            lastUsedEpochMs = if (isAttachedInLlama) System.currentTimeMillis() else 0L,
        )
    }

    fun markProjectorDetached(reason: String = "Projector unloaded (Chat text kept)") {
        val m = assignedModel ?: return
        _state.value = _state.value.copy(
            residency = EngineResidencyState.IDLE_LAZY,
            estimatedRamBytes = 0L,
            statusDetail = "$reason (${m.displayName})",
        )
    }
}
