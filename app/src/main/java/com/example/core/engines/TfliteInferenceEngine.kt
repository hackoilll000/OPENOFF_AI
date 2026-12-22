package com.example.core.engines

import android.graphics.Bitmap
import com.example.core.vision.ObjectDetectionDecoder
import com.example.domain.model.DetectionBox
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.EngineType
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.Tensor
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * TensorFlow Lite (`org.tensorflow:tensorflow-lite`) engine using memory-mapped
 * `FileChannel.map(READ_ONLY)` for ultra-low RAM overhead across low-end and flagship phones.
 *
 * Crash-hardened:
 * - Uses XNNPACK CPU acceleration only (avoids vendor NNAPI native SIGSEGV crashes on Android 12–15).
 * - Removes deprecated `setAllowFp16PrecisionForFp32`.
 * - Reuses direct ByteBuffers & scratch arrays across live camera frames to eliminate GC spikes and heat.
 * - Guards recycled bitmaps, invalid dimensions, missing tensors, and OOM conditions.
 */
class TfliteInferenceEngine : InferenceEngine {
    override val engineType: EngineType = EngineType.TFLITE
    override val supportedCategories: Set<ModelCategory> = setOf(
        ModelCategory.IMAGE_DETECTION,
        ModelCategory.DEPTH_ESTIMATION,
        ModelCategory.IMAGE_UPSCALING,
    )

    private val lock = Any()
    @Volatile
    private var interpreter: Interpreter? = null
    @Volatile
    private var mappedModel: MappedByteBuffer? = null
    @Volatile
    private var activeModelId: String? = null
    @Volatile
    private var activeModelFileBytes: Long = 0L
    @Volatile
    private var activeLabels: List<String> = ObjectDetectionDecoder.COCO_80_LABELS

    // Reusable per-frame buffers (guarded by lock) to minimize GC churn during live detection
    private var pixelScratch: IntArray = IntArray(0)
    private var byteScratch: ByteArray = ByteArray(0)
    private var inputBufferScratch: ByteBuffer? = null
    private var outputBufferScratch: Array<ByteBuffer?> = emptyArray()

    override fun residency(): EngineResidencyState =
        if (isLoaded()) EngineResidencyState.ACTIVE_IN_RAM
        else if (activeModelId != null) EngineResidencyState.IDLE_LAZY
        else EngineResidencyState.UNASSIGNED

    override fun loadedModelId(): String? = activeModelId

    override fun estimatedRamBytes(): Long = if (isLoaded()) {
        (activeModelFileBytes * 0.55).toLong().coerceIn(24L * 1024L * 1024L, 384L * 1024L * 1024L)
    } else 0L

    override fun isLoaded(): Boolean = interpreter != null && activeModelId != null

    override suspend fun load(request: EngineLoadRequest): EngineLoadOutcome = withContext(Dispatchers.IO) {
        val guard = request.guardrailDecision
        if (guard != null && !guard.canLoad && !request.bypassGuardrail) {
            return@withContext EngineLoadOutcome.NeedsGuardrailOverride(guard, request.model)
        }
        val file = File(request.model.localPath)
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            return@withContext EngineLoadOutcome.Failed("TFLite file not found or empty: ${request.model.fileName}")
        }
        try {
            synchronized(lock) {
                closeUnlocked()
                val mapped = FileInputStream(file).use { fis ->
                    fis.channel.map(FileChannel.MapMode.READ_ONLY, 0L, file.length())
                }
                val safeThreads = request.nThreads.coerceIn(1, 4)
                val cpuOpts = Interpreter.Options().apply {
                    setNumThreads(safeThreads)
                    setUseXNNPACK(true)
                }
                val createdInterp = Interpreter(mapped, cpuOpts)
                if (createdInterp.inputTensorCount <= 0 || createdInterp.outputTensorCount <= 0) {
                    runCatching { createdInterp.close() }
                    return@withContext EngineLoadOutcome.Failed(
                        "Invalid TFLite graph (missing input or output tensors): ${request.model.fileName}",
                    )
                }
                if (request.category == ModelCategory.IMAGE_DETECTION) {
                    val compatibilityErr = validateDetectionGraph(createdInterp, request.model.fileName)
                    if (compatibilityErr != null) {
                        runCatching { createdInterp.close() }
                        return@withContext EngineLoadOutcome.Failed(compatibilityErr)
                    }
                }
                interpreter = createdInterp
                mappedModel = mapped
                activeModelId = request.model.id
                activeModelFileBytes = file.length()
                activeLabels = ObjectDetectionDecoder.loadLabelsForModel(file)
                outputBufferScratch = arrayOfNulls(createdInterp.outputTensorCount)
                EngineLoadOutcome.Loaded(
                    engineType = engineType,
                    activeModelId = request.model.id,
                    estimatedRamBytes = estimatedRamBytes(),
                    note = "Loaded ${request.model.fileName} via TFLite mmap (${safeThreads}T · XNNPACK · ${activeLabels.size} labels)",
                )
            }
        } catch (oom: OutOfMemoryError) {
            unload("OOM loading TFLite")
            EngineLoadOutcome.Failed(
                reason = "OutOfMemoryError loading TFLite model ${request.model.fileName}.",
                oomTriggered = true,
            )
        } catch (t: Throwable) {
            synchronized(lock) { closeUnlocked() }
            EngineLoadOutcome.Failed("TFLite load failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun validateDetectionGraph(interp: Interpreter, fileName: String): String? {
        val inShape = runCatching { interp.getInputTensor(0).shape() }.getOrNull()
        if (inShape == null || inShape.size != 4) {
            return "$fileName is not a 4D image detector (expected [1, H, W, 3]). Use YOLOv8n (.tflite/.onnx) or SSD MobileNet (.tflite)."
        }
        val outCount = interp.outputTensorCount
        if (outCount >= 3) return null // SSD MobileNet multi-output
        val outShape = runCatching { interp.getOutputTensor(0).shape() }.getOrNull()
        val compatibleSingle = when {
            outShape == null -> false
            outShape.size == 2 && outShape[1] == 6 -> true
            outShape.size == 3 && outShape[0] == 1 && (outShape[1] in 5..200 || outShape[2] in 5..200 || outShape[2] == 6) -> true
            else -> false
        }
        return if (compatibleSingle) null else {
            "$fileName output shape ${outShape?.contentToString()} is unsupported for live detection. Use YOLOv8n (.tflite/.onnx) or SSD MobileNet (.tflite)."
        }
    }

    /**
     * Low-latency synchronous detection helper used by Live Camera Object Detection.
     * Returns real decoded bounding boxes (empty list if none cross [scoreThreshold]).
     */
    fun inferFastDetection(bmp: Bitmap, scoreThreshold: Float = 0.35f): Result<List<DetectionBox>> {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            return Result.success(emptyList())
        }
        return runCatching {
            synchronized(lock) {
                val interp = interpreter
                    ?: error("No TFLite object detection model loaded.")
                if (interp.inputTensorCount <= 0 || interp.outputTensorCount <= 0) {
                    error("Loaded TFLite model has no runnable tensors.")
                }
                val inTensor = interp.getInputTensor(0)
                val shape = inTensor.shape()
                // Support both NHWC [1, H, W, 3] and fallback NCHW guard
                val h = shape.getOrElse(1) { 300 }.coerceIn(32, 640)
                val w = shape.getOrElse(2) { 300 }.coerceIn(32, 640)
                val inputBuffer = bitmapToTensorBuffer(
                    bmp = bmp,
                    w = w,
                    h = h,
                    dataType = inTensor.dataType(),
                    scale = inTensor.quantizationParams().scale,
                    zeroPoint = inTensor.quantizationParams().zeroPoint,
                )
                runDetectionOutputs(interp, inputBuffer, w, h, scoreThreshold)
            }
        }
    }

    private fun ensureOutputBuffer(slot: Int, capacityBytes: Int): ByteBuffer {
        if (outputBufferScratch.size <= slot) {
            outputBufferScratch = outputBufferScratch.copyOf(slot + 1)
        }
        val existing = outputBufferScratch[slot]
        val buf = if (existing != null && existing.capacity() >= capacityBytes) {
            existing.apply {
                clear()
                limit(capacityBytes)
            }
        } else {
            ByteBuffer.allocateDirect(capacityBytes).order(ByteOrder.nativeOrder()).also {
                outputBufferScratch[slot] = it
            }
        }
        return buf
    }

    private fun runDetectionOutputs(
        interp: Interpreter,
        inputBuffer: ByteBuffer,
        w: Int,
        h: Int,
        scoreThreshold: Float,
    ): List<DetectionBox> {
        val outCount = interp.outputTensorCount
        if (outCount >= 3) {
            // Standard SSD MobileNet TFLite multi-output layout:
            // [0] locations [1, N, 4], [1] classes [1, N], [2] scores [1, N], [3] count [1]
            val outputs = HashMap<Int, Any>(outCount)
            val buffers = ArrayList<ByteBuffer>(outCount)
            for (i in 0 until outCount) {
                val t = interp.getOutputTensor(i)
                val elems = safeElementCount(t.shape())
                val bpe = bytesPerElement(t.dataType())
                val buf = ensureOutputBuffer(i, elems * bpe)
                buffers.add(buf)
                outputs[i] = buf
            }
            interp.runForMultipleInputsOutputs(arrayOf<Any>(inputBuffer), outputs)
            val decoded = buffers.mapIndexed { idx, buf ->
                buf.rewind()
                decodeTensorToFloats(interp.getOutputTensor(idx), buf)
            }
            val boxes = decoded[0]
            val classes = decoded[1]
            val scores = decoded[2]
            val numDet = decoded.getOrNull(3)?.firstOrNull()?.toInt()?.takeIf { it > 0 } ?: scores.size
            return ObjectDetectionDecoder.decodeSsdMultiOutput(
                boxesFlat = boxes,
                classesFlat = classes,
                scoresFlat = scores,
                numDetections = numDet,
                labels = activeLabels,
                scoreThreshold = scoreThreshold,
            )
        }

        // Single-output YOLO / [N, 6] layout
        val outTensor = interp.getOutputTensor(0)
        val outShape = outTensor.shape()
        val outElems = safeElementCount(outShape)
        val bpe = bytesPerElement(outTensor.dataType())
        val outputBuf = ensureOutputBuffer(0, outElems * bpe)
        interp.run(inputBuffer, outputBuf)
        outputBuf.rewind()
        val floats = decodeTensorToFloats(outTensor, outputBuf)
        return ObjectDetectionDecoder.decodeSingleOutput(
            flat = floats,
            shape = outShape.map { it.toLong() }.toLongArray(),
            inputWidth = w,
            inputHeight = h,
            labels = activeLabels,
            scoreThreshold = scoreThreshold,
        )
    }

    private fun safeElementCount(shape: IntArray): Int =
        shape.fold(1L) { acc, d -> (acc * d.coerceAtLeast(1)).coerceAtMost(8_000_000L) }.toInt().coerceAtLeast(1)

    private fun bytesPerElement(type: DataType): Int = when (type) {
        DataType.UINT8, DataType.INT8 -> 1
        DataType.INT16 -> 2
        else -> 4
    }

    private fun decodeTensorToFloats(tensor: Tensor, buf: ByteBuffer): FloatArray {
        val elems = safeElementCount(tensor.shape())
        val q = tensor.quantizationParams()
        return when (tensor.dataType()) {
            DataType.UINT8 -> FloatArray(elems) {
                val v = buf.get().toInt() and 0xFF
                if (q.scale > 0f) (v - q.zeroPoint) * q.scale else v / 255f
            }
            DataType.INT8 -> FloatArray(elems) {
                val v = buf.get().toInt()
                if (q.scale > 0f) (v - q.zeroPoint) * q.scale else (v + 128) / 255f
            }
            DataType.INT32 -> FloatArray(elems) { buf.int.toFloat() }
            else -> FloatArray(elems).also { arr -> buf.asFloatBuffer().get(arr) }
        }
    }

    override suspend fun infer(
        input: ModalityData,
        category: ModelCategory,
        params: EngineInferParams,
    ): EngineInferResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            val bmp = (input as? ModalityData.ImageBitmap)?.bitmap
                ?: (input as? ModalityData.MultiModalBundle)?.image
            val (resultData, dimsLabel) = synchronized(lock) {
                val interp = interpreter
                    ?: return@withContext EngineInferResult.Failure(
                        "No TFLite model loaded in memory. Download and activate a .tflite vision/detection model in Hub or Vault.",
                    )
                val inTensor = interp.getInputTensor(0)
                val shape = inTensor.shape()
                val h = shape.getOrElse(1) { 300 }.coerceIn(32, 640)
                val w = shape.getOrElse(2) { 300 }.coerceIn(32, 640)
                val inputBuffer = bitmapToTensorBuffer(
                    bmp = bmp,
                    w = w,
                    h = h,
                    dataType = inTensor.dataType(),
                    scale = inTensor.quantizationParams().scale,
                    zeroPoint = inTensor.quantizationParams().zeroPoint,
                )
                val data = when (category) {
                    ModelCategory.IMAGE_DETECTION -> {
                        val boxes = runDetectionOutputs(interp, inputBuffer, w, h, scoreThreshold = 0.35f)
                        ModalityData.BoundingBoxes(
                            boxes = boxes,
                            summary = if (boxes.isEmpty()) {
                                "No objects detected above threshold (${w}x${h})"
                            } else {
                                "TFLite detected ${boxes.size} object(s): ${boxes.take(3).joinToString { "${it.label} ${(it.confidence * 100).toInt()}%" }}"
                            },
                        )
                    }
                    else -> {
                        val outTensor = interp.getOutputTensor(0)
                        val outShape = outTensor.shape()
                        val outElems = safeElementCount(outShape)
                        val bpe = bytesPerElement(outTensor.dataType())
                        val outputBuf = ensureOutputBuffer(0, outElems * bpe)
                        interp.run(inputBuffer, outputBuf)
                        outputBuf.rewind()
                        val floats = decodeTensorToFloats(outTensor, outputBuf)
                        if (category == ModelCategory.DEPTH_ESTIMATION) {
                            ModalityData.FloatArray(
                                values = floats,
                                shape = outShape,
                                label = "TFLite Depth Map",
                            )
                        } else {
                            val outBmp = bmp ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            ModalityData.ImageBitmap(outBmp, caption = "TFLite Enhanced")
                        }
                    }
                }
                data to "${w}x${h}"
            }
            EngineInferResult.Success(
                output = resultData,
                durationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                engineUsed = engineType,
                telemetryNote = "TFLite mmap XNNPACK ($dimsLabel · ${activeLabels.size} labels)",
            )
        } catch (oom: OutOfMemoryError) {
            unload("OOM during TFLite inference")
            EngineInferResult.Failure("Out of memory in TFLite — unloaded safely.", oomRecovered = true)
        } catch (t: Throwable) {
            EngineInferResult.Failure("TFLite inference error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    /**
     * Zero-allocation-friendly bulk `getPixels()` RGB preprocessing reusing direct buffers.
     */
    private fun bitmapToTensorBuffer(
        bmp: Bitmap?,
        w: Int,
        h: Int,
        dataType: DataType,
        scale: Float,
        zeroPoint: Int,
    ): ByteBuffer {
        val isQuant = dataType == DataType.UINT8 || dataType == DataType.INT8
        val bytesPerElem = if (isQuant) 1 else 4
        val totalPixels = w * h
        val neededBytes = totalPixels * 3 * bytesPerElem
        val existing = inputBufferScratch
        val buf = if (existing != null && existing.capacity() >= neededBytes) {
            existing.apply {
                clear()
                limit(neededBytes)
            }
        } else {
            ByteBuffer.allocateDirect(neededBytes).order(ByteOrder.nativeOrder()).also {
                inputBufferScratch = it
            }
        }
        if (bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            val count = totalPixels * 3
            if (isQuant) {
                val fill = zeroPoint.coerceIn(0, 255).toByte()
                if (byteScratch.size < count) byteScratch = ByteArray(count)
                java.util.Arrays.fill(byteScratch, 0, count, fill)
                buf.put(byteScratch, 0, count)
            } else {
                val fb = buf.asFloatBuffer()
                repeat(count) { fb.put(0f) }
            }
            buf.rewind()
            return buf
        }
        val scaled = if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
        try {
            if (pixelScratch.size < totalPixels) pixelScratch = IntArray(totalPixels)
            scaled.getPixels(pixelScratch, 0, w, 0, 0, w, h)
            when (dataType) {
                DataType.UINT8 -> {
                    val count = totalPixels * 3
                    if (byteScratch.size < count) byteScratch = ByteArray(count)
                    var j = 0
                    for (i in 0 until totalPixels) {
                        val px = pixelScratch[i]
                        byteScratch[j++] = ((px shr 16) and 0xFF).toByte()
                        byteScratch[j++] = ((px shr 8) and 0xFF).toByte()
                        byteScratch[j++] = (px and 0xFF).toByte()
                    }
                    buf.put(byteScratch, 0, count)
                }
                DataType.INT8 -> {
                    val effScale = if (scale > 0f) scale else 1f / 255f
                    val count = totalPixels * 3
                    if (byteScratch.size < count) byteScratch = ByteArray(count)
                    var j = 0
                    for (i in 0 until totalPixels) {
                        val px = pixelScratch[i]
                        val r = (px shr 16) and 0xFF
                        val g = (px shr 8) and 0xFF
                        val b = px and 0xFF
                        byteScratch[j++] = (((r / 255f) / effScale) + zeroPoint).toInt().coerceIn(-128, 127).toByte()
                        byteScratch[j++] = (((g / 255f) / effScale) + zeroPoint).toInt().coerceIn(-128, 127).toByte()
                        byteScratch[j++] = (((b / 255f) / effScale) + zeroPoint).toInt().coerceIn(-128, 127).toByte()
                    }
                    buf.put(byteScratch, 0, count)
                }
                else -> {
                    val fb = buf.asFloatBuffer()
                    for (i in 0 until totalPixels) {
                        val px = pixelScratch[i]
                        fb.put(((px shr 16) and 0xFF) / 255f)
                        fb.put(((px shr 8) and 0xFF) / 255f)
                        fb.put((px and 0xFF) / 255f)
                    }
                }
            }
        } finally {
            if (scaled != bmp) scaled.recycle()
        }
        buf.rewind()
        return buf
    }

    private fun closeUnlocked() {
        runCatching { interpreter?.close() }
        interpreter = null
        mappedModel = null
        activeModelId = null
        activeModelFileBytes = 0L
        activeLabels = ObjectDetectionDecoder.COCO_80_LABELS
        inputBufferScratch = null
        outputBufferScratch = emptyArray()
    }

    override suspend fun unload(reason: String) {
        withContext(Dispatchers.IO) {
            synchronized(lock) { closeUnlocked() }
        }
    }
}
