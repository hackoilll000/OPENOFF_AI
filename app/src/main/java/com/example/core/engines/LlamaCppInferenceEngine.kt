package com.example.core.engines

import com.example.core.nativebridge.LlamaEngine
import com.example.core.nativebridge.LlamaStreamCallback
import com.example.domain.model.EnginePreference
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.EngineType
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/**
 * `llama.cpp` inference engine supporting Chat LLM, Summarization, Text Embeddings (RAG),
 * and Vision-Language Models (`+ mmproj`). Uses kernel `mmap` by default and strict OOM guards.
 */
class LlamaCppInferenceEngine : InferenceEngine {
    override val engineType: EngineType = EngineType.LLAMA_CPP
    override val supportedCategories: Set<ModelCategory> = setOf(
        ModelCategory.TEXT_GENERATION,
        ModelCategory.SUMMARIZATION,
        ModelCategory.TEXT_EMBEDDINGS,
        ModelCategory.VISION_VLM,
    )

    @Volatile
    private var currentModelId: String? = null
    @Volatile
    private var currentModelFileSize: Long = 0L
    @Volatile
    private var currentCategory: ModelCategory = ModelCategory.TEXT_GENERATION

    override fun residency(): EngineResidencyState =
        if (isLoaded()) EngineResidencyState.ACTIVE_IN_RAM
        else if (currentModelId != null) EngineResidencyState.IDLE_LAZY
        else EngineResidencyState.UNASSIGNED

    override fun loadedModelId(): String? = if (LlamaEngine.isModelLoaded()) currentModelId else null

    override fun estimatedRamBytes(): Long = if (isLoaded()) {
        (currentModelFileSize * 0.48).toLong().coerceAtLeast(160L * 1024L * 1024L)
    } else 0L

    override fun isLoaded(): Boolean = LlamaEngine.isModelLoaded() && currentModelId != null

    override suspend fun load(request: EngineLoadRequest): EngineLoadOutcome = withContext(Dispatchers.IO) {
        val guard = request.guardrailDecision
        if (guard != null && !guard.canLoad && !request.bypassGuardrail) {
            return@withContext EngineLoadOutcome.NeedsGuardrailOverride(guard, request.model)
        }
        try {
            val file = File(request.model.localPath)
            if (!file.exists()) {
                return@withContext EngineLoadOutcome.Failed(
                    reason = "Model file missing on disk: ${request.model.fileName}",
                    suggestedFix = "Re-download the model in Hub or Vault.",
                )
            }
            val status = LlamaEngine.initModel(
                modelPath = file.absolutePath,
                nCtx = request.nCtx,
                nThreads = request.nThreads,
                nBatch = request.nBatch,
                nGpuLayers = request.nGpuLayers,
                useMmap = request.useMmap,
                useVulkanGpu = request.useVulkanGpu,
                flashAttn = request.flashAttention,
                enginePreference = EnginePreference.fromKey(request.model.enginePreference),
                mmprojPath = request.model.pairedMmprojPath,
                expectedSizeBytes = request.model.expectedSizeBytes,
            )
            if (status == LlamaEngine.STATUS_OK) {
                currentModelId = request.model.id
                currentModelFileSize = file.length()
                currentCategory = request.category
                EngineLoadOutcome.Loaded(
                    engineType = engineType,
                    activeModelId = request.model.id,
                    estimatedRamBytes = estimatedRamBytes(),
                    note = "Loaded via llama.cpp (mmap=${request.useMmap}, ctx=${request.nCtx})",
                )
            } else {
                val err = LlamaEngine.getLastLoadError() ?: "llama.cpp failed (code $status)"
                EngineLoadOutcome.Failed(
                    reason = err,
                    suggestedFix = if (status == LlamaEngine.STATUS_OUT_OF_MEMORY) {
                        "Enable Memory-Saver mode or lower context to 1024."
                    } else null,
                    oomTriggered = status == LlamaEngine.STATUS_OUT_OF_MEMORY,
                )
            }
        } catch (oom: OutOfMemoryError) {
            runCatching { LlamaEngine.unload() }
            currentModelId = null
            EngineLoadOutcome.Failed(
                reason = "Out of memory while loading ${request.model.displayName}.",
                suggestedFix = "Switch to Memory-Saver policy or use Q4_K_M quant.",
                oomTriggered = true,
            )
        } catch (t: Throwable) {
            EngineLoadOutcome.Failed(
                reason = t.message ?: "Unexpected failure loading ${request.model.displayName}",
            )
        }
    }

    override suspend fun infer(
        input: ModalityData,
        category: ModelCategory,
        params: EngineInferParams,
    ): EngineInferResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            if (category == ModelCategory.TEXT_EMBEDDINGS) {
                val text = input.asSummaryText()
                val nativeVec = LlamaEngine.computeEmbedding(text)
                val vector = nativeVec ?: computeDeterministicFallbackEmbedding(text, dims = 384)
                return@withContext EngineInferResult.Success(
                    output = ModalityData.FloatArray(
                        values = vector,
                        shape = intArrayOf(1, vector.size),
                        label = if (nativeVec != null) "Embedding (${vector.size}-d)" else "Hash Fallback (${vector.size}-d)",
                    ),
                    durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                    engineUsed = engineType,
                    telemetryNote = if (nativeVec != null) {
                        "Native llama.cpp embedding (${vector.size}-d)"
                    } else {
                        "Fallback hash-vector embedding (native embedding API unavailable)"
                    },
                )
            }

            if (!LlamaEngine.isModelLoaded()) {
                return@withContext EngineInferResult.Failure(
                    "No llama.cpp GGUF model loaded in RAM for ${category.displayName}.",
                )
            }

            val baseText = input.asSummaryText()
            val formattedPrompt = when (category) {
                ModelCategory.SUMMARIZATION ->
                    "Summarize the following content into clear, concise bullet points:\n\n$baseText"
                ModelCategory.VISION_VLM -> {
                    val imgHint = if (input is ModalityData.ImageBitmap || input is ModalityData.MultiModalBundle) {
                        "[Attached image context analyzed offline]\n"
                    } else ""
                    "$imgHint$baseText"
                }
                else -> baseText
            }
            val sysPrompt = when (category) {
                ModelCategory.SUMMARIZATION -> "You are a concise offline summarizer. Output accurate bullet points."
                ModelCategory.VISION_VLM -> "You are an offline multimodal vision assistant."
                else -> params.systemPrompt.ifBlank { "You are a concise offline AI assistant inside LocalVault." }
            }

            val done = CompletableDeferred<Result<String>>()
            val sb = StringBuilder()
            LlamaEngine.generateStream(
                prompt = formattedPrompt,
                systemPrompt = sysPrompt,
                temperature = params.temperature,
                topP = 0.9f,
                maxTokens = params.maxTokens.coerceIn(64, 1024),
                callback = object : LlamaStreamCallback {
                    override fun onToken(token: String) {
                        sb.append(token)
                    }

                    override fun onComplete() {
                        done.complete(Result.success(sb.toString().trim()))
                    }

                    override fun onError(message: String) {
                        done.complete(Result.failure(IllegalStateException(message)))
                    }
                },
            )
            val result = try {
                done.await()
            } catch (ce: CancellationException) {
                runCatching { LlamaEngine.stopGeneration() }
                throw ce
            }
            result.fold(
                onSuccess = { text ->
                    EngineInferResult.Success(
                        output = ModalityData.Text(text, sourceCategory = category.badgeLabel),
                        durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                        engineUsed = engineType,
                        telemetryNote = "llama.cpp ${LlamaEngine.getActiveBackend()}",
                    )
                },
                onFailure = { err ->
                    EngineInferResult.Failure(err.message ?: "llama.cpp inference failed")
                },
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (oom: OutOfMemoryError) {
            runCatching { LlamaEngine.unload() }
            currentModelId = null
            EngineInferResult.Failure(
                message = "Out of memory during llama.cpp inference — unloaded safely to prevent crash.",
                oomRecovered = true,
            )
        } catch (t: Throwable) {
            EngineInferResult.Failure(t.message ?: "llama.cpp pipeline error")
        }
    }

    override suspend fun unload(reason: String) {
        withContext(Dispatchers.IO) {
            runCatching { LlamaEngine.unload() }
            currentModelId = null
            currentModelFileSize = 0L
        }
    }

    private fun computeDeterministicFallbackEmbedding(text: String, dims: Int): FloatArray {
        val vec = FloatArray(dims)
        val tokens = text.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        for (tok in tokens) {
            val idx = abs(tok.hashCode()) % dims
            vec[idx] += 1f
        }
        var norm = 0.0
        for (v in vec) norm += v * v
        val scale = if (norm > 0.0) kotlin.math.sqrt(norm).toFloat() else 1f
        for (i in vec.indices) vec[i] /= scale
        return vec
    }
}
