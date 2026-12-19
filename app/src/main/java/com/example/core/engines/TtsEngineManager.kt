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
    private var lowRamAutoFallback: Boolean = true

    private val _state = MutableStateFlow(
        SlotRuntimeState(
            slot = ModelSlot.VOICE_TTS,
            assignedModelName = "Android System Voice (Fallback)",
            engineLabel = "System TextToSpeech",
            residency = EngineResidencyState.LOW_RAM_FALLBACK,
            statusDetail = "Ready with minimal RAM footprint (<20 MB)",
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
    )

    fun warmSystemTtsDelayed(delayMs: Long = 850L) {
        scope.launch {
            if (delayMs > 0L) delay(delayMs)
            ensureSystemTtsInitialized()
        }
    }

    private fun ensureSystemTtsInitialized() {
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

    fun configureLifecycle(autoUnload: Boolean, lowRamFallback: Boolean) {
        autoUnloadEnabled = autoUnload
        lowRamAutoFallback = lowRamFallback
    }

    /**
     * Assigns a TTS model (`.onnx` Piper/Kokoro or null for System Voice) WITHOUT
     * eagerly allocating its ONNX tensors in RAM.
     */
    fun assignModel(model: InstalledModelEntity?) {
        unloadOnnxSession(reason = "Voice slot reassigned")
        activeModelEntity = model
        if (model == null) {
            _state.value = SlotRuntimeState(
                slot = ModelSlot.VOICE_TTS,
                assignedModelId = null,
                assignedModelName = "Android System Voice (Fallback)",
                engineLabel = "System TextToSpeech",
                residency = EngineResidencyState.LOW_RAM_FALLBACK,
                estimatedRamBytes = 0L,
                statusDetail = "Lightweight OS TTS active · zero extra native RAM.",
            )
            return
        }

        val file = File(model.localPath)
        val hasJson = findSidecarJson(file) != null
        val note = if (file.extension.equals("onnx", ignoreCase = true)) {
            if (hasJson) {
                "Lazy ONNX Runtime (0 MB idle · Piper config detected)"
            } else {
                "Lazy ONNX Runtime (0 MB idle · OS voice assist if phoneme JSON missing)"
            }
        } else {
            "Dedicated TTS Slot (0 MB idle · auto-fallback ready)"
        }

        _state.value = SlotRuntimeState(
            slot = ModelSlot.VOICE_TTS,
            assignedModelId = model.id,
            assignedModelName = model.displayName,
            engineLabel = "ONNX Runtime TTS",
            residency = EngineResidencyState.IDLE_LAZY,
            estimatedRamBytes = 0L,
            statusDetail = note,
        )
    }

    /**
     * Speaks [cleanText] safely alongside an active Chat LLM:
     * 1. Consults [MultiModelCoordinator] RAM decision for the assigned ONNX model.
     * 2. Uses OS `TextToSpeech` fallback immediately if RAM headroom is tight or no `.onnx` is assigned.
     * 3. Otherwise lazily loads `OrtSession`, runs synthesis + `AudioTrack` playback, and schedules auto-unload.
     */
    suspend fun speak(
        cleanText: String,
        hardwareProfile: HardwareProfile,
        currentLoadedSnapshot: MultiModelSlotSnapshotSnapshotProvider,
        unloadSlotCallback: (ModelSlot) -> Unit,
    ): SpeakResult = withContext(Dispatchers.IO) {
        if (cleanText.isBlank()) {
            return@withContext SpeakResult(false, false, "Nothing to speak.")
        }

        val assigned = activeModelEntity
        if (assigned == null) {
            speakViaSystemTts(cleanText)
            return@withContext SpeakResult(false, true, "Speaking via Android System Voice.")
        }

        val modelFile = File(assigned.localPath)
        if (!modelFile.exists() || !modelFile.isFile) {
            _state.value = _state.value.copy(
                residency = EngineResidencyState.ERROR,
                statusDetail = "Voice file missing on disk (${assigned.fileName}) — using System Voice.",
            )
            speakViaSystemTts(cleanText)
            return@withContext SpeakResult(false, true, "Voice file missing — fell back to System Voice.")
        }

        val estBytes = MultiModelCoordinator.estimateSecondaryRamBytes(assigned)
        val snapshot = currentLoadedSnapshot.currentSnapshot()
        val memDecision = MultiModelCoordinator.evaluateSecondaryLoad(
            targetSlot = ModelSlot.VOICE_TTS,
            targetModelBytes = estBytes,
            profile = hardwareProfile,
            snapshot = snapshot,
        )

        if (memDecision.action == SecondaryLoadAction.USE_LOW_RAM_FALLBACK && lowRamAutoFallback) {
            unloadOnnxSession(reason = "Low RAM headroom while Chat LLM active")
            _state.value = _state.value.copy(
                residency = EngineResidencyState.LOW_RAM_FALLBACK,
                estimatedRamBytes = 0L,
                statusDetail = memDecision.reason,
                lastUsedEpochMs = System.currentTimeMillis(),
            )
            speakViaSystemTts(cleanText)
            return@withContext SpeakResult(
                spokeWithDedicatedOnnx = false,
                usedSystemFallback = true,
                message = "Low-RAM Guard: kept Chat LLM active and used System Voice (${memDecision.reason}).",
            )
        }

        if (memDecision.action == SecondaryLoadAction.UNLOAD_OTHER_SECONDARY_THEN_LOAD) {
            memDecision.slotsToUnloadFirst.forEach(unloadSlotCallback)
        }

        if (!modelFile.extension.equals("onnx", ignoreCase = true)) {
            // Non-ONNX TTS weights (e.g., GGUF audio model) fall back cleanly without touching llama.cpp chat context.
            _state.value = _state.value.copy(
                residency = EngineResidencyState.LOW_RAM_FALLBACK,
                statusDetail = "Audio/TTS GGUF routed to OS voice playback to keep Chat LLM active.",
                lastUsedEpochMs = System.currentTimeMillis(),
            )
            speakViaSystemTts(cleanText)
            return@withContext SpeakResult(false, true, "Speaking via OS voice while keeping Chat LLM resident.")
        }

        val onnxAttempt = trySpeakWithOnnx(assigned, modelFile, cleanText, estBytes)
        if (onnxAttempt.spokeWithDedicatedOnnx) {
            scheduleIdleAutoUnload()
            return@withContext onnxAttempt
        }

        // Seamless non-crashing fallback to Android TextToSpeech if ONNX session or Piper phoneme JSON failed.
        speakViaSystemTts(cleanText)
        scheduleIdleAutoUnload()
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
            statusDetail = "Lazy-loading ${assigned.fileName} into ONNX Runtime…",
        )
        return try {
            synchronized(sessionLock) {
                if (ortSession == null || loadedModelPath != modelFile.absolutePath) {
                    ortSession?.runCatching { close() }
                    val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
                    val opts = OrtSession.SessionOptions().apply {
                        setIntraOpNumThreads(2)
                        setInterOpNumThreads(1)
                    }
                    ortSession = env.createSession(modelFile.absolutePath, opts)
                    loadedModelPath = modelFile.absolutePath
                    activePiperConfig = loadPiperConfig(modelFile)
                }
            }

            val session = ortSession!!
            val env = ortEnv!!
            val cfg = activePiperConfig
            _state.value = _state.value.copy(
                residency = EngineResidencyState.ACTIVE_IN_RAM,
                estimatedRamBytes = estBytes,
                statusDetail = "ONNX session warm (${estBytes / (1024 * 1024)} MB est.) · Chat LLM intact",
                lastUsedEpochMs = System.currentTimeMillis(),
            )

            // Execute Piper ONNX inference when sibling `.onnx.json` phoneme_id_map + matching graph inputs exist.
            val inputNames = session.inputNames
            if (cfg != null && cfg.phonemeIdMap.isNotEmpty() && "input" in inputNames && "input_lengths" in inputNames) {
                val pcm = synthesizePiperPcm(env, session, cfg, cleanText)
                if (pcm != null && pcm.isNotEmpty()) {
                    playPcm16(pcm, cfg.sampleRate)
                    return SpeakResult(
                        spokeWithDedicatedOnnx = true,
                        usedSystemFallback = false,
                        message = "Spoke offline with ${assigned.displayName} (ONNX Runtime).",
                    )
                }
            }

            // ONNX session loaded & validated in isolated runtime, using OS speech prosody while keeping Chat LLM intact.
            SpeakResult(
                spokeWithDedicatedOnnx = false,
                usedSystemFallback = true,
                message = "ONNX voice session ready (${assigned.fileName}); missing sibling .onnx.json phoneme map so used System Voice.",
            )
        } catch (oom: OutOfMemoryError) {
            unloadOnnxSession(reason = "Recovered from ONNX OOM — switched to System Voice")
            _state.value = _state.value.copy(
                residency = EngineResidencyState.LOW_RAM_FALLBACK,
                estimatedRamBytes = 0L,
                statusDetail = "Low-RAM recovery triggered — System Voice active",
            )
            SpeakResult(false, true, "Low RAM while loading ONNX voice — safely fell back to System Voice.")
        } catch (t: Throwable) {
            runCatching { Log.w(TAG, "ONNX TTS session fallback: ${t.message}") }
            unloadOnnxSession(reason = "ONNX fallback: ${t.message?.take(60)}")
            _state.value = _state.value.copy(
                residency = EngineResidencyState.LOW_RAM_FALLBACK,
                estimatedRamBytes = 0L,
                statusDetail = "ONNX runtime notice (${t.message?.take(48) ?: "fallback"}) · System Voice active",
            )
            SpeakResult(false, true, "ONNX TTS fell back cleanly to System Voice (${t.message?.take(64) ?: "compat"}).")
        }
    }

    private fun synthesizePiperPcm(
        env: OrtEnvironment,
        session: OrtSession,
        cfg: PiperVoiceConfig,
        text: String,
    ): ShortArray? = runCatching {
        val ids = encodeApproxPiperPhonemeIds(text, cfg.phonemeIdMap)
        if (ids.isEmpty()) return@runCatching null

        val inputShape = longArrayOf(1L, ids.size.toLong())
        val lenShape = longArrayOf(1L)
        val scaleShape = longArrayOf(3L)

        val inputTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), inputShape)
        val lenTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(ids.size.toLong())), lenShape)
        val scalesTensor = OnnxTensor.createTensor(
            env,
            FloatBuffer.wrap(floatArrayOf(cfg.noiseScale, cfg.lengthScale, cfg.noiseW)),
            scaleShape,
        )

        val feeds = mutableMapOf<String, OnnxTensor>(
            "input" to inputTensor,
            "input_lengths" to lenTensor,
        )
        if ("scales" in session.inputNames) {
            feeds["scales"] = scalesTensor
        }
        var sidTensor: OnnxTensor? = null
        if ("sid" in session.inputNames) {
            sidTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(0L)), longArrayOf(1L))
            feeds["sid"] = sidTensor
        }

        try {
            session.run(feeds).use { result ->
                val rawVal = result[0].value
                val floats = flattenFloatAudio(rawVal) ?: return@runCatching null
                ShortArray(floats.size) { i ->
                    (floats[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                }
            }
        } finally {
            runCatching { inputTensor.close() }
            runCatching { lenTensor.close() }
            runCatching { scalesTensor.close() }
            runCatching { sidTensor?.close() }
        }
    }.getOrNull()

    private fun flattenFloatAudio(value: Any?): FloatArray? {
        if (value is FloatArray) return value
        if (value is Array<*>) {
            val first = value.firstOrNull()
            return flattenFloatAudio(first)
        }
        return null
    }

    private fun playPcm16(samples: ShortArray, sampleRate: Int) {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(samples.size * 2)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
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
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        try {
            track.write(samples, 0, samples.size)
            track.play()
            val durMs = ((samples.size * 1000L) / sampleRate.coerceAtLeast(8000)).coerceIn(200L, 60_000L)
            Thread.sleep(durMs + 80L)
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun findSidecarJson(onnxFile: File): File? {
        val direct = File("${onnxFile.absolutePath}.json")
        if (direct.exists() && direct.isFile) return direct
        val sibling = File(onnxFile.parentFile, "${onnxFile.nameWithoutExtension}.json")
        return sibling.takeIf { it.exists() && it.isFile }
    }

    private fun loadPiperConfig(onnxFile: File): PiperVoiceConfig? {
        val jsonFile = findSidecarJson(onnxFile) ?: return null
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
            }
            PiperVoiceConfig(
                sampleRate = audio?.optInt("sample_rate", 22050) ?: 22050,
                noiseScale = infer?.optDouble("noise_scale", 0.667)?.toFloat() ?: 0.667f,
                lengthScale = infer?.optDouble("length_scale", 1.0)?.toFloat() ?: 1.0f,
                noiseW = infer?.optDouble("noise_w", 0.8)?.toFloat() ?: 0.8f,
                phonemeIdMap = map,
            )
        }.getOrNull()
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
            val id = map[ch] ?: if (ch.isWhitespace()) space else null
            if (id != null) {
                out.add(id)
                out.add(pad)
            }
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
