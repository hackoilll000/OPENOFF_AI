package com.example

import com.example.data.hub.GgufHeaderParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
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
}
