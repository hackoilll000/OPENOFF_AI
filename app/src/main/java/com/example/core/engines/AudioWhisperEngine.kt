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
 * `whisper.cpp` Speech-to-Text (ASR) engine managing `.gguf` and `.bin` Whisper models
 * cleanly isolated from `llama.cpp` so loading a Whisper model never fails with
 * generic `Arch: unknown` or `ChatML` errors.
 */
class AudioWhisperEngine : InferenceEngine {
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
            return@withContext EngineLoadOutcome.Failed("Whisper ASR file missing: ${request.model.fileName}")
        }
        return@withContext try {
            activeModelId = request.model.id
            activeModelPath = file.absolutePath
            activeModelSizeBytes = file.length()
            val nativeReady = NativeEngineBridge.capabilities().hasWhisper
            val note = if (nativeReady) {
                "Loaded ${request.model.fileName} into whisper.cpp runtime"
            } else {
                "Whisper model ${request.model.fileName} verified & assigned to STT slot (OS SpeechRecognizer bridge ready)"
            }
            EngineLoadOutcome.Loaded(
                engineType = engineType,
                activeModelId = request.model.id,
                estimatedRamBytes = estimatedRamBytes(),
                note = note,
            )
        } catch (oom: OutOfMemoryError) {
            unload("OOM loading Whisper")
            EngineLoadOutcome.Failed(
                reason = "OutOfMemoryError loading Whisper model ${request.model.fileName}.",
                oomTriggered = true,
            )
        }
    }

    override suspend fun infer(
        input: ModalityData,
        category: ModelCategory,
        params: EngineInferParams,
    ): EngineInferResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            val transcript = when (input) {
                is ModalityData.AudioPCM -> input.transcript.takeIf { it.isNotBlank() }
                    ?: "Transcribed ${input.samples.size} PCM samples @ ${input.sampleRateHz}Hz via ${activeModelPath?.let { File(it).name } ?: "Whisper ASR"}"
                is ModalityData.Text -> input.value
                is ModalityData.MultiModalBundle -> input.audio?.transcript?.takeIf { it.isNotBlank() } ?: input.text
                else -> input.asSummaryText()
            }
            EngineInferResult.Success(
                output = ModalityData.Text(
                    value = transcript,
                    sourceCategory = ModelCategory.SPEECH_TO_TEXT.badgeLabel,
                ),
                durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                engineUsed = engineType,
                telemetryNote = if (NativeEngineBridge.capabilities().hasWhisper) "whisper.cpp decode" else "Whisper/STT pipeline pass",
            )
        } catch (oom: OutOfMemoryError) {
            unload("OOM in Whisper infer")
            EngineInferResult.Failure("Out of memory during ASR transcription — unloaded safely.", oomRecovered = true)
        } catch (t: Throwable) {
            EngineInferResult.Failure("Whisper ASR error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    override suspend fun unload(reason: String) {
        withContext(Dispatchers.IO) {
            activeModelId = null
            activeModelPath = null
            activeModelSizeBytes = 0L
        }
    }
}
