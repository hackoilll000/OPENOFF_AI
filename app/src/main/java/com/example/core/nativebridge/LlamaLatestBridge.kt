package com.example.core.nativebridge

import android.util.Log
import com.example.BuildConfig

/**
 * Isolated JNI wrapper strictly bound to the unified `libllama_latest.so`
 * (`localvault::latest` namespace + `exports_latest.map`) with `ggml`, `clip`,
 * `mtmd` multimodal projector support, and embedding mode routing.
 *
 * Exports zero `llama_*` / `ggml_*` symbols into the process global namespace,
 * preventing any symbol collision with bundled `librnllama*.so`.
 */
object LlamaLatestBridge {
    private const val TAG = "LlamaLatestBridge"

    val isLoaded: Boolean
    val loadError: String?

    init {
        var ok = false
        var err: String? = null
        val enabled = runCatching { BuildConfig.NATIVE_LATEST_ENABLED }.getOrDefault(false)
        if (enabled) {
            runCatching { System.loadLibrary("c++_shared") }
            try {
                System.loadLibrary("llama_latest")
                ok = true
                runCatching { Log.i(TAG, "Loaded unified libllama_latest.so") }
            } catch (t: Throwable) {
                err = "${t.javaClass.simpleName}: ${t.message}"
                runCatching { Log.w(TAG, "libllama_latest.so unavailable: $err") }
            }
        }
        isLoaded = ok
        loadError = err
    }

    fun initModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        useVulkanGpu: Boolean,
    ): Int = if (isLoaded) nativeInitModel(modelPath, nCtx, nThreads, useMmap, useVulkanGpu) else LlamaEngine.STATUS_NOT_LOADED

    fun initModelSmart(
        modelPath: String,
        mmprojPath: String?,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        useVulkanGpu: Boolean,
        isEmbedding: Boolean,
    ): Int = if (isLoaded) {
        nativeInitModelSmart(
            modelPath = modelPath,
            mmprojPath = mmprojPath.orEmpty(),
            nCtx = nCtx,
            nThreads = nThreads,
            useMmap = useMmap,
            useVulkanGpu = useVulkanGpu,
            isEmbedding = isEmbedding,
        )
    } else {
        LlamaEngine.STATUS_NOT_LOADED
    }

    fun hasMultimodalSupport(): Boolean =
        isLoaded && runCatching { nativeHasMultimodalSupport() }.getOrDefault(false)

    fun hasVisionProjectorLoaded(): Boolean =
        isLoaded && runCatching { nativeHasVisionProjectorLoaded() }.getOrDefault(false)

    fun computeEmbedding(text: String): FloatArray? {
        if (!isLoaded) return null
        val raw = runCatching { nativeComputeEmbedding(text) }.getOrNull() ?: return null
        if (raw.isEmpty()) return null
        var sumSq = 0.0
        for (v in raw) sumSq += v * v
        if (sumSq <= 0.0) return raw
        val norm = kotlin.math.sqrt(sumSq).toFloat()
        return FloatArray(raw.size) { i -> raw[i] / norm }
    }

    fun getActiveBackend(): String =
        if (isLoaded) runCatching { nativeGetActiveBackend() }.getOrDefault("UNIFIED CPU") else "Unavailable"

    fun getLastError(): String =
        if (isLoaded) runCatching { nativeGetLastError() }.getOrDefault("")
        else (loadError ?: "Unified libllama_latest.so is not compiled in this APK build.")

    fun getLogRingBuffer(): String =
        if (isLoaded) runCatching { nativeGetLogRingBuffer() }.getOrDefault("") else ""

    fun healthCheck(): String =
        if (isLoaded) runCatching { nativeHealthCheck() }.getOrDefault("Unavailable")
        else "Bundled fallback runtime active (no custom libllama_latest.so)"

    fun getEngineVersion(): String =
        if (isLoaded) runCatching { nativeGetEngineVersion() }.getOrDefault("UNIFIED") else "Bundled fallback"

    fun generateStream(
        prompt: String,
        systemPrompt: String,
        temperature: Float,
        topP: Float,
        maxTokens: Int,
        callback: LlamaStreamCallback,
    ) {
        if (!isLoaded) {
            callback.onError(getLastError())
            return
        }
        nativeGenerateStream(prompt, systemPrompt, temperature, topP, maxTokens, callback)
    }

    fun stopGeneration() {
        if (isLoaded) runCatching { nativeStopGeneration() }
    }

    fun unload() {
        if (isLoaded) runCatching { nativeUnload() }
    }

    fun isModelLoaded(): Boolean = isLoaded && runCatching { nativeIsModelLoaded() }.getOrDefault(false)

    fun getMetrics(): DoubleArray? = if (isLoaded) runCatching { nativeGetMetrics() }.getOrNull() else null

    fun runBenchmark(prefillTokens: Int, decodeTokens: Int): Int =
        if (isLoaded) runCatching { nativeBenchmark(prefillTokens, decodeTokens) }.getOrDefault(LlamaEngine.STATUS_INFERENCE_FAILED)
        else LlamaEngine.STATUS_NOT_LOADED

    private external fun nativeInitModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        useVulkanGpu: Boolean,
    ): Int

    private external fun nativeInitModelSmart(
        modelPath: String,
        mmprojPath: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        useVulkanGpu: Boolean,
        isEmbedding: Boolean,
    ): Int

    private external fun nativeHasMultimodalSupport(): Boolean
    private external fun nativeHasVisionProjectorLoaded(): Boolean
    private external fun nativeComputeEmbedding(text: String): FloatArray?
    private external fun nativeGetLastError(): String
    private external fun nativeGetLogRingBuffer(): String
    private external fun nativeHealthCheck(): String
    private external fun nativeGetEngineVersion(): String
    private external fun nativeGetActiveBackend(): String

    private external fun nativeGenerateStream(
        prompt: String,
        systemPrompt: String,
        temperature: Float,
        topP: Float,
        maxTokens: Int,
        callback: LlamaStreamCallback,
    )

    private external fun nativeStopGeneration()
    private external fun nativeUnload()
    private external fun nativeIsModelLoaded(): Boolean
    private external fun nativeGetMetrics(): DoubleArray?
    private external fun nativeBenchmark(prefillTokens: Int, decodeTokens: Int): Int
}
