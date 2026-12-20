package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.core.audio.OfflineSpeechCaptureEngine
import com.example.core.engines.AudioWhisperEngine
import com.example.core.engines.EngineInferParams
import com.example.core.engines.EngineInferResult
import com.example.core.engines.EngineLoadOutcome
import com.example.core.engines.EngineLoadRequest
import com.example.core.engines.ModelExecutionRouter
import com.example.core.engines.OnnxInferenceEngine
import com.example.core.engines.SttEngineManager
import com.example.core.engines.TtsEngineManager
import com.example.core.nativebridge.NativeCapabilities
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.DeviceTier
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.EngineType
import com.example.domain.model.GgufModelRole
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelFormat
import com.example.domain.model.ModelSlot
import com.example.domain.model.MultiModelSlotSnapshot
import com.example.domain.model.ThermalLevel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OfflineExecutionIsolationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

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

    private fun testHardwareProfile(): HardwareProfile {
        val gib = 1024L * 1024L * 1024L
        return HardwareProfile(
            totalRamBytes = 6L * gib,
            availableRamBytes = 3L * gib,
            swapTotalBytes = 2L * gib,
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
            hasVulkan = false,
            vulkanVersion = "None",
            thermalLevel = ThermalLevel.NOMINAL,
            tier = DeviceTier.TIER_1_BUDGET_MID,
            osSafetyReserveBytes = 768L * 1024L * 1024L,
            usableBudgetBytes = 2L * gib,
        )
    }

    private fun modelEntity(
        id: String,
        file: File,
        repoId: String = "test/repo",
        category: ModelCategory = ModelCategory.TEXT_GENERATION,
        format: ModelFormat = ModelFormat.GGUF,
        arch: String = "llama",
        pairedMmprojPath: String? = null,
    ) = InstalledModelEntity(
        id = id,
        repoId = repoId,
        displayName = file.nameWithoutExtension,
        fileName = file.name,
        localPath = file.absolutePath,
        sizeBytes = file.length(),
        quantLabel = file.extension.uppercase(),
        architecture = arch,
        contextLength = 4096,
        blockCount = 24,
        kvHeadCount = 4,
        headCount = 12,
        embeddingLength = 1536,
        chatTemplate = "ChatML",
        modality = category.badgeLabel,
        modelRole = GgufModelRole.TEXT_LLM.key,
        pairedMmprojPath = pairedMmprojPath,
        isEmbeddingModel = category == ModelCategory.TEXT_EMBEDDINGS,
        modelCategory = category.name,
        modelFormat = format.name,
        engineType = category.recommendedRuntime.name,
    )

    @Test
    fun `ModelExecutionRouter accepts arbitrary GGUF v3 arch like lfm3 and validates VLM mmproj`() {
        val lfm3File = tempFolder.newFile("lfm3-1.2b-q4_k_m.gguf")
        lfm3File.writeBytes(buildSyntheticGguf("lfm3"))
        val lfm3Plan = ModelExecutionRouter.resolveExecutionPlan(modelEntity("lfm3", lfm3File, arch = "lfm3"))
        assertEquals(ModelCategory.TEXT_GENERATION, lfm3Plan.category)
        assertEquals(EngineType.LLAMA_CPP, lfm3Plan.engineType)
        assertEquals(ModelSlot.CHAT_LLM, lfm3Plan.targetSlot)
        assertTrue(lfm3Plan.companionStatus.isValid)

        val vlmDir = tempFolder.newFolder("vlm_bundle")
        val vlmFile = File(vlmDir, "SmolVLM-500M-Instruct-Q4_K_M.gguf").apply {
            writeBytes(buildSyntheticGguf("qwen2vl"))
        }
        val vlmMissingMmproj = ModelExecutionRouter.resolveExecutionPlan(
            modelEntity("vlm", vlmFile, repoId = "ggml-org/SmolVLM-500M-Instruct-GGUF", category = ModelCategory.VISION_VLM),
        )
        assertEquals(ModelCategory.VISION_VLM, vlmMissingMmproj.category)
        assertTrue(vlmMissingMmproj.requiresMmproj)
        assertFalse("VLM without mmproj must report invalid companion", vlmMissingMmproj.companionStatus.isValid)

        val mmprojFile = File(vlmDir, "mmproj-SmolVLM-500M-f16.gguf").apply {
            writeBytes(buildSyntheticGguf("clip"))
        }
        val vlmPaired = ModelExecutionRouter.resolveExecutionPlan(
            modelEntity(
                id = "vlm",
                file = vlmFile,
                repoId = "ggml-org/SmolVLM-500M-Instruct-GGUF",
                category = ModelCategory.VISION_VLM,
                pairedMmprojPath = mmprojFile.absolutePath,
            ),
        )
        assertTrue("Valid paired mmproj should validate VLM", vlmPaired.companionStatus.isValid)
        assertEquals(mmprojFile.absolutePath, vlmPaired.companionStatus.companionPath)
    }

    @Test
    fun `Offline TTS never silently falls back to Android TextToSpeech when companion json is missing`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val ttsManager = TtsEngineManager(ctx)
        val ttsFile = tempFolder.newFile("en_US-amy-medium.onnx")
        ttsFile.writeBytes(byteArrayOf(0x08, 0x07, 0x12, 0x04, 0x00, 0x00, 0x00, 0x00))

        val entity = modelEntity(
            id = "tts_missing_cfg",
            file = ttsFile,
            repoId = "rhasspy/piper-voices",
            category = ModelCategory.TEXT_TO_SPEECH,
            format = ModelFormat.ONNX,
            arch = "onnx",
        )
        ttsManager.configureLifecycle(autoUnload = true, lowRamFallback = false, explicitSystemTts = false)
        ttsManager.assignModel(entity)

        assertEquals(EngineResidencyState.ERROR, ttsManager.state.value.residency)
        val res = ttsManager.speak(
            cleanText = "Testing strict offline TTS isolation",
            hardwareProfile = testHardwareProfile(),
            currentLoadedSnapshot = { MultiModelSlotSnapshot() },
            unloadSlotCallback = {},
        )
        assertFalse("Must fail instead of silently falling back", res.success)
        assertFalse("Must NOT use Android System TTS fallback", res.usedSystemFallback)
        assertFalse(res.spokeWithDedicatedOnnx)
    }

    @Test
    fun `OnnxInferenceEngine parses Piper json and tokens txt companion configs`() {
        val onnxEng = OnnxInferenceEngine()
        val voiceDir = tempFolder.newFolder("piper_voice")
        val voiceOnnx = File(voiceDir, "en_US-lessac-medium.onnx").apply {
            writeBytes(byteArrayOf(0x08, 0x07, 0x12, 0x04))
        }
        File("${voiceOnnx.absolutePath}.json").writeText(
            """
            {
              "audio": { "sample_rate": 22050 },
              "inference": { "noise_scale": 0.667, "length_scale": 1.0, "noise_w": 0.8 },
              "phoneme_id_map": { "^": [1], "$": [2], "a": [14], "b": [15] }
            }
            """.trimIndent(),
        )
        val cfg = onnxEng.loadTtsCompanionConfig(voiceOnnx)
        assertNotNull(cfg)
        assertEquals(22050, cfg!!.sampleRate)
        assertEquals(14L, cfg.phonemeIdMap['a'])
    }

    @Test
    fun `Offline STT enforces 16kHz AudioRecord capture and blocks silent Google SpeechRecognizer fallback`() = runTest {
        assertEquals(16_000, OfflineSpeechCaptureEngine.SAMPLE_RATE_HZ)

        val sttManager = SttEngineManager()
        val whisperFile = tempFolder.newFile("ggml-tiny.bin")
        whisperFile.writeBytes(byteArrayOf(0x67, 0x67, 0x6D, 0x6C, 0x01, 0x02, 0x03, 0x04))
        val whisperEntity = modelEntity(
            id = "stt_whisper",
            file = whisperFile,
            repoId = "ggerganov/whisper.cpp",
            category = ModelCategory.SPEECH_TO_TEXT,
            format = ModelFormat.GGUF,
            arch = "whisper",
        )
        val noWhisperCaps = NativeCapabilities(
            libraryLoaded = true,
            hasLlama = true,
            hasWhisper = false,
            hasStableDiffusion = false,
            hasSherpaOnnx = false,
        )
        sttManager.configureLifecycle(explicitSystemStt = false)
        sttManager.assignModel(whisperEntity, noWhisperCaps)

        val prepWhisper = sttManager.prepareCaptureDecision(
            profile = testHardwareProfile(),
            snapshot = MultiModelSlotSnapshot(),
            nativeCaps = noWhisperCaps,
            unloadOtherSecondary = {},
        )
        assertFalse("Should not silently allow Google SpeechRecognizer", prepWhisper.allowSystemFallback)
        assertFalse(prepWhisper.canRecordOffline)

        // When ONNX ASR is assigned, AudioRecord offline capture is approved directly without Google fallback
        val onnxAsrFile = tempFolder.newFile("sherpa-asr-en.onnx")
        onnxAsrFile.writeBytes(byteArrayOf(0x08, 0x07, 0x12, 0x04, 0x01, 0x02))
        val onnxAsrEntity = modelEntity(
            id = "stt_onnx",
            file = onnxAsrFile,
            repoId = "csukuangfj/sherpa-onnx",
            category = ModelCategory.SPEECH_TO_TEXT,
            format = ModelFormat.ONNX,
            arch = "onnx",
        )
        sttManager.assignModel(onnxAsrEntity, noWhisperCaps)
        val prepOnnx = sttManager.prepareCaptureDecision(
            profile = testHardwareProfile(),
            snapshot = MultiModelSlotSnapshot(),
            nativeCaps = noWhisperCaps,
            unloadOtherSecondary = {},
        )
        assertTrue(prepOnnx.canRecordOffline)
        assertFalse(prepOnnx.allowSystemFallback)

        // AudioWhisperEngine refuses dummy echo / missing whisper.cpp binary loudly
        val whisperEngine = AudioWhisperEngine()
        val loadOutcome = whisperEngine.load(
            EngineLoadRequest(
                model = whisperEntity,
                category = ModelCategory.SPEECH_TO_TEXT,
                bypassGuardrail = true,
            ),
        )
        assertTrue(loadOutcome is EngineLoadOutcome.Failed)

        val pcmInfer = whisperEngine.infer(
            input = ModalityData.AudioPCM(ShortArray(160) { 100 }, sampleRateHz = 16_000),
            category = ModelCategory.SPEECH_TO_TEXT,
            params = EngineInferParams(),
        )
        assertTrue(pcmInfer is EngineInferResult.Failure)
    }
}
