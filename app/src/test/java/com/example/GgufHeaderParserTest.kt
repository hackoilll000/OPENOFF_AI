package com.example

import com.example.data.hub.GgufHeaderParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GgufHeaderParserTest {

    private fun writeStr(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        val len = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(bytes.size.toLong()).array()
        out.write(len)
        out.write(bytes)
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Int) {
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
    }

    private fun writeLong(out: ByteArrayOutputStream, v: Long) {
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
    }

    @Test
    fun `parse extracts architecture, file type, context length, and chat template`() {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeInt(out, 3)   // version 3
        writeLong(out, 290L) // tensors
        writeLong(out, 5L)   // kv entries

        writeStr(out, "general.architecture")
        writeInt(out, 8) // string
        writeStr(out, "qwen2")

        writeStr(out, "general.name")
        writeInt(out, 8)
        writeStr(out, "Qwen2.5-1.5B-Instruct")

        writeStr(out, "general.file_type")
        writeInt(out, 4) // uint32
        writeInt(out, 15) // Q4_K_M

        writeStr(out, "qwen2.context_length")
        writeInt(out, 4)
        writeInt(out, 32768)

        writeStr(out, "tokenizer.chat_template")
        writeInt(out, 8)
        writeStr(out, "{% for m in messages %}<|im_start|>{{ m.role }}{% endfor %}")

        val meta = GgufHeaderParser.parse(out.toByteArray())
        assertNotNull(meta)
        assertEquals(3, meta!!.version)
        assertEquals("qwen2", meta.architecture)
        assertEquals("Qwen2.5-1.5B-Instruct", meta.modelName)
        assertEquals("Q4_K_M", meta.fileTypeLabel)
        assertEquals(32768, meta.contextLength)
        assertEquals("ChatML / Qwen", meta.chatTemplate)
    }

    @Test
    fun `parse rejects non-GGUF payload`() {
        val invalid = "NOT_A_MODEL_FILE_1234567890".toByteArray()
        assertNull(GgufHeaderParser.parse(invalid))
    }

    @Test
    fun `inferQuantFromFilename matches standard quant tags`() {
        assertEquals("Q4_K_M", GgufHeaderParser.inferQuantFromFilename("qwen2.5-1.5b-instruct-q4_k_m.gguf"))
        assertEquals("IQ3_XS", GgufHeaderParser.inferQuantFromFilename("Llama-3.2-3B-IQ3_XS.gguf"))
    }

    private fun writeTensorInfo(
        out: ByteArrayOutputStream,
        name: String,
        dims: LongArray,
        ggmlType: Int,
        offset: Long = 0L,
    ) {
        writeStr(out, name)
        writeInt(out, dims.size)
        dims.forEach { writeLong(out, it) }
        writeInt(out, ggmlType)
        writeLong(out, offset)
    }

    private fun writeTempGguf(bytes: ByteArray): File =
        File.createTempFile("test_compat_", ".gguf").apply {
            deleteOnExit()
            writeBytes(bytes)
        }

    @Test
    fun `validateTensorCompatibility accepts standard ggml types`() {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeInt(out, 3)
        writeLong(out, 2L) // 2 tensors
        writeLong(out, 2L) // 2 kv entries

        writeStr(out, "general.architecture")
        writeInt(out, 8)
        writeStr(out, "qwen2")

        writeStr(out, "general.file_type")
        writeInt(out, 4)
        writeInt(out, 15)

        writeTensorInfo(out, "token_embd.weight", longArrayOf(1536, 151936), ggmlType = 12, offset = 0L)
        writeTensorInfo(out, "blk.0.attn_q.weight", longArrayOf(1536, 1536), ggmlType = 12, offset = 1024L)

        val result = GgufHeaderParser.validateTensorCompatibility(writeTempGguf(out.toByteArray()))
        assertTrue(result.isCompatible)
        assertEquals(2L, result.scannedTensorCount)
        assertFalse(result.hasMtpTensors)
    }

    @Test
    fun `validateTensorCompatibility rejects mtp tensor with ggml_type 42`() {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeInt(out, 3)
        writeLong(out, 2L)
        writeLong(out, 1L)

        writeStr(out, "general.architecture")
        writeInt(out, 8)
        writeStr(out, "qwen3_moe")

        writeTensorInfo(out, "token_embd.weight", longArrayOf(1024, 32000), ggmlType = 12, offset = 0L)
        writeTensorInfo(out, "mtp.layers.0.mlp.experts.down_proj", longArrayOf(1024, 1024, 64), ggmlType = 42, offset = 2048L)

        val result = GgufHeaderParser.validateTensorCompatibility(writeTempGguf(out.toByteArray()))
        assertFalse(result.isCompatible)
        assertEquals("mtp.layers.0.mlp.experts.down_proj", result.unsupportedTensorName)
        assertEquals(42, result.unsupportedGgmlType)
        assertTrue(result.hasMtpTensors)
        assertNotNull(result.reason)
        assertTrue(result.reason!!.contains("42"))
        assertTrue(result.reason!!.contains("Q4_K_M"))
    }

    @Test
    fun `validateTensorCompatibility skips large tokenizer array and still catches type 42`() {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeInt(out, 3)
        writeLong(out, 1L)
        writeLong(out, 3L)

        // Float32 scalar + uint32 array + large string token array (> 512 KB)
        writeStr(out, "llama.rope.freq_base")
        writeInt(out, 6) // float32
        writeInt(out, java.lang.Float.floatToRawIntBits(10000.0f))

        writeStr(out, "tokenizer.ggml.scores")
        writeInt(out, 9) // array
        writeInt(out, 6) // float32
        writeLong(out, 100L)
        repeat(100) { writeInt(out, 0) }

        val tokenCount = 12_000
        writeStr(out, "tokenizer.ggml.tokens")
        writeInt(out, 9) // array
        writeInt(out, 8) // string
        writeLong(out, tokenCount.toLong())
        val tokenStr = "a".repeat(48)
        repeat(tokenCount) { writeStr(out, tokenStr) }

        writeTensorInfo(out, "mtp.layers.0.mlp.experts.down_proj", longArrayOf(512, 512), ggmlType = 42, offset = 0L)

        val result = GgufHeaderParser.validateTensorCompatibility(writeTempGguf(out.toByteArray()))
        assertFalse(result.isCompatible)
        assertEquals(42, result.unsupportedGgmlType)
        assertEquals("mtp.layers.0.mlp.experts.down_proj", result.unsupportedTensorName)
    }

    @Test
    fun `validateTensorCompatibility handles truncated and invalid files gracefully`() {
        val badMagic = writeTempGguf("<html>not a gguf file at all</html>".toByteArray())
        assertFalse(GgufHeaderParser.validateTensorCompatibility(badMagic).isCompatible)

        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeInt(out, 3)
        writeLong(out, 5L) // claims 5 tensors, none written
        writeLong(out, 0L)
        val truncated = writeTempGguf(out.toByteArray())
        val truncResult = GgufHeaderParser.validateTensorCompatibility(truncated)
        assertFalse(truncResult.isCompatible)
        assertTrue(truncResult.reason!!.contains("Truncated", ignoreCase = true))
    }
}
