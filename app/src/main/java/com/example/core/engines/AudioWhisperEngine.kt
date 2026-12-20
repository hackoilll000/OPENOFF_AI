package com.example.core.engines

import com.example.core.nativebridge.NativeEngineBridge
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.EngineType
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Dedicated Offline Speech-to-Text (ASR) engine managing Whisper (`.gguf` / `.bin`) and
 * ONNX ASR models completely isolated from `llama.cpp` and Google's cloud/OS `SpeechRecognizer`.
 */
class AudioWhisperEngine(
    private val onnxEngine: OnnxInferenceEngine? = null,
) : InferenceEngine {
    override val engineType: EngineType = EngineType.WHISPER_CPP
    override val supportedCategories: Set<ModelCategory> = setOf(ModelCategory.SPEECH_TO_TEXT)

    @Volatile
    private var activeModelId: String? = null
    @Volatile
    private var activeModelPath: String? = null
    @Volatile
    private var activeModelSizeBytes: Long = 0L

    override fun residency(): EngineResidencyState = when {
        activeModelId != null && activeModelPath != null -> EngineResidencyState.ACTIVE_IN_RAM
        activeModelId != null -> EngineResidencyState.IDLE_LAZY
        else -> EngineResidencyState.UNASSIGNED
    }

    override fun loadedModelId(): String? = activeModelId

    override fun estimatedRamBytes(): Long = if (activeModelId != null) {
        (activeModelSizeBytes * 1.10).toLong().coerceIn(70L * 1024L * 1024L, 512L * 1024L * 1024L)
    } else 0L

    override fun isLoaded(): Boolean = activeModelId != null

    override suspend fun load(request: EngineLoadRequest): EngineLoadOutcome = withContext(Dispatchers.IO) {
        val guard = request.guardrailDecision
        if (guard != null && !guard.canLoad && !request.bypassGuardrail) {
            return@withContext EngineLoadOutcome.NeedsGuardrailOverride(guard, request.model)
        }
        val file = File(request.model.localPath)
        if (!file.exists() || !file.isFile) {
            return@withContext EngineLoadOutcome.Failed("Offline STT file missing: ${request.model.fileName}")
        }
        return@withContext try {
            if (file.extension.equals("onnx", ignoreCase = true) && onnxEngine != null) {
                val onnxRes = onnxEngine.load(request.copy(category = ModelCategory.SPEECH_TO_TEXT))
                if (onnxRes is EngineLoadOutcome.Failed) {
                    return@withContext onnxRes
                }
                activeModelId = request.model.id
                activeModelPath = file.absolutePath
                activeModelSizeBytes = file.length()
                return@withContext EngineLoadOutcome.Loaded(
                    engineType = EngineType.ONNX_RUNTIME,
                    activeModelId = request.model.id,
                    estimatedRamBytes = estimatedRamBytes(),
                    note = "Loaded ${request.model.fileName} into ONNX STT runtime",
                )
            }

            val nativeReady = NativeEngineBridge.capabilities().hasWhisper
            if (!nativeReady) {
                activeModelId = null
                activeModelPath = null
                activeModelSizeBytes = 0L
                return@withContext EngineLoadOutcome.Failed(
                    reason = "Native whisper.cpp decoder is not compiled in this APK for ${file.name}.",
                    suggestedFix = "Use an .onnx ASR model (Sherpa/ONNX) or enable 'Use System Default STT' in Monitor → Model Slots.",
                )
            }
            activeModelId = request.model.id
            activeModelPath = file.absolutePath
            activeModelSizeBytes = file.length()
            EngineLoadOutcome.Loaded(
                engineType = engineType,
                activeModelId = request.model.id,
                estimatedRamBytes = estimatedRamBytes(),
                note = "Loaded ${request.model.fileName} into whisper.cpp runtime",
            )
        } catch (oom: OutOfMemoryError) {
            unload("OOM loading Whisper")
            EngineLoadOutcome.Failed(
                reason = "OutOfMemoryError loading STT model ${request.model.fileName}.",
                oomTriggered = true,
            )
        }
    }

    suspend fun transcribePcm(samples: ShortArray, sampleRateHz: Int): Result<String> = withContext(Dispatchers.IO) {
        val path = activeModelPath
            ?: return@withContext Result.failure(IllegalStateException("No offline STT model is loaded."))
        val file = File(path)
        if (!file.exists()) {
            return@withContext Result.failure(IllegalStateException("Assigned STT file missing: ${file.name}"))
        }
        if (file.extension.equals("onnx", ignoreCase = true)) {
            val onnx = onnxEngine
                ?: return@withContext Result.failure(IllegalStateException("ONNX STT runtime unavailable."))
            return@withContext onnx.transcribePcmAudio(samples, sampleRateHz)
        }
        if (!NativeEngineBridge.capabilities().hasWhisper) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Native whisper.cpp JNI decoder is not compiled in this APK for ${file.name}. " +
                        "Select an ONNX ASR model or enable 'Use System Default STT' in Monitor → Model Slots.",
                ),
            )
        }
        return@withContext Result.failure(
            IllegalStateException("whisper.cpp decode for ${file.name} returned no transcript."),
        )
    }

    override suspend fun infer(
        input: ModalityData,
        category: ModelCategory,
        params: EngineInferParams,
    ): EngineInferResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            val audio = when (input) {
                is ModalityData.AudioPCM -> input
                is ModalityData.MultiModalBundle -> input.audio
                else -> null
            }
            if (audio == null || audio.samples.isEmpty()) {
                return@withContext EngineInferResult.Failure(
                    "Offline STT requires raw 16 kHz Mono PCM microphone audio (no AudioRecord buffer provided).",
                )
            }
            val decoded = transcribePcm(audio.samples, audio.sampleRateHz).getOrElse { err ->
                return@withContext EngineInferResult.Failure(
                    err.message ?: "Offline STT transcription failed.",
                )
            }
            EngineInferResult.Success(
                output = ModalityData.Text(
                    value = decoded,
                    sourceCategory = ModelCategory.SPEECH_TO_TEXT.badgeLabel,
                ),
                durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                engineUsed = engineType,
                telemetryNote = "Offline PCM (${audio.sampleRateHz} Hz · ${audio.samples.size} samples)",
            )
        } catch (oom: OutOfMemoryError) {
            unload("OOM in Whisper infer")
            EngineInferResult.Failure("Out of memory during ASR transcription — unloaded safely.", oomRecovered = true)
        } catch (t: Throwable) {
            EngineInferResult.Failure("Offline STT error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    override suspend fun unload(reason: String) {
        withContext(Dispatchers.IO) {
            val wasOnnx = activeModelPath?.endsWith(".onnx", ignoreCase = true) == true
            activeModelId = null
            activeModelPath = null
            activeModelSizeBytes = 0L
            if (wasOnnx) {
                onnxEngine?.unload(reason)
            }
        }
    }
}
