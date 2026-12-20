package com.example.core.nativebridge

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.example.data.hub.GgufHeaderParser
import com.example.data.hub.GgufPreflightReport
import com.example.domain.model.ChatTemplateFormat
import com.example.domain.model.EnginePreference
import com.example.domain.model.GgufMetadata
import com.example.domain.model.GgufModelRole
import com.example.domain.model.ResolvedEngine
import org.nehuatl.llamacpp.LlamaContext
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

/**
 * Callback invoked by the active offline llama.cpp backend during streaming generation.
 */
interface LlamaStreamCallback {
    fun onToken(token: String)
    fun onComplete()
    fun onError(message: String)
}

data class LlamaMetrics(
    val rssBytes: Long = 0L,
    val activeThreads: Int = 0,
    val ttftMs: Double = 0.0,
    val decodeTokensPerSec: Double = 0.0,
    val lastTokenCount: Int = 0,
    val activeCtx: Int = 0,
    val activeBackend: String = "CPU",
    val activeEngine: ResolvedEngine? = null,
) {
    val rssMb: Int get() = (rssBytes / (1024L * 1024L)).toInt()
}

data class MemoryPreflightResult(
    val allowed: Boolean,
    val warning: String? = null,
    val freeRamBytes: Long = 0L,
    val totalRamBytes: Long = 0L,
    val modelBytes: Long = 0L,
    val recommendedCtx: Int = 2048,
    val ramGuide: String = "",
)

/**
 * Multi-Engine (Dual-Backend) offline GGUF inference facade.
 *
 * Coordinates up to three symbol-isolated native runtimes inside the same APK:
 * 1. **Latest Engine** (`libllama_latest.so` via [LlamaLatestBridge]) — newest `llama.cpp` master
 *    for modern architectures (`qwen4exp`, `qwen3*`, `gemma4`, `llama4`, MTP tensors, newer quants).
 * 2. **Legacy Engine** (`libllama_legacy.so` via [LlamaLegacyBridge]) — pinned stable release
 *    for older GGUF v1/v2 or deprecated architectures.
 * 3. **Bundled Engine** (`librnllama*.so` via `io.github.ljcamargo:llamacpp-kotlin:0.5.3`) —
 *    precompiled universal fallback when custom `.so` binaries are not compiled in this APK.
 *
 * Uses [EngineRouter] to route automatically by GGUF header metadata (or manual user override)
 * and automatically retries with the alternate engine + `use_mmap = false` / `n_ctx <= 2048`
 * fallback before surfacing the exact native `llama.cpp` error message.
 */
object LlamaEngine {
    private const val TAG = "LlamaEngine"
    private const val GGUF_MAGIC_LE = 0x46554747 // "GGUF" little-endian

    const val STATUS_OK = 0
    const val STATUS_NOT_LOADED = -1
    const val STATUS_INVALID_ARG = -2
    const val STATUS_OUT_OF_MEMORY = -3
    const val STATUS_FILE_NOT_FOUND = -4
    const val STATUS_LOAD_FAILED = -5
    const val STATUS_INFERENCE_FAILED = -6
    const val STATUS_CANCELLED = -7
    const val STATUS_UNSUPPORTED_MODEL = -8

    val supportedAbis: String = runCatching {
        Build.SUPPORTED_ABIS?.joinToString(", ").orEmpty().ifBlank { "unknown" }
    }.getOrDefault("jvm")

    val hasLatestEngine: Boolean = runCatching { LlamaLatestBridge.isLoaded }.getOrDefault(false)
    val hasLegacyEngine: Boolean = runCatching { LlamaLegacyBridge.isLoaded }.getOrDefault(false)
    val hasBundledEngine: Boolean
    val isLibraryLoaded: Boolean
    val engineLabel: String
    val loadErrorTrace: String?

    private val loadLock = Any()
    private val contextIdSeq = AtomicInteger(1)

    @Volatile
    private var activeEngine: ResolvedEngine? = null
    @Volatile
    private var activeRouteReason: String = ""
    @Volatile
    private var activeBundledContext: LlamaContext? = null
    @Volatile
    private var stopRequested = AtomicBoolean(false)
    @Volatile
    private var activeBackendLabel: String = "CPU"
    @Volatile
    private var activeThreadsCount: Int = 0
    @Volatile
    private var activeCtxSize: Int = 0
    @Volatile
    private var lastTtftMs: Double = 0.0
    @Volatile
    private var lastDecodeTps: Double = 0.0
    @Volatile
    private var lastTokenCountVal: Int = 0
    @Volatile
    private var lastLoadError: String? = null
    @Volatile
    private var activeModelArch: String = ""
    @Volatile
    private var activeMetadata: GgufMetadata? = null

    val DEFAULT_STOP_SEQUENCES: List<String> = listOf(
        "<|im_end|>",
        "<|eot_id|>",
        "<end_of_turn>",
        "<|end|>",
        "</s>",
        "<|endoftext|>",
    )

    @Volatile
    private var activeStopSequences: List<String> = DEFAULT_STOP_SEQUENCES
    @Volatile
    private var flashAttentionActive: Boolean = false
    @Volatile
    private var activeIsEmbedding: Boolean = false
    @Volatile
    private var activeHasVisionProjector: Boolean = false
    @Volatile
    private var activeModelRole: GgufModelRole = GgufModelRole.TEXT_LLM

    fun getActiveMetadata(): GgufMetadata? = activeMetadata
    fun getActiveStopSequences(): List<String> = activeStopSequences
    fun isFlashAttentionActive(): Boolean = flashAttentionActive
    fun getActiveEngine(): ResolvedEngine? = activeEngine
    fun getActiveRouteReason(): String = activeRouteReason
    fun isActiveModelEmbedding(): Boolean = activeIsEmbedding
    fun isActiveVisionProjectorLoaded(): Boolean = activeHasVisionProjector
    fun getActiveModelRole(): GgufModelRole = activeModelRole

    private val pageSizeBytes: Long = runCatching {
        android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
    }.getOrDefault(4096L)

    init {
        var bundledOk = false
        var errTrace: String? = null

        val deviceHeader = runCatching {
            "Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})\nSupported ABIs: $supportedAbis"
        }.getOrDefault("Device: JVM host\nSupported ABIs: $supportedAbis")

        try {
            val companion = LlamaContext.Companion
            if (companion != null) {
                bundledOk = true
                runCatching { Log.i(TAG, "Loaded bundled llama.cpp 0.5.3 runtime ($supportedAbis)") }
            }
        } catch (ule: UnsatisfiedLinkError) {
            errTrace = buildDiagnostic(deviceHeader, "UnsatisfiedLinkError", ule)
            runCatching { Log.e(TAG, "Failed to load bundled llama.cpp ($supportedAbis)", ule) }
        } catch (eie: ExceptionInInitializerError) {
            val root = eie.cause ?: eie
            errTrace = buildDiagnostic(deviceHeader, root.javaClass.simpleName, root)
            runCatching { Log.e(TAG, "Failed to initialize bundled llama.cpp ($supportedAbis)", root) }
        } catch (t: Throwable) {
            errTrace = buildDiagnostic(deviceHeader, t.javaClass.name, t)
            runCatching { Log.e(TAG, "Unexpected error loading bundled llama.cpp", t) }
        }

        hasBundledEngine = bundledOk
        isLibraryLoaded = hasLatestEngine || hasLegacyEngine || hasBundledEngine
        engineLabel = buildList {
            if (hasLatestEngine) add("Latest")
            if (hasLegacyEngine) add("Legacy")
            if (hasBundledEngine) add("Bundled 0.5.3")
        }.joinToString(" + ").ifBlank { "Unavailable" }
        loadErrorTrace = if (isLibraryLoaded) null else errTrace
    }

    private fun buildDiagnostic(header: String, kind: String, error: Throwable): String = buildString {
        appendLine(header)
        appendLine("$kind: ${error.message}")
        val is32BitOnly = supportedAbis.contains("armeabi-v7a") && !supportedAbis.contains("arm64-v8a")
        if (is32BitOnly) {
            appendLine()
            appendLine("Hardware Notice: This device is 32-bit (armeabi-v7a). Use tiny 0.5B–1B quantized GGUF models.")
        }
        appendLine()
        appendLine(error.stackTraceToString())
    }

    fun getLastLoadError(): String? = lastLoadError

    fun getRecentLogBuffer(): String = buildString {
        if (hasLatestEngine) {
            val ring = LlamaLatestBridge.getLogRingBuffer()
            if (ring.isNotBlank()) {
                appendLine("[Native llama_log_set ring]")
                appendLine(ring.trim())
            }
        }
        val logcat = captureRecentLlamaLogcatError()
        if (!logcat.isNullOrBlank()) {
            appendLine("[Process Logcat llama]")
            appendLine(logcat.trim())
        }
    }.trim()

    fun computeEmbedding(text: String): FloatArray? {
        if (!isLibraryLoaded || !activeIsEmbedding || text.isBlank()) return null
        if (activeEngine == ResolvedEngine.LATEST) {
            return LlamaLatestBridge.computeEmbedding(text)
        }
        return null
    }

    fun verifyGgufMagic(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 16L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val b0 = raf.read()
                val b1 = raf.read()
                val b2 = raf.read()
                val b3 = raf.read()
                if (b0 < 0 || b1 < 0 || b2 < 0 || b3 < 0) return@use false
                val magic = (b0 and 0xFF) or
                    ((b1 and 0xFF) shl 8) or
                    ((b2 and 0xFF) shl 16) or
                    ((b3 and 0xFF) shl 24)
                magic == GGUF_MAGIC_LE
            }
        }.getOrDefault(false)
    }

    fun optimalThreads(): Int {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        return min(6, max(2, cores / 2))
    }

    fun optimalThreads(
        profile: com.example.domain.model.HardwareProfile,
        powerMode: com.example.domain.model.PowerMode,
        configuredThreads: Int = 0,
    ): Int {
        val (decodeThreads, prefillThreads) = com.example.core.hardware.RamBudgetCalculator.computeThreadPolicy(profile, powerMode)
        if (configuredThreads in 1..8) {
            val thermalFactor = when (profile.thermalLevel) {
                com.example.domain.model.ThermalLevel.NOMINAL -> 1.0f
                com.example.domain.model.ThermalLevel.MODERATE -> 0.85f
                com.example.domain.model.ThermalLevel.SEVERE -> 0.65f
                com.example.domain.model.ThermalLevel.CRITICAL -> 0.50f
            }
            return (configuredThreads * thermalFactor).toInt().coerceIn(1, 8)
        }
        val autoTarget = when (powerMode) {
            com.example.domain.model.PowerMode.TURBO -> prefillThreads
            com.example.domain.model.PowerMode.BALANCED -> max(decodeThreads, min(prefillThreads, profile.perfCores + 2))
            com.example.domain.model.PowerMode.BATTERY_SAVER -> decodeThreads
        }
        return autoTarget.coerceIn(1, 8)
    }

    fun recommendedMaxCtx(totalRamBytes: Long, freeRamBytes: Long = 0L): Int {
        val gib = 1024L * 1024L * 1024L
        return when {
            totalRamBytes >= 10L * gib -> 4096
            totalRamBytes >= 5.5 * gib && freeRamBytes >= (3.2 * gib).toLong() -> 4096
            else -> 2048
        }
    }

    fun ramRecommendationLabel(totalRamBytes: Long): String {
        val gib = totalRamBytes / (1024.0 * 1024.0 * 1024.0)
        return when {
            gib >= 11.0 -> "12 GB+ RAM: up to 3.8B–4B Q4_K_M (max 4096 ctx)"
            gib >= 5.5 -> "6–8 GB RAM: up to 3B Q4_K_M (max 2048 ctx)"
            else -> "4 GB RAM: stick to 0.5B–1.5B Q4_K_M/Q2_K (max 2048 ctx)"
        }
    }

    fun checkMemoryPreflight(context: Context, modelBytes: Long): MemoryPreflightResult {
        val memInfo = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        }.getOrNull() ?: return MemoryPreflightResult(allowed = true, modelBytes = modelBytes)

        val free = memInfo.availMem
        val total = memInfo.totalMem
        val maxSafeBytes = (free * 0.60).toLong()
        val recCtx = recommendedMaxCtx(total, free)
        val guide = ramRecommendationLabel(total)
        val modelMb = modelBytes / (1024L * 1024L)
        val freeMb = free / (1024L * 1024L)
        val safeMb = maxSafeBytes / (1024L * 1024L)

        return if (free > 0L && modelBytes > maxSafeBytes) {
            MemoryPreflightResult(
                allowed = false,
                warning = "Model ($modelMb MB) exceeds 60% of free RAM ($safeMb MB safe / $freeMb MB free). Close background apps or pick a smaller quant (e.g., Qwen2.5-0.5B Q4_K_M ~398 MB). $guide",
                freeRamBytes = free,
                totalRamBytes = total,
                modelBytes = modelBytes,
                recommendedCtx = recCtx,
                ramGuide = guide,
            )
        } else {
            val warn = if (free > 0L && modelBytes > (free * 0.45).toLong()) {
                "Tight RAM ($modelMb MB model vs $freeMb MB free). Context capped at $recCtx tokens. $guide"
            } else {
                null
            }
            MemoryPreflightResult(
                allowed = true,
                warning = warn,
                freeRamBytes = free,
                totalRamBytes = total,
                modelBytes = modelBytes,
                recommendedCtx = recCtx,
                ramGuide = guide,
            )
        }
    }

    /**
     * Loads a GGUF model through the automatic Dual-Engine Router with:
     * 1. Pre-load GGUF header + tensor compatibility inspection.
     * 2. Smart routing (or manual [enginePreference] override) across Latest / Legacy / Bundled.
     * 3. Automatic retry with `use_mmap = false` and `n_ctx <= 2048` on failure (optimized for 6 GB RAM phones).
     * 4. Automatic fallback to the alternate engine before reporting the exact native log error.
     */
    fun initModel(
        modelPath: String,
        nCtx: Int = 2048,
        nThreads: Int = optimalThreads(),
        nBatch: Int = 256,
        nGpuLayers: Int = 0,
        useMmap: Boolean = true,
        useVulkanGpu: Boolean = false,
        flashAttn: Boolean = false,
        enginePreference: EnginePreference = EnginePreference.AUTO,
        mmprojPath: String? = null,
        expectedSizeBytes: Long = 0L,
    ): Int {
        if (!isLibraryLoaded) return STATUS_NOT_LOADED
        val f = File(modelPath)
        if (!verifyGgufMagic(f)) {
            lastLoadError = "File is not a valid GGUF model (missing GGUF magic header). Non-GGUF models (ONNX, TFLite, Safetensors) must be routed to their respective engine runtimes."
            return STATUS_UNSUPPORTED_MODEL
        }

        // Universal GGUF Pre-Flight Metadata Parser (Smart Route) BEFORE calling native code.
        val preflight: GgufPreflightReport = GgufHeaderParser.inspectForSmartRoute(
            file = f,
            expectedSizeBytes = expectedSizeBytes,
            validateTensors = true,
        )
        if (!preflight.canLoadWithLlama) {
            val slotHint = com.example.core.engines.ModelSlotRouter.classifyFilePath(f)
            lastLoadError = buildString {
                if (slotHint.autoRerouted) {
                    appendLine("${slotHint.diagnosticTitle} (${slotHint.targetSlot.label} · ${slotHint.targetEngineLabel})")
                    appendLine(slotHint.diagnosticMessage)
                } else {
                    appendLine(preflight.userMessage)
                }
                val action = slotHint.recommendedAction ?: preflight.suggestedAction
                action?.let { append("Fix: $it") }
            }.trim()
            runCatching { Log.w(TAG, "Smart Route blocked llama.cpp load (${preflight.role} -> ${slotHint.targetSlot}): $lastLoadError") }
            return if (preflight.role == GgufModelRole.CORRUPTED_OR_INCOMPLETE) {
                STATUS_FILE_NOT_FOUND
            } else {
                STATUS_UNSUPPORTED_MODEL
            }
        }

        val parsedMeta = preflight.metadata
        val headerSummary = parsedMeta?.let {
            com.example.domain.model.GgufHeaderSummary(
                version = it.version,
                tensorCount = it.tensorCount,
                kvCount = it.kvCount,
                architecture = it.architecture,
                fileTypeLabel = it.fileTypeLabel,
                quantizationVersion = it.quantizationVersion,
                generalType = it.generalType,
                expertCount = it.expertCount,
                poolingType = it.poolingType,
                hasVisionEncoder = it.hasVisionEncoder,
                hasAudioEncoder = it.hasAudioEncoder,
                fileName = f.name,
            )
        }
        val tensorCompat = preflight.tensorCompat

        val modelMaxCtx = parsedMeta?.contextLength?.takeIf { it in 512..131072 } ?: 4096
        // Conservative context cap for MoE and embedding models on mobile RAM.
        val roleCtxCap = when (preflight.role) {
            GgufModelRole.MOE_LLM -> min(2048, modelMaxCtx)
            GgufModelRole.EMBEDDING -> min(1024, modelMaxCtx)
            else -> min(4096, modelMaxCtx)
        }
        val cappedCtx = nCtx.coerceIn(512, roleCtxCap)
        val cappedThreads = nThreads.coerceIn(1, 8)
        val cappedBatch = nBatch.coerceIn(64, min(1024, cappedCtx))
        val cappedGpuLayers = if (useVulkanGpu) nGpuLayers.coerceIn(0, 99) else 0
        val derivedStops = parsedMeta?.stopSequences?.takeIf { it.isNotEmpty() } ?: DEFAULT_STOP_SEQUENCES
        if (!mmprojPath.isNullOrBlank()) {
            val mf = File(mmprojPath)
            if (!mf.exists() || !mf.isFile || !verifyGgufMagic(mf)) {
                lastLoadError = "Companion vision projector (${mf.name}) is missing or fails GGUF header verification. Re-download the mmproj GGUF file before loading this VLM."
                return STATUS_FILE_NOT_FOUND
            }
        }
        val validMmprojPath = mmprojPath?.takeIf { p ->
            p.isNotBlank() && File(p).let { mf -> mf.exists() && mf.isFile && verifyGgufMagic(mf) }
        }
        lastLoadError = null

        val route = EngineRouter.route(
            header = headerSummary,
            compat = tensorCompat,
            preference = enginePreference,
            latestAvailable = hasLatestEngine,
            legacyAvailable = hasLegacyEngine,
            bundledAvailable = hasBundledEngine,
        )
        activeRouteReason = "${route.reason} | ${preflight.userMessage}"
        runCatching { Log.i(TAG, "Smart Route: role=${preflight.role}, engine=${route.preferred}, mmproj=${validMmprojPath != null}, embed=${preflight.isEmbedding}") }

        synchronized(loadLock) {
            stopRequested.set(true)
            releaseAllLocked()
            stopRequested.set(false)

            val attemptOrder = listOfNotNull(route.preferred, route.fallback).distinct()
            val errorLines = mutableListOf<String>()
            var lastStatus = STATUS_LOAD_FAILED

            for ((idx, engine) in attemptOrder.withIndex()) {
                val isFallbackAttempt = idx > 0
                val result = when (engine) {
                    ResolvedEngine.LATEST -> tryInitIsolatedNative(
                        engine = engine,
                        file = f,
                        mmprojPath = validMmprojPath,
                        isEmbedding = preflight.isEmbedding,
                        role = preflight.role,
                        nCtx = cappedCtx,
                        nThreads = cappedThreads,
                        useMmap = useMmap,
                        useVulkanGpu = useVulkanGpu,
                        flashAttn = flashAttn,
                        parsedMeta = parsedMeta,
                        derivedStops = derivedStops,
                        isFallback = isFallbackAttempt,
                    )
                    ResolvedEngine.LEGACY -> tryInitIsolatedNative(
                        engine = engine,
                        file = f,
                        mmprojPath = null,
                        isEmbedding = preflight.isEmbedding,
                        role = preflight.role,
                        nCtx = cappedCtx,
                        nThreads = cappedThreads,
                        useMmap = useMmap,
                        useVulkanGpu = false,
                        flashAttn = false,
                        parsedMeta = parsedMeta,
                        derivedStops = derivedStops,
                        isFallback = isFallbackAttempt,
                    )
                    ResolvedEngine.BUNDLED_LEGACY -> tryInitBundled(
                        file = f,
                        mmprojPath = validMmprojPath,
                        isEmbedding = preflight.isEmbedding,
                        role = preflight.role,
                        nCtx = cappedCtx,
                        nBatch = cappedBatch,
                        nThreads = cappedThreads,
                        nGpuLayers = cappedGpuLayers,
                        useMmap = useMmap,
                        useVulkanGpu = useVulkanGpu,
                        parsedMeta = parsedMeta,
                        tensorCompat = tensorCompat,
                        derivedStops = derivedStops,
                        isFallback = isFallbackAttempt,
                    )
                }

                if (result.first == STATUS_OK) {
                    if (isFallbackAttempt) {
                        activeRouteReason = "${route.reason} (recovered via ${engine.shortLabel} fallback)"
                    }
                    return STATUS_OK
                }

                lastStatus = result.first
                if (!result.second.isNullOrBlank()) {
                    errorLines.add("[${engine.shortLabel}] ${result.second}")
                }
                if (result.first == STATUS_OUT_OF_MEMORY) {
                    break
                }
            }

            lastLoadError = buildString {
                appendLine(route.reason)
                if (errorLines.isNotEmpty()) {
                    append(errorLines.joinToString("\n\n"))
                } else {
                    append("All available inference engines failed to load ${f.name}.")
                }
            }.trim()
            return lastStatus
        }
    }

    private fun tryInitIsolatedNative(
        engine: ResolvedEngine,
        file: File,
        mmprojPath: String?,
        isEmbedding: Boolean,
        role: GgufModelRole,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        useVulkanGpu: Boolean,
        flashAttn: Boolean,
        parsedMeta: GgufMetadata?,
        derivedStops: List<String>,
        isFallback: Boolean,
    ): Pair<Int, String?> {
        val status = if (engine == ResolvedEngine.LATEST) {
            LlamaLatestBridge.initModelSmart(
                modelPath = file.absolutePath,
                mmprojPath = mmprojPath,
                nCtx = nCtx,
                nThreads = nThreads,
                useMmap = useMmap,
                useVulkanGpu = useVulkanGpu,
                isEmbedding = isEmbedding,
            )
        } else {
            LlamaLegacyBridge.initModel(file.absolutePath, nCtx, nThreads, useMmap, false)
        }
        if (status == STATUS_OK) {
            val rawBackend = if (engine == ResolvedEngine.LATEST) {
                LlamaLatestBridge.getActiveBackend()
            } else {
                LlamaLegacyBridge.getActiveBackend()
            }
            activeEngine = engine
            activeCtxSize = nCtx
            activeThreadsCount = nThreads
            activeMetadata = parsedMeta
            activeModelArch = parsedMeta?.architecture?.lowercase().orEmpty()
            activeStopSequences = derivedStops
            activeIsEmbedding = isEmbedding
            activeModelRole = role
            activeHasVisionProjector = engine == ResolvedEngine.LATEST && LlamaLatestBridge.hasVisionProjectorLoaded()
            flashAttentionActive = flashAttn && engine == ResolvedEngine.LATEST && !isEmbedding
            activeBackendLabel = if (isFallback) "$rawBackend [fallback]" else rawBackend
            return STATUS_OK to null
        }

        val nativeErr = (if (engine == ResolvedEngine.LATEST) {
            LlamaLatestBridge.getLastError()
        } else {
            LlamaLegacyBridge.getLastError()
        }).ifBlank { "Native init failed with status $status" }
        return status to nativeErr
    }

    private fun tryInitBundled(
        file: File,
        mmprojPath: String?,
        isEmbedding: Boolean,
        role: GgufModelRole,
        nCtx: Int,
        nBatch: Int,
        nThreads: Int,
        nGpuLayers: Int,
        useMmap: Boolean,
        useVulkanGpu: Boolean,
        parsedMeta: GgufMetadata?,
        tensorCompat: com.example.data.hub.GgufTensorCompatibility?,
        derivedStops: List<String>,
        isFallback: Boolean,
    ): Pair<Int, String?> {
        if (tensorCompat != null && !tensorCompat.isCompatible) {
            return STATUS_UNSUPPORTED_MODEL to (tensorCompat.reason ?: "Unsupported tensor format for bundled llama.cpp 0.5.3.")
        }

        val requestedGpuLayers = if (useVulkanGpu && nGpuLayers > 0) nGpuLayers.coerceIn(1, 99) else 0
        // Multi-tier safe loading: GPU (if opt-in) -> mmap CPU -> no-mmap <= 1024 -> ultra-safe (512 ctx, 2T)
        data class BundledAttempt(val mmap: Boolean, val ctx: Int, val threads: Int, val gpuLayers: Int, val batch: Int)
        val attempts = buildList {
            if (requestedGpuLayers > 0) {
                add(BundledAttempt(useMmap, nCtx, nThreads, requestedGpuLayers, nBatch))
            }
            add(BundledAttempt(useMmap, nCtx, nThreads, 0, nBatch))
            if (useMmap || nCtx > 1024) {
                add(BundledAttempt(false, min(nCtx, 1024), nThreads, 0, min(256, min(nCtx, 1024))))
            }
            add(BundledAttempt(false, 512, min(2, nThreads).coerceAtLeast(1), 0, 128))
        }.distinct()

        var lastNativeError: String? = null
        for ((tryMmap, tryCtx, tryThreads, tryGpuLayers, tryBatchPref) in attempts) {
            var pfd: ParcelFileDescriptor? = null
            var detached = false
            var mmprojPfd: ParcelFileDescriptor? = null
            var mmprojDetached = false
            try {
                pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val modelFd = pfd.detachFd()
                detached = true

                val mmprojFd = if (!mmprojPath.isNullOrBlank() && !isEmbedding) {
                    runCatching {
                        mmprojPfd = ParcelFileDescriptor.open(File(mmprojPath), ParcelFileDescriptor.MODE_READ_ONLY)
                        mmprojDetached = true
                        mmprojPfd!!.detachFd()
                    }.getOrDefault(-1)
                } else -1

                val tryBatch = tryBatchPref.coerceIn(64, min(1024, tryCtx))
                val params = mapOf<String, Any>(
                    "model" to Uri.fromFile(file).toString(),
                    "model_fd" to modelFd,
                    "embedding" to isEmbedding,
                    "n_ctx" to tryCtx,
                    "n_batch" to tryBatch,
                    "n_threads" to tryThreads,
                    "n_gpu_layers" to tryGpuLayers,
                    "use_mlock" to false,
                    "use_mmap" to tryMmap,
                    "vocab_only" to false,
                    "lora" to "",
                    "lora_scaled" to 1.0,
                    "rope_freq_base" to 0.0,
                    "rope_freq_scale" to 0.0,
                    "mmproj_fd" to mmprojFd,
                    "image_fds" to emptyList<Int>(),
                )
                val ctx = LlamaContext(contextIdSeq.getAndIncrement(), params)
                if (ctx.context == 0L) {
                    runCatching { ctx.release() }
                    val logcatErr = captureRecentLlamaLogcatError()
                    val routeHint = com.example.core.engines.ModelSlotRouter.classifyFilePath(file)
                    val archName = parsedMeta?.architecture?.takeIf { it.isNotBlank() && it != "unknown" }
                    throw IllegalStateException(
                        logcatErr ?: buildString {
                            append("Bundled llama.cpp 0.5.3 could not initialize ${file.name}")
                            if (archName != null) append(" (arch=$archName, GGUF v${parsedMeta.version})")
                            append(" [mmap=$tryMmap, ctx=$tryCtx, T=$tryThreads, batch=$tryBatch, gpu=$tryGpuLayers]. ")
                            if (routeHint.autoRerouted) {
                                append(routeHint.diagnosticMessage)
                            } else {
                                append("If this is a newer architecture (e.g. lfm3, qwen3.5, gemma3/4), use Standard GGUF Q4_K_M or Unified NDK build.")
                            }
                        },
                    )
                }
                activeBundledContext = ctx
                activeEngine = ResolvedEngine.BUNDLED_LEGACY
                activeCtxSize = tryCtx
                activeThreadsCount = tryThreads
                activeMetadata = parsedMeta
                activeStopSequences = derivedStops
                activeIsEmbedding = isEmbedding
                activeModelRole = role
                activeHasVisionProjector = mmprojFd >= 0
                flashAttentionActive = false
                activeBackendLabel = buildString {
                    append(if (isEmbedding) "Bundled CPU (Embed)" else if (tryGpuLayers > 0) "Bundled GPU+CPU (${tryGpuLayers}L)" else "Bundled CPU")
                    if (mmprojFd >= 0) append(" + Vision")
                    if (!tryMmap && useMmap) append(" (no-mmap/$tryCtx)")
                    if (isFallback) append(" [fallback]")
                    if (requestedGpuLayers > 0 && tryGpuLayers == 0) append(" [GPU→CPU]")
                }
                activeModelArch = parsedMeta?.architecture?.takeIf { it.isNotBlank() && it != "unknown" }?.lowercase()
                    ?: runCatching {
                        val details = ctx.modelDetails
                        (details["desc"] ?: details["arch"] ?: "").toString().lowercase()
                    }.getOrDefault("")
                return STATUS_OK to null
            } catch (oom: OutOfMemoryError) {
                if (!detached) runCatching { pfd?.close() }
                if (!mmprojDetached) runCatching { mmprojPfd?.close() }
                return STATUS_OUT_OF_MEMORY to "OutOfMemoryError loading ${file.name}: ${oom.message}"
            } catch (t: Throwable) {
                if (!detached) runCatching { pfd?.close() }
                if (!mmprojDetached) runCatching { mmprojPfd?.close() }
                lastNativeError = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                runCatching { Log.w(TAG, "Bundled load failed (use_mmap=$tryMmap, n_ctx=$tryCtx, T=$tryThreads, embed=$isEmbedding): $lastNativeError") }
            }
        }
        return STATUS_LOAD_FAILED to (lastNativeError ?: "Bundled llama.cpp failed to load ${file.name}.")
    }

    /**
     * Reads this app's OWN PID logcat buffer (zero extra Android permissions required) to surface
     * the exact native `E/llama` failure line instead of a generic error message.
     */
    private fun captureRecentLlamaLogcatError(): String? = runCatching {
        val pid = android.os.Process.myPid()
        val proc = ProcessBuilder("logcat", "-d", "-t", "80", "--pid=$pid", "-s", "llama:W", "RNLlama:E", "*:S")
            .redirectErrorStream(true)
            .start()
        val lines = proc.inputStream.bufferedReader().readLines()
        proc.waitFor()
        val relevant = lines.filter { line ->
            ("invalid ggml type" in line) ||
                ("failed to read tensor info" in line) ||
                ("error loading model" in line) ||
                ("unknown model architecture" in line) ||
                ("failed to load model" in line) ||
                ("out of memory" in line.lowercase())
        }.filterNot { "invalid magic characters" in it }
        relevant.takeLast(3).joinToString("\n").takeIf { it.isNotBlank() }
    }.getOrNull()

    fun getActiveBackend(): String {
        if (!isLibraryLoaded) return "Unavailable"
        return when (activeEngine) {
            ResolvedEngine.LATEST -> LlamaLatestBridge.getActiveBackend()
            ResolvedEngine.LEGACY -> LlamaLegacyBridge.getActiveBackend()
            ResolvedEngine.BUNDLED_LEGACY, null -> activeBackendLabel
        }
    }

    fun generateStream(
        prompt: String,
        systemPrompt: String,
        temperature: Float,
        topP: Float,
        maxTokens: Int,
        history: List<Pair<String, String>> = emptyList(),
        repeatPenalty: Float = 1.1f,
        topK: Int = 40,
        minP: Float = 0.05f,
        chatTemplateOverride: ChatTemplateFormat = ChatTemplateFormat.AUTO,
        customStopSequences: List<String> = emptyList(),
        imagePaths: List<String> = emptyList(),
        callback: LlamaStreamCallback,
    ) {
        if (!isLibraryLoaded) {
            callback.onError(loadErrorTrace ?: "Offline llama.cpp engine is not loaded in this APK.")
            return
        }
        if (activeIsEmbedding) {
            callback.onError("The active model is an Embedding/Reranker model. Chat completion is disabled for embedding models.")
            return
        }
        when (activeEngine) {
            ResolvedEngine.LATEST -> {
                LlamaLatestBridge.generateStream(prompt, systemPrompt, temperature, topP, maxTokens, callback)
                return
            }
            ResolvedEngine.LEGACY -> {
                LlamaLegacyBridge.generateStream(prompt, systemPrompt, temperature, topP, maxTokens, callback)
                return
            }
            ResolvedEngine.BUNDLED_LEGACY, null -> Unit
        }

        val ctx = activeBundledContext
        if (ctx == null) {
            callback.onError("No GGUF model is loaded in memory yet. Select a model in Vault first.")
            return
        }

        stopRequested.set(false)
        val tStartNs = System.nanoTime()
        val firstTokenNs = AtomicLong(0L)
        val tokenCounter = AtomicInteger(0)
        val prevPriority = runCatching {
            val tid = android.os.Process.myTid()
            val cur = android.os.Process.getThreadPriority(tid)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
            cur
        }.getOrNull()

        val unopenedPfds = mutableListOf<ParcelFileDescriptor>()
        try {
            val detachedImageFds = mutableListOf<Int>()
            if (activeHasVisionProjector && imagePaths.isNotEmpty()) {
                for (path in imagePaths) {
                    val imgFile = File(path)
                    if (imgFile.exists() && imgFile.isFile && imgFile.length() > 0L) {
                        val pfd = ParcelFileDescriptor.open(imgFile, ParcelFileDescriptor.MODE_READ_ONLY)
                        unopenedPfds.add(pfd)
                        detachedImageFds.add(pfd.detachFd())
                        unopenedPfds.remove(pfd)
                    }
                }
            }

            val formattedPrompt = formatChatPrompt(ctx, systemPrompt, history, prompt, chatTemplateOverride)
            val mergedStops = LinkedHashSet<String>().apply {
                addAll(customStopSequences)
                addAll(activeStopSequences)
                addAll(stopSequencesForFormat(chatTemplateOverride))
            }.filter { it.isNotBlank() }.toList()

            ctx.setTokenCallback { token ->
                if (!stopRequested.get() && token.isNotEmpty()) {
                    if (firstTokenNs.get() == 0L) {
                        firstTokenNs.compareAndSet(0L, System.nanoTime())
                        lastTtftMs = (firstTokenNs.get() - tStartNs) / 1_000_000.0
                    }
                    tokenCounter.incrementAndGet()
                    callback.onToken(token)
                }
            }

            val completionParams = buildMap<String, Any> {
                put("prompt", formattedPrompt)
                put("grammar", "")
                put("temperature", temperature.toDouble().coerceIn(0.05, 1.5))
                put("top_p", topP.toDouble().coerceIn(0.1, 1.0))
                put("top_k", topK.coerceIn(1, 100))
                put("min_p", minP.toDouble().coerceIn(0.0, 0.5))
                put("penalty_last_n", 64)
                put("penalty_repeat", repeatPenalty.toDouble().coerceIn(1.0, 1.5))
                put("penalty_freq", 0.0)
                put("penalty_present", 0.0)
                put("penalize_nl", false)
                put("n_predict", maxTokens.coerceIn(1, activeCtxSize.coerceAtLeast(512)))
                put("n_threads", activeThreadsCount.coerceAtLeast(1))
                put("seed", -1)
                put("ignore_eos", false)
                put("stop", mergedStops)
                put("emit_partial_completion", true)
                if (detachedImageFds.isNotEmpty()) {
                    put("image_fds", detachedImageFds)
                }
            }

            val result = ctx.completion(completionParams)
            val err = result["error"] as? String
            if (!err.isNullOrBlank() && !stopRequested.get()) {
                callback.onError(err)
                return
            }

            if (tokenCounter.get() == 0 && !stopRequested.get()) {
                val fallbackText = stripStopTokens((result["text"] as? String).orEmpty(), mergedStops)
                if (fallbackText.isNotEmpty()) {
                    tokenCounter.set(1)
                    callback.onToken(fallbackText)
                }
            }

            val tEndNs = System.nanoTime()
            val decodeStart = if (firstTokenNs.get() > 0L) firstTokenNs.get() else tStartNs
            val decodeSec = ((tEndNs - decodeStart) / 1_000_000_000.0).coerceAtLeast(0.01)
            val totalTokens = tokenCounter.get()
            lastTokenCountVal = totalTokens
            lastDecodeTps = if (totalTokens > 0) totalTokens / decodeSec else 0.0
            callback.onComplete()
        } catch (oom: OutOfMemoryError) {
            callback.onError("Out of memory during generation. Lower context length (n_ctx) or close background apps.")
        } catch (t: Throwable) {
            if (!stopRequested.get()) {
                callback.onError("Offline inference error: ${t.message ?: t.javaClass.simpleName}")
            } else {
                callback.onComplete()
            }
        } finally {
            unopenedPfds.forEach { runCatching { it.close() } }
            runCatching { ctx.setTokenCallback {} }
            if (prevPriority != null) {
                runCatching { android.os.Process.setThreadPriority(prevPriority) }
            }
        }
    }

    fun stripStopTokens(text: String, stops: List<String>): String {
        var result = text
        for (s in stops) {
            if (s.isNotBlank() && result.contains(s)) {
                result = result.substringBefore(s)
            }
        }
        return result
    }

    private fun stopSequencesForFormat(format: ChatTemplateFormat): List<String> = when (format) {
        ChatTemplateFormat.CHATML -> listOf("<|im_end|>", "<|endoftext|>")
        ChatTemplateFormat.LLAMA3 -> listOf("<|eot_id|>", "<|end_of_text|>", "<|start_header_id|>")
        ChatTemplateFormat.GEMMA -> listOf("<end_of_turn>", "<eos>", "<start_of_turn>")
        ChatTemplateFormat.PHI -> listOf("<|end|>", "<|endoftext|>", "<|user|>")
        ChatTemplateFormat.MISTRAL -> listOf("</s>", "[INST]")
        ChatTemplateFormat.AUTO -> emptyList()
    }

    internal fun formatWithTemplate(
        format: ChatTemplateFormat,
        messages: List<Map<String, String>>,
    ): String = buildString {
        when (format) {
            ChatTemplateFormat.GEMMA -> {
                messages.forEach { m ->
                    val role = m["role"] ?: "user"
                    if (role == "system") {
                        append("<start_of_turn>user\n${m["content"]}<end_of_turn>\n")
                        append("<start_of_turn>model\nUnderstood.<end_of_turn>\n")
                    } else {
                        val r = if (role == "assistant") "model" else "user"
                        append("<start_of_turn>$r\n${m["content"]}<end_of_turn>\n")
                    }
                }
                append("<start_of_turn>model\n")
            }
            ChatTemplateFormat.LLAMA3 -> {
                append("<|begin_of_text|>")
                messages.forEach { m ->
                    append("<|start_header_id|>${m["role"]}<|end_header_id|>\n\n${m["content"]}<|eot_id|>")
                }
                append("<|start_header_id|>assistant<|end_header_id|>\n\n")
            }
            ChatTemplateFormat.PHI -> {
                messages.forEach { m ->
                    append("<|${m["role"]}|>\n${m["content"]}<|end|>\n")
                }
                append("<|assistant|>\n")
            }
            ChatTemplateFormat.MISTRAL -> {
                val sys = messages.firstOrNull { it["role"] == "system" }?.get("content").orEmpty()
                var firstUser = true
                messages.filter { it["role"] != "system" }.forEach { m ->
                    if (m["role"] == "assistant") {
                        append("${m["content"]}</s>")
                    } else {
                        val body = if (firstUser && sys.isNotBlank()) "$sys\n\n${m["content"]}" else m["content"].orEmpty()
                        firstUser = false
                        append("[INST] $body [/INST]")
                    }
                }
            }
            ChatTemplateFormat.CHATML, ChatTemplateFormat.AUTO -> {
                messages.forEach { m ->
                    append("<|im_start|>${m["role"]}\n${m["content"]}<|im_end|>\n")
                }
                append("<|im_start|>assistant\n")
            }
        }
    }

    private fun formatChatPrompt(
        ctx: LlamaContext,
        systemPrompt: String,
        history: List<Pair<String, String>>,
        userPrompt: String,
        overrideFormat: ChatTemplateFormat = ChatTemplateFormat.AUTO,
    ): String {
        val messages = buildList<Map<String, String>> {
            if (systemPrompt.isNotBlank()) {
                add(mapOf("role" to "system", "content" to systemPrompt.trim()))
            }
            history.takeLast(8).forEach { (role, content) ->
                if (content.isNotBlank()) {
                    val normalizedRole = if (role == "assistant") "assistant" else "user"
                    add(mapOf("role" to normalizedRole, "content" to content.trim().take(800)))
                }
            }
            add(mapOf("role" to "user", "content" to userPrompt))
        }

        if (overrideFormat != ChatTemplateFormat.AUTO) {
            return formatWithTemplate(overrideFormat, messages)
        }
        val formatted = runCatching { ctx.getFormattedChat(messages, "") }.getOrNull()
        if (!formatted.isNullOrBlank()) return formatted

        val detected = activeMetadata?.let { GgufHeaderParser.templateFormatFromLabel("${it.chatTemplate} ${it.architecture}") }
            ?.takeIf { it != ChatTemplateFormat.AUTO }
            ?: GgufHeaderParser.templateFormatFromLabel(activeModelArch)
        return formatWithTemplate(detected, messages)
    }

    fun stopGeneration() {
        stopRequested.set(true)
        when (activeEngine) {
            ResolvedEngine.LATEST -> LlamaLatestBridge.stopGeneration()
            ResolvedEngine.LEGACY -> LlamaLegacyBridge.stopGeneration()
            ResolvedEngine.BUNDLED_LEGACY, null -> runCatching { activeBundledContext?.stopCompletion() }
        }
    }

    fun unload() {
        stopRequested.set(true)
        synchronized(loadLock) {
            releaseAllLocked()
        }
    }

    private fun releaseAllLocked() {
        if (hasLatestEngine) LlamaLatestBridge.unload()
        if (hasLegacyEngine) LlamaLegacyBridge.unload()
        val ctx = activeBundledContext
        activeBundledContext = null
        if (ctx != null) {
            runCatching { ctx.stopCompletion() }
            runCatching { ctx.release() }
        }
        activeEngine = null
        activeThreadsCount = 0
        activeCtxSize = 0
        activeBackendLabel = "CPU"
        activeModelArch = ""
        activeMetadata = null
        activeStopSequences = DEFAULT_STOP_SEQUENCES
        flashAttentionActive = false
        activeIsEmbedding = false
        activeHasVisionProjector = false
        activeModelRole = GgufModelRole.TEXT_LLM
    }

    fun isModelLoaded(): Boolean = when (activeEngine) {
        ResolvedEngine.LATEST -> LlamaLatestBridge.isModelLoaded()
        ResolvedEngine.LEGACY -> LlamaLegacyBridge.isModelLoaded()
        ResolvedEngine.BUNDLED_LEGACY -> activeBundledContext != null
        null -> false
    }

    private fun readProcessRssBytes(): Long = runCatching {
        val statm = File("/proc/self/statm")
        if (!statm.exists()) return@runCatching 0L
        val parts = statm.readText().trim().split(Regex("\\s+"))
        if (parts.size < 2) return@runCatching 0L
        val rssPages = parts[1].toLongOrNull() ?: return@runCatching 0L
        rssPages * pageSizeBytes
    }.getOrDefault(0L)

    fun getMetrics(): LlamaMetrics {
        if (!isLibraryLoaded) return LlamaMetrics(activeBackend = "Unavailable")
        val eng = activeEngine
        if (eng == ResolvedEngine.LATEST || eng == ResolvedEngine.LEGACY) {
            val arr = if (eng == ResolvedEngine.LATEST) LlamaLatestBridge.getMetrics() else LlamaLegacyBridge.getMetrics()
            if (arr != null && arr.size >= 6) {
                return LlamaMetrics(
                    rssBytes = arr[0].toLong(),
                    activeThreads = arr[1].toInt(),
                    ttftMs = arr[2],
                    decodeTokensPerSec = arr[3],
                    lastTokenCount = arr[4].toInt(),
                    activeCtx = arr[5].toInt(),
                    activeBackend = getActiveBackend(),
                    activeEngine = eng,
                )
            }
        }
        return LlamaMetrics(
            rssBytes = readProcessRssBytes(),
            activeThreads = activeThreadsCount,
            ttftMs = lastTtftMs,
            decodeTokensPerSec = lastDecodeTps,
            lastTokenCount = lastTokenCountVal,
            activeCtx = activeCtxSize,
            activeBackend = activeBackendLabel,
            activeEngine = eng,
        )
    }

    fun runBenchmark(prefillTokens: Int = 64, decodeTokens: Int = 32): Int {
        if (!isLibraryLoaded) return STATUS_NOT_LOADED
        when (activeEngine) {
            ResolvedEngine.LATEST -> return LlamaLatestBridge.runBenchmark(prefillTokens, decodeTokens)
            ResolvedEngine.LEGACY -> return LlamaLegacyBridge.runBenchmark(prefillTokens, decodeTokens)
            ResolvedEngine.BUNDLED_LEGACY -> Unit
            null -> return STATUS_LOAD_FAILED
        }
        val ctx = activeBundledContext ?: return STATUS_LOAD_FAILED
        return try {
            val safeCtx = activeCtxSize.coerceAtLeast(128)
            val safePp = prefillTokens.coerceIn(16, (safeCtx / 2).coerceAtLeast(16))
            val safeTg = decodeTokens.coerceIn(8, (safeCtx / 4).coerceAtLeast(8))
            val start = System.nanoTime()
            val out = ctx.bench(safePp, safeTg, 1, 1)
            val elapsedMs = ((System.nanoTime() - start) / 1_000_000.0).coerceAtLeast(1.0)
            val nums = Regex("[0-9]+\\.?[0-9]*")
                .findAll(out)
                .mapNotNull { it.value.toDoubleOrNull()?.takeIf { d -> d.isFinite() } }
                .toList()
            val ttft = if (nums.size >= 4) {
                nums.firstOrNull { it > 0.0 }?.let { (safePp / it) * 1000.0 } ?: (elapsedMs / 2.0)
            } else {
                elapsedMs / 2.0
            }
            val tps = if (nums.size >= 4) {
                nums.lastOrNull { it in 0.1..500.0 } ?: (safeTg / (elapsedMs / 1000.0))
            } else {
                safeTg / (elapsedMs / 1000.0)
            }
            lastTtftMs = if (ttft.isFinite() && ttft > 0.0) ttft else elapsedMs / 2.0
            lastDecodeTps = if (tps.isFinite() && tps > 0.0) tps else 0.0
            lastTokenCountVal = safeTg
            STATUS_OK
        } catch (t: Throwable) {
            runCatching { Log.w(TAG, "Benchmark failed: ${t.message}", t) }
            STATUS_INFERENCE_FAILED
        }
    }
}
