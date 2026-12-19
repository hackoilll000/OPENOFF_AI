package com.example

import com.example.data.hub.GgufHeaderParser
import com.example.data.hub.ModelRegistryPairing
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.GgufModelRole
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

class GgufSmartRouteTest {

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

    private fun buildMinimalGguf(
        entries: List<Triple<String, Int, Any>>,
        tensorCount: Long = 0L,
        version: Int = 3,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeInt(out, version)
        writeLong(out, tensorCount)
        writeLong(out, entries.size.toLong())
        for ((key, type, value) in entries) {
            writeStr(out, key)
            writeInt(out, type)
            when (type) {
                4, 5 -> writeInt(out, value as Int)
                7 -> out.write(if (value as Boolean) 1 else 0)
                8 -> writeStr(out, value as String)
                else -> error("Unsupported helper type $type")
            }
        }
        return out.toByteArray()
    }

    private fun writeTempNamed(fileName: String, bytes: ByteArray): File {
        val dir = kotlin.io.path.createTempDirectory("lv_smart_route_").toFile()
        dir.deleteOnExit()
        return File(dir, fileName).apply {
            deleteOnExit()
            writeBytes(bytes)
        }
    }

    private fun fakeModel(
        id: String,
        repoId: String,
        fileName: String,
        architecture: String = "qwen2",
        modality: String = "LLM",
        modelRole: String = GgufModelRole.TEXT_LLM.key,
    ) = InstalledModelEntity(
        id = id,
        repoId = repoId,
        displayName = fileName.removeSuffix(".gguf"),
        fileName = fileName,
        localPath = "/models/$fileName",
        sizeBytes = 1024L * 1024L * 100L,
        quantLabel = "Q4_K_M",
        architecture = architecture,
        contextLength = 4096,
        blockCount = 24,
        kvHeadCount = 2,
        headCount = 12,
        embeddingLength = 1536,
        chatTemplate = "ChatML",
        modality = modality,
        modelRole = modelRole,
    )

    @Test
    fun `inspectForSmartRoute blocks mmproj and clip projector files`() {
        val gguf = buildMinimalGguf(
            listOf(
                Triple("general.architecture", 8, "clip"),
                Triple("general.type", 8, "mmproj"),
                Triple("clip.has_vision_encoder", 7, true),
            ),
        )
        val file = writeTempNamed("mmproj-qwen2-vl-f16.gguf", gguf)
        val report = GgufHeaderParser.inspectForSmartRoute(file, validateTensors = false)

        assertEquals(GgufModelRole.VISION_PROJECTOR, report.role)
        assertFalse(report.canLoadWithLlama)
        assertTrue(report.isVisionProjector)
        assertTrue(report.userMessage.contains("projector", ignoreCase = true))
    }

    @Test
    fun `inspectForSmartRoute routes embedding models with embeddings enabled`() {
        val gguf = buildMinimalGguf(
            listOf(
                Triple("general.architecture", 8, "nomic-bert"),
                Triple("general.type", 8, "embedding"),
                Triple("nomic-bert.pooling_type", 4, 1),
            ),
        )
        val file = writeTempNamed("nomic-embed-text-v1.5.Q4_K_M.gguf", gguf)
        val report = GgufHeaderParser.inspectForSmartRoute(file, validateTensors = false)

        assertEquals(GgufModelRole.EMBEDDING, report.role)
        assertTrue(report.canLoadWithLlama)
        assertTrue(report.isEmbedding)
        assertTrue(report.userMessage.contains("embeddings = true"))
    }

    @Test
    fun `inspectForSmartRoute blocks split gguf shards`() {
        val gguf = buildMinimalGguf(listOf(Triple("general.architecture", 8, "llama")))
        val file = writeTempNamed("model-00001-of-00002.gguf", gguf)
        val report = GgufHeaderParser.inspectForSmartRoute(file, validateTensors = false)

        assertEquals(GgufModelRole.SPLIT_SHARD, report.role)
        assertFalse(report.canLoadWithLlama)
        assertTrue(GgufHeaderParser.isSplitGgufFileName(file.name))
    }

    @Test
    fun `inspectForSmartRoute blocks truncated files below expected Content-Length`() {
        val gguf = buildMinimalGguf(listOf(Triple("general.architecture", 8, "qwen2")))
        val file = writeTempNamed("qwen2.5-1.5b-q4_k_m.gguf", gguf)
        val report = GgufHeaderParser.inspectForSmartRoute(
            file = file,
            expectedSizeBytes = 100L * 1024L * 1024L,
            validateTensors = false,
        )

        assertEquals(GgufModelRole.CORRUPTED_OR_INCOMPLETE, report.role)
        assertFalse(report.canLoadWithLlama)
        assertTrue(report.userMessage.contains("Incomplete download", ignoreCase = true))
    }

    @Test
    fun `inspectForSmartRoute classifies MoE and standard Text LLMs`() {
        val moeGguf = buildMinimalGguf(
            listOf(
                Triple("general.architecture", 8, "qwen3moe"),
                Triple("qwen3moe.expert_count", 4, 8),
            ),
        )
        val moeReport = GgufHeaderParser.inspectForSmartRoute(
            writeTempNamed("qwen3-moe-q4_k_m.gguf", moeGguf),
            validateTensors = false,
        )
        assertEquals(GgufModelRole.MOE_LLM, moeReport.role)
        assertTrue(moeReport.canLoadWithLlama)
        assertTrue(moeReport.isMoeModel)

        val llmGguf = buildMinimalGguf(
            listOf(
                Triple("general.architecture", 8, "qwen2"),
                Triple("general.file_type", 4, 15),
            ),
        )
        val llmReport = GgufHeaderParser.inspectForSmartRoute(
            writeTempNamed("qwen2.5-1.5b-instruct-q4_k_m.gguf", llmGguf),
            validateTensors = false,
        )
        assertEquals(GgufModelRole.TEXT_LLM, llmReport.role)
        assertTrue(llmReport.canLoadWithLlama)
        assertFalse(llmReport.isMoeModel)
        assertFalse(llmReport.isEmbedding)
    }

    @Test
    fun `partitionForRegistry auto-pairs VLM with same-repo mmproj and hides projector`() {
        val baseVlm = fakeModel(
            id = "vlm1",
            repoId = "ggml-org/Qwen2-VL-2B-Instruct-GGUF",
            fileName = "Qwen2-VL-2B-Instruct-Q4_K_M.gguf",
            architecture = "qwen2vl",
            modality = "Vision",
            modelRole = GgufModelRole.VISION_LANGUAGE_MODEL.key,
        )
        val projector = fakeModel(
            id = "proj1",
            repoId = "ggml-org/Qwen2-VL-2B-Instruct-GGUF",
            fileName = "mmproj-Qwen2-VL-2B-f16.gguf",
            architecture = "clip",
            modality = "Vision",
            modelRole = GgufModelRole.VISION_PROJECTOR.key,
        )
        val regularLlm = fakeModel(
            id = "llm1",
            repoId = "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        )

        val (runnable, unpairedProjectors) = ModelRegistryPairing.partitionForRegistry(
            listOf(baseVlm, projector, regularLlm),
        )

        assertEquals(2, runnable.size)
        assertTrue(unpairedProjectors.isEmpty())
        val pairedVlm = runnable.first { it.id == "vlm1" }
        assertEquals("proj1", pairedVlm.pairedMmprojId)
        assertEquals("/models/mmproj-Qwen2-VL-2B-f16.gguf", pairedVlm.pairedMmprojPath)
        assertEquals(GgufModelRole.VISION_LANGUAGE_MODEL.key, pairedVlm.modelRole)

        val untouchedLlm = runnable.first { it.id == "llm1" }
        assertNull(untouchedLlm.pairedMmprojId)
    }

    @Test
    fun `partitionForRegistry isolates unmatched mmproj into unpairedProjectors`() {
        val orphanProj = fakeModel(
            id = "orphan1",
            repoId = "local",
            fileName = "mmproj-smolvlm-f16.gguf",
            architecture = "clip",
            modality = "Vision",
            modelRole = GgufModelRole.VISION_PROJECTOR.key,
        )
        val textOnly = fakeModel(
            id = "llm1",
            repoId = "bartowski/Llama-3.2-1B-Instruct-GGUF",
            fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            architecture = "llama",
        )

        val (runnable, unpairedProjectors) = ModelRegistryPairing.partitionForRegistry(
            listOf(orphanProj, textOnly),
        )

        assertEquals(1, runnable.size)
        assertEquals("llm1", runnable.first().id)
        assertEquals(1, unpairedProjectors.size)
        assertEquals("orphan1", unpairedProjectors.first().id)
        assertNotNull(unpairedProjectors.first().localPath)
    }
}
