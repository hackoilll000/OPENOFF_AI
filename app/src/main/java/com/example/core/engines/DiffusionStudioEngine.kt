package com.example.core.engines

import android.graphics.BitmapFactory
import android.util.Log
import com.example.core.nativebridge.NativeEngineBridge
import com.example.core.nativebridge.ProgressCallback
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.EngineType
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Offline Stable Diffusion / Video Diffusion engine backed by native `stable-diffusion.cpp` JNI.
 * Strictly validates real model headers and native backend compilation — never fabricates
 * placeholder gradients, shapes, or dummy outputs when the native backend is absent.
 */
class DiffusionStudioEngine : InferenceEngine {
    override val engineType: EngineType = EngineType.STABLE_DIFFUSION_CPP
    override val supportedCategories: Set<ModelCategory> = setOf(ModelCategory.IMAGE_GENERATION)

    @Volatile
    private var activeModelId: String? = null

    @Volatile
    private var activeModelPath: String? = null

    @Volatile
    private var activeModelBytes: Long = 0L

    @Volatile
    private var activeIsVideo: Boolean = false

    @Volatile
    private var cancelRequested: Boolean = false

    companion object {
        private const val TAG = "DiffusionStudioEngine"
    }

    override fun residency(): EngineResidencyState =
        if (isLoaded()) EngineResidencyState.ACTIVE_IN_RAM else EngineResidencyState.UNASSIGNED

    override fun loadedModelId(): String? = activeModelId

    override fun estimatedRamBytes(): Long = if (activeModelBytes > 0L) {
        (activeModelBytes * 1.25).toLong().coerceAtLeast(384L * 1024L * 1024L)
    } else 0L

    override fun isLoaded(): Boolean = activeModelId != null && activeModelPath != null

    fun cancelActive() {
        cancelRequested = true
        NativeEngineBridge.cancelActive()
    }

    override suspend fun load(request: EngineLoadRequest): EngineLoadOutcome = withContext(Dispatchers.IO) {
        val guard = request.guardrailDecision
        if (guard != null && !guard.canLoad && !request.bypassGuardrail) {
            return@withContext EngineLoadOutcome.NeedsGuardrailOverride(guard, request.model)
        }

        val file = File(request.model.localPath)
        val validation = ModelCapabilityValidator.validate(file, ModelCategory.IMAGE_GENERATION)
        if (!validation.isValid) {
            Log.e(TAG, "Diffusion validation failed for ${file.name}: ${validation.errorMessage}")
            return@withContext EngineLoadOutcome.Failed(
                reason = validation.errorMessage ?: "Invalid diffusion model file: ${file.name}",
                suggestedFix = if (!validation.backendCompiled) {
                    "Rebuild the APK with -PenableNativeBuild=true and vendored stable-diffusion.cpp under native-core/third_party/."
                } else {
                    "Download a valid Stable Diffusion .gguf / .safetensors / .ckpt file from Hub."
                },
            )
        }

        val caps = NativeEngineBridge.capabilities()
        if (!caps.hasStableDiffusion) {
            val msg = "Native stable-diffusion.cpp engine is not compiled in this APK — offline image/video diffusion cannot run for ${file.name}."
            Log.w(TAG, msg)
            return@withContext EngineLoadOutcome.Failed(
                reason = msg,
                suggestedFix = "Vendor stable-diffusion.cpp into native-core/third_party/ and build with -PenableNativeBuild=true.",
            )
        }

        return@withContext try {
            val status = NativeEngineBridge.loadImageModel(
                modelPath = file.absolutePath,
                nThreads = request.nThreads.coerceIn(1, 8),
                useMmap = request.useMmap,
                usableBudgetBytes = 0L,
            )
            when (status) {
                NativeEngineBridge.STATUS_OK -> {
                    activeModelId = request.model.id
                    activeModelPath = file.absolutePath
                    activeModelBytes = file.length()
                    activeIsVideo = file.name.contains("wan", ignoreCase = true) ||
                        file.name.contains("ltx", ignoreCase = true) ||
                        file.name.contains("video", ignoreCase = true)
                    Log.i(TAG, "Loaded diffusion model via native JNI: ${file.name} (${activeModelBytes / (1024 * 1024)} MB)")
                    EngineLoadOutcome.Loaded(
                        engineType = engineType,
                        activeModelId = request.model.id,
                        estimatedRamBytes = estimatedRamBytes(),
                        note = "Loaded ${file.name} into native stable-diffusion.cpp (Tiled VAE)",
                    )
                }
                NativeEngineBridge.STATUS_OUT_OF_MEMORY -> {
                    unload("Native OOM loading diffusion model")
                    EngineLoadOutcome.Failed(
                        reason = "Out of memory loading ${file.name} into stable-diffusion.cpp.",
                        suggestedFix = "Unload Chat LLM first or use a smaller quantized SD model (Q4_0 / Q4_K_S).",
                        oomTriggered = true,
                    )
                }
                NativeEngineBridge.STATUS_NOT_COMPILED -> EngineLoadOutcome.Failed(
                    reason = "Native stable-diffusion.cpp backend is not compiled in this build.",
                    suggestedFix = "Build with -PenableNativeBuild=true and vendored stable-diffusion.cpp.",
                )
                NativeEngineBridge.STATUS_FILE_NOT_FOUND -> EngineLoadOutcome.Failed(
                    reason = "Model file could not be opened by native runtime: ${file.name}",
                )
                else -> EngineLoadOutcome.Failed(
                    reason = "stable-diffusion.cpp failed to load ${file.name} (native status=$status).",
                )
            }
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM loading diffusion model", oom)
            unload("OOM loading Diffusion model")
            EngineLoadOutcome.Failed(
                reason = "OutOfMemoryError loading ${request.model.fileName}. Device RAM is too constrained.",
                oomTriggered = true,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Exception loading diffusion model", t)
            unload("Exception loading model")
            EngineLoadOutcome.Failed("Failed to load diffusion model: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    override suspend fun infer(
        input: ModalityData,
        category: ModelCategory,
        params: EngineInferParams,
    ): EngineInferResult = inferWithProgress(
        input = input,
        category = category,
        params = params,
        outputFile = null,
        negativePrompt = "",
        seed = -1L,
        isVideo = false,
        deviceTier = 0,
        onProgress = null,
    )

    suspend fun inferWithProgress(
        input: ModalityData,
        category: ModelCategory,
        params: EngineInferParams,
        outputFile: File? = null,
        negativePrompt: String = "",
        seed: Long = -1L,
        isVideo: Boolean = false,
        deviceTier: Int = 0,
        onProgress: ((step: Int, totalSteps: Int) -> Unit)? = null,
    ): EngineInferResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        cancelRequested = false

        val path = activeModelPath
        if (path == null || !File(path).exists()) {
            return@withContext EngineInferResult.Failure(
                "No offline diffusion model loaded. Download a real Stable Diffusion model in Hub and select it first.",
            )
        }

        val caps = NativeEngineBridge.capabilities()
        if (!caps.hasStableDiffusion) {
            return@withContext EngineInferResult.Failure(
                "Native stable-diffusion.cpp backend is not compiled in this APK. Refusing to generate fake/placeholder images.",
            )
        }

        val prompt = input.asSummaryText().trim()
        if (prompt.isBlank()) {
            return@withContext EngineInferResult.Failure("Prompt cannot be empty.")
        }

        val w = params.width.coerceIn(256, 768)
        val h = params.height.coerceIn(256, 768)
        val safeSteps = params.steps.coerceIn(1, 50)
        val tempOut = outputFile ?: File(File(path).parentFile, "sd_out_${System.currentTimeMillis()}.png")

        try {
            coroutineContext.ensureActive()
            val callback = object : ProgressCallback {
                override fun onProgress(step: Int, totalSteps: Int, previewPath: String): Boolean {
                    onProgress?.invoke(step, totalSteps.coerceAtLeast(safeSteps))
                    return !cancelRequested
                }
            }

            val nativeStatus = if (isVideo) {
                NativeEngineBridge.generateVideo(
                    prompt = prompt,
                    inputImagePath = "",
                    width = w,
                    height = h,
                    frameCount = 16,
                    fps = 8,
                    deviceTier = deviceTier,
                    outputPath = tempOut.absolutePath,
                    callback = callback,
                )
            } else {
                NativeEngineBridge.generateImage(
                    prompt = prompt,
                    negativePrompt = negativePrompt,
                    width = w,
                    height = h,
                    steps = safeSteps,
                    cfgScale = if (safeSteps <= 6) 1.5f else 5.0f,
                    seed = seed,
                    vaeTiling = true,
                    clipOnCpu = true,
                    outputPath = tempOut.absolutePath,
                    callback = callback,
                )
            }

            coroutineContext.ensureActive()

            when (nativeStatus) {
                NativeEngineBridge.STATUS_OK -> {
                    if (!tempOut.exists() || tempOut.length() <= 0L) {
                        return@withContext EngineInferResult.Failure(
                            "Native diffusion reported success, but output file was missing or empty (0 bytes).",
                        )
                    }
                    val bitmap = BitmapFactory.decodeFile(tempOut.absolutePath)
                        ?: return@withContext EngineInferResult.Failure(
                            "Generated file at ${tempOut.name} could not be decoded as a valid image bitmap.",
                        )
                    EngineInferResult.Success(
                        output = ModalityData.ImageBitmap(bitmap = bitmap, caption = prompt.take(120)),
                        durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                        engineUsed = engineType,
                        telemetryNote = "stable-diffusion.cpp (${File(path).name} · ${w}x${h} · $safeSteps steps)",
                    )
                }
                NativeEngineBridge.STATUS_CANCELLED -> EngineInferResult.Failure("Generation cancelled by user.")
                NativeEngineBridge.STATUS_TIER_BLOCKED -> EngineInferResult.Failure(
                    "Video generation is blocked on this device RAM tier to prevent Android LMKD kills.",
                )
                NativeEngineBridge.STATUS_OUT_OF_MEMORY -> {
                    unload("OOM in native diffusion inference")
                    EngineInferResult.Failure(
                        "Out of memory during diffusion inference. Try 256x256 or unload other models.",
                        oomRecovered = true,
                    )
                }
                NativeEngineBridge.STATUS_NOT_COMPILED -> EngineInferResult.Failure(
                    "Native stable-diffusion.cpp backend is not compiled in this APK.",
                )
                else -> EngineInferResult.Failure(
                    "Native diffusion inference failed (status=$nativeStatus).",
                )
            }
        } catch (ce: CancellationException) {
            cancelActive()
            throw ce
        } catch (oom: OutOfMemoryError) {
            Log.e(TAG, "OOM during diffusion inference", oom)
            unload("OOM in Diffusion inference")
            EngineInferResult.Failure(
                "Out of memory during offline diffusion inference. Try a lower resolution (256x256).",
                oomRecovered = true,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Diffusion inference error", t)
            EngineInferResult.Failure("Diffusion inference error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    override suspend fun unload(reason: String) {
        withContext(Dispatchers.IO) {
            Log.i(TAG, "Unloading diffusion model. Reason: $reason")
            cancelRequested = true
            activeModelId = null
            activeModelPath = null
            activeModelBytes = 0L
            activeIsVideo = false
            NativeEngineBridge.unloadHeavy()
        }
    }
}
