package com.example.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * 100% offline synthesized micro-audio engine (zero external media files, zero network).
 * Respects system ringer mode and wraps all AudioTrack operations safely so emulators
 * or headless devices never crash.
 */
object UiSoundEffects {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val SAMPLE_RATE = 22050

    @Volatile
    var enabled: Boolean = true

    fun playStartupChime(context: Context) {
        if (!enabled || !isAudioAllowed(context)) return
        scope.launch {
            playToneSequence(
                listOf(
                    Tone(freqHz = 392.0, durationMs = 120, gain = 0.14), // G4
                    Tone(freqHz = 523.25, durationMs = 130, gain = 0.15), // C5
                    Tone(freqHz = 659.25, durationMs = 240, gain = 0.12), // E5
                ),
            )
        }
    }

    fun playSoftTick(context: Context) {
        if (!enabled || !isAudioAllowed(context)) return
        scope.launch {
            playToneSequence(listOf(Tone(freqHz = 740.0, durationMs = 45, gain = 0.08)))
        }
    }

    fun playStepChime(context: Context) {
        if (!enabled || !isAudioAllowed(context)) return
        scope.launch {
            playToneSequence(
                listOf(
                    Tone(freqHz = 523.25, durationMs = 55, gain = 0.09),
                    Tone(freqHz = 659.25, durationMs = 95, gain = 0.09),
                ),
            )
        }
    }

    fun playCompleteChime(context: Context) {
        if (!enabled || !isAudioAllowed(context)) return
        scope.launch {
            playToneSequence(
                listOf(
                    Tone(freqHz = 523.25, durationMs = 70, gain = 0.11),
                    Tone(freqHz = 659.25, durationMs = 70, gain = 0.11),
                    Tone(freqHz = 783.99, durationMs = 180, gain = 0.12),
                ),
            )
        }
    }

    private fun isAudioAllowed(context: Context): Boolean = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching false
        am.ringerMode == AudioManager.RINGER_MODE_NORMAL
    }.getOrDefault(false)

    private data class Tone(val freqHz: Double, val durationMs: Int, val gain: Double)

    private fun playToneSequence(tones: List<Tone>) {
        runCatching {
            val totalSamples = tones.sumOf { (SAMPLE_RATE * it.durationMs) / 1000 }
            if (totalSamples <= 0) return
            val pcm = ShortArray(totalSamples)
            var cursor = 0

            for (tone in tones) {
                val count = (SAMPLE_RATE * tone.durationMs) / 1000
                for (i in 0 until count) {
                    val t = i.toDouble() / SAMPLE_RATE.toDouble()
                    val attack = (i / 140.0).coerceIn(0.0, 1.0)
                    val decay = exp(-4.2 * (i.toDouble() / count.coerceAtLeast(1)))
                    val fundamental = sin(2.0 * PI * tone.freqHz * t)
                    val overtone = 0.25 * sin(4.0 * PI * tone.freqHz * t)
                    val sample = (fundamental + overtone) * tone.gain * attack * decay
                    pcm[cursor++] = (sample.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
                }
            }

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val byteSize = pcm.size * 2
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(byteSize)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((tones.sumOf { it.durationMs } + 120).toLong())
            track.release()
        }
    }
}
