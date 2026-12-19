package com.example

import com.example.core.nativebridge.LlamaEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LlamaEngineMagicTest {

    @Test
    fun `verifyGgufMagic accepts valid GGUF header and rejects corrupt files`() {
        val good = File.createTempFile("valid_model", ".gguf").apply {
            deleteOnExit()
            writeBytes(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()) + ByteArray(64))
        }
        val bad = File.createTempFile("bad_model", ".gguf").apply {
            deleteOnExit()
            writeBytes("<html>404</html>".toByteArray())
        }
        assertTrue(LlamaEngine.verifyGgufMagic(good))
        assertFalse(LlamaEngine.verifyGgufMagic(bad))
        assertFalse(LlamaEngine.verifyGgufMagic(File("/nonexistent/model.gguf")))
    }

    @Test
    fun `optimalThreads always stays between 1 and 4`() {
        val t = LlamaEngine.optimalThreads()
        assertTrue(t in 1..4)
    }

    @Test
    fun `recommendedMaxCtx caps at 2048 for 4-8GB and 4096 for 12GB+`() {
        val gib = 1024L * 1024L * 1024L
        assertTrue(LlamaEngine.recommendedMaxCtx(4L * gib) == 2048)
        assertTrue(LlamaEngine.recommendedMaxCtx(8L * gib) == 2048)
        assertTrue(LlamaEngine.recommendedMaxCtx(12L * gib) == 4096)
    }
}
