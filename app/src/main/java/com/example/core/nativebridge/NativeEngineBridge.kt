package com.example.core.nativebridge

/**
 * Callback invoked by native C++20 inference threads during token streaming.
 * Return false to abort generation mid-stream.
 */
interface TokenCallback {
    fun onToken(token: String, isDone: Boolean): Boolean
}

interface ProgressCallback {
    fun onProgress(step: Int, totalSteps: Int, previewPath: String): Boolean
}

data class NativeCapabilities(
    val libraryLoaded: Boolean,
    val hasLlama: Boolean,
    val hasWhisper: Boolean,
    val hasStableDiffusion: Boolean,
    val hasSherpaOnnx: Boolean,
)

data class NativeBenchmarkResult(
    val statusCode: Int,
    val prefillTokensPerSec: Double,
    val decodeTokensPerSec: Double,
    val ttftMs: Double,
    val peakRssBytes: Long,
)

/**
 * Thin JNI bridge to `liblocalvault_core.so`.
 *
 * Gracefully detects whether the native C++20 binary was compiled into this APK
 * (via `-PenableNativeBuild=true`). Never fabricates mock AI outputs.
 */
object NativeEngineBridge {
    const val STATUS_OK = 0
    const val STATUS_NOT_COMPILED = -1
    const val STATUS_OUT_OF_MEMORY = -3
    const val STATUS_FILE_NOT_FOUND = -4
    const val STATUS_LOAD_FAILED = -5
    const val STATUS_CANCELLED = -7
    const val STATUS_TIER_BLOCKED = -8

    val supportedAbis: String = runCatching {
        android.os.Build.SUPPORTED_ABIS?.joinToString(", ").orEmpty().ifBlank { "unknown" }
    }.getOrDefault("jvm")

    val loadErrorTrace: String?
    private val loaded: Boolean

    init {
        var ok = false
        var err: String? = null
        val customBuildEnabled = runCatching { com.example.BuildConfig.NATIVE_CORE_ENABLED }.getOrDefault(false)
        if (customBuildEnabled) {
            runCatching { System.loadLibrary("c++_shared") }
            try {
                System.loadLibrary("localvault_core")
                ok = true
            } catch (ule: UnsatisfiedLinkError) {
                err = "ABIs=$supportedAbis | UnsatisfiedLinkError: ${ule.message}"
                runCatching { android.util.Log.e("NativeEngineBridge", err, ule) }
            } catch (se: SecurityException) {
                err = "ABIs=$supportedAbis | SecurityException: ${se.message}"
                runCatching { android.util.Log.e("NativeEngineBridge", err, se) }
            } catch (t: Throwable) {
                err = "ABIs=$supportedAbis | ${t.javaClass.name}: ${t.message}"
                runCatching { android.util.Log.e("NativeEngineBridge", err, t) }
            }
        }
        loaded = ok
        loadErrorTrace = err
    }

    fun isLibraryLoaded(): Boolean = loaded

    fun capabilities(): NativeCapabilities {
        if (!loaded) {
            return NativeCapabilities(
                libraryLoaded = false,
                hasLlama = false,
                hasWhisper = false,
                hasStableDiffusion = false,
                hasSherpaOnnx = false,
            )
        }
        val mask = runCatching { nativeGetBackendMask() }.getOrDefault(0)
        return NativeCapabilities(
            libraryLoaded = true,
            hasLlama = (mask and (1 shl 0)) != 0,
            hasWhisper = (mask and (1 shl 1)) != 0,
            hasStableDiffusion = (mask and (1 shl 2)) != 0,
            hasSherpaOnnx = (mask and (1 shl 3)) != 0,
        )
    }

    fun readAvailableRamBytes(): Long =
        if (loaded) runCatching { nativeReadAvailableRamBytes() }.getOrDefault(0L) else 0L

    fun readProcessRssBytes(): Long =
        if (loaded) runCatching { nativeReadProcessRssBytes() }.getOrDefault(0L) else 0L

    fun loadTextModel(
        modelPath: String,
        nCtx: Int,
        nBatch: Int,
        nThreads: Int,
        nThreadsBatch: Int,
        nGpuLayers: Int,
        kvCacheTypeOrdinal: Int,
        useMmap: Boolean,
        usableBudgetBytes: Long,
    ): Int {
        if (!loaded) return STATUS_NOT_COMPILED
        return nativeLoadTextModel(
            modelPath,
            nCtx,
            nBatch,
            nThreads,
            nThreadsBatch,
            nGpuLayers,
            kvCacheTypeOrdinal,
            useMmap,
            usableBudgetBytes,
        )
    }

    fun generateTextStream(
        prompt: String,
        imagePath: String,
        temperature: Float,
        topP: Float,
        topK: Int,
        minP: Float,
        repeatPenalty: Float,
        maxTokens: Int,
        callback: TokenCallback,
    ): Int {
        if (!loaded) return STATUS_NOT_COMPILED
        return nativeGenerateTextStream(
            prompt,
            imagePath,
            temperature,
            topP,
            topK,
            minP,
            repeatPenalty,
            maxTokens,
            callback,
        )
    }

    fun benchmarkTextModel(prefillTokens: Int = 64, decodeTokens: Int = 32): NativeBenchmarkResult {
        if (!loaded) {
            return NativeBenchmarkResult(STATUS_NOT_COMPILED, 0.0, 0.0, 0.0, 0L)
        }
        val raw = nativeBenchmarkTextModel(prefillTokens, decodeTokens)
            ?: return NativeBenchmarkResult(STATUS_LOAD_FAILED, 0.0, 0.0, 0.0, 0L)
        return NativeBenchmarkResult(
            statusCode = raw[0].toInt(),
            prefillTokensPerSec = raw[1],
            decodeTokensPerSec = raw[2],
            ttftMs = raw[3],
            peakRssBytes = raw[4].toLong(),
        )
    }

    fun loadImageModel(
        modelPath: String,
        nThreads: Int,
        useMmap: Boolean,
        usableBudgetBytes: Long,
    ): Int {
        if (!loaded) return STATUS_NOT_COMPILED
        return nativeLoadImageModel(modelPath, nThreads, useMmap, usableBudgetBytes)
    }

    fun generateImage(
        prompt: String,
        negativePrompt: String,
        width: Int,
        height: Int,
        steps: Int,
        cfgScale: Float,
        seed: Long,
        vaeTiling: Boolean,
        clipOnCpu: Boolean,
        outputPath: String,
        callback: ProgressCallback,
    ): Int {
        if (!loaded) return STATUS_NOT_COMPILED
        return nativeGenerateImage(
            prompt,
            negativePrompt,
            width,
            height,
            steps,
            cfgScale,
            seed,
            vaeTiling,
            clipOnCpu,
            outputPath,
            callback,
        )
    }

    fun loadVideoModel(
        modelPath: String,
        nThreads: Int,
        useMmap: Boolean,
        usableBudgetBytes: Long,
        deviceTier: Int,
    ): Int {
        if (!loaded) return STATUS_NOT_COMPILED
        return nativeLoadVideoModel(modelPath, nThreads, useMmap, usableBudgetBytes, deviceTier)
    }

    fun generateVideo(
        prompt: String,
        inputImagePath: String,
        width: Int,
        height: Int,
        frameCount: Int,
        fps: Int,
        deviceTier: Int,
        outputPath: String,
        callback: ProgressCallback,
    ): Int {
        if (!loaded) return STATUS_NOT_COMPILED
        return nativeGenerateVideo(
            prompt,
            inputImagePath,
            width,
            height,
            frameCount,
            fps,
            deviceTier,
            outputPath,
            callback,
        )
    }

    fun cancelActive() {
        if (loaded) runCatching { nativeCancelActive() }
    }

    fun unloadHeavy() {
        if (loaded) runCatching { nativeUnloadHeavy() }
    }

    fun unloadAll() {
        if (loaded) runCatching { nativeUnloadAll() }
    }

    private external fun nativeGetBackendMask(): Int
    private external fun nativeReadAvailableRamBytes(): Long
    private external fun nativeReadProcessRssBytes(): Long
    private external fun nativeLoadTextModel(
        modelPath: String,
        nCtx: Int,
        nBatch: Int,
        nThreads: Int,
        nThreadsBatch: Int,
        nGpuLayers: Int,
        kvCacheType: Int,
        useMmap: Boolean,
        usableBudgetBytes: Long,
    ): Int

    private external fun nativeGenerateTextStream(
        prompt: String,
        imagePath: String,
        temperature: Float,
        topP: Float,
        topK: Int,
        minP: Float,
        repeatPenalty: Float,
        maxTokens: Int,
        callback: TokenCallback,
    ): Int

    private external fun nativeLoadImageModel(
        modelPath: String,
        nThreads: Int,
        useMmap: Boolean,
        usableBudgetBytes: Long,
    ): Int

    private external fun nativeGenerateImage(
        prompt: String,
        negativePrompt: String,
        width: Int,
        height: Int,
        steps: Int,
        cfgScale: Float,
        seed: Long,
        vaeTiling: Boolean,
        clipOnCpu: Boolean,
        outputPath: String,
        callback: ProgressCallback,
    ): Int

    private external fun nativeLoadVideoModel(
        modelPath: String,
        nThreads: Int,
        useMmap: Boolean,
        usableBudgetBytes: Long,
        deviceTier: Int,
    ): Int

    private external fun nativeGenerateVideo(
        prompt: String,
        inputImagePath: String,
        width: Int,
        height: Int,
        frameCount: Int,
        fps: Int,
        deviceTier: Int,
        outputPath: String,
        callback: ProgressCallback,
    ): Int

    private external fun nativeBenchmarkTextModel(prefillTokens: Int, decodeTokens: Int): DoubleArray?
    private external fun nativeCancelActive()
    private external fun nativeUnloadHeavy()
    private external fun nativeUnloadAll()
}
