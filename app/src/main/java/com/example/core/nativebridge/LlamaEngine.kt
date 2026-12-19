package com.example.core.nativebridge

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.example.BuildConfig
import org.nehuatl.llamacpp.LlamaContext
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

/**
 * Callback invoked by the offline llama.cpp inference thread during streaming generation.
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
 * Production offline GGUF inference engine powered by **precompiled, bundled multi-ABI
 * llama.cpp native libraries** (`io.github.ljcamargo:llamacpp-kotlin`, `librnllama*.so`)
 * packaged directly inside the APK for:
 * - `arm64-v8a` (runtime CPU dispatch: v8, v8.2, dotprod, i8mm)
 * - `armeabi-v7a` (32-bit Android fallback)
 * - `x86` / `x86_64` (emulators & ChromeOS)
 *
 * Requires zero NDK setup, zero root access, zero manual `.so` copying, and zero network calls
 * during inference. Also retains optional custom `liblocalvault_core.so` JNI support when
 * compiled explicitly with `-PenableNativeBuild=true`.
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

    val supportedAbis: String = runCatching {
        Build.SUPPORTED_ABIS?.joinToString(", ").orEmpty().ifBlank { "unknown" }
    }.getOrDefault("jvm")

    val isLibraryLoaded: Boolean
    val engineLabel: String
    val loadErrorTrace: String?

    private val useCustomJni: Boolean
    private val loadLock = Any()
    private val contextIdSeq = AtomicInteger(1)

    @Volatile
    private var activeContext: LlamaContext? = null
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

    private val pageSizeBytes: Long = runCatching {
        android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
    }.getOrDefault(4096L)

    init {
        var ok = false
        var custom = false
        var label = "Unavailable"
        var errTrace: String? = null

        val deviceHeader = runCatching {
            "Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT})\nSupported ABIs: $supportedAbis"
        }.getOrDefault("Device: JVM host\nSupported ABIs: $supportedAbis")

        // 1. Prefer custom compiled liblocalvault_core.so only when built with -PenableNativeBuild=true.
        val tryCustomFirst = runCatching { BuildConfig.NATIVE_CORE_ENABLED }.getOrDefault(false)
        if (tryCustomFirst) {
            runCatching { System.loadLibrary("c++_shared") }
            try {
                System.loadLibrary("localvault_core")
                ok = true
                custom = true
                label = "Custom liblocalvault_core.so"
                runCatching { Log.i(TAG, "Loaded custom liblocalvault_core.so ($supportedAbis)") }
            } catch (t: Throwable) {
                runCatching { Log.w(TAG, "Custom liblocalvault_core.so unavailable, falling back to bundled librnllama: ${t.message}") }
            }
        }

        // 2. Default universal engine: prebuilt multi-ABI llama.cpp bundled directly in APK (`librnllama*.so`).
        if (!ok) {
            try {
                // Touching Companion triggers LlamaContext's <clinit> which detects CPU features
                // from /proc/cpuinfo and loads the optimal bundled librnllama*.so for this device.
                val companion = LlamaContext.Companion
                if (companion != null) {
                    ok = true
                    label = "Bundled llama.cpp (multi-ABI CPU)"
                    runCatching { Log.i(TAG, "Loaded bundled llama.cpp native library ($supportedAbis)") }
                }
            } catch (ule: UnsatisfiedLinkError) {
                errTrace = buildDiagnostic(deviceHeader, "UnsatisfiedLinkError", ule)
                runCatching { Log.e(TAG, "Failed to load bundled llama.cpp ($supportedAbis)", ule) }
            } catch (eie: ExceptionInInitializerError) {
                val root = eie.cause ?: eie
                errTrace = buildDiagnostic(deviceHeader, root.javaClass.simpleName, root)
                runCatching { Log.e(TAG, "Failed to initialize bundled llama.cpp ($supportedAbis)", root) }
            } catch (se: SecurityException) {
                errTrace = buildDiagnostic(deviceHeader, "SecurityException", se)
                runCatching { Log.e(TAG, "SecurityException loading bundled llama.cpp", se) }
            } catch (t: Throwable) {
                errTrace = buildDiagnostic(deviceHeader, t.javaClass.name, t)
                runCatching { Log.e(TAG, "Unexpected error loading bundled llama.cpp", t) }
            }
        }

        isLibraryLoaded = ok
        useCustomJni = custom
        engineLabel = label
        loadErrorTrace = errTrace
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

    /**
     * Checks that [file] exists, is non-empty, and starts with the 4-byte GGUF magic header (`0x46554747`).
     */
    fun verifyGgufMagic(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 24L) return false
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
        return min(4, max(1, cores / 2))
    }

    /**
     * Hard-caps context window to prevent Android LMK crashes:
     * - Default cap: 2048 tokens (4–8 GB devices)
     * - Extended cap: 4096 tokens (12 GB+ devices)
     */
    fun recommendedMaxCtx(totalRamBytes: Long): Int {
        val gib = 1024L * 1024L * 1024L
        return if (totalRamBytes >= 11L * gib) 4096 else 2048
    }

    fun ramRecommendationLabel(totalRamBytes: Long): String {
        val gib = totalRamBytes / (1024.0 * 1024.0 * 1024.0)
        return when {
            gib >= 11.0 -> "12 GB+ RAM: up to 3.8B–4B Q4_K_M (max 4096 ctx)"
            gib >= 5.5 -> "6–8 GB RAM: up to 3B Q4_K_M (max 2048 ctx)"
            else -> "4 GB RAM: stick to 0.5B–1.5B Q4_K_M/Q2_K (max 2048 ctx)"
        }
    }

    /**
     * Queries ActivityManager.MemoryInfo before loading a GGUF file.
     * Blocks loading if the model exceeds 60% of currently available free RAM to prevent OOM kills.
     */
    fun checkMemoryPreflight(context: Context, modelBytes: Long): MemoryPreflightResult {
        val memInfo = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        }.getOrNull() ?: return MemoryPreflightResult(allowed = true, modelBytes = modelBytes)

        val free = memInfo.availMem
        val total = memInfo.totalMem
        val maxSafeBytes = (free * 0.60).toLong()
        val recCtx = recommendedMaxCtx(total)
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

    fun initModel(
        modelPath: String,
        nCtx: Int = 2048,
        nThreads: Int = optimalThreads(),
        useMmap: Boolean = true,
        useVulkanGpu: Boolean = false,
    ): Int {
        if (!isLibraryLoaded) return STATUS_NOT_LOADED
        val f = File(modelPath)
        if (!verifyGgufMagic(f)) {
            lastLoadError = "File failed GGUF magic header check (0x46554747): $modelPath"
            runCatching { Log.e(TAG, lastLoadError!!) }
            return STATUS_FILE_NOT_FOUND
        }

        val cappedCtx = nCtx.coerceIn(512, 4096)
        val cappedThreads = nThreads.coerceIn(1, 6)
        lastLoadError = null

        if (useCustomJni) {
            val code = nativeInitModel(modelPath, cappedCtx, cappedThreads, useMmap, useVulkanGpu)
            if (code == STATUS_OK) {
                activeCtxSize = cappedCtx
                activeThreadsCount = cappedThreads
                activeBackendLabel = runCatching { nativeGetActiveBackend() }.getOrDefault("CPU")
            }
            return code
        }

        synchronized(loadLock) {
            stopRequested.set(true)
            releaseBundledLocked()
            stopRequested.set(false)

            // Attempt with preferred mmap setting first, then automatically retry with use_mmap = false.
            // IMPORTANT: org.nehuatl.llamacpp.LlamaContext (v0.5.3) requires a detached `model_fd: Int`
            // from ParcelFileDescriptor. Open a fresh FD for each attempt since native code takes ownership.
            val mmapAttempts = if (useMmap) listOf(true, false) else listOf(false)
            for (tryMmap in mmapAttempts) {
                var pfd: ParcelFileDescriptor? = null
                var detached = false
                try {
                    pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
                    val modelFd = pfd.detachFd()
                    detached = true

                    val params = mapOf<String, Any>(
                        "model" to Uri.fromFile(f).toString(),
                        "model_fd" to modelFd,
                        "embedding" to false,
                        "n_ctx" to cappedCtx,
                        "n_batch" to min(256, cappedCtx),
                        "n_threads" to cappedThreads,
                        "n_gpu_layers" to 0, // CPU-only default for universal stability across Android SoCs
                        "use_mlock" to false, // Never pin pages on mobile devices
                        "use_mmap" to tryMmap,
                        "vocab_only" to false,
                        "lora" to "",
                        "lora_scaled" to 1.0,
                        "rope_freq_base" to 0.0,
                        "rope_freq_scale" to 0.0,
                        "mmproj_fd" to -1,
                        "image_fds" to emptyList<Int>(),
                    )
                    val ctx = LlamaContext(contextIdSeq.getAndIncrement(), params)
                    if (ctx.context == 0L) {
                        runCatching { ctx.release() }
                        throw IllegalStateException("LlamaContext returned null native handle (use_mmap=$tryMmap)")
                    }
                    activeContext = ctx
                    activeCtxSize = cappedCtx
                    activeThreadsCount = cappedThreads
                    activeBackendLabel = buildString {
                        append("CPU")
                        if (!tryMmap && useMmap) append(" (no-mmap fallback)")
                        if (useVulkanGpu) append(" [Vulkan fallback→CPU]")
                    }
                    activeModelArch = runCatching {
                        val details = ctx.modelDetails
                        (details["desc"] ?: details["arch"] ?: "").toString().lowercase()
                    }.getOrDefault("")
                    runCatching {
                        Log.i(TAG, "Bundled llama.cpp model ready (ctx=$cappedCtx, threads=$cappedThreads, backend=$activeBackendLabel)")
                    }
                    return STATUS_OK
                } catch (oom: OutOfMemoryError) {
                    if (!detached) runCatching { pfd?.close() }
                    lastLoadError = "OutOfMemoryError loading ${f.name} (use_mmap=$tryMmap): ${oom.message}"
                    runCatching { Log.e(TAG, lastLoadError!!, oom) }
                    return STATUS_OUT_OF_MEMORY
                } catch (t: Throwable) {
                    if (!detached) runCatching { pfd?.close() }
                    lastLoadError = "${t.javaClass.simpleName} (use_mmap=$tryMmap): ${t.message}"
                    runCatching { Log.w(TAG, "Load attempt failed (use_mmap=$tryMmap): ${t.message}", t) }
                }
            }
            return STATUS_LOAD_FAILED
        }
    }

    fun getActiveBackend(): String {
        if (!isLibraryLoaded) return "Unavailable"
        return if (useCustomJni) {
            runCatching { nativeGetActiveBackend() }.getOrDefault(activeBackendLabel)
        } else {
            activeBackendLabel
        }
    }

    fun generateStream(
        prompt: String,
        systemPrompt: String,
        temperature: Float,
        topP: Float,
        maxTokens: Int,
        history: List<Pair<String, String>> = emptyList(),
        callback: LlamaStreamCallback,
    ) {
        if (!isLibraryLoaded) {
            callback.onError(loadErrorTrace ?: "Offline llama.cpp engine is not loaded in this APK.")
            return
        }
        if (useCustomJni) {
            nativeGenerateStream(prompt, systemPrompt, temperature, topP, maxTokens, callback)
            return
        }

        val ctx = activeContext
        if (ctx == null) {
            callback.onError("No GGUF model is loaded in memory yet. Select a model in Vault first.")
            return
        }

        stopRequested.set(false)
        val tStartNs = System.nanoTime()
        val firstTokenNs = AtomicLong(0L)
        val tokenCounter = AtomicInteger(0)

        try {
            val formattedPrompt = formatChatPrompt(ctx, systemPrompt, history, prompt)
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

            val completionParams = mapOf<String, Any>(
                "prompt" to formattedPrompt,
                "grammar" to "",
                "temperature" to temperature.toDouble().coerceIn(0.05, 1.5),
                "top_p" to topP.toDouble().coerceIn(0.1, 1.0),
                "top_k" to 40,
                "min_p" to 0.05,
                "penalty_last_n" to 64,
                "penalty_repeat" to 1.1,
                "penalty_freq" to 0.0,
                "penalty_present" to 0.0,
                "penalize_nl" to false,
                "n_predict" to maxTokens.coerceIn(1, activeCtxSize.coerceAtLeast(512)),
                "n_threads" to activeThreadsCount.coerceAtLeast(1),
                "seed" to -1,
                "ignore_eos" to false,
                "stop" to listOf("<|im_end|>", "<|eot_id|>", "<end_of_turn>", "<|end|>", "</s>"),
                "emit_partial_completion" to true,
            )

            val result = ctx.completion(completionParams)
            val err = result["error"] as? String
            if (!err.isNullOrBlank() && !stopRequested.get()) {
                callback.onError(err)
                return
            }

            // If partial callbacks didn't fire (e.g., ultra-short single-token reply), emit final text
            if (tokenCounter.get() == 0 && !stopRequested.get()) {
                val fallbackText = (result["text"] as? String).orEmpty()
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
        } catch (t: Throwable) {
            if (!stopRequested.get()) {
                callback.onError("Offline inference error: ${t.message ?: t.javaClass.simpleName}")
            } else {
                callback.onComplete()
            }
        } finally {
            runCatching { ctx.setTokenCallback {} }
        }
    }

    private fun formatChatPrompt(
        ctx: LlamaContext,
        systemPrompt: String,
        history: List<Pair<String, String>>,
        userPrompt: String,
    ): String {
        val messages = buildList<Map<String, String>> {
            if (systemPrompt.isNotBlank()) {
                add(mapOf("role" to "system", "content" to systemPrompt.trim()))
            }
            history.takeLast(6).forEach { (role, content) ->
                if (content.isNotBlank()) {
                    val normalizedRole = if (role == "assistant") "assistant" else "user"
                    add(mapOf("role" to normalizedRole, "content" to content.trim().take(600)))
                }
            }
            add(mapOf("role" to "user", "content" to userPrompt))
        }
        val formatted = runCatching { ctx.getFormattedChat(messages, "") }.getOrNull()
        if (!formatted.isNullOrBlank()) return formatted

        // Architecture-aware fallback if a GGUF omits tokenizer.chat_template
        return buildString {
            when {
                activeModelArch.contains("gemma") -> {
                    messages.forEach { m ->
                        val r = if (m["role"] == "assistant") "model" else "user"
                        append("<start_of_turn>$r\n${m["content"]}<end_of_turn>\n")
                    }
                    append("<start_of_turn>model\n")
                }
                activeModelArch.contains("llama") -> {
                    append("<|begin_of_text|>")
                    messages.forEach { m ->
                        append("<|start_header_id|>${m["role"]}<|end_header_id|>\n\n${m["content"]}<|eot_id|>")
                    }
                    append("<|start_header_id|>assistant<|end_header_id|>\n\n")
                }
                activeModelArch.contains("phi") -> {
                    messages.forEach { m ->
                        append("<|${m["role"]}|>\n${m["content"]}<|end|>\n")
                    }
                    append("<|assistant|>\n")
                }
                else -> {
                    messages.forEach { m ->
                        append("<|im_start|>${m["role"]}\n${m["content"]}<|im_end|>\n")
                    }
                    append("<|im_start|>assistant\n")
                }
            }
        }
    }

    fun stopGeneration() {
        stopRequested.set(true)
        if (!isLibraryLoaded) return
        if (useCustomJni) {
            runCatching { nativeStopGeneration() }
        } else {
            runCatching { activeContext?.stopCompletion() }
        }
    }

    fun unload() {
        stopRequested.set(true)
        if (!isLibraryLoaded) return
        if (useCustomJni) {
            runCatching { nativeUnload() }
        } else {
            synchronized(loadLock) {
                releaseBundledLocked()
            }
        }
    }

    private fun releaseBundledLocked() {
        val ctx = activeContext
        activeContext = null
        if (ctx != null) {
            runCatching { ctx.stopCompletion() }
            runCatching { ctx.release() }
        }
        activeThreadsCount = 0
        activeCtxSize = 0
        activeBackendLabel = "CPU"
        activeModelArch = ""
    }

    fun isModelLoaded(): Boolean {
        if (!isLibraryLoaded) return false
        return if (useCustomJni) {
            runCatching { nativeIsModelLoaded() }.getOrDefault(false)
        } else {
            activeContext != null
        }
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
        if (useCustomJni) {
            val arr = runCatching { nativeGetMetrics() }.getOrNull() ?: return LlamaMetrics()
            if (arr.size < 6) return LlamaMetrics()
            return LlamaMetrics(
                rssBytes = arr[0].toLong(),
                activeThreads = arr[1].toInt(),
                ttftMs = arr[2],
                decodeTokensPerSec = arr[3],
                lastTokenCount = arr[4].toInt(),
                activeCtx = arr[5].toInt(),
                activeBackend = getActiveBackend(),
            )
        }
        return LlamaMetrics(
            rssBytes = readProcessRssBytes(),
            activeThreads = activeThreadsCount,
            ttftMs = lastTtftMs,
            decodeTokensPerSec = lastDecodeTps,
            lastTokenCount = lastTokenCountVal,
            activeCtx = activeCtxSize,
            activeBackend = activeBackendLabel,
        )
    }

    fun runBenchmark(prefillTokens: Int = 64, decodeTokens: Int = 32): Int {
        if (!isLibraryLoaded) return STATUS_NOT_LOADED
        if (useCustomJni) return nativeBenchmark(prefillTokens, decodeTokens)
        val ctx = activeContext ?: return STATUS_LOAD_FAILED
        return try {
            val safeCtx = activeCtxSize.coerceAtLeast(128)
            val safePp = prefillTokens.coerceIn(16, (safeCtx / 2).coerceAtLeast(16))
            val safeTg = decodeTokens.coerceIn(8, (safeCtx / 4).coerceAtLeast(8))
            val start = System.nanoTime()
            val out = ctx.bench(safePp, safeTg, 1, 1)
            val elapsedMs = ((System.nanoTime() - start) / 1_000_000.0).coerceAtLeast(1.0)
            runCatching { Log.i(TAG, "Benchmark result: $out (${elapsedMs.toInt()} ms)") }
            // Parse bench numbers if JSON/CSV contains numeric tokens/sec, else derive rough estimate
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

    // Optional custom JNI hooks (used ONLY when compiled with -PenableNativeBuild=true)
    private external fun nativeInitModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        useMmap: Boolean,
        useVulkanGpu: Boolean,
    ): Int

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
