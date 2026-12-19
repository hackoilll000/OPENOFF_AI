package com.example.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import com.example.core.performance.UiPerformanceProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Ultra-lightweight UI Sound Engine built on Android SoundPool using
 * USAGE_ASSISTANCE_SONIFICATION + CONTENT_TYPE_SONIFICATION so UI cues NEVER pause
 * or duck background music (Spotify, podcasts, etc.).
 *
 * OFF by default. Auto-skips preloading when muted or running on TIER_LOW devices.
 * Generates 4 tiny (< 10 KB) mono WAV tones lazily into cacheDir/ui_sfx/.
 */
object UiSoundEngine {
    enum class Cue { SEND, COMPLETE, TAP, ERROR }

    private const val SAMPLE_RATE = 16000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    @Volatile
    var enabled: Boolean = false

    @Volatile
    var volume: Float = 0.65f

    private var soundPool: SoundPool? = null
    private val soundIds = mutableMapOf<Cue, Int>()
    private val loadedIds = mutableSetOf<Int>()
    private var loading = false

    fun configure(context: Context, isEnabled: Boolean, soundVolume: Float) {
        enabled = isEnabled
        volume = soundVolume.coerceIn(0f, 1f)
        if (!isEnabled || !UiPerformanceProfile.current.allowSoundPreload) {
            release()
            return
        }
        ensureLoaded(context.applicationContext)
    }

    fun play(context: Context, cue: Cue) {
        if (!enabled || volume <= 0.01f || !UiPerformanceProfile.current.allowSoundPreload) return
        if (!isRingerNormal(context)) return

        val pool = synchronized(lock) { soundPool }
        val id = synchronized(lock) { soundIds[cue] }
        if (pool == null || id == null || !synchronized(lock) { id in loadedIds }) {
            ensureLoaded(context.applicationContext)
            return
        }
        runCatching {
            pool.play(id, volume, volume, 1, 0, 1.0f)
        }
    }

    fun release() {
        synchronized(lock) {
            runCatching { soundPool?.release() }
            soundPool = null
            soundIds.clear()
            loadedIds.clear()
            loading = false
        }
    }

    private fun ensureLoaded(context: Context) {
        synchronized(lock) {
            if (soundPool != null || loading) return
            loading = true
        }
        scope.launch {
            runCatching {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val pool = SoundPool.Builder()
                    .setMaxStreams(2)
                    .setAudioAttributes(attrs)
                    .build()
                pool.setOnLoadCompleteListener { _, sampleId, status ->
                    if (status == 0) {
                        synchronized(lock) { loadedIds.add(sampleId) }
                    }
                }

                val dir = File(context.cacheDir, "ui_sfx").apply { mkdirs() }
                val map = mapOf(
                    Cue.TAP to listOf(Tone(680.0, 28, 0.22)),
                    Cue.SEND to listOf(Tone(440.0, 40, 0.24), Tone(659.25, 65, 0.26)),
                    Cue.COMPLETE to listOf(Tone(523.25, 48, 0.25), Tone(659.25, 52, 0.24), Tone(783.99, 100, 0.22)),
                    Cue.ERROR to listOf(Tone(260.0, 65, 0.28), Tone(196.0, 95, 0.25)),
                )

                val ids = mutableMapOf<Cue, Int>()
                map.forEach { (cue, tones) ->
                    val wavFile = File(dir, "${cue.name.lowercase()}.wav")
                    if (!wavFile.exists() || wavFile.length() < 100L) {
                        writeTinyWav(wavFile, tones)
                    }
                    ids[cue] = pool.load(wavFile.absolutePath, 1)
                }

                synchronized(lock) {
                    if (!enabled) {
                        pool.release()
                    } else {
                        soundPool = pool
                        soundIds.clear()
                        soundIds.putAll(ids)
                    }
                    loading = false
                }
            }.onFailure {
                synchronized(lock) { loading = false }
            }
        }
    }

    private fun isRingerNormal(context: Context): Boolean = runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching false
        am.ringerMode == AudioManager.RINGER_MODE_NORMAL
    }.getOrDefault(false)

    private data class Tone(val freqHz: Double, val durationMs: Int, val gain: Double)

    private fun writeTinyWav(dest: File, tones: List<Tone>) {
        val totalSamples = tones.sumOf { (SAMPLE_RATE * it.durationMs) / 1000 }
        val dataBytes = totalSamples * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataBytes)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16) // PCM chunk size
        buf.putShort(1) // PCM format
        buf.putShort(1) // mono
        buf.putInt(SAMPLE_RATE)
        buf.putInt(SAMPLE_RATE * 2) // byte rate
        buf.putShort(2) // block align
        buf.putShort(16) // bits per sample
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataBytes)

        for (tone in tones) {
            val count = (SAMPLE_RATE * tone.durationMs) / 1000
            for (i in 0 until count) {
                val t = i.toDouble() / SAMPLE_RATE.toDouble()
                val attack = (i / 90.0).coerceIn(0.0, 1.0)
                val decay = exp(-4.5 * (i.toDouble() / count.coerceAtLeast(1)))
                val sample = (sin(2.0 * PI * tone.freqHz * t) + 0.2 * sin(4.0 * PI * tone.freqHz * t)) *
                    tone.gain * attack * decay
                buf.putShort((sample.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort())
            }
        }
        FileOutputStream(dest).use { it.write(buf.array()) }
    }
}
