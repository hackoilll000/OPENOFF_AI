package com.example.core.engines

import android.content.Context
import com.example.core.hardware.MemoryPolicyManager
import com.example.core.hardware.RamBudgetCalculator
import com.example.data.hub.ModelMetadataParser
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.EngineType
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelSlot
import com.example.domain.model.ModelSlotRouteResult
import com.example.domain.model.MultiModelMemoryDecision
import com.example.domain.model.MultiModelSlotSnapshot
import com.example.domain.model.SecondaryLoadAction
import com.example.domain.model.SlotRuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * Coordinates all 12 [ModelCategory] runtimes and the 4 user-facing slots
 * (`CHAT_LLM`, `VOICE_TTS`, `SPEECH_STT`, `VISION`), enforcing RAM safety
 * on 6 GB Android hardware and replacing generic llama.cpp failures with clear,
 * actionable smart-routing diagnostics.
 */
class MultiModalEngineHub(context: Context? = null) {

    val llamaEngine = LlamaCppInferenceEngine()
    val onnxEngine = OnnxInferenceEngine(context)
    val tfliteEngine = TfliteInferenceEngine()
    val whisperEngine = AudioWhisperEngine(onnxEngine)
    val diffusionEngine = DiffusionStudioEngine()

    private val enginesByType: Map<EngineType, InferenceEngine> = mapOf(
        EngineType.LLAMA_CPP to llamaEngine,
        EngineType.ONNX_RUNTIME to onnxEngine,
        EngineType.TFLITE to tfliteEngine,
        EngineType.NCNN to onnxEngine, // lightweight fallback until native NCNN is linked
        EngineType.WHISPER_CPP to whisperEngine,
        EngineType.STABLE_DIFFUSION_CPP to diffusionEngine,
        EngineType.SYSTEM_FALLBACK to onnxEngine,
    )

    private val _slotSnapshot = MutableStateFlow(MultiModelSlotSnapshot())
    val slotSnapshot: StateFlow<MultiModelSlotSnapshot> = _slotSnapshot.asStateFlow()

    private val trimScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        MemoryPolicyManager.registerTrimListener { level ->
            // On TRIM_MEMORY_RUNNING_LOW / COMPLETE (>= 10), release non-primary caches off the Main thread.
            if (level >= 10) {
                trimScope.launch {
                    unloadNonPrimaryEngines("System memory trim level=$level")
                }
            }
        }
    }

    fun engineFor(category: ModelCategory, engineType: EngineType = category.recommendedRuntime): InferenceEngine =
        enginesByType[engineType] ?: enginesByType[category.recommendedRuntime] ?: llamaEngine

    fun engineFor(model: InstalledModelEntity): InferenceEngine {
        val cat = resolveCategory(model)
        val type = resolveEngineType(model, cat)
        return engineFor(cat, type)
    }

    fun resolveCategory(model: InstalledModelEntity): ModelCategory {
        val fromCol = runCatching { ModelCategory.valueOf(model.modelCategory) }.getOrNull()
        val f = File(model.localPath)
        return if (f.exists()) {
            ModelMetadataParser.parse(f, model.repoId, model.expectedSizeBytes).category
        } else {
            fromCol ?: ModelMetadataParser.classifyByHint(model.fileName, "${model.repoId} ${model.fileName} ${model.architecture}").category
        }
    }

    fun resolveEngineType(model: InstalledModelEntity, category: ModelCategory = resolveCategory(model)): EngineType {
        val f = File(model.localPath)
        if (f.exists()) {
            return ModelMetadataParser.parse(f, model.repoId, model.expectedSizeBytes).engineType
        }
        return runCatching { EngineType.valueOf(model.engineType) }.getOrDefault(category.recommendedRuntime)
    }

    fun classifyRoute(model: InstalledModelEntity): ModelSlotRouteResult {
        val category = resolveCategory(model)
        val engineType = resolveEngineType(model, category)
        val slot = slotForCategory(category)
        val isChat = slot == ModelSlot.CHAT_LLM && category != ModelCategory.IMAGE_GENERATION
        return when (category) {
            ModelCategory.IMAGE_GENERATION -> ModelSlotRouteResult(
                targetSlot = ModelSlot.VISION,
                targetEngineLabel = EngineType.STABLE_DIFFUSION_CPP.label,
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Image Diffusion Model Detected",
                diagnosticMessage = "${model.displayName} is a ${category.displayName} model (${model.architecture}), not a Chat LLM. Routed to Studio / Vision Diffusion engine.",
                recommendedAction = "Use in Studio → Image or Pipeline Studio instead of Chat.",
                isCompatibleWithAssignedEngine = true,
            )
            ModelCategory.TEXT_TO_SPEECH, ModelCategory.TEXT_TO_AUDIO_MUSIC -> ModelSlotRouteResult(
                targetSlot = ModelSlot.VOICE_TTS,
                targetEngineLabel = engineType.label,
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "${category.badgeLabel} Model Routed",
                diagnosticMessage = "${model.displayName} runs on ${engineType.shortLabel}, keeping your Chat LLM undisturbed.",
                recommendedAction = "Assign to Voice (TTS) slot or chain at the end of a Pipeline.",
            )
            ModelCategory.SPEECH_TO_TEXT -> ModelSlotRouteResult(
                targetSlot = ModelSlot.SPEECH_STT,
                targetEngineLabel = EngineType.WHISPER_CPP.label,
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Whisper ASR Model Routed",
                diagnosticMessage = "${model.displayName} belongs in Speech (STT) on whisper.cpp — not llama.cpp.",
                recommendedAction = "Assign to Speech (STT) slot or start a Voice Pipeline.",
            )
            ModelCategory.IMAGE_UPSCALING, ModelCategory.IMAGE_DETECTION, ModelCategory.DEPTH_ESTIMATION -> ModelSlotRouteResult(
                targetSlot = ModelSlot.VISION,
                targetEngineLabel = engineType.label,
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "${category.displayName} Routed",
                diagnosticMessage = "${model.displayName} uses ${engineType.shortLabel} (${category.badgeLabel}) cleanly alongside Chat.",
                recommendedAction = "Open Studio → Pipeline to chain with VLM or Chat.",
            )
            ModelCategory.VISION_VLM -> ModelSlotRouteResult(
                targetSlot = ModelSlot.VISION,
                targetEngineLabel = if (!model.pairedMmprojPath.isNullOrBlank()) "llama.cpp + mmproj" else "llama.cpp Vision",
                autoRerouted = false,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Vision-Language Model Ready",
                diagnosticMessage = "${model.displayName} handles photo & scene understanding cleanly.",
                recommendedAction = if (model.pairedMmprojPath.isNullOrBlank()) {
                    "Download the companion mmproj-*.gguf file for full image inspection."
                } else null,
            )
            ModelCategory.TRANSLATION -> ModelSlotRouteResult(
                targetSlot = ModelSlot.CHAT_LLM,
                targetEngineLabel = EngineType.ONNX_RUNTIME.label,
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Offline Translator (ONNX)",
                diagnosticMessage = "${model.displayName} runs on ONNX Runtime for multilingual translation.",
            )
            ModelCategory.TEXT_EMBEDDINGS -> ModelSlotRouteResult(
                targetSlot = ModelSlot.CHAT_LLM,
                targetEngineLabel = "${engineType.shortLabel} (Embeddings)",
                autoRerouted = false,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Embedding / RAG Vector Model",
                diagnosticMessage = "${model.displayName} computes semantic embeddings (${model.embeddingLength}-d) with chat disabled.",
            )
            ModelCategory.TEXT_GENERATION, ModelCategory.SUMMARIZATION -> ModelSlotRouteResult(
                targetSlot = ModelSlot.CHAT_LLM,
                targetEngineLabel = EngineType.LLAMA_CPP.label,
                autoRerouted = false,
                canKeepChatLlmActive = !isChat,
                diagnosticTitle = "Primary ${category.badgeLabel} Engine",
                diagnosticMessage = "${model.displayName} loaded in llama.cpp with mmap.",
            )
        }
    }

    fun slotForCategory(category: ModelCategory): ModelSlot = when (category) {
        ModelCategory.TEXT_GENERATION, ModelCategory.SUMMARIZATION, ModelCategory.TEXT_EMBEDDINGS, ModelCategory.TRANSLATION ->
            ModelSlot.CHAT_LLM
        ModelCategory.TEXT_TO_SPEECH, ModelCategory.TEXT_TO_AUDIO_MUSIC ->
            ModelSlot.VOICE_TTS
        ModelCategory.SPEECH_TO_TEXT ->
            ModelSlot.SPEECH_STT
        ModelCategory.VISION_VLM, ModelCategory.IMAGE_GENERATION, ModelCategory.IMAGE_UPSCALING, ModelCategory.IMAGE_DETECTION, ModelCategory.DEPTH_ESTIMATION ->
            ModelSlot.VISION
    }

    fun evaluateConcurrentLoad(
        profile: HardwareProfile,
        requestedSlot: ModelSlot,
        model: InstalledModelEntity,
    ): MultiModelMemoryDecision {
        val policy = MemoryPolicyManager.executionPolicy.value
        val disableGuardrail = MemoryPolicyManager.disableRamGuardrail.value
        val currentSnapshot = _slotSnapshot.value
        val estimatedAddBytes = estimateSlotRamBytes(model)
        val effectiveBudget = RamBudgetCalculator.computeEffectiveAvailableWithZram(
            memAvailableBytes = profile.availableRamBytes,
            swapTotalBytes = profile.swapTotalBytes,
            tier = profile.tier,
        )
        val currentlyUsed = currentSnapshot.totalActiveAiRamBytes
        val projected = currentlyUsed + estimatedAddBytes
        val remaining = (effectiveBudget - projected).coerceAtLeast(0L)

        if (disableGuardrail) {
            return MultiModelMemoryDecision(
                action = SecondaryLoadAction.ALLOW_CONCURRENT,
                reason = "RAM Guardrail disabled — loading ${model.displayName} (${RamBudgetCalculator.formatBytes(estimatedAddBytes)}).",
                projectedTotalRamBytes = projected,
                remainingHeadroomBytes = remaining,
            )
        }

        if (policy == ExecutionMemoryPolicy.MEMORY_SAVER) {
            val secondaryToUnload = currentSnapshot.allSlots
                .filter { it.slot != requestedSlot && it.slot != ModelSlot.CHAT_LLM && it.residency == EngineResidencyState.ACTIVE_IN_RAM }
                .map { it.slot }
            if (secondaryToUnload.isNotEmpty() && projected > (effectiveBudget * 0.78).toLong()) {
                return MultiModelMemoryDecision(
                    action = SecondaryLoadAction.UNLOAD_OTHER_SECONDARY_THEN_LOAD,
                    reason = "Memory-Saver: unloading idle secondary slot(s) to keep 6 GB RAM headroom.",
                    slotsToUnloadFirst = secondaryToUnload,
                    projectedTotalRamBytes = projected,
                    remainingHeadroomBytes = remaining,
                )
            }
        }

        if (effectiveBudget > 0L && projected > effectiveBudget && requestedSlot != ModelSlot.CHAT_LLM) {
            val otherSecondaries = currentSnapshot.allSlots
                .filter { it.slot != requestedSlot && it.slot != ModelSlot.CHAT_LLM && it.residency == EngineResidencyState.ACTIVE_IN_RAM }
                .map { it.slot }
            if (otherSecondaries.isNotEmpty()) {
                return MultiModelMemoryDecision(
                    action = SecondaryLoadAction.UNLOAD_OTHER_SECONDARY_THEN_LOAD,
                    reason = "Freeing another secondary slot keeps Chat LLM active safely.",
                    slotsToUnloadFirst = otherSecondaries,
                    projectedTotalRamBytes = projected,
                    remainingHeadroomBytes = remaining,
                )
            }
            return MultiModelMemoryDecision(
                action = SecondaryLoadAction.USE_LOW_RAM_FALLBACK,
                reason = "Low RAM (${RamBudgetCalculator.formatBytes(effectiveBudget)} budget). Keeping Chat LLM active & using lightweight fallback.",
                projectedTotalRamBytes = currentlyUsed,
                remainingHeadroomBytes = (effectiveBudget - currentlyUsed).coerceAtLeast(0L),
            )
        }

        return MultiModelMemoryDecision(
            action = SecondaryLoadAction.ALLOW_CONCURRENT,
            reason = "Headroom OK (+${RamBudgetCalculator.formatBytes(remaining)} free with mmap + zRAM).",
            projectedTotalRamBytes = projected,
            remainingHeadroomBytes = remaining,
        )
    }

    fun estimateSlotRamBytes(model: InstalledModelEntity): Long {
        val f = File(model.localPath)
        val size = model.sizeBytes.takeIf { it > 0L } ?: f.length()
        return (size * 0.45).toLong().coerceAtLeast(48L * 1024L * 1024L)
    }

    fun syncSlotState(
        slot: ModelSlot,
        model: InstalledModelEntity?,
        residency: EngineResidencyState,
        note: String = "",
        routingNotice: String? = null,
        safeBudgetBytes: Long = 0L,
    ) {
        _slotSnapshot.update { cur ->
            val engineText = model?.let { resolveEngineType(it).shortLabel } ?: slot.engineName
            val estRam = if (residency == EngineResidencyState.ACTIVE_IN_RAM && model != null) {
                estimateSlotRamBytes(model)
            } else 0L

            val updated = SlotRuntimeState(
                slot = slot,
                assignedModelId = model?.id,
                assignedModelName = model?.displayName ?: "Not assigned",
                engineLabel = engineText,
                residency = if (model == null) EngineResidencyState.UNASSIGNED else residency,
                estimatedRamBytes = estRam,
                statusDetail = note,
            )
            val next = when (slot) {
                ModelSlot.CHAT_LLM -> cur.copy(chatSlot = updated)
                ModelSlot.VOICE_TTS -> cur.copy(ttsSlot = updated)
                ModelSlot.SPEECH_STT -> cur.copy(sttSlot = updated)
                ModelSlot.VISION -> cur.copy(visionSlot = updated)
            }
            val totalActive = next.allSlots.sumOf { it.estimatedRamBytes }
            next.copy(
                totalActiveAiRamBytes = totalActive,
                safeConcurrentHeadroomBytes = (safeBudgetBytes - totalActive).coerceAtLeast(0L),
                lastRoutingNotice = routingNotice ?: cur.lastRoutingNotice,
            )
        }
    }

    suspend fun unloadSlot(slot: ModelSlot, reason: String = "Manual unload") {
        when (slot) {
            ModelSlot.CHAT_LLM -> llamaEngine.unload(reason)
            ModelSlot.VOICE_TTS -> onnxEngine.unload(reason)
            ModelSlot.SPEECH_STT -> whisperEngine.unload(reason)
            ModelSlot.VISION -> {
                diffusionEngine.unload(reason)
                tfliteEngine.unload(reason)
            }
        }
        _slotSnapshot.update { cur ->
            val prev = cur.slotState(slot)
            val updated = prev.copy(
                residency = if (prev.assignedModelId != null) EngineResidencyState.IDLE_LAZY else EngineResidencyState.UNASSIGNED,
                estimatedRamBytes = 0L,
                statusDetail = reason,
            )
            val next = when (slot) {
                ModelSlot.CHAT_LLM -> cur.copy(chatSlot = updated)
                ModelSlot.VOICE_TTS -> cur.copy(ttsSlot = updated)
                ModelSlot.SPEECH_STT -> cur.copy(sttSlot = updated)
                ModelSlot.VISION -> cur.copy(visionSlot = updated)
            }
            next.copy(totalActiveAiRamBytes = next.allSlots.sumOf { it.estimatedRamBytes })
        }
    }

    suspend fun unloadNonPrimaryEngines(reason: String = "Low-RAM reclaim") {
        onnxEngine.unload(reason)
        tfliteEngine.unload(reason)
        whisperEngine.unload(reason)
        diffusionEngine.unload(reason)
        listOf(ModelSlot.VOICE_TTS, ModelSlot.SPEECH_STT, ModelSlot.VISION).forEach { slot ->
            _slotSnapshot.update { cur ->
                val prev = cur.slotState(slot)
                if (prev.residency == EngineResidencyState.ACTIVE_IN_RAM) {
                    val updated = prev.copy(
                        residency = EngineResidencyState.UNLOADED_LOW_RAM,
                        estimatedRamBytes = 0L,
                        statusDetail = reason,
                    )
                    val next = when (slot) {
                        ModelSlot.VOICE_TTS -> cur.copy(ttsSlot = updated)
                        ModelSlot.SPEECH_STT -> cur.copy(sttSlot = updated)
                        ModelSlot.VISION -> cur.copy(visionSlot = updated)
                        ModelSlot.CHAT_LLM -> cur
                    }
                    next.copy(totalActiveAiRamBytes = next.allSlots.sumOf { it.estimatedRamBytes })
                } else cur
            }
        }
    }
}
