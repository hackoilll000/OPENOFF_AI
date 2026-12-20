package com.example.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin audio signal preprocessing utilities for offline ONNX STT models:
 * - Linear resampling to 16 kHz Mono
 * - 80-bin Log-Mel Spectrogram extraction (Whisper / Conformer / Sherpa compatible)
 * - Fast radix-2 Cooley-Tukey 512-point FFT
 */
object AudioFeatureExtractor {

    const val TARGET_SAMPLE_RATE = 16_000
    const val N_FFT = 512
    const val WIN_LENGTH = 400
    const val HOP_LENGTH = 160
    const val N_MELS = 80

    private val hannWindow: FloatArray by lazy {
        FloatArray(WIN_LENGTH) { n ->
            (0.5 * (1.0 - cos(2.0 * PI * n / WIN_LENGTH))).toFloat()
        }
    }

    private val melFilters: Array<FloatArray> by lazy { buildMelFilterbank(N_MELS, N_FFT, TARGET_SAMPLE_RATE) }

    fun resampleTo16k(samples: ShortArray, inputSampleRateHz: Int): FloatArray {
        if (samples.isEmpty()) return FloatArray(0)
        if (inputSampleRateHz == TARGET_SAMPLE_RATE || inputSampleRateHz <= 0) {
            return FloatArray(samples.size) { samples[it] / 32768f }
        }
        val ratio = inputSampleRateHz.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        val outLen = (samples.size / ratio).toInt().coerceAtLeast(1)
        return FloatArray(outLen) { i ->
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, samples.lastIndex)
            val idx1 = (idx0 + 1).coerceIn(0, samples.lastIndex)
            val frac = (srcPos - idx0).toFloat()
            val s0 = samples[idx0] / 32768f
            val s1 = samples[idx1] / 32768f
            s0 + (s1 - s0) * frac
        }
    }

    /**
     * Extracts a normalized 80-bin Log-Mel Spectrogram laid out as `[nMels, frames]`.
     * If [fixedFrames] > 0 (e.g. 3000 for Whisper encoders), pads/crops cleanly.
     */
    fun computeLogMelSpectrogram(
        audio16k: FloatArray,
        nMels: Int = N_MELS,
        fixedFrames: Int = 0,
    ): Pair<FloatArray, Int> {
        val rawFrames = if (audio16k.size >= WIN_LENGTH) {
            ((audio16k.size - WIN_LENGTH) / HOP_LENGTH) + 1
        } else 1
        val numFrames = if (fixedFrames > 0) fixedFrames else rawFrames.coerceIn(1, 3000)
        val out = FloatArray(nMels * numFrames)
        val re = FloatArray(N_FFT)
        val im = FloatArray(N_FFT)
        val power = FloatArray(N_FFT / 2 + 1)
        val filters = if (nMels == N_MELS) melFilters else buildMelFilterbank(nMels, N_FFT, TARGET_SAMPLE_RATE)

        var maxLog = Float.NEGATIVE_INFINITY
        val activeFrames = minOf(rawFrames, numFrames)

        for (t in 0 until activeFrames) {
            val start = t * HOP_LENGTH
            re.fill(0f)
            im.fill(0f)
            for (n in 0 until WIN_LENGTH) {
                val sampleIdx = start + n
                val s = if (sampleIdx < audio16k.size) audio16k[sampleIdx] else 0f
                re[n] = s * hannWindow[n]
            }
            fftInPlace(re, im)
            for (k in 0..N_FFT / 2) {
                power[k] = re[k] * re[k] + im[k] * im[k]
            }
            for (m in 0 until nMels) {
                val fb = filters[m]
                var energy = 0f
                for (k in fb.indices) {
                    energy += fb[k] * power[k]
                }
                val logVal = (ln(max(energy, 1e-10f)) / ln(10f))
                if (logVal > maxLog) maxLog = logVal
                out[m * numFrames + t] = logVal
            }
        }

        // Whisper-style dynamic range clamp and scaling
        val floor = if (maxLog.isFinite()) maxLog - 8.0f else -10.0f
        for (i in out.indices) {
            val clamped = out[i].coerceAtLeast(floor)
            out[i] = (clamped + 4.0f) / 4.0f
        }
        return out to numFrames
    }

    /**
     * Transposes `[nMels, frames]` -> `[frames, nMels]` for Conformer/Sherpa models expecting `[1, T, 80]`.
     */
    fun transposeMel(melMajor: FloatArray, nMels: Int, frames: Int): FloatArray {
        val out = FloatArray(melMajor.size)
        for (m in 0 until nMels) {
            for (t in 0 until frames) {
                out[t * nMels + m] = melMajor[m * frames + t]
            }
        }
        return out
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * kotlin.math.log10(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    private fun buildMelFilterbank(nMels: Int, nFft: Int, sampleRate: Int): Array<FloatArray> {
        val nFreqs = nFft / 2 + 1
        val minMel = hzToMel(0.0)
        val maxMel = hzToMel(sampleRate / 2.0)
        val bins = IntArray(nMels + 2) { i ->
            val mel = minMel + (maxMel - minMel) * i / (nMels + 1)
            val hz = melToHz(mel)
            ((nFft + 1) * hz / sampleRate).toInt().coerceIn(0, nFreqs - 1)
        }
        return Array(nMels) { m ->
            val fb = FloatArray(nFreqs)
            val left = bins[m]
            val center = bins[m + 1]
            val right = bins[m + 2]
            if (center > left) {
                for (k in left until center) fb[k] = (k - left).toFloat() / (center - left)
            }
            if (right > center) {
                for (k in center until right) fb[k] = (right - k).toFloat() / (right - center)
            }
            fb
        }
    }

    private fun fftInPlace(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wlenRe = cos(ang).toFloat()
            val wlenIm = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                val half = len shr 1
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextRe = wRe * wlenRe - wIm * wlenIm
                    wIm = wRe * wlenIm + wIm * wlenRe
                    wRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    /**
     * Quick signal RMS energy helper for silence detection before STT inference.
     */
    fun computeRms(audio: FloatArray): Float {
        if (audio.isEmpty()) return 0f
        var sum = 0.0
        for (s in audio) sum += s * s
        return sqrt(sum / audio.size).toFloat()
    }
}
