package com.example

import com.example.core.engines.MultiModalEngineHub
import com.example.core.hardware.MemoryPolicyManager
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.pipeline.PipelineExecutionMode
import com.example.core.pipeline.PipelineManager
import com.example.core.pipeline.PipelinePreset
import com.example.core.pipeline.PipelineStep
import com.example.core.pipeline.StepExecutionStatus
import com.example.data.hub.GgufHeaderParser
import com.example.data.hub.ModelMetadataParser
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.CompatibilityBadge
import com.example.domain.model.DeviceTier
import com.example.domain.model.EngineType
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.GgufModelRole
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelFormat
import com.example.domain.model.ModelSlot
import com.example.domain.model.ThermalLevel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ToolkitV13Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun resetPolicy() {
        MemoryPolicyManager.setDisableRamGuardrail(false)
        MemoryPolicyManager.setExecutionPolicy(ExecutionMemoryPolicy.MEMORY_SAVER)
    }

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

    private fun buildSyntheticGguf(arch: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeInt(out, 3)
        writeLong(out, 16L)
        writeLong(out, 1L)
        writeStr(out, "general.architecture")
        writeInt(out, 8)
        writeStr(out, arch)
        return out.toByteArray()
    }

    private fun sampleHardwareProfile(
        ramGb: Long = 6L,
        availGb: Long = 3L,
        swapGb: Long = 3L,
    ): HardwareProfile {
        val gib = 1024L * 1024L * 1024L
        return HardwareProfile(
            totalRamBytes = ramGb * gib,
            availableRamBytes = availGb * gib,
            swapTotalBytes = swapGb * gib,
            freeStorageBytes = 32L * gib,
            totalStorageBytes = 128L * gib,
            logicalCores = 8,
            perfCores = 2,
            effCores = 6,
            primaryAbi = "arm64-v8a",
            hasDotProd = true,
            hasFp16 = true,
            hasI8mm = false,
            hasBf16 = false,
            hasSve = false,
            hasVulkan = true,
            vulkanVersion = "1.3",
            thermalLevel = ThermalLevel.NOMINAL,
            tier = DeviceTier.TIER_1_BUDGET_MID,
            osSafetyReserveBytes = (1.5 * gib).toLong(),
            usableBudgetBytes = (1.5 * gib).toLong(),
        )
    }

    @Test
    fun `stable diffusion gguf is never misclassified as ChatML LLM`() {
        val sdFile = tempFolder.newFile("stable-diffusion-v1-5-Q4_0.gguf")
        val sdBytes = buildSyntheticGguf("sd")
        sdFile.writeBytes(sdBytes)

        val ggufMeta = GgufHeaderParser.parse(sdBytes)
        assertNotNull(ggufMeta)
        assertEquals("sd", ggufMeta!!.architecture)

        val preflight = GgufHeaderParser.inspectForSmartRoute(sdFile, validateTensors = false)
        assertEquals(GgufModelRole.IMAGE_DIFFUSION, preflight.role)

        val parsed = ModelMetadataParser.parse(sdFile, repoIdHint = "city96/stable-diffusion-v1-5-gguf")
        assertEquals(ModelCategory.IMAGE_GENERATION, parsed.category)
        assertEquals(EngineType.STABLE_DIFFUSION_CPP, parsed.engineType)
        assertEquals(ModelFormat.GGUF, parsed.format)
    }

    @Test
    fun `multi-format parser detects GGUF Whisper, ONNX TTS & Depth, TFLite TFL3, and NCNN`() {
        val whisperFile = tempFolder.newFile("ggml-whisper-small.gguf")
        whisperFile.writeBytes(buildSyntheticGguf("whisper"))
        val whisperParsed = ModelMetadataParser.parse(whisperFile, repoIdHint = "ggerganov/whisper.cpp")
        assertEquals(ModelCategory.SPEECH_TO_TEXT, whisperParsed.category)
        assertEquals(EngineType.WHISPER_CPP, whisperParsed.engineType)

        val piperOnnx = tempFolder.newFile("en_US-lessac-medium.onnx")
        piperOnnx.writeBytes(byteArrayOf(0x08, 0x07, 0x12, 0x04))
        val piperParsed = ModelMetadataParser.parse(piperOnnx, repoIdHint = "rhasspy/piper-voices")
        assertEquals(ModelFormat.ONNX, piperParsed.format)
        assertEquals(ModelCategory.TEXT_TO_SPEECH, piperParsed.category)
        assertEquals(EngineType.ONNX_RUNTIME, piperParsed.engineType)

        val depthOnnx = tempFolder.newFile("depth_anything_v2_vits.onnx")
        depthOnnx.writeBytes(byteArrayOf(0x08, 0x07, 0x12, 0x04))
        val depthParsed = ModelMetadataParser.parse(depthOnnx)
        assertEquals(ModelCategory.DEPTH_ESTIMATION, depthParsed.category)
        assertEquals(EngineType.ONNX_RUNTIME, depthParsed.engineType)

        val tfliteFile = tempFolder.newFile("yolov8n_int8.tflite")
        tfliteFile.writeBytes(byteArrayOf(0x1C, 0x00, 0x00, 0x00, 'T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte()))
        val tfliteParsed = ModelMetadataParser.parse(tfliteFile)
        assertEquals(ModelFormat.TFLITE, tfliteParsed.format)
        assertEquals(ModelCategory.IMAGE_DETECTION, tfliteParsed.category)
        assertEquals(EngineType.TFLITE, tfliteParsed.engineType)

        val ncnnFile = tempFolder.newFile("realesrgan-x4plus.bin")
        ncnnFile.writeBytes("7767517\n".toByteArray())
        val ncnnParsed = ModelMetadataParser.parse(ncnnFile)
        assertEquals(ModelFormat.NCNN, ncnnParsed.format)
        assertEquals(ModelCategory.IMAGE_UPSCALING, ncnnParsed.category)
    }

    @Test
    fun `evaluateWithPolicy factors mmap working set, zRAM credit, and Disable Guardrail override`() {
        val gib = 1024L * 1024L * 1024L
        val modelBytes = (3.4 * gib).toLong()
        val availBytes = (2.6 * gib).toLong()
        val swapBytes = (4.0 * gib).toLong()

        val mmapDecision = RamBudgetCalculator.evaluateWithPolicy(
            modelFileBytes = modelBytes,
            availableRamBytes = availBytes,
            swapTotalBytes = swapBytes,
            tier = DeviceTier.TIER_1_BUDGET_MID,
            useMmap = true,
            disableGuardrail = false,
        )
        assertTrue(mmapDecision.usedMmap)
        assertTrue(mmapDecision.effectiveZramCreditBytes > 0L)
        assertTrue("3.4 GB model should fit on 6 GB phone with mmap + zRAM", mmapDecision.canLoad)

        // Huge 9 GB model on 6 GB phone warns with UNSUPPORTED unless guardrail disabled
        val blockedDecision = RamBudgetCalculator.evaluateWithPolicy(
            modelFileBytes = 9L * gib,
            availableRamBytes = availBytes,
            swapTotalBytes = swapBytes,
            tier = DeviceTier.TIER_1_BUDGET_MID,
            useMmap = true,
            disableGuardrail = false,
        )
        assertFalse(blockedDecision.canLoad)
        assertEquals(CompatibilityBadge.UNSUPPORTED, blockedDecision.badge)

        val overrideDecision = RamBudgetCalculator.evaluateWithPolicy(
            modelFileBytes = 9L * gib,
            availableRamBytes = availBytes,
            swapTotalBytes = swapBytes,
            tier = DeviceTier.TIER_1_BUDGET_MID,
            useMmap = true,
            disableGuardrail = true,
        )
        assertTrue(overrideDecision.canLoad)
        assertTrue(overrideDecision.bypassedByPolicy)
    }

    @Test
    fun `MultiModalEngineHub routes all 12 categories to dedicated engines and slots`() {
        val hub = MultiModalEngineHub(context = null)
        assertEquals(12, ModelCategory.entries.size)

        ModelCategory.entries.forEach { cat ->
            val engine = hub.engineFor(cat)
            assertTrue("Engine ${engine.engineType} should support $cat", cat in engine.supportedCategories)
        }

        val sdEntity = InstalledModelEntity(
            id = "sd15",
            repoId = "local/sd15",
            displayName = "SD v1.5 Q4",
            fileName = "stable-diffusion-v1-5-Q4_0.gguf",
            localPath = "/tmp/nonexistent-sd.gguf",
            sizeBytes = 1_200_000_000L,
            quantLabel = "Q4_0",
            architecture = "sd",
            contextLength = 0,
            blockCount = 0,
            kvHeadCount = 0,
            headCount = 0,
            embeddingLength = 0,
            chatTemplate = "None",
            modality = "IMAGE-GEN",
            modelRole = GgufModelRole.IMAGE_DIFFUSION.key,
            modelCategory = ModelCategory.IMAGE_GENERATION.name,
            modelFormat = ModelFormat.GGUF.name,
            engineType = EngineType.STABLE_DIFFUSION_CPP.name,
        )
        val sdRoute = hub.classifyRoute(sdEntity)
        assertEquals(ModelSlot.VISION, sdRoute.targetSlot)
        assertTrue(sdRoute.autoRerouted)
        assertTrue(sdRoute.canKeepChatLlmActive)
    }

    @Test
    fun `PipelineManager executes sequential chain, parallel fan-out, and Memory-Saver unloads`() = runTest {
        val hub = MultiModalEngineHub(context = null)
        val pipeline = PipelineManager(hub)
        val profile = sampleHardwareProfile()

        MemoryPolicyManager.setExecutionPolicy(ExecutionMemoryPolicy.MEMORY_SAVER)
        pipeline.applyPreset(PipelinePreset.PARALLEL_LIGHTWEIGHT_ANALYSIS, installedModels = emptyList())
        pipeline.setExecutionMode(PipelineExecutionMode.SEQUENTIAL)

        // Strict TTS isolation: TEXT_TO_SPEECH fails loudly when no offline .onnx model is loaded
        val presetSteps = pipeline.state.value.steps
        assertEquals(3, presetSteps.size)
        pipeline.toggleStep(presetSteps[0].id, false)
        pipeline.runPipeline(
            initialInput = ModalityData.Text("Local AI toolkit test sentence."),
            installedModels = emptyList(),
            profile = profile,
        )
        val isolatedState = pipeline.state.value
        assertFalse(isolatedState.isRunning)
        assertEquals(2, isolatedState.stepOutcomes.size)
        assertEquals(
            StepExecutionStatus.ERROR,
            isolatedState.stepOutcomes[presetSteps[2].id]?.status,
        )

        // Configure 3 lightweight steps that do not require unbundled Piper .onnx weights
        val lightSteps = listOf(
            PipelineStep(category = ModelCategory.TEXT_EMBEDDINGS),
            PipelineStep(category = ModelCategory.TRANSLATION),
            PipelineStep(category = ModelCategory.IMAGE_DETECTION),
        )
        pipeline.setSteps(lightSteps)
        pipeline.setExecutionMode(PipelineExecutionMode.SEQUENTIAL)
        pipeline.toggleStep(lightSteps[0].id, false)

        pipeline.runPipeline(
            initialInput = ModalityData.Text("Local AI toolkit test sentence."),
            installedModels = emptyList(),
            profile = profile,
        )

        val finalState = pipeline.state.value
        assertFalse(finalState.isRunning)
        assertEquals(2, finalState.stepOutcomes.size)
        assertEquals(
            StepExecutionStatus.COMPLETED,
            finalState.stepOutcomes.values.first { it.category == ModelCategory.TRANSLATION }.status,
        )
        assertEquals(
            StepExecutionStatus.ERROR,
            finalState.stepOutcomes.values.first { it.category == ModelCategory.IMAGE_DETECTION }.status,
        )

        // Parallel lightweight execution
        pipeline.toggleStep(lightSteps[0].id, true)
        pipeline.setExecutionMode(PipelineExecutionMode.PARALLEL_LIGHTWEIGHT)
        pipeline.runPipeline(
            initialInput = ModalityData.Text("Parallel inference check."),
            installedModels = emptyList(),
            profile = profile,
        )
        val parallelState = pipeline.state.value
        assertEquals(3, parallelState.stepOutcomes.size)
        assertEquals(
            StepExecutionStatus.ERROR,
            parallelState.stepOutcomes.values.first { it.category == ModelCategory.IMAGE_DETECTION }.status,
        )
        assertTrue(
            parallelState.stepOutcomes.values
                .filter { it.category != ModelCategory.IMAGE_DETECTION }
                .all { it.status == StepExecutionStatus.COMPLETED },
        )
    }
}
