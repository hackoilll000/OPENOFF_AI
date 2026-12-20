package com.example.core.engines

import com.example.data.local.InstalledModelEntity
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.EngineType
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import com.example.domain.model.RamGuardrailDecision

data class EngineLoadRequest(
    val model: InstalledModelEntity,
    val category: ModelCategory,
    val useMmap: Boolean = true,
    val bypassGuardrail: Boolean = false,
    val nCtx: Int = 2048,
    val nBatch: Int = 256,
    val nThreads: Int = 4,
    val nGpuLayers: Int = 0,
    val useVulkanGpu: Boolean = false,
    val flashAttention: Boolean = false,
    val kvCacheOrdinal: Int = 1,
    val guardrailDecision: RamGuardrailDecision? = null,
)

sealed class EngineLoadOutcome {
    data class Loaded(
        val engineType: EngineType,
        val activeModelId: String,
        val estimatedRamBytes: Long,
        val note: String = "",
    ) : EngineLoadOutcome()

    data class NeedsGuardrailOverride(
        val decision: RamGuardrailDecision,
        val model: InstalledModelEntity,
    ) : EngineLoadOutcome()

    data class Failed(
        val reason: String,
        val suggestedFix: String? = null,
        val oomTriggered: Boolean = false,
    ) : EngineLoadOutcome()
}

data class EngineInferParams(
    val systemPrompt: String = "",
    val maxTokens: Int = 256,
    val temperature: Float = 0.65f,
    val targetLanguage: String = "English",
    val width: Int = 384,
    val height: Int = 384,
    val steps: Int = 4,
    val seed: Long = 42L,
    val speechSpeed: Float = 1.0f,
)

sealed class EngineInferResult {
    data class Success(
        val output: ModalityData,
        val durationMs: Long,
        val engineUsed: EngineType,
        val telemetryNote: String = "",
    ) : EngineInferResult()

    data class Failure(
        val message: String,
        val oomRecovered: Boolean = false,
    ) : EngineInferResult()
}

/**
 * Unified abstraction implemented by every offline runtime engine
 * (`llama.cpp`, `ONNX Runtime`, `TensorFlow Lite`, `whisper.cpp`, `stable-diffusion.cpp`).
 */
interface InferenceEngine {
    val engineType: EngineType
    val supportedCategories: Set<ModelCategory>

    fun residency(): EngineResidencyState
    fun loadedModelId(): String?
    fun estimatedRamBytes(): Long
    fun isLoaded(): Boolean

    suspend fun load(request: EngineLoadRequest): EngineLoadOutcome
    suspend fun infer(
        input: ModalityData,
        category: ModelCategory,
        params: EngineInferParams = EngineInferParams(),
    ): EngineInferResult

    suspend fun unload(reason: String = "Unloaded")
}
