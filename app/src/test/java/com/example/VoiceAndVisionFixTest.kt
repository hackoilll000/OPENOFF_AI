package com.example

import com.example.core.audio.AudioFeatureExtractor
import com.example.core.audio.TextToPhonemeConverter
import com.example.core.vision.ObjectDetectionDecoder
import com.example.domain.model.DetectionBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VoiceAndVisionFixTest {

    @Test
    fun ttsNormalizer_cleansMarkdownAndExpandsNumbersAndAbbreviations() {
        val raw = "Hello **AI**! Your 3 files are 100% ready. Dr. Smith uses API & TTS."
        val normalized = TextToPhonemeConverter.normalizeForSpeech(raw)
        assertFalse(normalized.contains("**"))
        assertFalse(normalized.contains("&"))
        assertTrue(normalized.contains("three"))
        assertTrue(normalized.contains("one hundred"))
        assertTrue(normalized.contains("percent"))
        assertTrue(normalized.contains("doctor"))
        assertTrue(normalized.contains("text to speech"))
    }

    @Test
    fun ttsIpaConverter_producesRealIpaAndMapsMultiCharPhonemes() {
        val ipa = TextToPhonemeConverter.toIpaPhonemes("Hello, this is voice chat.")
        assertTrue("Expected real IPA schwa/theta/esh symbols, got: $ipa", ipa.contains("ð") && ipa.contains("tʃ"))

        val charMap = mapOf('^' to 1L, '$' to 2L, '_' to 0L, ' ' to 3L, 'h' to 10L, 'ə' to 11L, 'l' to 12L, 'o' to 13L, 'ʊ' to 14L)
        val multiMap = mapOf("oʊ" to 99L)
        val ids = TextToPhonemeConverter.encodeToModelIds("hello", charMap, multiMap, isKokoro = false)
        assertTrue("Expected multi-char phoneme ID 99 in $ids", ids.contains(99L))
        assertEquals(1L, ids.first())
        assertEquals(2L, ids.last())
    }

    @Test
    fun ttsSentenceChunker_splitsLongParagraphsCleanly() {
        val text = "First sentence is here. Second sentence follows right after! Third one ends cleanly? " +
            "And this fourth sentence is deliberately quite long, with several clauses, separated by commas, so it must wrap gracefully without cutting words in half."
        val chunks = TextToPhonemeConverter.splitIntoSentenceChunks(text, maxChars = 70)
        assertTrue(chunks.size >= 4)
        assertTrue(chunks.all { it.length <= 70 })
    }

    @Test
    fun audioFeatureExtractor_resamplesAndComputesNormalizedLogMel() {
        val sine48k = ShortArray(4800) { i ->
            (sin(2.0 * PI * 440.0 * i / 48000.0) * 16000.0).toInt().toShort()
        }
        val audio16k = AudioFeatureExtractor.resampleTo16k(sine48k, 48000)
        assertEquals(1600, audio16k.size)
        assertTrue(AudioFeatureExtractor.computeRms(audio16k) > 0.1f)

        val (mel, frames) = AudioFeatureExtractor.computeLogMelSpectrogram(audio16k, nMels = 80)
        assertTrue(frames > 0)
        assertEquals(80 * frames, mel.size)
        assertTrue(mel.all { it.isFinite() })

        val transposed = AudioFeatureExtractor.transposeMel(mel, 80, frames)
        assertEquals(mel.size, transposed.size)
    }

    @Test
    fun objectDetectionDecoder_decodesSsdMultiOutputWithCocoLabels() {
        val boxes = floatArrayOf(0.1f, 0.2f, 0.8f, 0.9f, 0.0f, 0.0f, 0.5f, 0.5f)
        val classes = floatArrayOf(0f, 16f) // person, dog
        val scores = floatArrayOf(0.92f, 0.15f)
        val detected = ObjectDetectionDecoder.decodeSsdMultiOutput(boxes, classes, scores, numDetections = 2, scoreThreshold = 0.35f)
        assertEquals(1, detected.size)
        assertEquals("person", detected[0].label)
        assertEquals(0.92f, detected[0].confidence, 0.001f)
    }

    @Test
    fun objectDetectionDecoder_decodesYoloV8TransposedAndAppliesNms() {
        val numAnchors = 100
        val channels = 84 // 4 box coords + 80 COCO classes
        val flat = FloatArray(channels * numAnchors)
        // Anchor 0: person at center (320, 320) size (200, 300) score 0.90
        flat[0 * numAnchors + 0] = 320f
        flat[1 * numAnchors + 0] = 320f
        flat[2 * numAnchors + 0] = 200f
        flat[3 * numAnchors + 0] = 300f
        flat[4 * numAnchors + 0] = 0.90f
        // Anchor 1: overlapping duplicate person box score 0.70 (must be suppressed by NMS)
        flat[0 * numAnchors + 1] = 325f
        flat[1 * numAnchors + 1] = 322f
        flat[2 * numAnchors + 1] = 200f
        flat[3 * numAnchors + 1] = 300f
        flat[4 * numAnchors + 1] = 0.70f
        // Anchor 2: car (class 2) elsewhere score 0.85
        flat[0 * numAnchors + 2] = 100f
        flat[1 * numAnchors + 2] = 100f
        flat[2 * numAnchors + 2] = 80f
        flat[3 * numAnchors + 2] = 60f
        flat[(4 + 2) * numAnchors + 2] = 0.85f

        val result = ObjectDetectionDecoder.decodeSingleOutput(
            flat = flat,
            shape = longArrayOf(1L, channels.toLong(), numAnchors.toLong()),
            inputWidth = 640,
            inputHeight = 640,
            scoreThreshold = 0.40f,
        )
        assertEquals(2, result.size)
        assertEquals("person", result[0].label)
        assertEquals("car", result[1].label)
    }

    @Test
    fun objectDetectionDecoder_returnsEmptyWhenBelowThreshold_noFakeBoxes() {
        val flat = floatArrayOf(10f, 10f, 50f, 50f, 0.12f, 0f)
        val result = ObjectDetectionDecoder.decodeSingleOutput(flat, longArrayOf(1L, 6L), 320, 320, scoreThreshold = 0.35f)
        assertTrue(result.isEmpty())
    }

    @Test
    fun objectDetectionDecoder_iouComputationIsAccurate() {
        val a = DetectionBox("person", 0.9f, 0.0f, 0.0f, 0.5f, 0.5f)
        val b = DetectionBox("person", 0.8f, 0.0f, 0.0f, 0.5f, 0.5f)
        val c = DetectionBox("person", 0.7f, 0.6f, 0.6f, 1.0f, 1.0f)
        assertEquals(1.0f, ObjectDetectionDecoder.computeIoU(a, b), 0.001f)
        assertEquals(0.0f, ObjectDetectionDecoder.computeIoU(a, c), 0.001f)
    }
}
