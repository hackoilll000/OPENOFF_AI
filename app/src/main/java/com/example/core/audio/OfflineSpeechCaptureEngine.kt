package com.example.core.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

data class SpeechCaptureState(
    val isRecording: Boolean = false,
    val isTranscribing: Boolean = false,
    val rmsLevel: Float = 0f,
    val durationMs: Long = 0L,
    val activeEngineLabel: String = "Offline Mic",
    val transcriptEvent: String? = null,
    val error: String? = null,
)

/**
 * Pure offline microphone capture engine backed directly by `android.media.AudioRecord`
 * (16,000 Hz, Mono, PCM 16-bit) with RMS energy Voice Activity Detection (VAD) and
 * automatic trailing-silence endpointing.
 *
 * Strictly isolated from Google's `RecognizerIntent` / `SpeechRecognizer`.
 */
class OfflineSpeechCaptureEngine(
    private val onTranscriptionRequest: suspend (pcm16: ShortArray, sampleRateHz: Int) -> Result<String>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val captureLock = Any()

    @Volatile
    private var captureJob: Job? = null
    @Volatile
    private var activeRecorder: AudioRecord? = null

    private val _state = MutableStateFlow(SpeechCaptureState())
    val state: StateFlow<SpeechCaptureState> = _state.asStateFlow()

    @SuppressLint("MissingPermission")
    fun startCapture(engineLabel: String) {
        synchronized(captureLock) {
            if (_state.value.isRecording || _state.value.isTranscribing) return
        }

        captureJob?.cancel()
        captureJob = scope.launch {
            val minBufBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(CHUNK_SAMPLES * 2 * 2)

            val recorder = createBestAudioRecord(minBufBytes)
            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder?.release() }
                _state.value = SpeechCaptureState(
                    isRecording = false,
                    isTranscribing = false,
                    activeEngineLabel = engineLabel,
                    error = "Microphone AudioRecord initialization failed at 16 kHz Mono PCM16.",
                )
                return@launch
            }

            activeRecorder = recorder
            val ringBuffer = ArrayList<Short>(SAMPLE_RATE_HZ * MAX_RECORD_SECONDS)
            val chunk = ShortArray(CHUNK_SAMPLES)
            val startMs = System.currentTimeMillis()
            var heardSpeech = false
            var lastVoiceMs = startMs

            try {
                recorder.startRecording()
                _state.value = SpeechCaptureState(
                    isRecording = true,
                    isTranscribing = false,
                    rmsLevel = 0f,
                    durationMs = 0L,
                    activeEngineLabel = engineLabel,
                    transcriptEvent = null,
                    error = null,
                )

                while (isActive && _state.value.isRecording) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read < 0) {
                        _state.update {
                            it.copy(
                                isRecording = false,
                                error = "AudioRecord read failure (code $read).",
                            )
                        }
                        break
                    }
                    if (read == 0) continue

                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = chunk[i]
                        ringBuffer.add(s)
                        val norm = s / 32768.0
                        sumSq += norm * norm
                    }
                    val rms = sqrt(sumSq / read).toFloat().coerceIn(0f, 1f)
                    val now = System.currentTimeMillis()
                    val elapsed = now - startMs

                    if (rms >= SPEECH_RMS_THRESHOLD) {
                        heardSpeech = true
                        lastVoiceMs = now
                    }

                    _state.update {
                        it.copy(
                            rmsLevel = rms,
                            durationMs = elapsed,
                        )
                    }

                    // Auto-stop after sustained silence following detected speech, or max duration
                    val silenceMs = now - lastVoiceMs
                    if ((heardSpeech && silenceMs >= TRAILING_SILENCE_STOP_MS && elapsed >= MIN_UTTERANCE_MS) ||
                        elapsed >= MAX_RECORD_SECONDS * 1000L
                    ) {
                        break
                    }
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isRecording = false,
                        error = "Audio capture failed: ${t.message ?: t.javaClass.simpleName}",
                    )
                }
                return@launch
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                if (activeRecorder === recorder) activeRecorder = null
            }

            if (ringBuffer.isEmpty()) {
                _state.update {
                    it.copy(
                        isRecording = false,
                        rmsLevel = 0f,
                        error = "No audio samples were captured from the microphone.",
                    )
                }
                return@launch
            }

            val pcmCopy = ShortArray(ringBuffer.size) { idx -> ringBuffer[idx] }
            _state.update {
                it.copy(
                    isRecording = false,
                    isTranscribing = true,
                    rmsLevel = 0f,
                )
            }

            val result = withContext(Dispatchers.IO) {
                onTranscriptionRequest(pcmCopy, SAMPLE_RATE_HZ)
            }

            result.fold(
                onSuccess = { text ->
                    _state.update {
                        it.copy(
                            isRecording = false,
                            isTranscribing = false,
                            transcriptEvent = text,
                            error = null,
                        )
                    }
                },
                onFailure = { err ->
                    _state.update {
                        it.copy(
                            isRecording = false,
                            isTranscribing = false,
                            error = err.message ?: "Offline STT transcription failed.",
                        )
                    }
                },
            )
        }
    }

    fun stopCaptureAndTranscribe() {
        _state.update { it.copy(isRecording = false) }
    }

    fun cancelCapture() {
        captureJob?.cancel()
        runCatching { activeRecorder?.stop() }
        runCatching { activeRecorder?.release() }
        activeRecorder = null
        _state.update {
            it.copy(
                isRecording = false,
                isTranscribing = false,
                rmsLevel = 0f,
            )
        }
    }

    fun consumeTranscript() {
        _state.update { it.copy(transcriptEvent = null) }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    @SuppressLint("MissingPermission")
    private fun createBestAudioRecord(bufferSizeBytes: Int): AudioRecord? {
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        for (src in sources) {
            val rec = runCatching {
                AudioRecord(
                    src,
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeBytes,
                )
            }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return rec
            }
            runCatching { rec?.release() }
        }
        return null
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        private const val CHUNK_SAMPLES = 512
        private const val MAX_RECORD_SECONDS = 30
        private const val MIN_UTTERANCE_MS = 1_100L
        private const val TRAILING_SILENCE_STOP_MS = 1_500L
        private const val SPEECH_RMS_THRESHOLD = 0.025f
    }
}
