package com.example.core.engines

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.util.Log
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModelSlot
import com.example.domain.model.SecondaryLoadAction
import com.example.domain.model.SlotRuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Dedicated offline Voice (TTS) Engine completely isolated from `llama.cpp`.
 *
 * Supports `.onnx` Piper/Kokoro voice models via Microsoft ONNX Runtime (`OrtSession`)
 * with strict **lazy-loading** (0 MB allocated while idle so Chat LLM stays resident),
 * automatic **idle unloading**, and graceful **low-RAM fallback** to Android's on-device
 * [TextToSpeech] so speaking never causes an OOM crash on 6 GB RAM phones.
 */
class TtsEngineManager(
    private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionLock = Any()

    private var ortEnv: OrtEnvironment? = null
    private var ortSession: OrtSession? = null
    private var loadedModelPath: String? = null
    private var activeModelEntity: InstalledModelEntity? = null
    private var activePiperConfig: PiperVoiceConfig? = null
    private var idleUnloadJob: Job? = null

    private var systemTts: TextToSpeech? = null
    @Volatile
    private var systemTtsReady: Boolean = false
    @Volatile
    private var autoUnloadEnabled: Boolean = true
    @Volatile
    private var lowRamAutoFallback: Boolean = false
    @Volatile
    private var useSystemDefaultTts: Boolean = false

    private val _state = MutableStateFlow(
        SlotRuntimeState(
            slot = ModelSlot.VOICE_TTS,
            assignedModelName = "Android System Voice (Opt-in)",
            engineLabel = "System TextToSpeech",
            residency = EngineResidencyState.UNASSIGNED,
            statusDetail = "Assign an offline .onnx voice (Piper/Kokoro) or enable System Default TTS.",
        ),
    )
    val state: StateFlow<SlotRuntimeState> = _state.asStateFlow()

    data class PiperVoiceConfig(
        val sampleRate: Int = 22050,
        val noiseScale: Float = 0.667f,
        val lengthScale: Float = 1.0f,
        val noiseW: Float = 0.8f,
        val phonemeIdMap: Map<Char, Long> = emptyMap(),
    )

    data class SpeakResult(
        val spokeWithDedicatedOnnx: Boolean,
        val usedSystemFallback: Boolean,
        val message: String,
        val success: Boolean = spokeWithDedicatedOnnx || usedSystemFallback,
    )

    fun warmSystemTtsDelayed(delayMs: Long = 850L) {
        if (!useSystemDefaultTts) return
        scope.launch {
            if (delayMs > 0L) delay(delayMs)
            ensureSystemTtsInitialized()
        }
    }

    private fun ensureSystemTtsInitialized() {
        if (!useSystemDefaultTts) return
        if (systemTts != null) return
        runCatching {
            systemTts = TextToSpeech(context.applicationContext) { status ->
                systemTtsReady = status == TextToSpeech.SUCCESS
                if (systemTtsReady) {
                    runCatching { systemTts?.language = Locale.getDefault() }
                }
            }
        }
    }

    fun configureLifecycle(
        autoUnload: Boolean,
        lowRamFallback: Boolean,
        explicitSystemTts: Boolean = useSystemDefaultTts,
    ) {
        autoUnloadEnabled = autoUnload
        lowRamAutoFallback = lowRamFallback
        useSystemDefaultTts = explicitSystemTts
        if (!explicitSystemTts && activeModelEntity != null) {
            runCatching { systemTts?.stop() }
        } else if (explicitSystemTts && systemTts == null) {
            ensureSystemTtsInitialized()
        }
    }

    /**
     * Assigns & validates a TTS model (`.onnx` Piper/Kokoro or null for explicit System Voice).
     */
    fun assignModel(model: InstalledModelEntity?) {
        unloadOnnxSession(reason = "Voice slot reassigned")
        activeModelEntity = model
        if (model == null) {
            _state.value = SlotRuntimeState(
                slot = ModelSlot.VOICE_TTS,
                assignedModelId = null,
                assignedModelName = "Android System Voice",
                engineLabel = "System TextToSpeech",
                residency = if (useSystemDefaultTts) EngineResidencyState.UNLOADED_LOW_RAM else EngineResidencyState.UNASSIGNED,
                estimatedRamBytes = 0L,
                statusDetail = if (useSystemDefaultTts) {
                    "System Default TTS explicitly enabled."
                } else {
                    "No offline TTS voice assigned."
                },
            )
            return
        }

        val file = File(model.localPath)
        val hasJson = findSidecarJson(file) != null
        val note = when {
            !file.exists() -> "Voice file missing on disk (${model.fileName})"
            !file.extension.equals("onnx", ignoreCase = true) ->
                "Unsupported TTS extension .${file.extension} (requires .onnx + .onnx.json)"
            hasJson -> "ONNX Runtime TTS ready (${file.name} + .json)"
            else -> "Missing companion ${file.name}.json phoneme config"
        }

        _state.value = SlotRuntimeState(
            slot = ModelSlot.VOICE_TTS,
            assignedModelId = model.id,
            assignedModelName = model.displayName,
            engineLabel = "ONNX Runtime TTS",
            residency = if (file.exists() && hasJson && file.extension.equals("onnx", ignoreCase = true)) {
                EngineResidencyState.IDLE_LAZY
            } else {
                EngineResidencyState.ERROR
            },
            estimatedRamBytes = 0L,
            statusDetail = note,
        )
    }

    suspend fun warmUpAssignedModel(): Result<String> = withContext(Dispatchers.IO) {
        val assigned = activeModelEntity
            ?: return@withContext Result.failure(IllegalStateException("No offline TTS model assigned."))
        val file = File(assigned.localPath)
        if (!file.exists() || !file.isFile) {
            val err = "Offline TTS file missing: ${assigned.fileName}"
            _state.value = _state.value.copy(residency = EngineResidencyState.ERROR, statusDetail = err)
            return@withContext Result.failure(IllegalStateException(err))
        }
        if (!file.extension.equals("onnx", ignoreCase = true)) {
            val err = "Offline TTS requires .onnx weights (got .${file.extension})."
            _state.value = _state.value.copy(residency = EngineResidencyState.ERROR, statusDetail = err)
            return@withContext Result.failure(IllegalArgumentException(err))
        }
        val cfg = loadPiperConfig(file)
        if (cfg == null || cfg.phonemeIdMap.isEmpty()) {
            val err = "Missing companion '${file.name}.json' (phoneme_id_map) for ${assigned.displayName}."
            _state.value = _state.value.copy(residency = EngineResidencyState.ERROR, statusDetail = err)
            return@withContext Result.failure(IllegalStateException(err))
        }
        return@withContext try {
            synchronized(sessionLock) {
                ortSession?.runCatching { close() }
                val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
                val sess = createOptimizedTtsSession(env, file.absolutePath)
                val inputs = sess.inputNames
                val isKokoro = "input_ids" in inputs && "style" in inputs && "speed" in inputs
                val isPiper = "input" in inputs && "input_lengths" in inputs
                if (!isKokoro && !isPiper) {
                    runCatching { sess.close() }
                    error("ONNX graph missing required TTS tensors. Expected Piper ('input', 'input_lengths') or Kokoro ('input_ids', 'style', 'speed'); found: ${inputs.joinToString()}.")
                }
                ortSession = sess
                loadedModelPath = file.absolutePath
                activePiperConfig = cfg
            }
            val estBytes = MultiModelCoordinator.estimateSecondaryRamBytes(assigned)
            val msg = "Offline ONNX TTS warm: ${assigned.displayName} (${cfg.sampleRate} Hz)"
            _state.value = _state.value.copy(
                residency = EngineResidencyState.ACTIVE_IN_RAM,
                estimatedRamBytes = estBytes,
                statusDetail = msg,
            )
            Result.success(msg)
        } catch (t: Throwable) {
            val err = "Offline ONNX TTS init failed: ${t.message ?: t.javaClass.simpleName}"
            unloadOnnxSession(reason = err)
            _state.value = _state.value.copy(residency = EngineResidencyState.ERROR, statusDetail = err)
            Result.failure(IllegalStateException(err, t))
        }
    }

    /**
     * Speaks [cleanText] strictly with the active offline ONNX TTS engine unless the user has
     * explicitly enabled [useSystemDefaultTts].
     * Never silently falls back to Android `TextToSpeech` when an offline model fails.
     */
    suspend fun speak(
        cleanText: String,
        hardwareProfile: HardwareProfile,
        currentLoadedSnapshot: MultiModelSlotSnapshotSnapshotProvider,
        unloadSlotCallback: (ModelSlot) -> Unit,
    ): SpeakResult = withContext(Dispatchers.IO) {
        if (cleanText.isBlank()) {
            return@withContext SpeakResult(false, false, "Nothing to speak.", success = false)
        }

        if (useSystemDefaultTts) {
            speakViaSystemTts(cleanText)
            return@withContext if (systemTtsReady) {
                SpeakResult(false, true, "Speaking via Android System Default TTS (opt-in).", success = true)
            } else {
                SpeakResult(false, false, "Android System Default TTS is initializing — tap Speak again shortly.", success = false)
            }
        }

        val assigned = activeModelEntity
        if (assigned == null) {
            return@withContext SpeakResult(
                spokeWithDedicatedOnnx = false,
                usedSystemFallback = false,
                message = "No offline TTS voice assigned. Assign a Piper/Kokoro .onnx model in Monitor or enable 'Use System Default TTS'.",
                success = false,
            )
        }

        val modelFile = File(assigned.localPath)
        if (!modelFile.exists() || !modelFile.isFile) {
            val err = "Offline TTS failed: weight file missing on disk (${assigned.fileName})."
            _state.value = _state.value.copy(
                residency = EngineResidencyState.ERROR,
                statusDetail = err,
            )
            return@withContext SpeakResult(false, false, err, success = false)
        }

        val estBytes = MultiModelCoordinator.estimateSecondaryRamBytes(assigned)
        val snapshot = currentLoadedSnapshot.currentSnapshot()
        val memDecision = MultiModelCoordinator.evaluateSecondaryLoad(
            targetSlot = ModelSlot.VOICE_TTS,
            targetModelBytes = estBytes,
            profile = hardwareProfile,
            snapshot = snapshot,
        )

        if (memDecision.action == SecondaryLoadAction.UNLOAD_OTHER_SECONDARY_THEN_LOAD) {
            memDecision.slotsToUnloadFirst.forEach(unloadSlotCallback)
        }

        if (!modelFile.extension.equals("onnx", ignoreCase = true)) {
            val err = "Offline TTS failed: ${assigned.fileName} is not an ONNX Runtime voice (.onnx + .onnx.json)."
            _state.value = _state.value.copy(
                residency = EngineResidencyState.ERROR,
                statusDetail = err,
            )
            return@withContext SpeakResult(false, false, err, success = false)
        }

        val onnxAttempt = trySpeakWithOnnx(assigned, modelFile, cleanText, estBytes)
        if (onnxAttempt.spokeWithDedicatedOnnx && autoUnloadEnabled) {
            scheduleIdleAutoUnload()
        }
        onnxAttempt
    }

    private fun trySpeakWithOnnx(
        assigned: InstalledModelEntity,
        modelFile: File,
        cleanText: String,
        estBytes: Long,
    ): SpeakResult {
        _state.value = _state.value.copy(
            residency = EngineResidencyState.LOADING,
            statusDetail = "Loading ${assigned.fileName} into ONNX Runtime…",
        )
        return try {
            synchronized(sessionLock) {
                if (ortSession == null || loadedModelPath != modelFile.absolutePath) {
                    ortSession?.runCatching { close() }
                    val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
                    ortSession = createOptimizedTtsSession(env, modelFile.absolutePath)
                    loadedModelPath = modelFile.absolutePath
                    activePiperConfig = loadPiperConfig(modelFile)
                }
            }

            val session = ortSession!!
            val env = ortEnv!!
            val cfg = activePiperConfig
            if (cfg == null || cfg.phonemeIdMap.isEmpty()) {
                val err = "Offline TTS failed: missing or empty '${modelFile.name}.json' phoneme_id_map companion config."
                _state.value = _state.value.copy(
                    residency = EngineResidencyState.ERROR,
                    statusDetail = err,
                )
                return SpeakResult(false, false, err, success = false)
            }

            val inputNames = session.inputNames
            val isKokoro = "input_ids" in inputNames && "style" in inputNames && "speed" in inputNames
            val isPiper = "input" in inputNames && "input_lengths" in inputNames
            if (!isKokoro && !isPiper) {
                val err = "Offline TTS failed: ONNX graph missing required TTS tensors. Expected Piper ('input', 'input_lengths') or Kokoro ('input_ids', 'style', 'speed'); found: ${inputNames.joinToString()}."
                _state.value = _state.value.copy(
                    residency = EngineResidencyState.ERROR,
                    statusDetail = err,
                )
                return SpeakResult(false, false, err, success = false)
            }

            _state.value = _state.value.copy(
                residency = EngineResidencyState.ACTIVE_IN_RAM,
                estimatedRamBytes = estBytes,
                statusDetail = "Active TTS: ${assigned.displayName} (Offline ONNX · ${cfg.sampleRate} Hz)",
            )

            val pcm = synthesizeTtsPcm(env, session, cfg, cleanText)
                ?: return SpeakResult(
                    spokeWithDedicatedOnnx = false,
                    usedSystemFallback = false,
                    message = "Offline TTS synthesis returned empty waveform for ${assigned.displayName}.",
                    success = false,
                )

            if (pcm.isEmpty()) {
                return SpeakResult(false, false, "Offline TTS generated zero PCM samples.", success = false)
            }

            playPcm16Streaming(pcm, cfg.sampleRate)
            SpeakResult(
                spokeWithDedicatedOnnx = true,
                usedSystemFallback = false,
                message = "Spoke offline with ${assigned.displayName} (${cfg.sampleRate} Hz PCM).",
                success = true,
            )
        } catch (oom: OutOfMemoryError) {
            unloadOnnxSession(reason = "OutOfMemoryError during ONNX TTS")
            _state.value = _state.value.copy(
                residency = EngineResidencyState.ERROR,
                estimatedRamBytes = 0L,
                statusDetail = "Out of memory loading ${assigned.displayName}.",
            )
            SpeakResult(false, false, "Out of memory loading ONNX TTS (${assigned.displayName}).", success = false)
        } catch (t: Throwable) {
            val msg = t.message ?: t.javaClass.simpleName
            runCatching { Log.e(TAG, "ONNX TTS native error: $msg", t) }
            unloadOnnxSession(reason = "ONNX error: ${msg.take(64)}")
            _state.value = _state.value.copy(
                residency = EngineResidencyState.ERROR,
                estimatedRamBytes = 0L,
                statusDetail = "ONNX TTS error: $msg",
            )
            SpeakResult(false, false, "Offline ONNX TTS failed: $msg", success = false)
        }
    }

    private fun createOptimizedTtsSession(env: OrtEnvironment, modelPath: String): OrtSession {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        fun buildOpts(useXnnpack: Boolean): OrtSession.SessionOptions = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setInterOpNumThreads(1)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setMemoryPatternOptimization(true)
            setCPUArenaAllocator(true)
            runCatching { addConfigEntry("session.intra_op.allow_spinning", "1") }
            if (useXnnpack) {
                runCatching { addXnnpack(mapOf("intra_op_num_threads" to threads.toString())) }
            }
        }
        return runCatching {
            val opts = buildOpts(useXnnpack = true)
            try {
                env.createSession(modelPath, opts)
            } finally {
                runCatching { opts.close() }
            }
        }.getOrElse {
            val opts = buildOpts(useXnnpack = false)
            try {
                env.createSession(modelPath, opts)
            } finally {
                runCatching { opts.close() }
            }
        }
    }

    private fun synthesizeTtsPcm(
        env: OrtEnvironment,
        session: OrtSession,
        cfg: PiperVoiceConfig,
        text: String,
    ): ShortArray? = runCatching {
        val prevPriority = runCatching {
            val tid = android.os.Process.myTid()
            val cur = android.os.Process.getThreadPriority(tid)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            cur
        }.getOrNull()
        val ids = encodeApproxPiperPhonemeIds(text, cfg.phonemeIdMap)
        if (ids.isEmpty()) {
            if (prevPriority != null) runCatching { android.os.Process.setThreadPriority(prevPriority) }
            return@runCatching null
        }

        val inputNames = session.inputNames
        val isKokoro = "input_ids" in inputNames && "style" in inputNames && "speed" in inputNames

        val feeds = mutableMapOf<String, OnnxTensor>()
        val tensorsToClose = ArrayList<OnnxTensor>()

        try {
            if (isKokoro) {
                val inputShape = longArrayOf(1L, ids.size.toLong())
                val inputTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), inputShape)
                tensorsToClose.add(inputTensor)
                feeds["input_ids"] = inputTensor

                val styleShape = longArrayOf(1L, 256L)
                val styleData = FloatArray(256) { 0.15f }
                val styleTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(styleData), styleShape)
                tensorsToClose.add(styleTensor)
                feeds["style"] = styleTensor

                val speedShape = longArrayOf(1L)
                val speedTensor = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(cfg.lengthScale)), speedShape)
                tensorsToClose.add(speedTensor)
                feeds["speed"] = speedTensor
            } else {
                val inputShape = longArrayOf(1L, ids.size.toLong())
                val lenShape = longArrayOf(1L)
                val scaleShape = longArrayOf(3L)

                val inputTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), inputShape)
                tensorsToClose.add(inputTensor)
                feeds["input"] = inputTensor

                val lenTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(ids.size.toLong())), lenShape)
                tensorsToClose.add(lenTensor)
                feeds["input_lengths"] = lenTensor

                val scalesTensor = OnnxTensor.createTensor(
                    env,
                    FloatBuffer.wrap(floatArrayOf(cfg.noiseScale, cfg.lengthScale, cfg.noiseW)),
                    scaleShape,
                )
                tensorsToClose.add(scalesTensor)
                if ("scales" in inputNames) {
                    feeds["scales"] = scalesTensor
                }

                if ("sid" in inputNames) {
                    val sidTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(0L)), longArrayOf(1L))
                    tensorsToClose.add(sidTensor)
                    feeds["sid"] = sidTensor
                }
            }

            session.run(feeds).use { result ->
                val rawVal = result[0].value
                val floats = flattenFloatAudio(rawVal) ?: return@runCatching null
                var maxAmp = 0.01f
                for (f in floats) {
                    val abs = kotlin.math.abs(f)
                    if (abs > maxAmp && !f.isNaN() && !f.isInfinite()) maxAmp = abs
                }
                val normFactor = if (maxAmp > 1.0f) 1.0f / maxAmp else 1.0f

                ShortArray(floats.size) { i ->
                    val f = floats[i]
                    val clean = if (f.isNaN() || f.isInfinite()) 0f else f
                    (clean * normFactor).coerceIn(-1f, 1f).let { (it * 32767f).roundToInt().toShort() }
                }
            }
        } finally {
            tensorsToClose.forEach { runCatching { it.close() } }
            if (prevPriority != null) {
                runCatching { android.os.Process.setThreadPriority(prevPriority) }
            }
        }
    }.getOrNull()

    private fun flattenFloatAudio(value: Any?): FloatArray? {
        val out = ArrayList<Float>()
        fun recurse(node: Any?) {
            when (node) {
                is FloatArray -> node.forEach { out.add(if (it.isNaN() || it.isInfinite()) 0f else it) }
                is DoubleArray -> node.forEach { out.add(if (it.isNaN() || it.isInfinite()) 0f else it.toFloat()) }
                is Array<*> -> node.forEach { recurse(it) }
                is Float -> out.add(if (node.isNaN() || node.isInfinite()) 0f else node)
                is Double -> out.add(if (node.isNaN() || node.isInfinite()) 0f else node.toFloat())
            }
        }
        recurse(value)
        return out.takeIf { it.isNotEmpty() }?.toFloatArray()
    }

    private fun playPcm16Streaming(samples: ShortArray, sampleRate: Int) {
        if (samples.isEmpty()) return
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
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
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
            while (offset < samples.size) {
                val count = minOf(chunkSize, samples.size - offset)
                val written = track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                if (written < 0) break
                offset += written
            }
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun findSidecarJson(onnxFile: File): File? {
        val direct = File("${onnxFile.absolutePath}.json")
        if (direct.exists() && direct.isFile) return direct
        val sibling = File(onnxFile.parentFile, "${onnxFile.nameWithoutExtension}.json")
        if (sibling.exists() && sibling.isFile) return sibling
        val configJson = File(onnxFile.parentFile, "config.json")
        return configJson.takeIf { it.exists() && it.isFile }
    }

    private fun loadPiperConfig(onnxFile: File): PiperVoiceConfig {
        val jsonFile = findSidecarJson(onnxFile)
        val defaultMap = buildMap {
            put('^', 1L)
            put('$', 2L)
            put('_', 0L)
            put(' ', 3L)
            for (i in 'a'..'z') {
                put(i, (i - 'a' + 4).toLong())
            }
        }
        if (jsonFile == null || !jsonFile.exists()) {
            return PiperVoiceConfig(sampleRate = 22050, phonemeIdMap = defaultMap)
        }
        return runCatching {
            val root = JSONObject(jsonFile.readText())
            val audio = root.optJSONObject("audio")
            val infer = root.optJSONObject("inference")
            val mapObj = root.optJSONObject("phoneme_id_map")
            val map = buildMap<Char, Long> {
                if (mapObj != null) {
                    val keys = mapObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (k.length == 1) {
                            val arr = mapObj.optJSONArray(k)
                            if (arr != null && arr.length() > 0) {
                                put(k[0], arr.optLong(0, 0L))
                            }
                        }
                    }
                }
                if (isEmpty()) {
                    putAll(defaultMap)
                }
            }
            PiperVoiceConfig(
                sampleRate = audio?.optInt("sample_rate", 22050) ?: 22050,
                noiseScale = infer?.optDouble("noise_scale", 0.667)?.toFloat() ?: 0.667f,
                lengthScale = infer?.optDouble("length_scale", 1.0)?.toFloat() ?: 1.0f,
                noiseW = infer?.optDouble("noise_w", 0.8)?.toFloat() ?: 0.8f,
                phonemeIdMap = map,
            )
        }.getOrElse {
            PiperVoiceConfig(sampleRate = 22050, phonemeIdMap = defaultMap)
        }
    }

    private fun encodeApproxPiperPhonemeIds(text: String, map: Map<Char, Long>): LongArray {
        val bos = map['^'] ?: 1L
        val eos = map['$'] ?: 2L
        val pad = map['_'] ?: 0L
        val space = map[' '] ?: 3L
        val out = ArrayList<Long>(text.length * 2 + 4)
        out.add(bos)
        out.add(pad)
        for (ch in text.lowercase(Locale.US)) {
            val id = map[ch] ?: if (ch.isWhitespace()) space else map['a'] ?: 4L
            out.add(id)
            out.add(pad)
        }
        out.add(eos)
        return out.toLongArray()
    }

    private fun speakViaSystemTts(cleanText: String) {
        ensureSystemTtsInitialized()
        if (systemTtsReady) {
            systemTts?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, "lv_tts_${System.currentTimeMillis()}")
        }
    }

    private fun scheduleIdleAutoUnload() {
        idleUnloadJob?.cancel()
        if (!autoUnloadEnabled) return
        idleUnloadJob = scope.launch {
            delay(IDLE_UNLOAD_DELAY_MS)
            if (ortSession != null) {
                unloadOnnxSession(reason = "Auto-unloaded after idle to free RAM for Chat LLM")
            }
        }
    }

    fun unloadOnnxSession(reason: String = "Unloaded to free RAM") {
        idleUnloadJob?.cancel()
        synchronized(sessionLock) {
            runCatching { ortSession?.close() }
            ortSession = null
            loadedModelPath = null
            activePiperConfig = null
        }
        val assigned = activeModelEntity
        if (assigned != null) {
            _state.value = _state.value.copy(
                residency = EngineResidencyState.IDLE_LAZY,
                estimatedRamBytes = 0L,
                statusDetail = reason,
            )
        }
    }

    fun isSessionLoadedInRam(): Boolean = synchronized(sessionLock) { ortSession != null }

    fun release() {
        unloadOnnxSession("Engine released")
        runCatching { ortEnv?.close() }
        ortEnv = null
        runCatching { systemTts?.shutdown() }
        systemTts = null
        systemTtsReady = false
    }

    companion object {
        private const val TAG = "TtsEngineManager"
        private const val IDLE_UNLOAD_DELAY_MS = 25_000L
    }
}

fun interface MultiModelSlotSnapshotSnapshotProvider {
    fun currentSnapshot(): com.example.domain.model.MultiModelSlotSnapshot
}
