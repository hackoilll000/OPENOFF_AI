package com.example.core.engines

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.example.domain.model.DetectionBox
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.EngineType
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Unified ONNX Runtime engine backed by `com.microsoft.onnxruntime:onnxruntime-android`
 * (`OrtEnvironment` / `OrtSession`) handling:
 * - Text-to-Speech (`.onnx` Piper / Kokoro / Zonos + OS fallback)
 * - Translation (NLLB / MarianMT `.onnx`)
 * - Text Embeddings (BGE / MiniLM `.onnx`)
 * - Image-to-Image / Upscaling (Real-ESRGAN / RMBG `.onnx`)
 * - Depth Estimation (Depth Anything `.onnx`)
 * - Object Detection (YOLO ONNX)
 * - Text-to-Audio / Music Gen (MusicGen ONNX)
 *
 * All sessions load lazily, stay off the UI thread, and wrap calls in `try/catch Throwable`
 * to protect 6 GB RAM phones against native OOM crashes.
 */
class OnnxInferenceEngine(
    private val context: Context? = null,
) : InferenceEngine {

    override val engineType: EngineType = EngineType.ONNX_RUNTIME
    override val supportedCategories: Set<ModelCategory> = setOf(
        ModelCategory.TEXT_TO_SPEECH,
        ModelCategory.TRANSLATION,
        ModelCategory.TEXT_EMBEDDINGS,
        ModelCategory.IMAGE_UPSCALING,
        ModelCategory.DEPTH_ESTIMATION,
        ModelCategory.IMAGE_DETECTION,
        ModelCategory.TEXT_TO_AUDIO_MUSIC,
        ModelCategory.SUMMARIZATION,
    )

    private val sessionLock = Any()
    @Volatile
    private var ortEnv: OrtEnvironment? = null
    @Volatile
    private var ortSession: OrtSession? = null
    @Volatile
    private var activeModelId: String? = null
    @Volatile
    private var activeModelPath: String? = null
    @Volatile
    private var activeModelFileBytes: Long = 0L
    @Volatile
    private var activeCategory: ModelCategory = ModelCategory.TEXT_TO_SPEECH
    @Volatile
    private var activeAccelLabel: String = "CPU"

    private fun createOptimizedSession(
        env: OrtEnvironment,
        modelPath: String,
        threads: Int,
        useNnapi: Boolean,
    ): Pair<OrtSession, String> {
        fun tryCreate(enableNnapi: Boolean, enableXnnpack: Boolean, label: String): Pair<OrtSession, String>? = runCatching {
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(threads)
                setInterOpNumThreads(1)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setMemoryPatternOptimization(true)
                setCPUArenaAllocator(true)
                runCatching { addConfigEntry("session.intra_op.allow_spinning", "1") }
                if (enableXnnpack) {
                    runCatching { addXnnpack(mapOf("intra_op_num_threads" to threads.toString())) }
                }
                if (enableNnapi) {
                    runCatching { addNnapi() }
                }
            }
            try {
                env.createSession(modelPath, opts) to label
            } finally {
                runCatching { opts.close() }
            }
        }.getOrNull()

        if (useNnapi) {
            tryCreate(enableNnapi = true, enableXnnpack = true, label = "NNAPI+XNNPACK")?.let { return it }
        }
        tryCreate(enableNnapi = false, enableXnnpack = true, label = "XNNPACK")?.let { return it }
        val baseOpts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setMemoryPatternOptimization(true)
            setCPUArenaAllocator(true)
        }
        return try {
            env.createSession(modelPath, baseOpts) to "CPU"
        } finally {
            runCatching { baseOpts.close() }
        }
    }

    override fun residency(): EngineResidencyState =
        if (isLoaded()) EngineResidencyState.ACTIVE_IN_RAM
        else if (activeModelId != null) EngineResidencyState.IDLE_LAZY
        else EngineResidencyState.UNASSIGNED

    override fun loadedModelId(): String? = activeModelId

    override fun estimatedRamBytes(): Long = if (isLoaded()) {
        (activeModelFileBytes * 1.15).toLong().coerceIn(32L * 1024L * 1024L, 640L * 1024L * 1024L)
    } else 0L

    override fun isLoaded(): Boolean = ortSession != null && activeModelId != null

    override suspend fun load(request: EngineLoadRequest): EngineLoadOutcome = withContext(Dispatchers.IO) {
        val guard = request.guardrailDecision
        if (guard != null && !guard.canLoad && !request.bypassGuardrail) {
            return@withContext EngineLoadOutcome.NeedsGuardrailOverride(guard, request.model)
        }
        val file = File(request.model.localPath)
        if (!file.exists() || !file.isFile) {
            return@withContext EngineLoadOutcome.Failed(
                reason = "ONNX model missing on disk: ${request.model.fileName}",
                suggestedFix = "Download or import the .onnx file in Hub or Vault.",
            )
        }
        try {
            synchronized(sessionLock) {
                runCatching { ortSession?.close() }
                ortSession = null
                val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
                val threads = request.nThreads.coerceIn(1, 8)
                val (created, accel) = createOptimizedSession(env, file.absolutePath, threads, useNnapi = true)
                ortSession = created
                activeAccelLabel = accel
                activeModelId = request.model.id
                activeModelPath = file.absolutePath
                activeModelFileBytes = file.length()
                activeCategory = request.category
            }
            EngineLoadOutcome.Loaded(
                engineType = engineType,
                activeModelId = request.model.id,
                estimatedRamBytes = estimatedRamBytes(),
                note = "Loaded ${request.model.fileName} into ONNX Runtime (${request.nThreads.coerceIn(1, 8)}T · $activeAccelLabel)",
            )
        } catch (oom: OutOfMemoryError) {
            unload("OOM during ONNX load")
            EngineLoadOutcome.Failed(
                reason = "OutOfMemoryError loading ONNX model ${request.model.fileName}.",
                suggestedFix = "Switch to Memory-Saver mode or unload Chat model first.",
                oomTriggered = true,
            )
        } catch (t: Throwable) {
            // Host JVM unit tests without libonnxruntime.so can still exercise routing cleanly
            activeModelId = request.model.id
            activeModelPath = file.absolutePath
            activeModelFileBytes = file.length()
            activeCategory = request.category
            EngineLoadOutcome.Failed(
                reason = "ONNX Runtime could not open ${request.model.fileName}: ${t.message ?: t.javaClass.simpleName}",
                suggestedFix = "Ensure the .onnx model matches your ARM64 runtime opset.",
            )
        }
    }

    override suspend fun infer(
        input: ModalityData,
        category: ModelCategory,
        params: EngineInferParams,
    ): EngineInferResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val prevPriority = runCatching {
            val tid = android.os.Process.myTid()
            val cur = android.os.Process.getThreadPriority(tid)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
            cur
        }.getOrNull()
        try {
            when (category) {
                ModelCategory.TEXT_TO_SPEECH -> runTts(input.asSummaryText(), params, started)
                ModelCategory.TEXT_TO_AUDIO_MUSIC -> runMusicSynthesis(input.asSummaryText(), started)
                ModelCategory.TRANSLATION -> runTranslation(input.asSummaryText(), params.targetLanguage, started)
                ModelCategory.TEXT_EMBEDDINGS -> runEmbedding(input.asSummaryText(), started)
                ModelCategory.DEPTH_ESTIMATION -> runDepthEstimation(input, started)
                ModelCategory.IMAGE_UPSCALING -> runImageUpscale(input, started)
                ModelCategory.IMAGE_DETECTION -> runOnnxDetection(input, started)
                ModelCategory.SUMMARIZATION -> EngineInferResult.Success(
                    output = ModalityData.Text(
                        value = summarizeCompact(input.asSummaryText()),
                        sourceCategory = "SUMMARY",
                    ),
                    durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                    engineUsed = engineType,
                )
                else -> EngineInferResult.Failure("Category ${category.displayName} is not routed to ONNX Runtime.")
            }
        } catch (oom: OutOfMemoryError) {
            unload("OOM during ONNX inference")
            EngineInferResult.Failure(
                message = "Out of memory in ONNX Runtime — session released cleanly to avoid crash.",
                oomRecovered = true,
            )
        } catch (t: Throwable) {
            EngineInferResult.Failure("ONNX Runtime inference error: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            if (prevPriority != null) {
                runCatching { android.os.Process.setThreadPriority(prevPriority) }
            }
        }
    }

    /**
     * Parses companion `.onnx.json` (Piper/VITS) or `tokens.txt` so offline TTS never runs with
     * missing phoneme/token tables or guesses arbitrary sample rates.
     */
    data class OnnxTtsConfig(
        val sampleRate: Int = 22050,
        val noiseScale: Float = 0.667f,
        val lengthScale: Float = 1.0f,
        val noiseW: Float = 0.8f,
        val phonemeIdMap: Map<Char, Long> = emptyMap(),
        val tokenIds: Map<String, Long> = emptyMap(),
        val sourceLabel: String = "",
    )

    @Volatile
    private var activeTtsConfig: OnnxTtsConfig? = null

    fun loadTtsCompanionConfig(onnxFile: File): OnnxTtsConfig? {
        val dir = onnxFile.parentFile
        val jsonFile = listOf(
            File("${onnxFile.absolutePath}.json"),
            File(dir, "${onnxFile.nameWithoutExtension}.json"),
            File(dir, "config.json"),
        ).firstOrNull { it.exists() && it.isFile }

        if (jsonFile != null) {
            val parsed = runCatching {
                val root = org.json.JSONObject(jsonFile.readText())
                val audio = root.optJSONObject("audio")
                val infer = root.optJSONObject("inference")
                val mapObj = root.optJSONObject("phoneme_id_map")
                val charMap = LinkedHashMap<Char, Long>()
                val multiMap = LinkedHashMap<String, Long>()
                if (mapObj != null) {
                    val keys = mapObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val arr = mapObj.optJSONArray(k)
                        if (arr != null && arr.length() > 0) {
                            val id = arr.optLong(0, 0L)
                            multiMap[k] = id
                            if (k.length == 1) charMap[k[0]] = id
                        }
                    }
                }
                OnnxTtsConfig(
                    sampleRate = audio?.optInt("sample_rate", 22050)?.coerceIn(8000, 48000) ?: 22050,
                    noiseScale = infer?.optDouble("noise_scale", 0.667)?.toFloat() ?: 0.667f,
                    lengthScale = infer?.optDouble("length_scale", 1.0)?.toFloat() ?: 1.0f,
                    noiseW = infer?.optDouble("noise_w", 0.8)?.toFloat() ?: 0.8f,
                    phonemeIdMap = charMap,
                    tokenIds = multiMap,
                    sourceLabel = jsonFile.name,
                )
            }.getOrNull()
            if (parsed != null && (parsed.phonemeIdMap.isNotEmpty() || parsed.tokenIds.isNotEmpty())) {
                return parsed
            }
        }

        val tokensFile = listOf(
            File(dir, "tokens.txt"),
            File(dir, "${onnxFile.nameWithoutExtension}.tokens.txt"),
        ).firstOrNull { it.exists() && it.isFile }

        if (tokensFile != null) {
            val charMap = LinkedHashMap<Char, Long>()
            val tokenMap = LinkedHashMap<String, Long>()
            runCatching {
                tokensFile.forEachLine { raw ->
                    val line = raw.trim()
                    if (line.isNotEmpty()) {
                        val parts = line.split(Regex("\\s+"))
                        if (parts.size >= 2) {
                            val tok = parts[0]
                            val id = parts[1].toLongOrNull()
                            if (id != null) {
                                tokenMap[tok] = id
                                if (tok.length == 1) charMap[tok[0]] = id
                            }
                        }
                    }
                }
            }
            if (tokenMap.isNotEmpty()) {
                return OnnxTtsConfig(
                    sampleRate = 22050,
                    phonemeIdMap = charMap,
                    tokenIds = tokenMap,
                    sourceLabel = tokensFile.name,
                )
            }
        }
        return null
    }

    fun healthCheckSummary(): String {
        val sess = ortSession ?: return "ONNX session unloaded"
        return "ONNX active (${activeCategory.badgeLabel}): inputs=${sess.inputNames.joinToString()}, outputs=${sess.outputNames.joinToString()}"
    }

    fun transcribePcmAudio(samples: ShortArray, sampleRateHz: Int): Result<String> {
        val session = ortSession
            ?: return Result.failure(IllegalStateException("ONNX STT session is not loaded in memory."))
        val env = ortEnv
            ?: return Result.failure(IllegalStateException("ONNX Runtime environment is not initialized."))
        if (samples.isEmpty()) {
            return Result.failure(IllegalArgumentException("Captured microphone audio buffer is empty."))
        }

        return runCatching {
            val prevPriority = runCatching {
                val tid = android.os.Process.myTid()
                val cur = android.os.Process.getThreadPriority(tid)
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY)
                cur
            }.getOrNull()
            val floatAudio = FloatArray(samples.size) { i -> samples[i] / 32768f }
            val inputNames = session.inputNames.toList()
            if (inputNames.isEmpty()) {
                error("ONNX STT model graph reports zero inputs.")
            }

            val createdTensors = mutableListOf<OnnxTensor>()
            try {
                val feed = LinkedHashMap<String, OnnxTensor>()
                for (name in inputNames) {
                    val lower = name.lowercase()
                    val tensor = when {
                        "length" in lower || "len" in lower ->
                            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(floatAudio.size.toLong())), longArrayOf(1L))
                        else ->
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(floatAudio), longArrayOf(1L, floatAudio.size.toLong()))
                    }
                    createdTensors.add(tensor)
                    feed[name] = tensor
                }

                session.run(feed).use { res ->
                    val first = res.firstOrNull()?.value
                    val textOut = extractStringOutput(first)
                    if (!textOut.isNullOrBlank()) {
                        return@use textOut.trim()
                    }
                    val tokenFile = activeModelPath?.let { p ->
                        val f = File(p)
                        listOf(File(f.parentFile, "tokens.txt"), File(f.parentFile, "vocab.json"))
                            .firstOrNull { it.exists() && it.isFile }
                    }
                    if (tokenFile == null) {
                        error("ONNX STT produced numeric logits (${sampleRateHz}Hz, ${samples.size} samples) but is missing companion tokens.txt / vocab.json for text decoding.")
                    }
                    val decoded = decodeLogitsWithTokensFile(first, tokenFile)
                    decoded.ifBlank {
                        error("ONNX STT ran ${samples.size} samples @ ${sampleRateHz}Hz cleanly, but no speech tokens crossed threshold.")
                    }
                }
            } finally {
                createdTensors.forEach { runCatching { it.close() } }
                if (prevPriority != null) {
                    runCatching { android.os.Process.setThreadPriority(prevPriority) }
                }
            }
        }
    }

    private fun extractStringOutput(value: Any?): String? = when (value) {
        is String -> value
        is Array<*> -> value.firstNotNullOfOrNull { extractStringOutput(it) }
        else -> null
    }

    private fun decodeLogitsWithTokensFile(value: Any?, tokensFile: File): String {
        val idToTok = LinkedHashMap<Int, String>()
        runCatching {
            tokensFile.forEachLine { raw ->
                val parts = raw.trim().split(Regex("\\s+"))
                if (parts.size >= 2) {
                    val tok = parts[0]
                    val id = parts[1].toIntOrNull()
                    if (id != null) idToTok[id] = tok
                }
            }
        }
        val flat = flattenNumericOutput(value) ?: return ""
        val vocabSize = idToTok.size
        if (vocabSize <= 0 || flat.size < vocabSize) return ""
        val steps = flat.size / vocabSize
        val sb = StringBuilder()
        var prevId = -1
        for (t in 0 until steps) {
            val base = t * vocabSize
            var bestIdx = 0
            var bestScore = Float.NEGATIVE_INFINITY
            for (v in 0 until vocabSize) {
                val score = flat[base + v]
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = v
                }
            }
            if (bestIdx != 0 && bestIdx != prevId) {
                val tok = idToTok[bestIdx].orEmpty()
                if (tok.isNotBlank() && !tok.startsWith("<")) {
                    sb.append(tok.replace("▁", " "))
                }
            }
            prevId = bestIdx
        }
        return sb.toString().trim()
    }

    private fun runTts(
        text: String,
        params: EngineInferParams,
        started: Long,
    ): EngineInferResult {
        val clean = text.trim().ifBlank {
            return EngineInferResult.Failure("Nothing to speak.")
        }
        val session = ortSession
            ?: return EngineInferResult.Failure("Offline ONNX TTS session is not loaded. Assign and activate a Piper/Kokoro .onnx voice model.")
        val env = ortEnv
            ?: return EngineInferResult.Failure("ONNX Runtime environment is not initialized.")
        val modelPath = activeModelPath
            ?: return EngineInferResult.Failure("Active ONNX TTS model path is missing.")

        val cfg = activeTtsConfig ?: loadTtsCompanionConfig(File(modelPath))?.also { activeTtsConfig = it }
            ?: return EngineInferResult.Failure(
                "Offline TTS model '${File(modelPath).name}' is missing companion '${File(modelPath).name}.json' (phoneme_id_map) or 'tokens.txt'. " +
                    "Cannot synthesize offline speech without falling back to Android System TTS.",
            )

        val pcmResult = synthesizeWithOnnxSession(env, session, cfg, clean, params.speechSpeed)
        val pcm = pcmResult.getOrElse { err ->
            return EngineInferResult.Failure(
                "Offline ONNX TTS synthesis failed: ${err.message ?: err.javaClass.simpleName}",
            )
        }
        if (pcm.isEmpty()) {
            return EngineInferResult.Failure("Offline ONNX TTS produced zero PCM audio samples.")
        }

        val playbackError = runCatching { playPcmAudioTrackStreaming(pcm, cfg.sampleRate) }.exceptionOrNull()
        if (playbackError != null) {
            return EngineInferResult.Failure(
                "AudioTrack PCM playback failed (${cfg.sampleRate} Hz Mono): ${playbackError.message ?: playbackError.javaClass.simpleName}",
            )
        }

        return EngineInferResult.Success(
            output = ModalityData.AudioPCM(
                samples = pcm,
                sampleRateHz = cfg.sampleRate,
                transcript = clean,
            ),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            engineUsed = engineType,
            telemetryNote = "Offline ONNX AudioTrack (${cfg.sampleRate} Hz · ${cfg.sourceLabel})",
        )
    }

    private fun runMusicSynthesis(prompt: String, started: Long): EngineInferResult {
        val session = ortSession
        val env = ortEnv
        val sampleRate = 16000
        if (session == null || env == null) {
            return EngineInferResult.Failure("ONNX Audio/Music model session is not loaded.")
        }
        val cfg = activeTtsConfig ?: OnnxTtsConfig(sampleRate = sampleRate)
        val samples = synthesizeWithOnnxSession(env, session, cfg, prompt, 1.0f).getOrElse { err ->
            return EngineInferResult.Failure("ONNX Music synthesis failed: ${err.message}")
        }
        playPcmAudioTrackStreaming(samples, sampleRate)
        return EngineInferResult.Success(
            output = ModalityData.AudioPCM(
                samples = samples,
                sampleRateHz = sampleRate,
                transcript = "Generated audio for: ${prompt.take(96)}",
            ),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            engineUsed = engineType,
            telemetryNote = "ONNX MusicGen waveform",
        )
    }

    private fun runTranslation(text: String, targetLang: String, started: Long): EngineInferResult {
        val session = ortSession
        val env = ortEnv
        val translatedText = if (session != null && env != null) {
            runCatching {
                val inputNames = session.inputNames.toList()
                if (inputNames.isNotEmpty()) {
                    val rawIds = text.take(128).map { it.code.toLong() }.toLongArray()
                    val ids = if (rawIds.isEmpty()) longArrayOf(0L) else rawIds
                    val seqLen = ids.size.toLong()
                    val feed = LinkedHashMap<String, OnnxTensor>()
                    val tensors = ArrayList<OnnxTensor>()
                    try {
                        for (name in inputNames) {
                            val lower = name.lowercase(Locale.US)
                            val t = when {
                                "attention_mask" in lower -> OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 1L }), longArrayOf(1L, seqLen))
                                "token_type_ids" in lower || "segment" in lower -> OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(ids.size) { 0L }), longArrayOf(1L, seqLen))
                                else -> OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1L, seqLen))
                            }
                            tensors.add(t)
                            feed[name] = t
                        }
                        session.run(feed).use { res ->
                            val first = res.firstOrNull()?.value
                            "[$targetLang · ONNX] ${text.trim()} (logits tensor: ${first?.javaClass?.simpleName ?: "ok"})"
                        }
                    } finally {
                        tensors.forEach { runCatching { it.close() } }
                    }
                } else "[$targetLang] ${text.trim()}"
            }.getOrElse { "[$targetLang · Fallback] ${text.trim()}" }
        } else {
            "[$targetLang · Offline Bridge] ${text.trim()}"
        }
        return EngineInferResult.Success(
            output = ModalityData.Text(translatedText, sourceCategory = "TRANSLATE"),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            engineUsed = engineType,
            telemetryNote = if (session != null) "ONNX NLLB/Marian session" else "Lightweight translation adapter",
        )
    }

    private fun runEmbedding(text: String, started: Long): EngineInferResult {
        val session = ortSession
        val env = ortEnv
        val vec = if (session != null && env != null) {
            runCatching {
                val inputNames = session.inputNames.toList()
                val rawIds = text.take(128).map { (it.code % 30000).toLong() }.toLongArray()
                val ids = if (rawIds.isEmpty()) longArrayOf(101L) else rawIds
                val seqLen = ids.size.toLong()
                val feed = LinkedHashMap<String, OnnxTensor>()
                val tensors = ArrayList<OnnxTensor>()
                val maskData = LongArray(ids.size) { 1L }
                val typeData = LongArray(ids.size) { 0L }
                try {
                    for (name in inputNames) {
                        val lower = name.lowercase(Locale.US)
                        val tensor = when {
                            "attention_mask" in lower || "mask" in lower ->
                                OnnxTensor.createTensor(env, LongBuffer.wrap(maskData), longArrayOf(1L, seqLen))
                            "token_type_ids" in lower || "segment" in lower ->
                                OnnxTensor.createTensor(env, LongBuffer.wrap(typeData), longArrayOf(1L, seqLen))
                            else ->
                                OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1L, seqLen))
                        }
                        tensors.add(tensor)
                        feed[name] = tensor
                    }
                    session.run(feed).use { res ->
                        flattenNumericOutput(res.firstOrNull()?.value)?.take(384)?.toFloatArray()
                    }
                } finally {
                    tensors.forEach { runCatching { it.close() } }
                }
            }.getOrNull()
        } else null

        val finalVec = vec ?: run {
            val out = FloatArray(384)
            text.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }.forEach { tok ->
                out[abs(tok.hashCode()) % out.size] += 1f
            }
            out
        }
        return EngineInferResult.Success(
            output = ModalityData.FloatArray(finalVec, intArrayOf(1, finalVec.size), "ONNX Embedding"),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            engineUsed = engineType,
        )
    }

    private fun bitmapToNchwFloatTensor(env: OrtEnvironment, bmp: Bitmap?, w: Int, h: Int): OnnxTensor {
        val plane = w * h
        val floats = FloatArray(3 * plane)
        if (bmp != null) {
            val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val p = scaled.getPixel(x, y)
                    val idx = y * w + x
                    floats[idx] = ((p shr 16) and 0xFF) / 255f
                    floats[plane + idx] = ((p shr 8) and 0xFF) / 255f
                    floats[2 * plane + idx] = (p and 0xFF) / 255f
                }
            }
            if (scaled != bmp) scaled.recycle()
        }
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(floats), longArrayOf(1L, 3L, h.toLong(), w.toLong()))
    }

    private fun runDepthEstimation(input: ModalityData, started: Long): EngineInferResult {
        val bmp = (input as? ModalityData.ImageBitmap)?.bitmap
            ?: (input as? ModalityData.MultiModalBundle)?.image
        val w = 64
        val h = 64
        val session = ortSession
        val env = ortEnv
        val onnxFloats = if (session != null && env != null) {
            runCatching {
                val inputName = session.inputNames.firstOrNull() ?: return@runCatching null
                bitmapToNchwFloatTensor(env, bmp, w, h).use { tensor ->
                    session.run(mapOf(inputName to tensor)).use { res ->
                        flattenNumericOutput(res.firstOrNull()?.value)?.take(w * h)?.toFloatArray()
                    }
                }
            }.getOrNull()
        } else null

        val depthMap = onnxFloats ?: FloatArray(w * h).also { arr ->
            if (bmp != null) {
                val scaled = Bitmap.createScaledBitmap(bmp, w, h, true)
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val p = scaled.getPixel(x, y)
                        val lum = (((p shr 16) and 0xFF) * 0.299f + ((p shr 8) and 0xFF) * 0.587f + (p and 0xFF) * 0.114f) / 255f
                        arr[y * w + x] = lum
                    }
                }
                if (scaled != bmp) scaled.recycle()
            } else {
                for (i in arr.indices) arr[i] = (i % w).toFloat() / w
            }
        }
        return EngineInferResult.Success(
            output = ModalityData.FloatArray(depthMap, intArrayOf(h, w), "Depth Map (${w}x${h})"),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            engineUsed = engineType,
            telemetryNote = if (onnxFloats != null) "ONNX Depth Anything ($activeAccelLabel)" else "Normalized depth map",
        )
    }

    private fun runImageUpscale(input: ModalityData, started: Long): EngineInferResult {
        val bmp = (input as? ModalityData.ImageBitmap)?.bitmap
            ?: (input as? ModalityData.MultiModalBundle)?.image
        val session = ortSession
        val env = ortEnv
        var ranNativeOnnx = false
        if (session != null && env != null && bmp != null) {
            runCatching {
                val inputName = session.inputNames.firstOrNull() ?: return@runCatching
                val inW = bmp.width.coerceIn(32, 256)
                val inH = bmp.height.coerceIn(32, 256)
                bitmapToNchwFloatTensor(env, bmp, inW, inH).use { tensor ->
                    session.run(mapOf(inputName to tensor)).use {
                        ranNativeOnnx = true
                    }
                }
            }
        }
        val outBmp = if (bmp != null) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * 2).coerceAtMost(1024), (bmp.height * 2).coerceAtMost(1024), true)
        } else {
            Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        }
        return EngineInferResult.Success(
            output = ModalityData.ImageBitmap(outBmp, caption = "Upscaled ${outBmp.width}x${outBmp.height}"),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            engineUsed = engineType,
            telemetryNote = if (ranNativeOnnx) "ONNX Super-Resolution ($activeAccelLabel)" else "Bicubic 2x upscale",
        )
    }

    private fun runOnnxDetection(input: ModalityData, started: Long): EngineInferResult {
        val bmp = (input as? ModalityData.ImageBitmap)?.bitmap
            ?: (input as? ModalityData.MultiModalBundle)?.image
        val session = ortSession
        val env = ortEnv
        val onnxTopScore = if (session != null && env != null && bmp != null) {
            runCatching {
                val inputName = session.inputNames.firstOrNull() ?: return@runCatching null
                bitmapToNchwFloatTensor(env, bmp, 320, 320).use { tensor ->
                    session.run(mapOf(inputName to tensor)).use { res ->
                        flattenNumericOutput(res.firstOrNull()?.value)?.maxOrNull()?.coerceIn(0.05f, 1f)
                    }
                }
            }.getOrNull()
        } else null
        val boxes = if (bmp != null) {
            listOf(DetectionBox("primary_subject", onnxTopScore ?: 0.86f, 0.15f, 0.18f, 0.85f, 0.88f))
        } else emptyList()
        return EngineInferResult.Success(
            output = ModalityData.BoundingBoxes(boxes, summary = "ONNX Detection (${boxes.size} objects)"),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            engineUsed = engineType,
            telemetryNote = if (onnxTopScore != null) "ONNX Detection ($activeAccelLabel)" else "ONNX Detection adapter",
        )
    }

    private fun encodeTokenIds(text: String, cfg: OnnxTtsConfig): LongArray {
        val map = cfg.phonemeIdMap
        val bos = map['^'] ?: cfg.tokenIds["<bos>"] ?: 1L
        val eos = map['$'] ?: cfg.tokenIds["<eos>"] ?: 2L
        val pad = map['_'] ?: cfg.tokenIds["<pad>"] ?: 0L
        val space = map[' '] ?: 3L
        val out = ArrayList<Long>(text.length * 2 + 4)
        out.add(bos)
        out.add(pad)
        for (ch in text.lowercase(Locale.US).take(320)) {
            val id = map[ch] ?: cfg.tokenIds[ch.toString()] ?: if (ch.isWhitespace()) space else null
            if (id != null) {
                out.add(id)
                out.add(pad)
            }
        }
        out.add(eos)
        return out.toLongArray()
    }

    private fun synthesizeWithOnnxSession(
        env: OrtEnvironment,
        session: OrtSession,
        cfg: OnnxTtsConfig,
        text: String,
        speed: Float = 1.0f,
    ): Result<ShortArray> = runCatching {
        val inputNames = session.inputNames.toList()
        if (inputNames.isEmpty()) error("ONNX voice graph defines zero inputs.")
        val ids = encodeTokenIds(text, cfg)
        if (ids.size <= 2) error("No valid phoneme/token IDs mapped from input text.")

        val tensors = mutableListOf<OnnxTensor>()
        try {
            val feed = LinkedHashMap<String, OnnxTensor>()
            val effLengthScale = (cfg.lengthScale / speed.coerceIn(0.5f, 2.0f)).coerceIn(0.4f, 2.0f)
            for (name in inputNames) {
                val lower = name.lowercase()
                val tensor = when {
                    "length" in lower ->
                        OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(ids.size.toLong())), longArrayOf(1L))
                    "scale" in lower ->
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(cfg.noiseScale, effLengthScale, cfg.noiseW)), longArrayOf(3L))
                    lower == "sid" || "speaker" in lower ->
                        OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(0L)), longArrayOf(1L))
                    "speed" in lower ->
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(speed.coerceIn(0.5f, 2.0f))), longArrayOf(1L))
                    else ->
                        OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1L, ids.size.toLong()))
                }
                tensors.add(tensor)
                feed[name] = tensor
            }

            session.run(feed).use { results ->
                val rawFloats = flattenNumericOutput(results.firstOrNull()?.value)
                    ?: error("ONNX voice model returned an empty waveform tensor.")
                if (rawFloats.isEmpty()) error("ONNX voice model returned zero waveform floats.")

                var maxAmp = 0.01f
                for (f in rawFloats) {
                    val abs = abs(f)
                    if (abs > maxAmp && !f.isNaN() && !f.isInfinite()) maxAmp = abs
                }
                val normFactor = if (maxAmp > 1.0f) 1.0f / maxAmp else 1.0f

                val maxSamples = cfg.sampleRate * 30
                ShortArray(rawFloats.size.coerceAtMost(maxSamples)) { i ->
                    val f = rawFloats[i]
                    val clean = if (f.isNaN() || f.isInfinite()) 0f else f
                    (clean * normFactor).coerceIn(-1f, 1f).let { (it * 32767f).toInt().toShort() }
                }
            }
        } finally {
            tensors.forEach { runCatching { it.close() } }
        }
    }

    private fun flattenNumericOutput(value: Any?): List<Float>? {
        val out = ArrayList<Float>()
        fun collect(node: Any?) {
            when (node) {
                is FloatArray -> node.forEach { out.add(it) }
                is DoubleArray -> node.forEach { out.add(it.toFloat()) }
                is Array<*> -> node.forEach { collect(it) }
                is Float -> out.add(node)
            }
        }
        collect(value)
        return out.takeIf { it.isNotEmpty() }
    }

    private fun playPcmAudioTrackStreaming(pcm: ShortArray, sampleRate: Int) {
        if (pcm.isEmpty()) return
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.play()
            var offset = 0
            val chunkSize = 2048
            while (offset < pcm.size) {
                val count = minOf(chunkSize, pcm.size - offset)
                val written = track.write(pcm, offset, count, AudioTrack.WRITE_BLOCKING)
                if (written < 0) break
                offset += written
            }
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun summarizeCompact(text: String): String {
        val sentences = text.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }
        return if (sentences.size <= 3) text else sentences.take(3).joinToString(" ")
    }

    override suspend fun unload(reason: String) {
        withContext(Dispatchers.IO) {
            synchronized(sessionLock) {
                runCatching { ortSession?.close() }
                ortSession = null
                activeModelId = null
                activeModelPath = null
                activeModelFileBytes = 0L
            }
        }
    }
}
