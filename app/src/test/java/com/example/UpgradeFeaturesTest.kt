package com.example

import com.example.core.nativebridge.LlamaEngine
import com.example.data.hub.GgufHeaderParser
import com.example.domain.model.ChatTemplateFormat
import com.example.ui.components.highlightCodeSyntax
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class UpgradeFeaturesTest {

    private fun writeStr(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(bytes.size.toLong()).array())
        out.write(bytes)
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Int) {
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
    }

    private fun writeLong(out: ByteArrayOutputStream, v: Long) {
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
    }

    @Test
    fun `parse resolves EOS and BOS token strings even when token table precedes token IDs`() {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeInt(out, 3)     // version 3
        writeLong(out, 128L) // tensors
        writeLong(out, 7L)   // kv entries

        writeStr(out, "general.architecture")
        writeInt(out, 8)
        writeStr(out, "llama")

        writeStr(out, "general.quantization_version")
        writeInt(out, 4)
        writeInt(out, 2)

        writeStr(out, "tokenizer.chat_template")
        writeInt(out, 8)
        writeStr(out, "<|start_header_id|>user<|end_header_id|>")

        // Put tokens array BEFORE eos_token_id & bos_token_id to prove deferred scan works
        writeStr(out, "tokenizer.ggml.tokens")
        writeInt(out, 9) // array
        writeInt(out, 8) // element type: string
        writeLong(out, 4L)
        writeStr(out, "<unk>")
        writeStr(out, "<|begin_of_text|>")
        writeStr(out, "hello")
        writeStr(out, "<|eot_id|>")

        writeStr(out, "tokenizer.ggml.bos_token_id")
        writeInt(out, 4)
        writeInt(out, 1)

        writeStr(out, "tokenizer.ggml.eos_token_id")
        writeInt(out, 4)
        writeInt(out, 3)

        writeStr(out, "llama.context_length")
        writeInt(out, 4)
        writeInt(out, 8192)

        val meta = GgufHeaderParser.parse(out.toByteArray())
        assertNotNull(meta)
        assertEquals("llama", meta!!.architecture)
        assertEquals("Llama-3", meta.chatTemplate)
        assertEquals(2, meta.quantizationVersion)
        assertEquals(1, meta.bosTokenString.let { if (it == "<|begin_of_text|>") 1 else 0 })
        assertEquals(3, meta.eosTokenId)
        assertEquals("<|eot_id|>", meta.eosTokenString)
        assertEquals(8192, meta.contextLength)
        assertTrue(meta.stopSequences.contains("<|eot_id|>"))
        assertTrue(meta.stopSequences.contains("<|end_of_text|>"))
    }

    @Test
    fun `deriveStopSequences and templateFormatFromLabel cover major mobile model families`() {
        assertEquals(ChatTemplateFormat.LLAMA3, GgufHeaderParser.templateFormatFromLabel("Llama-3"))
        assertEquals(ChatTemplateFormat.GEMMA, GgufHeaderParser.templateFormatFromLabel("Gemma"))
        assertEquals(ChatTemplateFormat.PHI, GgufHeaderParser.templateFormatFromLabel("Phi"))
        assertEquals(ChatTemplateFormat.MISTRAL, GgufHeaderParser.templateFormatFromLabel("Mistral / Instruct"))
        assertEquals(ChatTemplateFormat.CHATML, GgufHeaderParser.templateFormatFromLabel("ChatML / Qwen"))

        val gemmaStops = GgufHeaderParser.deriveStopSequences("Gemma", "<eos>", "gemma2")
        assertTrue(gemmaStops.contains("<eos>"))
        assertTrue(gemmaStops.contains("<end_of_turn>"))

        val phiStops = GgufHeaderParser.deriveStopSequences("Phi", "", "phi3")
        assertTrue(phiStops.contains("<|end|>"))
        assertTrue(phiStops.contains("<|user|>"))
    }

    @Test
    fun `formatWithTemplate produces expected markers for all 5 manual formats`() {
        val messages = listOf(
            mapOf("role" to "system", "content" to "Be concise."),
            mapOf("role" to "user", "content" to "Hi"),
        )

        val chatml = LlamaEngine.formatWithTemplate(ChatTemplateFormat.CHATML, messages)
        assertTrue(chatml.contains("<|im_start|>system\nBe concise.<|im_end|>"))
        assertTrue(chatml.endsWith("<|im_start|>assistant\n"))

        val llama3 = LlamaEngine.formatWithTemplate(ChatTemplateFormat.LLAMA3, messages)
        assertTrue(llama3.startsWith("<|begin_of_text|>"))
        assertTrue(llama3.contains("<|start_header_id|>user<|end_header_id|>\n\nHi<|eot_id|>"))
        assertTrue(llama3.endsWith("<|start_header_id|>assistant<|end_header_id|>\n\n"))

        val gemma = LlamaEngine.formatWithTemplate(ChatTemplateFormat.GEMMA, messages)
        assertTrue(gemma.contains("<start_of_turn>user\nHi<end_of_turn>"))
        assertTrue(gemma.endsWith("<start_of_turn>model\n"))

        val phi = LlamaEngine.formatWithTemplate(ChatTemplateFormat.PHI, messages)
        assertTrue(phi.contains("<|user|>\nHi<|end|>"))
        assertTrue(phi.endsWith("<|assistant|>\n"))

        val mistral = LlamaEngine.formatWithTemplate(ChatTemplateFormat.MISTRAL, messages)
        assertTrue(mistral.contains("[INST] Be concise.\n\nHi [/INST]"))
    }

    @Test
    fun `stripStopTokens trims leaked stop tokens cleanly`() {
        val stops = listOf("<|im_end|>", "<|eot_id|>", "<end_of_turn>")
        assertEquals("Hello world!", LlamaEngine.stripStopTokens("Hello world!<|im_end|>garbage", stops))
        assertEquals("Clean reply", LlamaEngine.stripStopTokens("Clean reply<end_of_turn>\nMore", stops))
        assertEquals("No stop here", LlamaEngine.stripStopTokens("No stop here", stops))
    }

    @Test
    fun `recommendedMaxCtx respects 4GB, 6GB tight vs roomy, and 12GB memory tiers`() {
        val gib = 1024L * 1024L * 1024L
        assertEquals(2048, LlamaEngine.recommendedMaxCtx(totalRamBytes = 4L * gib, freeRamBytes = 2L * gib))
        assertEquals(2048, LlamaEngine.recommendedMaxCtx(totalRamBytes = 6L * gib, freeRamBytes = (2.4 * gib).toLong()))
        assertEquals(4096, LlamaEngine.recommendedMaxCtx(totalRamBytes = 6L * gib, freeRamBytes = (3.5 * gib).toLong()))
        assertEquals(4096, LlamaEngine.recommendedMaxCtx(totalRamBytes = 12L * gib, freeRamBytes = 6L * gib))
    }

    @Test
    fun `highlightCodeSyntax annotates comments, strings, keywords, numbers, and annotations`() {
        val sample = """
            // greeting
            @Composable
            fun hello() {
                val count = 42
                val msg = "local"
            }
        """.trimIndent()
        val annotated = highlightCodeSyntax(sample)
        assertEquals(sample, annotated.text)
        assertTrue("Expected at least 5 highlighted spans, got ${annotated.spanStyles.size}", annotated.spanStyles.size >= 5)
    }
}
