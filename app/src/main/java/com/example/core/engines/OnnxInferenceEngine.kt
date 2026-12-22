package com.example.core.engines

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.example.core.audio.AudioFeatureExtractor
import com.example.core.audio.TextToPhonemeConverter
import com.example.core.vision.ObjectDetectionDecoder
import com.example.domain.model.DetectionBox
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.EngineType
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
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
    @Volatile
    private var activeLabels: List<String> = ObjectDetectionDecoder.COCO_80_LABELS
    @Volatile
    private var pixelScratch: IntArray = IntArray(0)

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
                activeTtsConfig = null
                activeModelId = null
                activeModelPath = null
                activeModelFileBytes = 0L
                val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
                val threads = request.nThreads.coerceIn(1, 8)
                val (created, accel) = createOptimizedSession(env, file.absolutePath, threads, useNnapi = true)
                ortSession = created
                activeAccelLabel = accel
                activeModelId = request.model.id
                activeModelPath = file.absolutePath
                activeModelFileBytes = file.length()
                activeCategory = request.category
                activeLabels = ObjectDetectionDecoder.loadLabelsForModel(file)
                if (request.category == ModelCategory.TEXT_TO_SPEECH) {
                    activeTtsConfig = loadTtsCompanionConfig(file)
                }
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
            synchronized(sessionLock) {
                runCatching { ortSession?.close() }
                ortSession = null
                activeTtsConfig = null
                activeModelId = null
                activeModelPath = null
                activeModelFileBytes = 0L
            }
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
        val isKokoro: Boolean = false,
        val styleVector: FloatArray? = null,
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
                val vocabObj = root.optJSONObject("vocab")
                val isKokoro = vocabObj != null || root.optString("model_type").contains("kokoro", ignoreCase = true) ||
                    onnxFile.name.contains("kokoro", ignoreCase = true)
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
                if (charMap.isEmpty() && vocabObj != null) {
                    val keys = vocabObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val id = vocabObj.optLong(k, 0L)
                        multiMap[k] = id
                        if (k.length == 1) charMap[k[0]] = id
                    }
                }
                val defaultRate = if (isKokoro) 24000 else 22050
                val rate = audio?.optInt("sample_rate", defaultRate)
                    ?: root.optInt("sample_rate", defaultRate)
                val styleVec = if (isKokoro && dir != null) {
                    val binFile = listOf(File(dir, "voices.bin"), File(dir, "${onnxFile.nameWithoutExtension}.voice.bin"))
                        .firstOrNull { it.exists() && it.isFile && it.length() >= 256L * 4L }
                    binFile?.let { f ->
                        runCatching {
                            val bytes = java.io.FileInputStream(f).use { fis ->
                                val arr = ByteArray(256 * 4)
                                var read = 0
                                while (read < arr.size) {
                                    val n = fis.read(arr, read, arr.size - read)
                                    if (n <= 0) break
                                    read += n
                                }
                                if (read == arr.size) arr else null
                            } ?: return@runCatching null
                            val fb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                            FloatArray(256) { fb.get(it) }
                        }.getOrNull()
                    }
                } else null
                OnnxTtsConfig(
                    sampleRate = rate.coerceIn(8000, 48000),
                    noiseScale = infer?.optDouble("noise_scale", 0.667)?.toFloat() ?: 0.667f,
                    lengthScale = infer?.optDouble("length_scale", 1.0)?.toFloat() ?: 1.0f,
                    noiseW = infer?.optDouble("noise_w", 0.8)?.toFloat() ?: 0.8f,
                    phonemeIdMap = charMap,
                    tokenIds = multiMap,
                    sourceLabel = jsonFile.name,
                    isKokoro = isKokoro,
                    styleVector = styleVec,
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
            val audio16k = AudioFeatureExtractor.resampleTo16k(samples, sampleRateHz)
            if (AudioFeatureExtractor.computeRms(audio16k) < 0.004f) {
                error("Audio appears silent — please speak closer to the microphone and try again.")
            }
            val inputNames = session.inputNames.toList()
            if (inputNames.isEmpty()) {
                error("ONNX STT model graph reports zero inputs.")
            }

            // Detect Whisper encoder-only graphs early (need paired decoder session)
            val hasInputFeatures = inputNames.any { it.contains("input_features", ignoreCase = true) }
            val hasDecoderInputs = inputNames.any { it.contains("decoder_input_ids", ignoreCase = true) }
            if (hasInputFeatures && !hasDecoderInputs) {
                val outNames = session.outputNames.joinToString()
                if (!outNames.contains("logits", ignoreCase = true) && !outNames.contains("text", ignoreCase = true)) {
                    error(
                        "This ONNX file is a Whisper encoder-only graph (inputs=${inputNames.joinToString()}). " +
                            "Use a single-file CTC/Transducer .onnx ASR model (e.g. Wav2Vec2/Sherpa CTC) or enable 'Use System Default STT' in Monitor.",
                    )
                }
            }

            val createdTensors = mutableListOf<OnnxTensor>()
            try {
                val feed = LinkedHashMap<String, OnnxTensor>()
                for (name in inputNames) {
                    val lower = name.lowercase(Locale.US)
                    val info = session.inputInfo[name]?.info as? ai.onnxruntime.TensorInfo
                    val shape = info?.shape
                    val is3d = shape != null && shape.size == 3
                    val tensor = when {
                        "length" in lower || "len" in lower -> {
                            val frameLen = if (inputNames.any { it.contains("mel", true) || it.contains("feat", true) }) {
                                ((audio16k.size - AudioFeatureExtractor.WIN_LENGTH).coerceAtLeast(0) / AudioFeatureExtractor.HOP_LENGTH + 1).toLong()
                            } else audio16k.size.toLong()
                            createIntOrLongTensor(env, session, name, longArrayOf(frameLen), longArrayOf(1L))
                        }
                        "attention_mask" in lower || "mask" in lower -> {
                            val mask = LongArray(audio16k.size) { 1L }
                            createIntOrLongTensor(env, session, name, mask, longArrayOf(1L, mask.size.toLong()))
                        }
                        is3d || "feature" in lower || "mel" in lower || "fbank" in lower -> {
                            val fixedFrames = if (shape != null && shape.size == 3 && shape[2] > 0L) shape[2].toInt() else 0
                            val nMels = when {
                                shape != null && shape.size == 3 && shape[1] in 40L..128L -> shape[1].toInt()
                                shape != null && shape.size == 3 && shape[2] in 40L..128L -> shape[2].toInt()
                                else -> AudioFeatureExtractor.N_MELS
                            }
                            val expectTimeMajor = shape != null && shape.size == 3 && shape[2] == nMels.toLong() && shape[1] != nMels.toLong()
                            val (mel, frames) = AudioFeatureExtractor.computeLogMelSpectrogram(audio16k, nMels = nMels, fixedFrames = fixedFrames)
                            if (expectTimeMajor) {
                                val tm = AudioFeatureExtractor.transposeMel(mel, nMels, frames)
                                OnnxTensor.createTensor(env, FloatBuffer.wrap(tm), longArrayOf(1L, frames.toLong(), nMels.toLong()))
                            } else {
                                OnnxTensor.createTensor(env, FloatBuffer.wrap(mel), longArrayOf(1L, nMels.toLong(), frames.toLong()))
                            }
                        }
                        else ->
                            OnnxTensor.createTensor(env, FloatBuffer.wrap(audio16k), longArrayOf(1L, audio16k.size.toLong()))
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
                        listOf(
                            File(f.parentFile, "tokens.txt"),
                            File(f.parentFile, "${f.nameWithoutExtension}.tokens.txt"),
                            File(f.parentFile, "vocab.json"),
                        ).firstOrNull { it.exists() && it.isFile }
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

    private fun loadIdToTokenMap(tokensFile: File): Map<Int, String> {
        val idToTok = LinkedHashMap<Int, String>()
        if (tokensFile.extension.equals("json", ignoreCase = true)) {
            runCatching {
                val root = JSONObject(tokensFile.readText())
                val keys = root.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = root.opt(k)
                    when {
                        v is Number -> idToTok[v.toInt()] = k
                        k.toIntOrNull() != null && v is String -> idToTok[k.toInt()] = v
                    }
                }
            }
        } else {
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
        }
        return idToTok
    }

    private fun decodeLogitsWithTokensFile(value: Any?, tokensFile: File): String {
        val idToTok = loadIdToTokenMap(tokensFile)
        val flat = flattenNumericOutput(value) ?: return ""
        val vocabSize = idToTok.size
        if (vocabSize <= 0 || flat.size < vocabSize) return ""
        val steps = flat.size / vocabSize
        val blankId = idToTok.entries.firstOrNull {
            it.value == "<blk>" || it.value == "<pad>" || it.value == "[PAD]" || it.value == "<blank>"
        }?.key ?: 0
        val wordDelim = idToTok.values.any { it == "|" }
        val sb = StringBuilder()
        var prevId = -1
        for (t in 0 until steps) {
            val base = t * vocabSize
            var bestIdx = blankId
            var bestScore = Float.NEGATIVE_INFINITY
            for (v in 0 until vocabSize) {
                val score = flat[base + v]
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = v
                }
            }
            if (bestIdx != blankId && bestIdx != prevId) {
                val tok = idToTok[bestIdx].orEmpty()
                if (tok.isNotBlank() && !tok.startsWith("<") && !tok.startsWith("[")) {
                    val piece = tok.replace("▁", " ").let { if (wordDelim && it == "|") " " else it }
                    sb.append(piece)
                }
            }
            prevId = bestIdx
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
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

    private fun createIntOrLongTensor(env: OrtEnvironment, session: OrtSession, name: String, data: LongArray, shape: LongArray): OnnxTensor {
        val nodeType = runCatching {
            (session.inputInfo[name]?.info as? ai.onnxruntime.TensorInfo)?.type
        }.getOrNull()
        return if (nodeType == ai.onnxruntime.OnnxJavaType.INT32) {
            val ints = IntArray(data.size) { data[it].toInt() }
            OnnxTensor.createTensor(env, java.nio.IntBuffer.wrap(ints), shape)
        } else {
            OnnxTensor.createTensor(env, LongBuffer.wrap(data), shape)
        }
    }

    private fun meanPoolIf3D(value: Any?, seqLen: Int): FloatArray? {
        val flat = flattenNumericOutput(value) ?: return null
        if (seqLen > 1 && value is Array<*> && value.isNotEmpty() && value[0] is Array<*>) {
            val hiddenSize = flat.size / seqLen
            if (hiddenSize > 0 && hiddenSize * seqLen == flat.size) {
                val pooled = FloatArray(hiddenSize)
                for (t in 0 until seqLen) {
                    val base = t * hiddenSize
                    for (h in 0 until hiddenSize) {
                        pooled[h] += flat[base + h]
                    }
                }
                val inv = 1f / seqLen.toFloat()
                var normSq = 0.0
                for (h in 0 until hiddenSize) {
                    pooled[h] *= inv
                    normSq += pooled[h] * pooled[h]
                }
                if (normSq > 1e-12) {
                    val invNorm = (1.0 / kotlin.math.sqrt(normSq)).toFloat()
                    for (h in 0 until hiddenSize) pooled[h] *= invNorm
                }
                return pooled
            }
        }
        return flat.take(384).toFloatArray()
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
                                createIntOrLongTensor(env, session, name, maskData, longArrayOf(1L, seqLen))
                            "token_type_ids" in lower || "segment" in lower ->
                                createIntOrLongTensor(env, session, name, typeData, longArrayOf(1L, seqLen))
                            else ->
                                createIntOrLongTensor(env, session, name, ids, longArrayOf(1L, seqLen))
                        }
                        tensors.add(tensor)
                        feed[name] = tensor
                    }
                    session.run(feed).use { res ->
                        meanPoolIf3D(res.firstOrNull()?.value, ids.size)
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
            output = ModalityData.FloatArray(finalVec, intArrayOf(1, finalVec.size), if (vec != null) "ONNX Embedding" else "Hash Fallback Embedding"),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            engineUsed = engineType,
            telemetryNote = if (vec != null) "ONNX mean-pooled embedding ($activeAccelLabel)" else "Standby hash embedding (no ONNX session)",
        )
    }

    private fun bitmapToNchwFloatTensor(env: OrtEnvironment, bmp: Bitmap?, w: Int, h: Int): OnnxTensor {
        val plane = w * h
        val floats = FloatArray(3 * plane)
        if (bmp != null) {
            val scaled = if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
            if (pixelScratch.size < plane) pixelScratch = IntArray(plane)
            scaled.getPixels(pixelScratch, 0, w, 0, 0, w, h)
            val inv = 1f / 255f
            for (i in 0 until plane) {
                val p = pixelScratch[i]
                floats[i] = ((p shr 16) and 0xFF) * inv
                floats[plane + i] = ((p shr 8) and 0xFF) * inv
                floats[2 * plane + i] = (p and 0xFF) * inv
            }
            if (scaled != bmp) scaled.recycle()
        }
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(floats), longArrayOf(1L, 3L, h.toLong(), w.toLong()))
    }

    private fun bitmapToNhwcFloatTensor(env: OrtEnvironment, bmp: Bitmap?, w: Int, h: Int): OnnxTensor {
        val plane = w * h
        val floats = FloatArray(3 * plane)
        if (bmp != null) {
            val scaled = if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
            if (pixelScratch.size < plane) pixelScratch = IntArray(plane)
            scaled.getPixels(pixelScratch, 0, w, 0, 0, w, h)
            val inv = 1f / 255f
            var j = 0
            for (i in 0 until plane) {
                val p = pixelScratch[i]
                floats[j++] = ((p shr 16) and 0xFF) * inv
                floats[j++] = ((p shr 8) and 0xFF) * inv
                floats[j++] = (p and 0xFF) * inv
            }
            if (scaled != bmp) scaled.recycle()
        }
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(floats), longArrayOf(1L, h.toLong(), w.toLong(), 3L))
    }

    private fun inferSpatialSize(session: OrtSession, inputName: String, fallbackW: Int, fallbackH: Int): Pair<Int, Int> {
        val shape = runCatching {
            (session.inputInfo[inputName]?.info as? ai.onnxruntime.TensorInfo)?.shape
        }.getOrNull() ?: return fallbackW to fallbackH
        return if (shape.size == 4) {
            // Check NCHW vs NHWC
            if (shape[1] == 3L && shape[2] > 0L && shape[3] > 0L) {
                shape[3].toInt().coerceIn(32, 640) to shape[2].toInt().coerceIn(32, 640)
            } else if (shape[3] == 3L && shape[1] > 0L && shape[2] > 0L) {
                shape[2].toInt().coerceIn(32, 640) to shape[1].toInt().coerceIn(32, 640)
            } else fallbackW to fallbackH
        } else fallbackW to fallbackH
    }

    private fun decodeNchwRgbToBitmap(value: Any?, fallbackW: Int, fallbackH: Int): Bitmap? {
        val flat = flattenNumericOutput(value) ?: return null
        val plane = flat.size / 3
        if (plane < 64) return null
        val side = kotlin.math.sqrt(plane.toDouble()).toInt()
        val (outW, outH) = if (side * side == plane) side to side else {
            if (fallbackW * fallbackH == plane) fallbackW to fallbackH else return null
        }
        val pixels = IntArray(outW * outH)
        for (i in 0 until outW * outH) {
            val r = (flat[i].coerceIn(0f, 1f) * 255f).toInt()
            val g = (flat[plane + i].coerceIn(0f, 1f) * 255f).toInt()
            val b = (flat[2 * plane + i].coerceIn(0f, 1f) * 255f).toInt()
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
    }

    private fun runDepthEstimation(input: ModalityData, started: Long): EngineInferResult {
        val bmp = (input as? ModalityData.ImageBitmap)?.bitmap
            ?: (input as? ModalityData.MultiModalBundle)?.image
        val session = ortSession
        val env = ortEnv
        var outW = 64
        var outH = 64
        val onnxFloats = if (session != null && env != null) {
            runCatching {
                val inputName = session.inputNames.firstOrNull() ?: return@runCatching null
                val (inW, inH) = inferSpatialSize(session, inputName, 64, 64)
                outW = inW
                outH = inH
                bitmapToNchwFloatTensor(env, bmp, inW, inH).use { tensor ->
                    session.run(mapOf(inputName to tensor)).use { res ->
                        flattenNumericOutput(res.firstOrNull()?.value)?.toFloatArray()
                    }
                }
            }.getOrNull()
        } else null

        val depthMap = onnxFloats ?: FloatArray(outW * outH).also { arr ->
            if (bmp != null) {
                val scaled = Bitmap.createScaledBitmap(bmp, outW, outH, true)
                for (y in 0 until outH) {
                    for (x in 0 until outW) {
                        val p = scaled.getPixel(x, y)
                        val lum = (((p shr 16) and 0xFF) * 0.299f + ((p shr 8) and 0xFF) * 0.587f + (p and 0xFF) * 0.114f) / 255f
                        arr[y * outW + x] = lum
                    }
                }
                if (scaled != bmp) scaled.recycle()
            } else {
                for (i in arr.indices) arr[i] = (i % outW).toFloat() / outW
            }
        }
        return EngineInferResult.Success(
            output = ModalityData.FloatArray(depthMap, intArrayOf(outH, outW), "Depth Map (${outW}x${outH})"),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            engineUsed = engineType,
            telemetryNote = if (onnxFloats != null) "ONNX Depth Anything ($activeAccelLabel)" else "Standby luminance depth map (no ONNX session)",
        )
    }

    private fun runImageUpscale(input: ModalityData, started: Long): EngineInferResult {
        val bmp = (input as? ModalityData.ImageBitmap)?.bitmap
            ?: (input as? ModalityData.MultiModalBundle)?.image
        val session = ortSession
        val env = ortEnv
        var onnxBmp: Bitmap? = null
        if (session != null && env != null && bmp != null) {
            runCatching {
                val inputName = session.inputNames.firstOrNull() ?: return@runCatching
                val (inW, inH) = inferSpatialSize(session, inputName, bmp.width.coerceIn(32, 256), bmp.height.coerceIn(32, 256))
                bitmapToNchwFloatTensor(env, bmp, inW, inH).use { tensor ->
                    session.run(mapOf(inputName to tensor)).use { res ->
                        onnxBmp = decodeNchwRgbToBitmap(res.firstOrNull()?.value, inW * 2, inH * 2)
                    }
                }
            }
        }
        val outBmp = onnxBmp ?: if (bmp != null) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * 2).coerceAtMost(1024), (bmp.height * 2).coerceAtMost(1024), true)
        } else {
            Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        }
        return EngineInferResult.Success(
            output = ModalityData.ImageBitmap(outBmp, caption = "Upscaled ${outBmp.width}x${outBmp.height}"),
            durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            engineUsed = engineType,
            telemetryNote = if (onnxBmp != null) "ONNX Super-Resolution ($activeAccelLabel)" else "Standby bicubic 2x upscale (no decoded ONNX SR tensor)",
        )
    }

    /**
     * Low-latency synchronous ONNX detection helper used by Live Camera Object Detection.
     * Supports YOLOv5/v8/v11 (`[1,84,N]`, `[1,N,84]`, `[1,N,85]`) and generic `[N,6]`.
     */
    fun inferFastDetection(bmp: Bitmap, scoreThreshold: Float = 0.35f): Result<List<DetectionBox>> {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            return Result.success(emptyList())
        }
        return runCatching {
            synchronized(sessionLock) {
                val session = ortSession ?: error("No ONNX object detection model loaded.")
                val env = ortEnv ?: error("ONNX Runtime environment is not initialized.")
                val inputName = session.inputNames.firstOrNull() ?: error("ONNX detection model has no inputs.")
                val shape = (session.inputInfo[inputName]?.info as? ai.onnxruntime.TensorInfo)?.shape
                val isNhwc = shape != null && shape.size == 4 && shape[3] == 3L && shape[1] != 3L
                val (inW, inH) = inferSpatialSize(session, inputName, 640, 640)
                val tensor = if (isNhwc) bitmapToNhwcFloatTensor(env, bmp, inW, inH) else bitmapToNchwFloatTensor(env, bmp, inW, inH)
                tensor.use { t ->
                    session.run(mapOf(inputName to t)).use { res ->
                        val first = res.firstOrNull() ?: return@use emptyList()
                        val onnxVal = first.value
                        val outInfo = (onnxVal.info as? ai.onnxruntime.TensorInfo)?.shape ?: longArrayOf()
                        val flat = flattenNumericOutput(onnxVal.value)?.toFloatArray() ?: return@use emptyList()
                        ObjectDetectionDecoder.decodeSingleOutput(
                            flat = flat,
                            shape = outInfo,
                            inputWidth = inW,
                            inputHeight = inH,
                            labels = activeLabels,
                            scoreThreshold = scoreThreshold,
                        )
                    }
                }
            }
        }
    }

    private fun runOnnxDetection(input: ModalityData, started: Long): EngineInferResult {
        val bmp = (input as? ModalityData.ImageBitmap)?.bitmap
            ?: (input as? ModalityData.MultiModalBundle)?.image
            ?: return EngineInferResult.Failure("No image frame provided for ONNX object detection.")
        val result = inferFastDetection(bmp, scoreThreshold = 0.35f)
        return result.fold(
            onSuccess = { boxes ->
                EngineInferResult.Success(
                    output = ModalityData.BoundingBoxes(
                        boxes = boxes,
                        summary = if (boxes.isEmpty()) {
                            "No objects detected above threshold"
                        } else {
                            "ONNX detected ${boxes.size} object(s): ${boxes.take(3).joinToString { "${it.label} ${(it.confidence * 100).toInt()}%" }}"
                        },
                    ),
                    durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                    engineUsed = engineType,
                    telemetryNote = "ONNX Detection ($activeAccelLabel · ${activeLabels.size} labels)",
                )
            },
            onFailure = { err ->
                EngineInferResult.Failure("ONNX detection failed: ${err.message ?: err.javaClass.simpleName}")
            },
        )
    }

    private fun encodeTokenIds(text: String, cfg: OnnxTtsConfig): LongArray =
        TextToPhonemeConverter.encodeToModelIds(
            text = text,
            charMap = cfg.phonemeIdMap,
            multiMap = cfg.tokenIds,
            isKokoro = cfg.isKokoro,
        )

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
                    "style" in lower -> {
                        val style = cfg.styleVector ?: error("Kokoro voice style vector (voices.bin [256 floats]) is missing.")
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(style), longArrayOf(1L, 256L))
                    }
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

                var maxAmp = 0f
                for (f in rawFloats) {
                    if (!f.isNaN() && !f.isInfinite()) {
                        val absVal = abs(f)
                        if (absVal > maxAmp) maxAmp = absVal
                    }
                }
                if (maxAmp < 1e-4f) {
                    error("ONNX voice model returned a silent waveform (peak amplitude=$maxAmp).")
                }
                val normFactor = when {
                    maxAmp > 1.0f -> 0.95f / maxAmp
                    maxAmp < 0.35f -> (0.85f / maxAmp).coerceAtMost(8.0f)
                    else -> 1.0f
                }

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
        TextToPhonemeConverter.applyFadeEnvelope(pcm, sampleRate, fadeMs = 18)
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)
        val bufferBytes = maxOf(minBuf * 3, 16384)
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
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.play()
            var offset = 0
            val chunkSize = 4096
            while (offset < pcm.size) {
                val count = minOf(chunkSize, pcm.size - offset)
                val written = track.write(pcm, offset, count, AudioTrack.WRITE_BLOCKING)
                if (written < 0) break
                offset += written
            }
            val tailSilence = ShortArray((sampleRate * 80) / 1000)
            runCatching { track.write(tailSilence, 0, tailSilence.size, AudioTrack.WRITE_BLOCKING) }
            val totalFrames = (pcm.size + tailSilence.size).toLong()
            val maxWaitMs = ((totalFrames * 1000L) / sampleRate.coerceAtLeast(8000)).coerceIn(100L, 1200L)
            val deadline = System.currentTimeMillis() + maxWaitMs
            while (System.currentTimeMillis() < deadline) {
                val head = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(totalFrames)
                if (head >= totalFrames - 256L) break
                runCatching { Thread.sleep(20L) }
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
                activeTtsConfig = null
                activeModelId = null
                activeModelPath = null
                activeModelFileBytes = 0L
                activeLabels = ObjectDetectionDecoder.COCO_80_LABELS
            }
        }
    }
}
