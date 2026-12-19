package com.example.domain.model

import android.graphics.Bitmap
import java.util.Locale

data class DetectionBox(
    val label: String,
    val confidence: Float,
    val leftNorm: Float,
    val topNorm: Float,
    val rightNorm: Float,
    val bottomNorm: Float,
)

/**
 * Type-safe multi-modal data envelope passed between AI engines inside [PipelineManager].
 */
sealed class ModalityData {
    abstract val kind: ModalityKind

    data class Text(
        val value: String,
        val sourceCategory: String = "",
        val language: String = "en",
        val metadata: Map<String, String> = emptyMap(),
    ) : ModalityData() {
        override val kind: ModalityKind = ModalityKind.TEXT
    }

    data class ImageBitmap(
        val bitmap: Bitmap,
        val width: Int = bitmap.width,
        val height: Int = bitmap.height,
        val uri: String? = null,
        val caption: String = "image",
    ) : ModalityData() {
        override val kind: ModalityKind = ModalityKind.IMAGE
    }

    data class AudioPCM(
        val samples: ShortArray,
        val sampleRateHz: Int = 22050,
        val channels: Int = 1,
        val transcript: String = "",
        val wavPath: String? = null,
        val durationMs: Long = if (sampleRateHz > 0 && channels > 0) {
            (samples.size.toLong() * 1000L) / (sampleRateHz.toLong() * channels.toLong())
        } else 0L,
    ) : ModalityData() {
        override val kind: ModalityKind = ModalityKind.AUDIO

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AudioPCM) return false
            return samples.contentEquals(other.samples) &&
                sampleRateHz == other.sampleRateHz &&
                channels == other.channels &&
                transcript == other.transcript &&
                wavPath == other.wavPath
        }

        override fun hashCode(): Int {
            var result = samples.contentHashCode()
            result = 31 * result + sampleRateHz
            result = 31 * result + channels
            result = 31 * result + transcript.hashCode()
            result = 31 * result + (wavPath?.hashCode() ?: 0)
            return result
        }
    }

    data class FloatArray(
        val values: kotlin.FloatArray,
        val shape: IntArray = intArrayOf(values.size),
        val label: String = "embedding",
    ) : ModalityData() {
        override val kind: ModalityKind = ModalityKind.FLOAT_ARRAY

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is FloatArray) return false
            return values.contentEquals(other.values) &&
                shape.contentEquals(other.shape) &&
                label == other.label
        }

        override fun hashCode(): Int {
            var result = values.contentHashCode()
            result = 31 * result + shape.contentHashCode()
            result = 31 * result + label.hashCode()
            return result
        }
    }

    data class BoundingBoxes(
        val boxes: List<DetectionBox>,
        val summary: String = "",
        val sourceWidth: Int = 0,
        val sourceHeight: Int = 0,
        val annotatedBitmap: Bitmap? = null,
    ) : ModalityData() {
        override val kind: ModalityKind = ModalityKind.BOUNDING_BOXES
    }

    data class MultiModalBundle(
        val text: String = "",
        val image: Bitmap? = null,
        val audio: AudioPCM? = null,
        val boxes: List<DetectionBox> = emptyList(),
        val floats: kotlin.FloatArray? = null,
        val items: List<ModalityData> = emptyList(),
        val label: String = "MultiModal Bundle",
    ) : ModalityData() {
        override val kind: ModalityKind = ModalityKind.MULTIMODAL

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is MultiModalBundle) return false
            return text == other.text &&
                image == other.image &&
                audio == other.audio &&
                boxes == other.boxes &&
                (floats?.contentEquals(other.floats ?: floatArrayOf()) ?: (other.floats == null)) &&
                items == other.items &&
                label == other.label
        }

        override fun hashCode(): Int {
            var result = text.hashCode()
            result = 31 * result + (image?.hashCode() ?: 0)
            result = 31 * result + (audio?.hashCode() ?: 0)
            result = 31 * result + boxes.hashCode()
            result = 31 * result + (floats?.contentHashCode() ?: 0)
            result = 31 * result + items.hashCode()
            result = 31 * result + label.hashCode()
            return result
        }
    }

    fun asSummaryText(): String = when (this) {
        is Text -> value
        is ImageBitmap -> buildString {
            append("Image ($width x $height px")
            if (caption.isNotBlank() && caption != "image") append(" · $caption")
            if (!uri.isNullOrBlank()) append(" · $uri")
            append(")")
        }
        is AudioPCM -> if (transcript.isNotBlank()) {
            transcript
        } else {
            String.format(
                Locale.US,
                "Audio PCM: %d samples @ %d Hz (%d ms)%s",
                samples.size,
                sampleRateHz,
                durationMs,
                wavPath?.let { " · $it" }.orEmpty(),
            )
        }
        is FloatArray -> {
            val preview = values.take(5).joinToString(", ") { String.format(Locale.US, "%.4f", it) }
            "${label.uppercase(Locale.US)} [${shape.joinToString("x")}]: [$preview${if (values.size > 5) ", …" else ""}]"
        }
        is BoundingBoxes -> when {
            boxes.isNotEmpty() -> boxes.joinToString("\n") { b ->
                String.format(
                    Locale.US,
                    "• %s (%.0f%%) [%.2f, %.2f, %.2f, %.2f]",
                    b.label,
                    b.confidence * 100f,
                    b.leftNorm,
                    b.topNorm,
                    b.rightNorm,
                    b.bottomNorm,
                )
            }
            summary.isNotBlank() -> summary
            else -> "No objects detected above confidence threshold."
        }
        is MultiModalBundle -> buildString {
            if (text.isNotBlank()) appendLine(text)
            if (image != null) appendLine("Image: ${image.width}x${image.height}px")
            if (audio != null) appendLine(audio.asSummaryText())
            if (boxes.isNotEmpty()) appendLine("Boxes: ${boxes.size} detected")
            if (items.isNotEmpty()) append(items.joinToString("\n---\n") { it.asSummaryText() })
        }.trim().ifBlank { label }
    }

    companion object {
        /**
         * Validates or adapts an upstream [ModalityData] output into a form consumable
         * by a downstream step expecting [expected].
         */
        fun adaptOrNull(data: ModalityData, expected: ModalityKind): ModalityData? {
            if (data.kind == expected) return data
            return when (expected) {
                ModalityKind.TEXT -> when (data) {
                    is MultiModalBundle -> Text(data.text.ifBlank { data.asSummaryText() })
                    else -> Text(data.asSummaryText())
                }
                ModalityKind.IMAGE -> when (data) {
                    is ImageBitmap -> data
                    is BoundingBoxes -> data.annotatedBitmap?.let { ImageBitmap(it, it.width, it.height, caption = "annotated") }
                    is MultiModalBundle -> data.image?.let { ImageBitmap(it) }
                        ?: data.items.firstNotNullOfOrNull { adaptOrNull(it, ModalityKind.IMAGE) }
                    else -> null
                }
                ModalityKind.AUDIO -> when (data) {
                    is AudioPCM -> data
                    is MultiModalBundle -> data.audio
                        ?: data.items.firstNotNullOfOrNull { adaptOrNull(it, ModalityKind.AUDIO) }
                    else -> null
                }
                ModalityKind.FLOAT_ARRAY -> when (data) {
                    is FloatArray -> data
                    is MultiModalBundle -> data.floats?.let { FloatArray(it) }
                        ?: data.items.firstNotNullOfOrNull { adaptOrNull(it, ModalityKind.FLOAT_ARRAY) }
                    else -> null
                }
                ModalityKind.BOUNDING_BOXES -> when (data) {
                    is BoundingBoxes -> data
                    is MultiModalBundle -> if (data.boxes.isNotEmpty()) BoundingBoxes(data.boxes)
                    else data.items.firstNotNullOfOrNull { adaptOrNull(it, ModalityKind.BOUNDING_BOXES) }
                    else -> null
                }
                ModalityKind.MULTIMODAL -> if (data is MultiModalBundle) data else MultiModalBundle(items = listOf(data))
            }
        }
    }
}
