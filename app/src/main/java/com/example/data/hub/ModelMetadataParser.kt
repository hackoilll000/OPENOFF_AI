package com.example.data.hub

import com.example.domain.model.EngineType
import com.example.domain.model.GgufMetadata
import com.example.domain.model.GgufModelRole
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelFormat
import com.example.domain.model.ParsedModelDescriptor
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Unified multi-format AI model parser inspecting binary headers, metadata keys,
 * tensor/graph op markers, companion JSON configs, and filename fallbacks across
 * GGUF, ONNX, TFLite, NCNN, and GGML (.bin) models for all 12 ModelCategories.
 */
object ModelMetadataParser {

    private const val GGUF_MAGIC_LE = 0x46554747 // "GGUF"
    private const val TFLITE_MAGIC_LE = 0x334C4654 // "TFL3" at offset 4
    private const val NCNN_MAGIC = "7767517"

    fun parse(
        file: File,
        repoIdHint: String = "",
        expectedSizeBytes: Long = 0L,
    ): ParsedModelDescriptor {
        val format = detectFormat(file)
        val combinedHint = "${file.name} $repoIdHint".lowercase()

        return when (format) {
            ModelFormat.GGUF -> parseGgufDescriptor(file, repoIdHint, expectedSizeBytes, combinedHint)
            ModelFormat.ONNX -> parseOnnxDescriptor(file, combinedHint)
            ModelFormat.TFLITE -> parseTfliteDescriptor(file, combinedHint)
            ModelFormat.NCNN -> parseNcnnDescriptor(file, combinedHint)
            ModelFormat.BIN_GGML -> parseBinDescriptor(file, combinedHint)
            ModelFormat.SAFETENSORS -> parseSafetensorsDescriptor(file, combinedHint)
            ModelFormat.UNKNOWN -> classifyByHint(
                fileName = file.name,
                combinedHint = combinedHint,
                format = format,
                quantLabel = GgufHeaderParser.inferQuantFromFilename(file.name),
            )
        }
    }

    fun detectFormat(file: File): ModelFormat {
        val nameLower = file.name.lowercase()
        if (file.exists() && file.isFile && file.length() >= 8L) {
            val head = readHeadBytes(file, 32)
            if (head != null && head.size >= 8) {
                val le0 = ByteBuffer.wrap(head, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
                val le4 = ByteBuffer.wrap(head, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (le0 == GGUF_MAGIC_LE) return ModelFormat.GGUF
                if (le4 == TFLITE_MAGIC_LE) return ModelFormat.TFLITE
                val asciiHead = String(head, Charsets.US_ASCII)
                if (asciiHead.startsWith(NCNN_MAGIC)) return ModelFormat.NCNN
                if (nameLower.endsWith(".safetensors") || isSafeTensorsHeader(head)) {
                    if (isSafeTensorsHeader(head) || nameLower.endsWith(".safetensors")) {
                        return ModelFormat.SAFETENSORS
                    }
                }
            }
        }
        return when {
            nameLower.endsWith(".gguf") -> ModelFormat.GGUF
            nameLower.endsWith(".onnx") -> ModelFormat.ONNX
            nameLower.endsWith(".tflite") || nameLower.endsWith(".litertlm") -> ModelFormat.TFLITE
            nameLower.endsWith(".param") -> ModelFormat.NCNN
            nameLower.endsWith(".bin") -> ModelFormat.BIN_GGML
            nameLower.endsWith(".safetensors") -> ModelFormat.SAFETENSORS
            else -> ModelFormat.UNKNOWN
        }
    }

    private fun isSafeTensorsHeader(head: ByteArray): Boolean {
        if (head.size < 10) return false
        val headerLen = ByteBuffer.wrap(head, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
        if (headerLen !in 2L..(100L * 1024L * 1024L)) return false
        val tailStr = String(head, 8, head.size - 8, Charsets.UTF_8).trimStart()
        return tailStr.startsWith("{")
    }

    private fun parseSafetensorsDescriptor(file: File, combinedHint: String): ParsedModelDescriptor {
        val headerJson = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                if (file.length() < 10L) return@runCatching ""
                val lenBuf = ByteArray(8)
                raf.readFully(lenBuf)
                val headerLen = ByteBuffer.wrap(lenBuf).order(ByteOrder.LITTLE_ENDIAN).long
                if (headerLen <= 2L) return@runCatching ""
                val toRead = minOf(headerLen, 512L * 1024L).toInt()
                val buf = ByteArray(toRead)
                val read = raf.read(buf)
                if (read > 0) String(buf, 0, read, Charsets.UTF_8).lowercase() else ""
            }
        }.getOrDefault("")

        val dir = file.parentFile
        val configBlob = listOf("config.json", "model_index.json")
            .mapNotNull { name ->
                dir?.let { File(it, name) }?.takeIf { it.exists() && it.isFile }
            }
            .joinToString(" ") { f ->
                runCatching { f.readText().take(8192).lowercase() }.getOrDefault("")
            }

        val blob = "$combinedHint $configBlob $headerJson"
        val category = when {
            hasAny(
                blob,
                "model.diffusion_model", "first_stage_model", "cond_stage_model",
                "double_blocks", "single_blocks", "transformer_blocks",
                "stable-diffusion", "sdxl", "sd-turbo", "flux", "wan2", "ltx", "sd3",
                "diffusers", "stablediffusion", "unet2d", "vae", "lora_unet",
            ) -> ModelCategory.IMAGE_GENERATION
            hasAny(blob, "encoder.conv1", "encoder.blocks", "whisper", "conformer", "parakeet", "asr", "cohere-transcribe") ->
                ModelCategory.SPEECH_TO_TEXT
            hasAny(blob, "vocoder", "phoneme", "piper", "kokoro", "zonos", "vits", "speaker_encoder", "outetts") ->
                ModelCategory.TEXT_TO_SPEECH
            hasAny(blob, "vision_tower", "visual.", "vision_model", "multi_modal_projector", "smolvlm", "llava", "qwen2_vl", "internvl") ->
                ModelCategory.VISION_VLM
            hasAny(blob, "rrdb", "realesrgan", "esrgan", "rmbg", "birefnet", "upscal") ->
                ModelCategory.IMAGE_UPSCALING
            hasAny(blob, "depth-anything", "dpt", "midas", "monodepth") ->
                ModelCategory.DEPTH_ESTIMATION
            hasAny(blob, "embeddings.word_embeddings", "bge-", "minilm", "nomic", "e5-") ->
                ModelCategory.TEXT_EMBEDDINGS
            hasAny(blob, "marian", "nllb", "opus-mt") ->
                ModelCategory.TRANSLATION
            else -> ModelCategory.TEXT_GENERATION
        }

        val engine = when (category) {
            ModelCategory.IMAGE_GENERATION -> EngineType.STABLE_DIFFUSION_CPP
            ModelCategory.SPEECH_TO_TEXT -> EngineType.WHISPER_CPP
            ModelCategory.TEXT_TO_SPEECH, ModelCategory.TRANSLATION,
            ModelCategory.IMAGE_UPSCALING, ModelCategory.DEPTH_ESTIMATION,
            ModelCategory.TEXT_TO_AUDIO_MUSIC -> EngineType.ONNX_RUNTIME
            else -> EngineType.LLAMA_CPP
        }

        val role = when (category) {
            ModelCategory.IMAGE_GENERATION, ModelCategory.IMAGE_UPSCALING, ModelCategory.DEPTH_ESTIMATION ->
                GgufModelRole.IMAGE_DIFFUSION
            ModelCategory.SPEECH_TO_TEXT, ModelCategory.TEXT_TO_SPEECH, ModelCategory.TEXT_TO_AUDIO_MUSIC ->
                GgufModelRole.AUDIO_TTS
            ModelCategory.VISION_VLM -> GgufModelRole.VISION_LANGUAGE_MODEL
            ModelCategory.TEXT_EMBEDDINGS -> GgufModelRole.EMBEDDING
            else -> GgufModelRole.TEXT_LLM
        }

        val arch = when (category) {
            ModelCategory.IMAGE_GENERATION -> inferDiffusionArch(blob)
            ModelCategory.SPEECH_TO_TEXT -> "whisper-safetensors"
            ModelCategory.TEXT_TO_SPEECH -> "tts-safetensors"
            ModelCategory.VISION_VLM -> "vlm-safetensors"
            else -> "safetensors"
        }

        val quantLabel = when {
            "\"bf16\"" in headerJson -> "BF16"
            "\"f16\"" in headerJson -> "FP16"
            "\"f8_e4m3\"" in headerJson || "\"fp8\"" in combinedHint -> "FP8"
            "\"f32\"" in headerJson -> "FP32"
            else -> GgufHeaderParser.inferQuantFromFilename(file.name).takeIf { it != "GGUF" } ?: "SAFETENSORS"
        }

        return ParsedModelDescriptor(
            category = category,
            format = ModelFormat.SAFETENSORS,
            engineType = engine,
            role = role,
            architecture = arch,
            quantLabel = quantLabel,
            chatTemplate = if (category == ModelCategory.TEXT_GENERATION || category == ModelCategory.VISION_VLM) "Auto / ChatML" else "N/A (${category.badgeLabel})",
            isEmbedding = category == ModelCategory.TEXT_EMBEDDINGS,
            diagnosticSummary = "${category.displayName} · Safetensors ($arch) → ${engine.shortLabel}",
        )
    }

    private fun parseGgufDescriptor(
        file: File,
        repoIdHint: String,
        expectedSizeBytes: Long,
        combinedHint: String,
    ): ParsedModelDescriptor {
        val preflight = GgufHeaderParser.inspectForSmartRoute(
            file = file,
            expectedSizeBytes = expectedSizeBytes,
            validateTensors = false,
        )
        val meta = preflight.metadata
        val archRaw = meta?.architecture?.takeIf { it.isNotBlank() && it != "unknown" }
        val textBlob = "$combinedHint ${archRaw.orEmpty().lowercase()} ${meta?.modelName?.lowercase().orEmpty()}"

        // Also scan initial bytes for diffusion / whisper / audio tensor signatures when arch == unknown
        val binarySnippet = if (archRaw == null) readAsciiSnippet(file, 256 * 1024) else ""
        val deepBlob = "$textBlob $binarySnippet"

        val resolvedCategory = when {
            preflight.role == GgufModelRole.IMAGE_DIFFUSION ||
                hasAny(deepBlob, "model.diffusion_model", "first_stage_model", "cond_stage_model", "stable-diffusion", "sdxl", "sd-turbo", "flux", "ltx-video", "wan2") ->
                ModelCategory.IMAGE_GENERATION
            hasAny(deepBlob, "whisper", "cohere-transcribe", "asr", "speech-to-text") ->
                ModelCategory.SPEECH_TO_TEXT
            hasAny(deepBlob, "outetts", "kokoro", "zonos", "piper", "parler", "llasa", "tts") ->
                ModelCategory.TEXT_TO_SPEECH
            hasAny(deepBlob, "musicgen", "yue", "audiogen", "text-to-audio") ->
                ModelCategory.TEXT_TO_AUDIO_MUSIC
            preflight.role == GgufModelRole.EMBEDDING || preflight.isEmbedding ->
                ModelCategory.TEXT_EMBEDDINGS
            preflight.role == GgufModelRole.VISION_LANGUAGE_MODEL || preflight.isVisionBaseModel ->
                ModelCategory.VISION_VLM
            hasAny(deepBlob, "summariz", "facebook/bart", "/bart-", "bart-large", "bart-base", "t5-summary", "pegasus") ->
                ModelCategory.SUMMARIZATION
            else -> ModelCategory.TEXT_GENERATION
        }

        val resolvedEngine = when (resolvedCategory) {
            ModelCategory.IMAGE_GENERATION -> EngineType.STABLE_DIFFUSION_CPP
            ModelCategory.SPEECH_TO_TEXT -> EngineType.WHISPER_CPP
            ModelCategory.TEXT_TO_AUDIO_MUSIC -> EngineType.ONNX_RUNTIME
            else -> EngineType.LLAMA_CPP
        }

        val resolvedRole = when (resolvedCategory) {
            ModelCategory.IMAGE_GENERATION -> GgufModelRole.IMAGE_DIFFUSION
            ModelCategory.SPEECH_TO_TEXT, ModelCategory.TEXT_TO_SPEECH, ModelCategory.TEXT_TO_AUDIO_MUSIC ->
                GgufModelRole.AUDIO_TTS
            else -> preflight.role
        }

        val resolvedArch = archRaw ?: when (resolvedCategory) {
            ModelCategory.IMAGE_GENERATION -> inferDiffusionArch(deepBlob)
            ModelCategory.SPEECH_TO_TEXT -> "whisper"
            ModelCategory.TEXT_TO_SPEECH -> "tts-gguf"
            ModelCategory.TEXT_TO_AUDIO_MUSIC -> "musicgen"
            else -> "llama"
        }

        val chatTemplate = when (resolvedCategory) {
            ModelCategory.TEXT_GENERATION, ModelCategory.SUMMARIZATION, ModelCategory.VISION_VLM ->
                meta?.chatTemplate?.takeIf { it.isNotBlank() } ?: "Auto / ChatML"
            else -> "N/A (${resolvedCategory.badgeLabel})"
        }

        return ParsedModelDescriptor(
            category = resolvedCategory,
            format = ModelFormat.GGUF,
            engineType = resolvedEngine,
            role = resolvedRole,
            architecture = resolvedArch,
            quantLabel = meta?.fileTypeLabel?.takeIf { it != "GGUF" }
                ?: GgufHeaderParser.inferQuantFromFilename(file.name),
            contextLength = meta?.contextLength?.takeIf { it > 0 } ?: 4096,
            blockCount = meta?.blockCount?.takeIf { it > 0 } ?: 24,
            kvHeadCount = meta?.kvHeadCount?.takeIf { it > 0 } ?: 4,
            headCount = meta?.headCount?.takeIf { it > 0 } ?: 24,
            embeddingLength = meta?.embeddingLength?.takeIf { it > 0 } ?: 2048,
            chatTemplate = chatTemplate,
            isEmbedding = resolvedCategory == ModelCategory.TEXT_EMBEDDINGS,
            isVisionProjector = preflight.isVisionProjector,
            diagnosticSummary = "${resolvedCategory.displayName} · GGUF ($resolvedArch) → ${resolvedEngine.shortLabel}",
            ggufMetadata = meta,
        )
    }

    private fun parseOnnxDescriptor(file: File, combinedHint: String): ParsedModelDescriptor {
        val dir = file.parentFile
        val sidecarBlob = buildString {
            listOfNotNull(
                File("${file.absolutePath}.json"),
                dir?.let { File(it, "${file.nameWithoutExtension}.json") },
                dir?.let { File(it, "config.json") },
                dir?.let { File(it, "generation_config.json") },
                dir?.let { File(it, "preprocessor_config.json") },
                dir?.let { File(it, "tokenizer_config.json") },
                dir?.let { File(it, "scheduler_config.json") },
                dir?.let { File(it, "tokens.txt") },
            ).filter { it.exists() && it.isFile }
                .forEach { f ->
                    append(' ')
                    append(runCatching { f.readText().take(8192).lowercase() }.getOrDefault(""))
                }
            if (dir?.let { File(it, "voices.bin") }?.exists() == true) {
                append(" kokoro voices.bin")
            }
        }
        val graphBlob = "$combinedHint $sidecarBlob ${readAsciiSnippet(file, 256 * 1024)}"

        val category = when {
            sidecarBlob.contains("piper") || sidecarBlob.contains("espeak") ||
                hasAny(graphBlob, "piper", "kokoro", "zonos", "mel_spect", "phoneme_ids") ->
                ModelCategory.TEXT_TO_SPEECH
            hasAny(graphBlob, "depth", "dpt", "depth-anything", "midas", "monodepth") ->
                ModelCategory.DEPTH_ESTIMATION
            hasAny(graphBlob, "yolo", "mobilenet", "detr", "ssd", "efficientdet", "bboxes", "detection") ->
                ModelCategory.IMAGE_DETECTION
            hasAny(graphBlob, "esrgan", "realesrgan", "swinir", "swin2sr", "swin", "rmbg", "u2net", "birefnet", "upscal", "super_res", "swin2") ->
                ModelCategory.IMAGE_UPSCALING
            hasAny(graphBlob, "vits", "tts", "voice") ->
                ModelCategory.TEXT_TO_SPEECH
            hasAny(graphBlob, "nllb", "marian", "opus-mt", "translat", "m2m100") ->
                ModelCategory.TRANSLATION
            hasAny(graphBlob, "whisper", "conformer", "parakeet", "asr", "cohere") ->
                ModelCategory.SPEECH_TO_TEXT
            hasAny(graphBlob, "bge", "minilm", "e5-", "sentence", "embed", "nomic") ->
                ModelCategory.TEXT_EMBEDDINGS
            hasAny(graphBlob, "musicgen", "yue", "audio_gen") ->
                ModelCategory.TEXT_TO_AUDIO_MUSIC
            hasAny(graphBlob, "facebook/bart", "/bart-", "bart-large", "bart-base", "flan-t5", "summar") ->
                ModelCategory.SUMMARIZATION
            else -> ModelCategory.TEXT_TO_SPEECH
        }

        val role = when (category) {
            ModelCategory.TEXT_EMBEDDINGS -> GgufModelRole.EMBEDDING
            ModelCategory.SPEECH_TO_TEXT, ModelCategory.TEXT_TO_SPEECH, ModelCategory.TEXT_TO_AUDIO_MUSIC ->
                GgufModelRole.AUDIO_TTS
            ModelCategory.IMAGE_GENERATION, ModelCategory.IMAGE_UPSCALING, ModelCategory.IMAGE_DETECTION, ModelCategory.DEPTH_ESTIMATION ->
                GgufModelRole.IMAGE_DIFFUSION
            else -> GgufModelRole.TEXT_LLM
        }

        val arch = when (category) {
            ModelCategory.TEXT_TO_SPEECH -> if ("kokoro" in graphBlob) "kokoro-onnx" else "piper-vits"
            ModelCategory.DEPTH_ESTIMATION -> "depth-anything"
            ModelCategory.IMAGE_DETECTION -> if ("yolo" in graphBlob) "yolov8-onnx" else "detector-onnx"
            ModelCategory.IMAGE_UPSCALING -> if ("rmbg" in graphBlob) "rmbg-onnx" else "realesrgan-onnx"
            ModelCategory.TRANSLATION -> if ("nllb" in graphBlob) "nllb-200" else "marian-mt"
            ModelCategory.TEXT_EMBEDDINGS -> "onnx-embedding"
            ModelCategory.SPEECH_TO_TEXT -> "whisper-onnx"
            ModelCategory.TEXT_TO_AUDIO_MUSIC -> "musicgen-onnx"
            else -> "onnx-graph"
        }

        return ParsedModelDescriptor(
            category = category,
            format = ModelFormat.ONNX,
            engineType = EngineType.ONNX_RUNTIME,
            role = role,
            architecture = arch,
            quantLabel = if ("quant" in combinedHint || "q8" in combinedHint || "int8" in combinedHint) "ONNX-INT8" else "ONNX",
            chatTemplate = "N/A (${category.badgeLabel})",
            isEmbedding = category == ModelCategory.TEXT_EMBEDDINGS,
            diagnosticSummary = "${category.displayName} · ONNX ($arch) → ONNX Runtime",
        )
    }

    private fun parseTfliteDescriptor(file: File, combinedHint: String): ParsedModelDescriptor {
        val blob = "$combinedHint ${readAsciiSnippet(file, 256 * 1024)}"
        val category = when {
            hasAny(blob, "depth", "midas", "depth-anything") -> ModelCategory.DEPTH_ESTIMATION
            hasAny(blob, "esrgan", "upscal", "srgan", "rmbg", "segmentation") -> ModelCategory.IMAGE_UPSCALING
            hasAny(blob, "whisper", "speech", "asr") -> ModelCategory.SPEECH_TO_TEXT
            hasAny(blob, "embed", "universal_sentence") -> ModelCategory.TEXT_EMBEDDINGS
            else -> ModelCategory.IMAGE_DETECTION
        }
        val arch = when {
            "yolo" in blob -> "yolo-tflite"
            "mobilenet" in blob -> "mobilenet-tflite"
            "efficientdet" in blob -> "efficientdet-tflite"
            "depth" in blob -> "depth-tflite"
            else -> "tflite-flatbuffer"
        }
        return ParsedModelDescriptor(
            category = category,
            format = ModelFormat.TFLITE,
            engineType = EngineType.TFLITE,
            role = GgufModelRole.IMAGE_DIFFUSION,
            architecture = arch,
            quantLabel = if ("int8" in combinedHint || "quant" in combinedHint) "TFLite-INT8" else "TFLite",
            chatTemplate = "N/A (${category.badgeLabel})",
            diagnosticSummary = "${category.displayName} · TFLite ($arch) → TensorFlow Lite",
        )
    }

    private fun parseNcnnDescriptor(file: File, combinedHint: String): ParsedModelDescriptor {
        val blob = "$combinedHint ${readAsciiSnippet(file, 64 * 1024)}"
        val category = when {
            hasAny(blob, "yolo", "nanodet", "mobilenet", "detect") -> ModelCategory.IMAGE_DETECTION
            hasAny(blob, "depth") -> ModelCategory.DEPTH_ESTIMATION
            else -> ModelCategory.IMAGE_UPSCALING
        }
        return ParsedModelDescriptor(
            category = category,
            format = ModelFormat.NCNN,
            engineType = EngineType.NCNN,
            role = GgufModelRole.IMAGE_DIFFUSION,
            architecture = "ncnn-graph",
            quantLabel = "NCNN",
            chatTemplate = "N/A (${category.badgeLabel})",
            diagnosticSummary = "${category.displayName} · NCNN → NCNN Mobile",
        )
    }

    private fun parseBinDescriptor(file: File, combinedHint: String): ParsedModelDescriptor {
        val blob = "$combinedHint ${readAsciiSnippet(file, 64 * 1024)}"
        val category = when {
            hasAny(blob, "whisper", "ggml-tiny", "ggml-base", "ggml-small", "ggml-medium", "mel_filters") ->
                ModelCategory.SPEECH_TO_TEXT
            hasAny(blob, "esrgan", "ncnn", "upscal") ->
                ModelCategory.IMAGE_UPSCALING
            else -> ModelCategory.SPEECH_TO_TEXT
        }
        val engine = if (category == ModelCategory.SPEECH_TO_TEXT) EngineType.WHISPER_CPP else EngineType.NCNN
        return ParsedModelDescriptor(
            category = category,
            format = ModelFormat.BIN_GGML,
            engineType = engine,
            role = GgufModelRole.AUDIO_TTS,
            architecture = if (category == ModelCategory.SPEECH_TO_TEXT) "whisper-ggml" else "ncnn-bin",
            quantLabel = "GGML",
            chatTemplate = "N/A (${category.badgeLabel})",
            diagnosticSummary = "${category.displayName} · ${engine.shortLabel}",
        )
    }

    fun classifyByHint(
        fileName: String,
        combinedHint: String = fileName.lowercase(),
        format: ModelFormat = ModelFormat.UNKNOWN,
        quantLabel: String = "AUTO",
    ): ParsedModelDescriptor {
        val h = combinedHint.lowercase()
        val category = when {
            hasAny(h, "stable-diffusion", "sdxl", "sd-turbo", "flux", "ltx-video", "wan2") -> ModelCategory.IMAGE_GENERATION
            hasAny(h, "realesrgan", "esrgan", "rmbg", "upscal", "swinir", "swin2sr", "swin", "super_res", "swin2") -> ModelCategory.IMAGE_UPSCALING
            hasAny(h, "depth-anything", "depth", "midas") -> ModelCategory.DEPTH_ESTIMATION
            hasAny(h, "yolo", "mobilenet", "efficientdet", "detr", "object-detect") -> ModelCategory.IMAGE_DETECTION
            hasAny(h, "nllb", "marian", "opus-mt", "translat") -> ModelCategory.TRANSLATION
            hasAny(h, "bge-", "minilm", "nomic", "e5-", "embed") -> ModelCategory.TEXT_EMBEDDINGS
            hasAny(h, "smolvlm", "moondream", "qwen2-vl", "qwen2.5-vl", "llava", "internvl", "pixtral") -> ModelCategory.VISION_VLM
            hasAny(h, "whisper", "cohere-transcribe", "asr") -> ModelCategory.SPEECH_TO_TEXT
            hasAny(h, "piper", "kokoro", "outetts", "zonos", "tts") -> ModelCategory.TEXT_TO_SPEECH
            hasAny(h, "musicgen", "yue") -> ModelCategory.TEXT_TO_AUDIO_MUSIC
            hasAny(h, "summar", "facebook/bart", "/bart-", "bart-large", "t5-") -> ModelCategory.SUMMARIZATION
            else -> ModelCategory.TEXT_GENERATION
        }
        val engine = category.recommendedRuntime
        return ParsedModelDescriptor(
            category = category,
            format = format,
            engineType = engine,
            role = when (category) {
                ModelCategory.IMAGE_GENERATION -> GgufModelRole.IMAGE_DIFFUSION
                ModelCategory.TEXT_EMBEDDINGS -> GgufModelRole.EMBEDDING
                ModelCategory.SPEECH_TO_TEXT, ModelCategory.TEXT_TO_SPEECH, ModelCategory.TEXT_TO_AUDIO_MUSIC ->
                    GgufModelRole.AUDIO_TTS
                ModelCategory.VISION_VLM -> GgufModelRole.VISION_LANGUAGE_MODEL
                else -> GgufModelRole.TEXT_LLM
            },
            architecture = category.badgeLabel.lowercase(),
            quantLabel = quantLabel,
            chatTemplate = if (category == ModelCategory.TEXT_GENERATION) "Auto / ChatML" else "N/A",
            isEmbedding = category == ModelCategory.TEXT_EMBEDDINGS,
            diagnosticSummary = "${category.displayName} → ${engine.shortLabel}",
        )
    }

    private fun inferDiffusionArch(blob: String): String = when {
        "flux" in blob -> "flux-diffusion"
        "sdxl" in blob -> "sdxl-unet"
        "wan2" in blob -> "wan2-video"
        "ltx" in blob -> "ltx-video"
        else -> "sd15-diffusion"
    }

    private fun hasAny(text: String, vararg markers: String): Boolean =
        markers.any { text.contains(it, ignoreCase = true) }

    private fun readHeadBytes(file: File, len: Int): ByteArray? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val size = minOf(len.toLong(), file.length()).toInt()
            val buf = ByteArray(size)
            val read = raf.read(buf)
            if (read > 0) buf.copyOf(read) else null
        }
    }.getOrNull()

    private fun readAsciiSnippet(file: File, maxBytes: Int): String = runCatching {
        if (!file.exists() || !file.isFile) return@runCatching ""
        val bytes = readHeadBytes(file, maxBytes) ?: return@runCatching ""
        val sb = StringBuilder(bytes.size / 4)
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            if (c in 32..126) sb.append(c.toChar()) else sb.append(' ')
        }
        sb.toString().lowercase()
    }.getOrDefault("")
}
