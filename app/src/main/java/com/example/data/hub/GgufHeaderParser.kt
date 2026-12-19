package com.example.data.hub

import com.example.domain.model.ChatTemplateFormat
import com.example.domain.model.GgufHeaderSummary
import com.example.domain.model.GgufMetadata
import com.example.domain.model.GgufModelRole
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Result of scanning a GGUF file's tensor info table for compatibility with the
 * bundled native `llama.cpp` runtime (`io.github.ljcamargo:llamacpp-kotlin:0.5.3`).
 */
data class GgufTensorCompatibility(
    val isCompatible: Boolean,
    val unsupportedTensorName: String? = null,
    val unsupportedGgmlType: Int = -1,
    val hasMtpTensors: Boolean = false,
    val scannedTensorCount: Long = 0L,
    val reason: String? = null,
)

/**
 * Result of the Universal GGUF Pre-Flight Metadata Parser before invoking native code.
 */
data class GgufPreflightReport(
    val role: GgufModelRole,
    val canLoadWithLlama: Boolean,
    val isEmbedding: Boolean = false,
    val isVisionProjector: Boolean = false,
    val isVisionBaseModel: Boolean = false,
    val isMoeModel: Boolean = false,
    val metadata: GgufMetadata? = null,
    val tensorCompat: GgufTensorCompatibility? = null,
    val userMessage: String = "",
    val suggestedAction: String? = null,
)

/**
 * Pure-Kotlin binary parser for GGUF v2/v3 headers (works on HTTP Range chunks
 * and local File/SAF streams). Extracts architecture, context length, quantization
 * file type, chat template family, EOS/BOS token IDs & strings (without allocating
 * the full vocabulary list), and derived stop sequences.
 */
object GgufHeaderParser {
    private const val GGUF_MAGIC = 0x46554747 // "GGUF" little-endian

    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12

    /**
     * Exclusive upper bound of `ggml_type` enum IDs supported by the bundled
     * `llamacpp-kotlin:0.5.3` native library (`valid range: [0, 41)` -> IDs `0..40`).
     */
    const val MAX_SUPPORTED_GGML_TYPE_EXCLUSIVE = 41

    private const val MAX_STREAM_TENSORS = 500_000L
    private const val MAX_STREAM_KV_ENTRIES = 65_536L
    private const val MAX_STREAM_STRING_BYTES = 16L * 1024L * 1024L
    private const val MAX_STREAM_ARRAY_LEN = 2_000_000L
    private const val MAX_TENSOR_NAME_BYTES = 4096L
    private const val MAX_TENSOR_DIMS = 8
    private const val MAX_SKIP_DEPTH = 4
    private const val RECOMMENDED_QUANTS = "Q4_K_M, Q4_0, Q5_K_M, Q8_0, or IQ4_XS"

    /**
     * Reads GGUF metadata safely from a local file without loading model weights.
     * Starts with a fast 512 KB read; expands up to [maxBytes] only when needed
     * to resolve `tokenizer.ggml.tokens[eos_token_id]`.
     */
    fun parseFile(file: File, maxBytes: Int = 4 * 1024 * 1024): GgufMetadata? {
        if (!file.exists() || !file.isFile || file.length() < 24L) return null
        val fileLen = file.length()
        val fastSize = minOf(fileLen, 512L * 1024L).toInt()
        val fastMeta = readPrefixBytes(file, fastSize)?.let { parse(it) }
        if (fastMeta != null && (fastMeta.eosTokenString.isNotBlank() || fastMeta.eosTokenId < 0 || fileLen <= fastSize)) {
            return fastMeta
        }
        val expandedSize = minOf(fileLen, maxBytes.toLong()).toInt()
        if (expandedSize <= fastSize) return fastMeta
        return readPrefixBytes(file, expandedSize)?.let { parse(it) } ?: fastMeta
    }

    private fun readPrefixBytes(file: File, length: Int): ByteArray? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val read = raf.read(buf, offset, length - offset)
                if (read <= 0) break
                offset += read
            }
            if (offset < 24) null else if (offset == length) buf else buf.copyOf(offset)
        }
    }.getOrNull()

    /**
     * Fast header reader returning GGUF version, architecture, quantization type, and
     * quantization version for the automatic dual-engine router.
     */
    fun readHeaderSummary(file: File): GgufHeaderSummary? {
        val meta = parseFile(file, maxBytes = 512 * 1024) ?: return null
        return GgufHeaderSummary(
            version = meta.version,
            tensorCount = meta.tensorCount,
            kvCount = meta.kvCount,
            architecture = meta.architecture,
            fileTypeLabel = meta.fileTypeLabel,
            quantizationVersion = meta.quantizationVersion,
            generalType = meta.generalType,
            expertCount = meta.expertCount,
            poolingType = meta.poolingType,
            hasVisionEncoder = meta.hasVisionEncoder,
            hasAudioEncoder = meta.hasAudioEncoder,
            fileName = file.name,
        )
    }

    fun parse(bytes: ByteArray): GgufMetadata? {
        if (bytes.size < 16) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        if (magic != GGUF_MAGIC) return null

        val version = buf.int
        if (version !in 1..3) return null

        val tensorCount: Long
        val kvCount: Long
        if (version == 1) {
            if (buf.remaining() < 8) return null
            tensorCount = buf.int.toLong() and 0xFFFFFFFFL
            kvCount = buf.int.toLong() and 0xFFFFFFFFL
        } else {
            if (buf.remaining() < 16) return null
            tensorCount = buf.long
            kvCount = buf.long
        }

        var architecture = "unknown"
        var generalType = ""
        var modelName = ""
        var fileType = -1
        var quantVersion = 0
        var contextLength = 0
        var blockCount = 0
        var kvHeadCount = 0
        var embeddingLength = 0
        var headCount = 0
        var expertCount = 0
        var poolingType = -1
        var hasVisionEncoder = false
        var hasAudioEncoder = false
        var projectorType = ""
        var rawChatTemplate = ""
        var eosTokenId = -1
        var bosTokenId = -1
        var eosTokenString = ""
        var bosTokenString = ""
        var tokensArrayPos = -1
        var tokensArrayCount = 0

        val safeKvLimit = kvCount.coerceIn(0L, 1024L).toInt()
        for (i in 0 until safeKvLimit) {
            val key = readString(buf) ?: break
            if (buf.remaining() < 4) break
            val valueType = buf.int

            when {
                key == "general.architecture" && valueType == TYPE_STRING -> {
                    architecture = readString(buf) ?: architecture
                }
                key == "general.type" && valueType == TYPE_STRING -> {
                    generalType = readString(buf) ?: generalType
                }
                key == "general.name" && valueType == TYPE_STRING -> {
                    modelName = readString(buf) ?: modelName
                }
                key == "general.file_type" && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    fileType = readInt(buf) ?: fileType
                }
                key == "general.quantization_version" && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    quantVersion = readInt(buf) ?: quantVersion
                }
                key == "clip.has_vision_encoder" && valueType == TYPE_BOOL -> {
                    if (buf.remaining() >= 1) {
                        hasVisionEncoder = buf.get().toInt() != 0
                    } else break
                }
                key == "clip.has_audio_encoder" && valueType == TYPE_BOOL -> {
                    if (buf.remaining() >= 1) {
                        hasAudioEncoder = buf.get().toInt() != 0
                    } else break
                }
                key == "clip.projector_type" && valueType == TYPE_STRING -> {
                    projectorType = readString(buf) ?: projectorType
                }
                key == "tokenizer.chat_template" && valueType == TYPE_STRING -> {
                    rawChatTemplate = (readString(buf) ?: "").take(2048)
                }
                key == "tokenizer.ggml.eos_token_id" && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    eosTokenId = readInt(buf) ?: eosTokenId
                }
                key == "tokenizer.ggml.bos_token_id" && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    bosTokenId = readInt(buf) ?: bosTokenId
                }
                key == "tokenizer.ggml.tokens" && valueType == TYPE_ARRAY -> {
                    if (buf.remaining() < 12) break
                    val elemType = buf.int
                    val count = buf.long
                    if (elemType == TYPE_STRING && count in 1L..262_144L) {
                        tokensArrayPos = buf.position()
                        tokensArrayCount = count.toInt()
                    }
                    // Skip gracefully past the token table without allocating all strings
                    if (!skipArrayBody(buf, elemType, count)) break
                }
                key.endsWith(".context_length") && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    contextLength = readInt(buf) ?: contextLength
                }
                key.endsWith(".block_count") && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    blockCount = readInt(buf) ?: blockCount
                }
                key.endsWith(".expert_count") && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    expertCount = readInt(buf) ?: expertCount
                }
                key.endsWith(".pooling_type") && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    poolingType = readInt(buf) ?: poolingType
                }
                key.endsWith(".attention.head_count_kv") && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    kvHeadCount = readInt(buf) ?: kvHeadCount
                }
                key.endsWith(".attention.head_count") && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    headCount = readInt(buf) ?: headCount
                }
                key.endsWith(".embedding_length") && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    embeddingLength = readInt(buf) ?: embeddingLength
                }
                else -> {
                    if (!skipValue(buf, valueType)) break
                }
            }
        }

        // Resolve only the exact EOS / BOS token strings by scanning the recorded array offset
        if (tokensArrayPos >= 0 && (eosTokenId in 0 until tokensArrayCount || bosTokenId in 0 until tokensArrayCount)) {
            val scanBuf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            scanBuf.position(tokensArrayPos)
            val maxNeeded = maxOf(
                if (eosTokenId in 0 until tokensArrayCount) eosTokenId else -1,
                if (bosTokenId in 0 until tokensArrayCount) bosTokenId else -1,
            )
            for (idx in 0..maxNeeded) {
                if (scanBuf.remaining() < 8) break
                val len = scanBuf.long
                if (len < 0 || len > scanBuf.remaining() || len > 4096) break
                if (idx == eosTokenId || idx == bosTokenId) {
                    val arr = ByteArray(len.toInt())
                    scanBuf.get(arr)
                    val tok = String(arr, Charsets.UTF_8)
                    if (idx == eosTokenId) eosTokenString = tok
                    if (idx == bosTokenId) bosTokenString = tok
                } else {
                    scanBuf.position(scanBuf.position() + len.toInt())
                }
            }
        }

        val templateFamily = detectTemplateFamily(rawChatTemplate, architecture)
        val stops = deriveStopSequences(templateFamily, eosTokenString, architecture)

        return GgufMetadata(
            version = version,
            tensorCount = tensorCount,
            kvCount = kvCount,
            architecture = architecture,
            modelName = modelName.ifBlank { architecture },
            fileTypeLabel = mapFileType(fileType),
            contextLength = contextLength,
            blockCount = blockCount,
            kvHeadCount = kvHeadCount,
            embeddingLength = embeddingLength,
            headCount = headCount,
            chatTemplate = templateFamily,
            eosTokenId = eosTokenId,
            eosTokenString = eosTokenString,
            bosTokenString = bosTokenString,
            stopSequences = stops,
            quantizationVersion = quantVersion,
            rawTemplateSnippet = rawChatTemplate.take(1024),
            generalType = generalType,
            expertCount = expertCount,
            poolingType = poolingType,
            hasVisionEncoder = hasVisionEncoder,
            hasAudioEncoder = hasAudioEncoder,
            projectorType = projectorType,
        )
    }

    private val SPLIT_GGUF_REGEX = Regex("-\\d{5}-of-\\d{5}\\.gguf$", RegexOption.IGNORE_CASE)
    private val EMBEDDING_MARKERS = listOf(
        "nomic-bert", "bge-", "/bge", "jina", "e5-", "gte-", "snowflake", "all-minilm", "rerank", "embedding", "embed",
    )
    private val AUDIO_TTS_MARKERS = listOf(
        "whisper", "kokoro", "piper", "vits", "bark", "outetts", "llasa", "parler", "mimi", "zonos", "musicgen", "yue",
    )
    private val DIFFUSION_MARKERS = listOf(
        "stable-diffusion", "stable_diffusion", "sdxl", "sd-turbo", "sd15", "sd1.5", "sd-v1", "sd2", "flux",
        "diffusion", "unet", "vae", "ltx-video", "wan2", "controlnet", "lora",
    )
    private val VLM_MARKERS = listOf(
        "qwen2vl", "qwen2_vl", "qwen2_5_vl", "qwen2.5-vl", "lfm3-vl", "lfm2-vl", "llava", "smolvlm", "pixtral", "internvl", "minicpmv", "moondream", "vision",
    )

    fun isSplitGgufFileName(fileName: String): Boolean = SPLIT_GGUF_REGEX.containsMatchIn(fileName)

    /**
     * Universal GGUF Pre-Flight Smart Router.
     * Inspects filename, integrity/Content-Length, GGUF version, architecture, general.type,
     * projector markers, pooling_type, expert_count, and tensor compatibility BEFORE calling
     * native `llama_model_load_from_file`.
     */
    fun inspectForSmartRoute(
        file: File,
        expectedSizeBytes: Long = 0L,
        validateTensors: Boolean = true,
    ): GgufPreflightReport {
        val nameLower = file.name.lowercase()

        // 1. Audio/TTS non-LLM containers (.bin / .onnx / whisper / piper / kokoro)
        if (nameLower.endsWith(".onnx") || nameLower.endsWith(".safetensors") ||
            (nameLower.endsWith(".bin") && AUDIO_TTS_MARKERS.any { it in nameLower })
        ) {
            return GgufPreflightReport(
                role = GgufModelRole.AUDIO_TTS,
                canLoadWithLlama = false,
                userMessage = "${file.name} is an Audio/TTS model file, not a chat LLM GGUF.",
                suggestedAction = "Use Audio/TTS models via the voice engine instead of loading them into llama.cpp.",
            )
        }

        // 2. Split / sharded GGUF check (e.g. model-00001-of-00002.gguf)
        if (isSplitGgufFileName(file.name)) {
            return GgufPreflightReport(
                role = GgufModelRole.SPLIT_SHARD,
                canLoadWithLlama = false,
                userMessage = "Split GGUF shard detected (${file.name}). Multi-part shards cannot be loaded individually on mobile.",
                suggestedAction = "Download a single-file merged GGUF quant (e.g., Q4_K_M or IQ4_XS) instead.",
            )
        }

        // 3. Existence & Hugging Face Content-Length integrity check
        if (!file.exists() || !file.isFile || file.length() < 24L) {
            return GgufPreflightReport(
                role = GgufModelRole.CORRUPTED_OR_INCOMPLETE,
                canLoadWithLlama = false,
                userMessage = "Model file is missing or incomplete: ${file.name}.",
                suggestedAction = "Delete and re-download the model from Hugging Face.",
            )
        }
        val actualSize = file.length()
        if (expectedSizeBytes > 0L && actualSize < (expectedSizeBytes * 0.98).toLong()) {
            val actualMb = actualSize / (1024L * 1024L)
            val expectedMb = expectedSizeBytes / (1024L * 1024L)
            return GgufPreflightReport(
                role = GgufModelRole.CORRUPTED_OR_INCOMPLETE,
                canLoadWithLlama = false,
                userMessage = "Incomplete download detected for ${file.name} ($actualMb MB on disk vs $expectedMb MB expected from Hugging Face).",
                suggestedAction = "Resume or re-download the full file before loading.",
            )
        }

        // 4. Parse binary GGUF header metadata
        val meta = parseFile(file)
        if (meta == null) {
            return GgufPreflightReport(
                role = GgufModelRole.CORRUPTED_OR_INCOMPLETE,
                canLoadWithLlama = false,
                userMessage = "Invalid or corrupted GGUF header in ${file.name} (missing 'GGUF' magic bytes or unsupported header version).",
                suggestedAction = "Check that the download is a real GGUF v2/v3 file (not an HTML login/error page) and re-download.",
            )
        }

        val archLower = meta.architecture.lowercase()
        val typeLower = meta.generalType.lowercase()
        val combined = "$nameLower $archLower ${meta.modelName.lowercase()}"

        // 5. Vision/Multimodal projector check — NEVER pass to llama_model_load_from_file!
        val isMmproj = nameLower.contains("mmproj") ||
            archLower == "clip" ||
            archLower == "mmproj" ||
            typeLower == "mmproj" ||
            (meta.hasVisionEncoder && meta.blockCount == 0)
        if (isMmproj) {
            return GgufPreflightReport(
                role = GgufModelRole.VISION_PROJECTOR,
                canLoadWithLlama = false,
                isVisionProjector = true,
                metadata = meta,
                userMessage = "${file.name} is a Vision/Multimodal projector (mmproj / arch='${meta.architecture}'), not a standalone text model.",
                suggestedAction = "Keep this file alongside its base VLM model (e.g., Qwen2-VL, SmolVLM, LLaVA, LFM3-VL) — LocalVault pairs it automatically.",
            )
        }

        // 5b. Image / Video Diffusion GGUF check (SD v1.5, SDXL, Flux, Wan, LTX)
        val isDiffusion = archLower == "diffusion" ||
            archLower == "flux" ||
            archLower == "sdxl" ||
            archLower == "unet" ||
            typeLower == "diffusion" ||
            (archLower == "unknown" && DIFFUSION_MARKERS.any { it in combined }) ||
            DIFFUSION_MARKERS.any { it in combined }
        if (isDiffusion && "instruct" !in nameLower && "chat" !in nameLower) {
            return GgufPreflightReport(
                role = GgufModelRole.IMAGE_DIFFUSION,
                canLoadWithLlama = false,
                metadata = meta.copy(
                    architecture = meta.architecture.takeUnless { it == "unknown" } ?: "diffusion",
                    chatTemplate = "N/A (Diffusion)",
                ),
                userMessage = "${file.name} is an Image/Video Diffusion model (${meta.architecture.takeUnless { it == "unknown" } ?: "stable-diffusion"}), not a Chat LLM.",
                suggestedAction = "Route via Studio (stable-diffusion.cpp) or Pipeline Studio instead of Chat llama.cpp.",
            )
        }

        // 6. Audio/TTS/Music GGUF check
        if (AUDIO_TTS_MARKERS.any { it in combined } && !nameLower.contains("instruct")) {
            return GgufPreflightReport(
                role = GgufModelRole.AUDIO_TTS,
                canLoadWithLlama = false,
                metadata = meta.copy(chatTemplate = "N/A (Audio/Voice)"),
                userMessage = "${file.name} is an Audio/Speech/Music model (${meta.architecture}).",
                suggestedAction = "Route to Whisper ASR, ONNX/Audio TTS, or Music Gen slot instead of Chat LLM.",
            )
        }

        // 7. Embedding & Reranker models -> route with embeddings=true and disable chat UI
        val isEmbedding = typeLower == "embedding" ||
            typeLower == "reranker" ||
            archLower == "bert" ||
            archLower == "nomic-bert" ||
            archLower == "jina-bert-v2" ||
            meta.poolingType > 0 ||
            EMBEDDING_MARKERS.any { it in combined }
        if (isEmbedding) {
            val tensorCompat = if (validateTensors) validateTensorCompatibility(file) else null
            return GgufPreflightReport(
                role = GgufModelRole.EMBEDDING,
                canLoadWithLlama = true,
                isEmbedding = true,
                metadata = meta,
                tensorCompat = tensorCompat,
                userMessage = "Embedding/Reranker model detected (${meta.architecture}). Routed with context_params.embeddings = true; chat generation disabled.",
            )
        }

        // 8. Check tensor compatibility when requested
        val tensorCompat = if (validateTensors) validateTensorCompatibility(file) else null

        // 9. Classify VLM base model vs MoE LLM vs standard Text LLM
        val isVlm = VLM_MARKERS.any { it in combined } || meta.hasVisionEncoder
        val isMoe = meta.expertCount > 0 || "moe" in archLower || "-moe" in nameLower

        val role = when {
            isVlm -> GgufModelRole.VISION_LANGUAGE_MODEL
            isMoe -> GgufModelRole.MOE_LLM
            else -> GgufModelRole.TEXT_LLM
        }

        val msg = when (role) {
            GgufModelRole.VISION_LANGUAGE_MODEL -> "Vision-Language Model (${meta.architecture}) ready. Auto-pairs with matching mmproj-*.gguf when available."
            GgufModelRole.MOE_LLM -> "Mixture-of-Experts model (${meta.architecture}, ${meta.expertCount.takeIf { it > 0 } ?: "multi"} experts). Applying RAM-safe context defaults."
            else -> "Standard Text LLM (${meta.architecture}, GGUF v${meta.version}, ${meta.fileTypeLabel})."
        }

        return GgufPreflightReport(
            role = role,
            canLoadWithLlama = true,
            isEmbedding = false,
            isVisionBaseModel = isVlm,
            isMoeModel = isMoe,
            metadata = meta,
            tensorCompat = tensorCompat,
            userMessage = msg,
        )
    }

    private fun readString(buf: ByteBuffer): String? {
        if (buf.remaining() < 8) return null
        val len = buf.long
        if (len < 0 || len > 1_048_576 || len > buf.remaining()) return null
        val arr = ByteArray(len.toInt())
        buf.get(arr)
        return String(arr, Charsets.UTF_8)
    }

    private fun readInt(buf: ByteBuffer): Int? {
        if (buf.remaining() < 4) return null
        return buf.int
    }

    private fun skipValue(buf: ByteBuffer, valueType: Int): Boolean {
        val fixed = when (valueType) {
            TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1
            TYPE_UINT16, TYPE_INT16 -> 2
            TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4
            TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8
            else -> -1
        }
        if (fixed >= 0) {
            if (buf.remaining() < fixed) return false
            buf.position(buf.position() + fixed)
            return true
        }
        return when (valueType) {
            TYPE_STRING -> {
                if (buf.remaining() < 8) return false
                val len = buf.long
                if (len < 0 || len > buf.remaining()) return false
                buf.position(buf.position() + len.toInt())
                true
            }
            TYPE_ARRAY -> {
                if (buf.remaining() < 12) return false
                val elemType = buf.int
                val count = buf.long
                skipArrayBody(buf, elemType, count)
            }
            else -> false
        }
    }

    private fun skipArrayBody(buf: ByteBuffer, elemType: Int, count: Long): Boolean {
        if (count < 0 || count > 262_144) return false
        val fixed = when (elemType) {
            TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1L
            TYPE_UINT16, TYPE_INT16 -> 2L
            TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4L
            TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8L
            else -> -1L
        }
        if (fixed >= 0L) {
            val skipBytes = fixed * count
            if (skipBytes < 0 || skipBytes > buf.remaining()) return false
            buf.position(buf.position() + skipBytes.toInt())
            return true
        }
        for (j in 0 until count.toInt()) {
            if (!skipValue(buf, elemType)) return false
        }
        return true
    }

    fun detectTemplateFamily(raw: String, architecture: String = ""): String {
        val lower = raw.lowercase()
        val arch = architecture.lowercase()
        return when {
            "start_header_id" in lower -> "Llama-3"
            "start_of_turn" in lower -> "Gemma"
            "<|end|>" in lower && "<|assistant|>" in lower -> "Phi"
            "im_start" in lower -> "ChatML / Qwen"
            "[inst]" in lower -> "Mistral / Instruct"
            "<｜assistant｜>" in lower || "deepseek" in arch -> "DeepSeek"
            lower.isNotBlank() -> "Custom Jinja"
            "gemma" in arch -> "Gemma"
            "phi" in arch -> "Phi"
            "llama" in arch -> "Llama-3"
            "mistral" in arch || "mixtral" in arch -> "Mistral / Instruct"
            else -> "Auto / ChatML"
        }
    }

    fun templateFormatFromLabel(label: String): ChatTemplateFormat {
        val lower = label.lowercase()
        return when {
            "gemma" in lower -> ChatTemplateFormat.GEMMA
            "llama" in lower -> ChatTemplateFormat.LLAMA3
            "phi" in lower -> ChatTemplateFormat.PHI
            "mistral" in lower || "mixtral" in lower -> ChatTemplateFormat.MISTRAL
            "chatml" in lower || "qwen" in lower || "smollm" in lower -> ChatTemplateFormat.CHATML
            else -> ChatTemplateFormat.AUTO
        }
    }

    fun deriveStopSequences(
        templateFamily: String,
        eosToken: String = "",
        architecture: String = "",
    ): List<String> {
        val stops = LinkedHashSet<String>()
        if (eosToken.isNotBlank() && eosToken.length <= 32) {
            stops.add(eosToken)
        }
        val lower = "$templateFamily $architecture".lowercase()
        when {
            "llama" in lower -> {
                stops.add("<|eot_id|>")
                stops.add("<|end_of_text|>")
                stops.add("<|start_header_id|>")
            }
            "gemma" in lower -> {
                stops.add("<end_of_turn>")
                stops.add("<eos>")
                stops.add("<start_of_turn>")
            }
            "phi" in lower -> {
                stops.add("<|end|>")
                stops.add("<|endoftext|>")
                stops.add("<|user|>")
            }
            "mistral" in lower || "mixtral" in lower -> {
                stops.add("</s>")
                stops.add("[INST]")
            }
            else -> {
                stops.add("<|im_end|>")
                stops.add("<|endoftext|>")
            }
        }
        // Safe universal fallbacks to prevent runaway loops on mismatched templates
        stops.addAll(listOf("<|im_end|>", "<|eot_id|>", "<end_of_turn>", "<|end|>", "</s>"))
        return stops.toList()
    }

    fun mapFileType(fileType: Int): String = when (fileType) {
        0 -> "F32"
        1 -> "F16"
        2 -> "Q4_0"
        3 -> "Q4_1"
        7 -> "Q8_0"
        8 -> "Q5_0"
        9 -> "Q5_1"
        10 -> "Q2_K"
        11 -> "Q3_K_S"
        12 -> "Q3_K_M"
        13 -> "Q3_K_L"
        14 -> "Q4_K_S"
        15 -> "Q4_K_M"
        16 -> "Q5_K_S"
        17 -> "Q5_K_M"
        18 -> "Q6_K"
        19 -> "IQ2_XXS"
        20 -> "IQ2_XS"
        21 -> "Q2_K_S"
        22 -> "IQ3_XS"
        23 -> "IQ3_XXS"
        24 -> "IQ1_S"
        25 -> "IQ4_NL"
        26 -> "IQ3_S"
        27 -> "IQ3_M"
        28 -> "IQ2_S"
        29 -> "IQ2_M"
        30 -> "IQ4_XS"
        else -> "GGUF"
    }

    fun inferQuantFromFilename(filename: String): String {
        val match = Regex("(IQ[1-4]_[A-Z]+|Q[2-8]_[A-Z0-9_]+|F16|F32|BF16)", RegexOption.IGNORE_CASE)
            .find(filename)
        return match?.value?.uppercase() ?: "QUANT"
    }

    /**
     * Streams past the GGUF header and KV metadata (without allocating the vocabulary array)
     * and validates every tensor entry's `ggml_type` against `[0, maxSupportedTypeExclusive)`.
     *
     * Catching unsupported types (such as newer experimental/ternary/MTP `ggml_type >= 41`)
     * in Kotlin avoids passing the FD into native `llama_params_fit`, which otherwise fails
     * mid-stream and triggers a misleading `invalid magic characters` error on retry.
     */
    fun validateTensorCompatibility(
        file: File,
        maxSupportedTypeExclusive: Int = MAX_SUPPORTED_GGML_TYPE_EXCLUSIVE,
    ): GgufTensorCompatibility {
        if (!file.exists() || !file.isFile || file.length() < 24L) {
            return GgufTensorCompatibility(
                isCompatible = false,
                reason = "Missing or truncated GGUF file: ${file.name}",
            )
        }
        return try {
            BufferedInputStream(FileInputStream(file), 64 * 1024).use { input ->
                val scratch = ByteArray(8)
                val magic = readIntLE(input, scratch)
                if (magic != GGUF_MAGIC) {
                    return GgufTensorCompatibility(
                        isCompatible = false,
                        reason = "Invalid GGUF magic header in ${file.name}. The file may be corrupted or an HTML error download.",
                    )
                }
                val version = readIntLE(input, scratch)
                if (version !in 1..3) {
                    return GgufTensorCompatibility(
                        isCompatible = false,
                        reason = "Unsupported GGUF version $version in ${file.name} (supported: v1–v3).",
                    )
                }
                val tensorCount: Long
                val kvCount: Long
                if (version == 1) {
                    tensorCount = readIntLE(input, scratch).toLong() and 0xFFFFFFFFL
                    kvCount = readIntLE(input, scratch).toLong() and 0xFFFFFFFFL
                } else {
                    tensorCount = readLongLE(input, scratch)
                    kvCount = readLongLE(input, scratch)
                }
                if (tensorCount < 0L || tensorCount > MAX_STREAM_TENSORS) {
                    return GgufTensorCompatibility(
                        isCompatible = false,
                        reason = "Invalid tensor count ($tensorCount) in GGUF header of ${file.name}.",
                    )
                }
                if (kvCount < 0L || kvCount > MAX_STREAM_KV_ENTRIES) {
                    return GgufTensorCompatibility(
                        isCompatible = false,
                        reason = "Invalid metadata entry count ($kvCount) in GGUF header of ${file.name}.",
                    )
                }

                // Skip all KV metadata entries with constant memory usage
                for (i in 0L until kvCount) {
                    if (!skipStreamString(input, scratch)) {
                        return GgufTensorCompatibility(
                            isCompatible = false,
                            reason = "Corrupted GGUF metadata key at entry #$i in ${file.name}.",
                        )
                    }
                    val valueType = readIntLE(input, scratch)
                    if (!skipStreamValue(input, scratch, valueType, depth = 0)) {
                        return GgufTensorCompatibility(
                            isCompatible = false,
                            reason = "Unsupported or corrupted GGUF metadata value (type $valueType) at entry #$i in ${file.name}.",
                        )
                    }
                }

                // Inspect every tensor info descriptor: name, n_dims, dims[], ggml_type, offset
                var hasMtp = false
                for (idx in 0L until tensorCount) {
                    val nameLen = readLongLE(input, scratch)
                    if (nameLen < 0L || nameLen > MAX_TENSOR_NAME_BYTES) {
                        return GgufTensorCompatibility(
                            isCompatible = false,
                            hasMtpTensors = hasMtp,
                            scannedTensorCount = idx,
                            reason = "Corrupted tensor name length ($nameLen) at tensor #$idx in ${file.name}.",
                        )
                    }
                    val nameBytes = ByteArray(nameLen.toInt())
                    readFully(input, nameBytes)
                    val tensorName = String(nameBytes, Charsets.UTF_8)
                    if (tensorName.startsWith("mtp.") || ".mtp." in tensorName) {
                        hasMtp = true
                    }

                    val nDims = readIntLE(input, scratch)
                    if (nDims !in 0..MAX_TENSOR_DIMS) {
                        return GgufTensorCompatibility(
                            isCompatible = false,
                            unsupportedTensorName = tensorName,
                            hasMtpTensors = hasMtp,
                            scannedTensorCount = idx,
                            reason = "Invalid tensor rank ($nDims) for '$tensorName' in ${file.name}.",
                        )
                    }
                    if (nDims > 0) {
                        skipFully(input, nDims.toLong() * 8L)
                    }
                    val ggmlType = readIntLE(input, scratch)
                    skipFully(input, 8L) // uint64 data offset

                    if (ggmlType !in 0 until maxSupportedTypeExclusive) {
                        val mtpNote = if (hasMtp) " This model includes MTP (multi-token prediction) / newer expert tensors." else ""
                        return GgufTensorCompatibility(
                            isCompatible = false,
                            unsupportedTensorName = tensorName,
                            unsupportedGgmlType = ggmlType,
                            hasMtpTensors = hasMtp,
                            scannedTensorCount = idx + 1L,
                            reason = "Unsupported GGUF tensor quantization in ${file.name}: '$tensorName' uses ggml_type $ggmlType, " +
                                "but the bundled llama.cpp engine only supports types 0..${maxSupportedTypeExclusive - 1}.$mtpNote " +
                                "Download a standard $RECOMMENDED_QUANTS GGUF build instead.",
                        )
                    }
                }

                GgufTensorCompatibility(
                    isCompatible = true,
                    hasMtpTensors = hasMtp,
                    scannedTensorCount = tensorCount,
                )
            }
        } catch (_: EOFException) {
            GgufTensorCompatibility(
                isCompatible = false,
                reason = "Truncated GGUF file: ${file.name} ended unexpectedly while reading tensor info. Re-download the model.",
            )
        } catch (t: Throwable) {
            GgufTensorCompatibility(
                isCompatible = false,
                reason = "Could not validate GGUF tensor table in ${file.name}: ${t.message ?: t.javaClass.simpleName}",
            )
        }
    }

    private fun readFully(input: BufferedInputStream, dest: ByteArray) {
        var offset = 0
        while (offset < dest.size) {
            val n = input.read(dest, offset, dest.size - offset)
            if (n < 0) throw EOFException("Unexpected end of GGUF stream")
            offset += n
        }
    }

    private fun skipFully(input: BufferedInputStream, byteCount: Long) {
        var remaining = byteCount
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                // BufferedInputStream.skip() may return 0 even when bytes remain
                if (input.read() < 0) throw EOFException("Unexpected end of GGUF stream while skipping")
                remaining--
            }
        }
    }

    private fun readIntLE(input: BufferedInputStream, scratch: ByteArray): Int {
        var offset = 0
        while (offset < 4) {
            val n = input.read(scratch, offset, 4 - offset)
            if (n < 0) throw EOFException("Unexpected EOF reading uint32")
            offset += n
        }
        return (scratch[0].toInt() and 0xFF) or
            ((scratch[1].toInt() and 0xFF) shl 8) or
            ((scratch[2].toInt() and 0xFF) shl 16) or
            ((scratch[3].toInt() and 0xFF) shl 24)
    }

    private fun readLongLE(input: BufferedInputStream, scratch: ByteArray): Long {
        readFully(input, scratch)
        return (scratch[0].toLong() and 0xFFL) or
            ((scratch[1].toLong() and 0xFFL) shl 8) or
            ((scratch[2].toLong() and 0xFFL) shl 16) or
            ((scratch[3].toLong() and 0xFFL) shl 24) or
            ((scratch[4].toLong() and 0xFFL) shl 32) or
            ((scratch[5].toLong() and 0xFFL) shl 40) or
            ((scratch[6].toLong() and 0xFFL) shl 48) or
            ((scratch[7].toLong() and 0xFFL) shl 56)
    }

    private fun fixedTypeSize(valueType: Int): Long = when (valueType) {
        TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1L
        TYPE_UINT16, TYPE_INT16 -> 2L
        TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4L
        TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8L
        else -> -1L
    }

    private fun skipStreamString(input: BufferedInputStream, scratch: ByteArray): Boolean {
        val len = readLongLE(input, scratch)
        if (len < 0L || len > MAX_STREAM_STRING_BYTES) return false
        skipFully(input, len)
        return true
    }

    private fun skipStreamValue(
        input: BufferedInputStream,
        scratch: ByteArray,
        valueType: Int,
        depth: Int,
    ): Boolean {
        if (depth > MAX_SKIP_DEPTH) return false
        val fixed = fixedTypeSize(valueType)
        if (fixed >= 0L) {
            skipFully(input, fixed)
            return true
        }
        return when (valueType) {
            TYPE_STRING -> skipStreamString(input, scratch)
            TYPE_ARRAY -> {
                val elemType = readIntLE(input, scratch)
                val count = readLongLE(input, scratch)
                if (count < 0L || count > MAX_STREAM_ARRAY_LEN) return false
                val elemFixed = fixedTypeSize(elemType)
                if (elemFixed >= 0L) {
                    val bytesToSkip = elemFixed * count
                    if (bytesToSkip < 0L) return false
                    skipFully(input, bytesToSkip)
                    true
                } else {
                    for (j in 0L until count) {
                        if (!skipStreamValue(input, scratch, elemType, depth + 1)) return false
                    }
                    true
                }
            }
            else -> false
        }
    }
}
