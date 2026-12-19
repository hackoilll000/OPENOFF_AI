package com.example.data.hub

import com.example.domain.model.GgufMetadata
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin binary parser for GGUF v2/v3 headers (works on both HTTP Range
 * `bytes=0-65535` chunks and local File/SAF streams).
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

    fun parse(bytes: ByteArray): GgufMetadata? {
        if (bytes.size < 24) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        if (magic != GGUF_MAGIC) return null

        val version = buf.int
        if (version !in 2..3) return null

        val tensorCount = buf.long
        val kvCount = buf.long

        var architecture = "unknown"
        var modelName = ""
        var fileType = -1
        var contextLength = 0
        var blockCount = 0
        var kvHeadCount = 0
        var embeddingLength = 0
        var headCount = 0
        var chatTemplate = ""

        val safeKvLimit = kvCount.coerceIn(0L, 512L).toInt()
        for (i in 0 until safeKvLimit) {
            val key = readString(buf) ?: break
            if (buf.remaining() < 4) break
            val valueType = buf.int

            when {
                key == "general.architecture" && valueType == TYPE_STRING -> {
                    architecture = readString(buf) ?: architecture
                }
                key == "general.name" && valueType == TYPE_STRING -> {
                    modelName = readString(buf) ?: modelName
                }
                key == "general.file_type" && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    fileType = readInt(buf) ?: fileType
                }
                key == "tokenizer.chat_template" && valueType == TYPE_STRING -> {
                    val tmpl = readString(buf) ?: ""
                    chatTemplate = tmpl.take(240)
                }
                key.endsWith(".context_length") && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    contextLength = readInt(buf) ?: contextLength
                }
                key.endsWith(".block_count") && (valueType == TYPE_UINT32 || valueType == TYPE_INT32) -> {
                    blockCount = readInt(buf) ?: blockCount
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
            chatTemplate = detectTemplateFamily(chatTemplate),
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
                if (count < 0 || count > 200_000) return false
                for (j in 0 until count.toInt()) {
                    if (!skipValue(buf, elemType)) return false
                }
                true
            }
            else -> false
        }
    }

    private fun detectTemplateFamily(raw: String): String {
        val lower = raw.lowercase()
        return when {
            lower.isBlank() -> "Auto / ChatML"
            "start_header_id" in lower -> "Llama-3"
            "start_of_turn" in lower -> "Gemma"
            "im_start" in lower -> "ChatML / Qwen"
            "[inst]" in lower -> "Mistral / Instruct"
            else -> "Custom Jinja"
        }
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
}
