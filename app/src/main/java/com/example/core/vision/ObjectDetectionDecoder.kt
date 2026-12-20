package com.example.core.vision

import com.example.domain.model.DetectionBox
import java.io.File
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Shared real object-detection tensor decoder with:
 * - Standard 80-class COCO label dictionary + custom `labels.txt` sidecar loader
 * - YOLOv8/v11 (`[1, 4+C, N]` and `[1, N, 4+C]`)
 * - YOLOv5 (`[1, N, 5+C]`)
 * - SSD MobileNet multi-output (`boxes [1, N, 4]`, `classes [1, N]`, `scores [1, N]`, `count [1]`)
 * - Generic `[N, 6]` (`x1, y1, x2, y2, score, classId`)
 * - Fast class-aware Non-Maximum Suppression (NMS)
 *
 * Strictly zero fake/placeholder boxes: returns an empty list if nothing crosses threshold.
 */
object ObjectDetectionDecoder {

    val COCO_80_LABELS: List<String> = listOf(
        "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck", "boat",
        "traffic light", "fire hydrant", "stop sign", "parking meter", "bench", "bird", "cat",
        "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "backpack",
        "umbrella", "handbag", "tie", "suitcase", "frisbee", "skis", "snowboard", "sports ball",
        "kite", "baseball bat", "baseball glove", "skateboard", "surfboard", "tennis racket",
        "bottle", "wine glass", "cup", "fork", "knife", "spoon", "bowl", "banana", "apple",
        "sandwich", "orange", "broccoli", "carrot", "hot dog", "pizza", "donut", "cake", "chair",
        "couch", "potted plant", "bed", "dining table", "toilet", "tv", "laptop", "mouse",
        "remote", "keyboard", "cell phone", "microwave", "oven", "toaster", "sink", "refrigerator",
        "book", "clock", "vase", "scissors", "teddy bear", "hair drier", "toothbrush",
    )

    fun loadLabelsForModel(modelFile: File?): List<String> {
        val dir = modelFile?.parentFile ?: return COCO_80_LABELS
        val candidates = listOf(
            File(dir, "labels.txt"),
            File(dir, "${modelFile.nameWithoutExtension}.labels.txt"),
            File(dir, "coco.names"),
            File(dir, "labelmap.txt"),
        )
        val file = candidates.firstOrNull { it.exists() && it.isFile && it.length() > 0L }
            ?: return COCO_80_LABELS
        val parsed = runCatching {
            file.readLines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") && it != "???" }
        }.getOrDefault(emptyList())
        return if (parsed.size >= 2) parsed else COCO_80_LABELS
    }

    fun resolveLabel(classId: Int, labels: List<String> = COCO_80_LABELS): String {
        if (classId in labels.indices) return labels[classId]
        if (classId in COCO_80_LABELS.indices) return COCO_80_LABELS[classId]
        return "object_$classId"
    }

    /**
     * Decodes SSD MobileNet multi-output tensors (`[1, N, 4]` boxes in `[ymin, xmin, ymax, xmax]`,
     * `[1, N]` class indices, `[1, N]` confidence scores, optional `[1]` detection count).
     */
    fun decodeSsdMultiOutput(
        boxesFlat: FloatArray,
        classesFlat: FloatArray,
        scoresFlat: FloatArray,
        numDetections: Int = scoresFlat.size,
        labels: List<String> = COCO_80_LABELS,
        scoreThreshold: Float = 0.35f,
        maxResults: Int = 20,
    ): List<DetectionBox> {
        val count = minOf(numDetections, scoresFlat.size, classesFlat.size, boxesFlat.size / 4)
        if (count <= 0) return emptyList()
        val raw = ArrayList<DetectionBox>()
        for (i in 0 until count) {
            val score = scoresFlat[i]
            if (!score.isFinite() || score < scoreThreshold) continue
            val base = i * 4
            val ymin = boxesFlat[base].coerceIn(0f, 1f)
            val xmin = boxesFlat[base + 1].coerceIn(0f, 1f)
            val ymax = boxesFlat[base + 2].coerceIn(ymin, 1f)
            val xmax = boxesFlat[base + 3].coerceIn(xmin, 1f)
            if (xmax - xmin < 0.01f || ymax - ymin < 0.01f) continue
            val clsIdx = classesFlat[i].toInt().coerceAtLeast(0)
            raw.add(
                DetectionBox(
                    label = resolveLabel(clsIdx, labels),
                    confidence = score.coerceIn(0f, 1f),
                    leftNorm = xmin,
                    topNorm = ymin,
                    rightNorm = xmax,
                    bottomNorm = ymax,
                ),
            )
        }
        return applyNms(raw, iouThreshold = 0.45f, maxResults = maxResults)
    }

    /**
     * Automatically decodes YOLO (`[1, 4+C, N]`, `[1, N, 4+C]`, `[1, N, 5+C]`) or generic `[N, 6]`.
     */
    fun decodeSingleOutput(
        flat: FloatArray,
        shape: LongArray,
        inputWidth: Int,
        inputHeight: Int,
        labels: List<String> = COCO_80_LABELS,
        scoreThreshold: Float = 0.35f,
        maxResults: Int = 20,
    ): List<DetectionBox> {
        if (flat.isEmpty()) return emptyList()
        val w = inputWidth.coerceAtLeast(1).toFloat()
        val h = inputHeight.coerceAtLeast(1).toFloat()

        // Generic [N, 6] or [1, N, 6] -> x1, y1, x2, y2, score, classId
        val lastDim = shape.lastOrNull()?.toInt() ?: 0
        if ((shape.size == 2 && lastDim == 6) || (shape.size == 3 && lastDim == 6)) {
            return decodeN6(flat, w, h, labels, scoreThreshold, maxResults)
        }

        if (shape.size == 3 && shape[0] == 1L) {
            val d1 = shape[1].toInt()
            val d2 = shape[2].toInt()
            if (d1 in 5..200 && d2 > d1 && d1 * d2 <= flat.size) {
                // YOLOv8/v11 transposed layout: [1, 4+C, N]
                return decodeYoloV8Transposed(flat, channels = d1, numAnchors = d2, inW = w, inH = h, labels = labels, scoreThreshold = scoreThreshold, maxResults = maxResults)
            }
            if (d2 in 5..200 && d1 > d2 && d1 * d2 <= flat.size) {
                // Detect YOLOv5 ([1, N, 5+C] with objectness) vs YOLOv8 ([1, N, 4+C])
                val isV5 = d2 == 85 || (d2 == labels.size + 5)
                return decodeYoloRowMajor(flat, numAnchors = d1, stride = d2, hasObjectness = isV5, inW = w, inH = h, labels = labels, scoreThreshold = scoreThreshold, maxResults = maxResults)
            }
        }

        // Fallback check if shape was unavailable/flat divisible by 6 with bounded count
        if (flat.size in 6..1800 && flat.size % 6 == 0) {
            val parsed = decodeN6(flat, w, h, labels, scoreThreshold, maxResults)
            if (parsed.isNotEmpty()) return parsed
        }

        return emptyList()
    }

    private fun decodeN6(
        flat: FloatArray,
        inW: Float,
        inH: Float,
        labels: List<String>,
        scoreThreshold: Float,
        maxResults: Int,
    ): List<DetectionBox> {
        val out = ArrayList<DetectionBox>()
        var idx = 0
        while (idx + 5 < flat.size) {
            val score = flat[idx + 4]
            if (score.isFinite() && score in scoreThreshold..1.0f) {
                var x1 = flat[idx]
                var y1 = flat[idx + 1]
                var x2 = flat[idx + 2]
                var y2 = flat[idx + 3]
                // Auto-detect pixel vs normalized coords
                val isPixel = max(max(x1, x2), max(y1, y2)) > 1.5f
                if (isPixel) {
                    x1 /= inW; x2 /= inW; y1 /= inH; y2 /= inH
                }
                x1 = x1.coerceIn(0f, 1f); y1 = y1.coerceIn(0f, 1f)
                x2 = x2.coerceIn(x1, 1f); y2 = y2.coerceIn(y1, 1f)
                if (x2 - x1 >= 0.01f && y2 - y1 >= 0.01f) {
                    val cls = flat[idx + 5].toInt().coerceAtLeast(0)
                    out.add(DetectionBox(resolveLabel(cls, labels), score, x1, y1, x2, y2))
                }
            }
            idx += 6
        }
        return applyNms(out, iouThreshold = 0.45f, maxResults = maxResults)
    }

    private fun decodeYoloV8Transposed(
        flat: FloatArray,
        channels: Int,
        numAnchors: Int,
        inW: Float,
        inH: Float,
        labels: List<String>,
        scoreThreshold: Float,
        maxResults: Int,
    ): List<DetectionBox> {
        val numClasses = channels - 4
        if (numClasses <= 0) return emptyList()
        val raw = ArrayList<DetectionBox>()
        var needsNormalize: Boolean? = null

        for (i in 0 until numAnchors) {
            var bestScore = Float.NEGATIVE_INFINITY
            var bestCls = -1
            for (c in 0 until numClasses) {
                val s = flat[(4 + c) * numAnchors + i]
                if (s > bestScore) {
                    bestScore = s
                    bestCls = c
                }
            }
            if (!bestScore.isFinite() || bestScore < scoreThreshold) continue
            val score = if (bestScore > 1.0f || bestScore < 0f) sigmoid(bestScore) else bestScore
            if (score < scoreThreshold) continue

            var cx = flat[i]
            var cy = flat[numAnchors + i]
            var bw = flat[2 * numAnchors + i]
            var bh = flat[3 * numAnchors + i]

            if (needsNormalize == null) {
                needsNormalize = max(max(cx, cy), max(bw, bh)) > 1.5f
            }
            if (needsNormalize == true) {
                cx /= inW; cy /= inH; bw /= inW; bh /= inH
            }
            val x1 = (cx - bw / 2f).coerceIn(0f, 1f)
            val y1 = (cy - bh / 2f).coerceIn(0f, 1f)
            val x2 = (cx + bw / 2f).coerceIn(x1, 1f)
            val y2 = (cy + bh / 2f).coerceIn(y1, 1f)
            if (x2 - x1 < 0.01f || y2 - y1 < 0.01f) continue

            raw.add(
                DetectionBox(
                    label = resolveLabel(bestCls, labels),
                    confidence = score.coerceIn(0f, 1f),
                    leftNorm = x1,
                    topNorm = y1,
                    rightNorm = x2,
                    bottomNorm = y2,
                ),
            )
        }
        return applyNms(raw, iouThreshold = 0.45f, maxResults = maxResults)
    }

    private fun decodeYoloRowMajor(
        flat: FloatArray,
        numAnchors: Int,
        stride: Int,
        hasObjectness: Boolean,
        inW: Float,
        inH: Float,
        labels: List<String>,
        scoreThreshold: Float,
        maxResults: Int,
    ): List<DetectionBox> {
        val classStart = if (hasObjectness) 5 else 4
        val numClasses = stride - classStart
        if (numClasses <= 0) return emptyList()
        val raw = ArrayList<DetectionBox>()
        var needsNormalize: Boolean? = null

        for (i in 0 until numAnchors) {
            val base = i * stride
            val objConf = if (hasObjectness) {
                val v = flat[base + 4]
                if (!v.isFinite()) continue
                val s = if (v > 1f || v < 0f) sigmoid(v) else v
                if (s < scoreThreshold) continue
                s
            } else 1f

            var bestClsScore = Float.NEGATIVE_INFINITY
            var bestCls = -1
            for (c in 0 until numClasses) {
                val s = flat[base + classStart + c]
                if (s > bestClsScore) {
                    bestClsScore = s
                    bestCls = c
                }
            }
            if (!bestClsScore.isFinite()) continue
            val clsProb = if (bestClsScore > 1f || bestClsScore < 0f) sigmoid(bestClsScore) else bestClsScore
            val finalScore = objConf * clsProb
            if (finalScore < scoreThreshold) continue

            var cx = flat[base]
            var cy = flat[base + 1]
            var bw = flat[base + 2]
            var bh = flat[base + 3]
            if (needsNormalize == null) {
                needsNormalize = max(max(cx, cy), max(bw, bh)) > 1.5f
            }
            if (needsNormalize == true) {
                cx /= inW; cy /= inH; bw /= inW; bh /= inH
            }
            val x1 = (cx - bw / 2f).coerceIn(0f, 1f)
            val y1 = (cy - bh / 2f).coerceIn(0f, 1f)
            val x2 = (cx + bw / 2f).coerceIn(x1, 1f)
            val y2 = (cy + bh / 2f).coerceIn(y1, 1f)
            if (x2 - x1 < 0.01f || y2 - y1 < 0.01f) continue

            raw.add(
                DetectionBox(
                    label = resolveLabel(bestCls, labels),
                    confidence = finalScore.coerceIn(0f, 1f),
                    leftNorm = x1,
                    topNorm = y1,
                    rightNorm = x2,
                    bottomNorm = y2,
                ),
            )
        }
        return applyNms(raw, iouThreshold = 0.45f, maxResults = maxResults)
    }

    /**
     * Class-aware Non-Maximum Suppression (NMS).
     */
    fun applyNms(
        boxes: List<DetectionBox>,
        iouThreshold: Float = 0.45f,
        maxResults: Int = 20,
    ): List<DetectionBox> {
        if (boxes.size <= 1) return boxes.take(maxResults)
        val sorted = boxes.sortedByDescending { it.confidence }
        val kept = ArrayList<DetectionBox>(min(sorted.size, maxResults))
        for (candidate in sorted) {
            var suppressed = false
            for (chosen in kept) {
                if (chosen.label == candidate.label && computeIoU(chosen, candidate) >= iouThreshold) {
                    suppressed = true
                    break
                }
            }
            if (!suppressed) {
                kept.add(candidate)
                if (kept.size >= maxResults) break
            }
        }
        return kept
    }

    fun computeIoU(a: DetectionBox, b: DetectionBox): Float {
        val ix1 = max(a.leftNorm, b.leftNorm)
        val iy1 = max(a.topNorm, b.topNorm)
        val ix2 = min(a.rightNorm, b.rightNorm)
        val iy2 = min(a.bottomNorm, b.bottomNorm)
        val inter = max(0f, ix2 - ix1) * max(0f, iy2 - iy1)
        if (inter <= 0f) return 0f
        val areaA = max(0f, a.rightNorm - a.leftNorm) * max(0f, a.bottomNorm - a.topNorm)
        val areaB = max(0f, b.rightNorm - b.leftNorm) * max(0f, b.bottomNorm - b.topNorm)
        val union = areaA + areaB - inter
        return if (union > 0f) inter / union else 0f
    }

    private fun sigmoid(x: Float): Float = (1.0 / (1.0 + exp(-x.coerceIn(-20f, 20f).toDouble()))).toFloat()
}
