package com.example

import com.example.core.nativebridge.EngineRouter
import com.example.data.hub.GgufHeaderParser
import com.example.data.hub.GgufTensorCompatibility
import com.example.domain.model.EnginePreference
import com.example.domain.model.GgufHeaderSummary
import com.example.domain.model.ResolvedEngine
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

class EngineRouterTest {

    private fun header(
        version: Int = 3,
        arch: String = "qwen2",
        quantVersion: Int = 2,
    ) = GgufHeaderSummary(
        version = version,
        tensorCount = 100L,
        kvCount = 20L,
        architecture = arch,
        fileTypeLabel = "Q4_K_M",
        quantizationVersion = quantVersion,
    )

    @Test
    fun `auto routes modern architectures and v3+ to Latest with Legacy fallback`() {
        for (arch in listOf("qwen4exp", "qwen3_moe", "qwen3_8", "gemma4", "llama4", "deepseek3")) {
            val decision = EngineRouter.route(
                header = header(version = 3, arch = arch),
                compat = GgufTensorCompatibility(isCompatible = true),
                preference = EnginePreference.AUTO,
                latestAvailable = true,
                legacyAvailable = true,
                bundledAvailable = true,
            )
            assertEquals("Expected Latest for $arch", ResolvedEngine.LATEST, decision.preferred)
            assertEquals("Expected Legacy fallback for $arch", ResolvedEngine.LEGACY, decision.fallback)
        }
    }

    @Test
    fun `auto routes GGUF v1 and v2 and legacy archs to Legacy with Latest fallback`() {
        val v1Decision = EngineRouter.route(
            header = header(version = 1, arch = "llama"),
            compat = null,
            preference = EnginePreference.AUTO,
            latestAvailable = true,
            legacyAvailable = true,
            bundledAvailable = true,
        )
        assertEquals(ResolvedEngine.LEGACY, v1Decision.preferred)
        assertEquals(ResolvedEngine.LATEST, v1Decision.fallback)

        val v2Decision = EngineRouter.route(
            header = header(version = 2, arch = "falcon"),
            compat = null,
            preference = EnginePreference.AUTO,
            latestAvailable = true,
            legacyAvailable = true,
            bundledAvailable = true,
        )
        assertEquals(ResolvedEngine.LEGACY, v2Decision.preferred)
        assertEquals(ResolvedEngine.LATEST, v2Decision.fallback)
    }

    @Test
    fun `manual override respects LATEST and LEGACY and keeps opposite as fallback`() {
        val forceLegacy = EngineRouter.route(
            header = header(version = 3, arch = "qwen4exp"),
            compat = null,
            preference = EnginePreference.LEGACY,
            latestAvailable = true,
            legacyAvailable = true,
            bundledAvailable = true,
        )
        assertEquals(ResolvedEngine.LEGACY, forceLegacy.preferred)
        assertEquals(ResolvedEngine.LATEST, forceLegacy.fallback)

        val forceLatest = EngineRouter.route(
            header = header(version = 1, arch = "mpt"),
            compat = null,
            preference = EnginePreference.LATEST,
            latestAvailable = true,
            legacyAvailable = true,
            bundledAvailable = true,
        )
        assertEquals(ResolvedEngine.LATEST, forceLatest.preferred)
        assertEquals(ResolvedEngine.LEGACY, forceLatest.fallback)
    }

    @Test
    fun `gracefully falls back to Bundled when custom native libraries are not compiled`() {
        val decision = EngineRouter.route(
            header = header(version = 3, arch = "qwen4exp"),
            compat = GgufTensorCompatibility(isCompatible = false, unsupportedGgmlType = 42, hasMtpTensors = true),
            preference = EnginePreference.AUTO,
            latestAvailable = false,
            legacyAvailable = false,
            bundledAvailable = true,
        )
        assertEquals(ResolvedEngine.BUNDLED_LEGACY, decision.preferred)
        assertNull(decision.fallback)
        assertTrue(decision.targetMissingInBuild)
        assertTrue(decision.reason.contains("not compiled", ignoreCase = true))
    }

    @Test
    fun `GgufHeaderParser parses GGUF v1 uint32 counts and detects legacy version`() {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(1).array()) // v1
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(1).array()) // uint32 tensorCount
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(1).array()) // uint32 kvCount

        val key = "general.architecture".toByteArray(Charsets.UTF_8)
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(key.size.toLong()).array())
        out.write(key)
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(8).array()) // string
        val valBytes = "falcon".toByteArray(Charsets.UTF_8)
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(valBytes.size.toLong()).array())
        out.write(valBytes)

        val name = "blk.0.weight".toByteArray(Charsets.UTF_8)
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(name.size.toLong()).array())
        out.write(name)
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(1).array()) // n_dims = 1
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(128L).array())
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(2).array()) // Q4_0
        out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(0L).array())

        val f = File.createTempFile("legacy_v1_", ".gguf").apply {
            deleteOnExit()
            writeBytes(out.toByteArray())
        }

        val summary = GgufHeaderParser.readHeaderSummary(f)
        assertNotNull(summary)
        assertEquals(1, summary!!.version)
        assertEquals("falcon", summary.architecture)
        assertTrue(EngineRouter.isLegacyModel(summary))
        assertFalse(EngineRouter.isModernModel(summary, null))
        assertTrue(GgufHeaderParser.validateTensorCompatibility(f).isCompatible)
    }
}
