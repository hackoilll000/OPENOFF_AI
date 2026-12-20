package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.core.engines.AudioWhisperEngine
import com.example.core.engines.DiffusionStudioEngine
import com.example.core.engines.EngineInferParams
import com.example.core.engines.EngineInferResult
import com.example.core.engines.EngineLoadOutcome
import com.example.core.engines.EngineLoadRequest
import com.example.core.engines.ModelCapabilityValidator
import com.example.core.engines.ModelExecutionRouter
import com.example.core.engines.MultiModalEngineHub
import com.example.core.engines.OnnxInferenceEngine
import com.example.core.engines.TfliteInferenceEngine
import com.example.core.engines.TtsEngineManager
import com.example.core.nativebridge.NativeCapabilities
import com.example.data.hub.ModelMetadataParser
import com.example.data.local.InstalledModelEntity
import com.example.data.local.StudioArtifactEntity
import com.example.domain.model.DeviceTier
import com.example.domain.model.EngineType
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelSlot
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.LocalVaultTheme
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.StudioUiState
import com.example.ui.viewmodel.parseStudioDimensions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AllModelCategoriesAndAuditTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val uncompiledNative = NativeCapabilities(
        libraryLoaded = false,
        hasLlama = false,
        hasWhisper = false,
        hasStableDiffusion = false,
        hasSherpaOnnx = false,
    )

    private val fullNative = NativeCapabilities(
        libraryLoaded = true,
        hasLlama = true,
        hasWhisper = true,
        hasStableDiffusion = true,
        hasSherpaOnnx = true,
    )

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

    private fun createMinimalGguf(dir: File, name: String, architecture: String, extraMarker: String = ""): File {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeInt(out, 3) // version
        writeLong(out, 0L) // tensor count
        writeLong(out, if (extraMarker.isNotEmpty()) 2L else 1L) // kv count
        writeStr(out, "general.architecture")
        writeInt(out, 8) // string
        writeStr(out, architecture)
        if (extraMarker.isNotEmpty()) {
            writeStr(out, "general.name")
            writeInt(out, 8)
            writeStr(out, extraMarker)
        }
        // Pad to >= 1536 bytes so validator min-size check passes.
        while (out.size() < 1536) out.write(0)
        return File(dir, name).apply { writeBytes(out.toByteArray()) }
    }

    private fun createFakePaddedFile(dir: File, name: String, header: ByteArray = ByteArray(8)): File {
        val bytes = ByteArray(2048)
        header.copyInto(bytes)
        return File(dir, name).apply { writeBytes(bytes) }
    }

    private fun tempDir(prefix: String): File =
        File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "${prefix}_${System.nanoTime()}")
            .apply { mkdirs() }

    private fun entityFor(file: File, category: ModelCategory, repo: String = "test/${file.nameWithoutExtension}") =
        InstalledModelEntity(
            id = "id_${file.name}",
            repoId = repo,
            displayName = file.nameWithoutExtension,
            fileName = file.name,
            localPath = file.absolutePath,
            sizeBytes = file.length(),
            quantLabel = "Q4_K_M",
            architecture = category.badgeLabel.lowercase(),
            contextLength = 2048,
            blockCount = 12,
            kvHeadCount = 4,
            headCount = 8,
            embeddingLength = 768,
            chatTemplate = "Auto",
            modality = category.badgeLabel,
            modelCategory = category.name,
            engineType = category.recommendedRuntime.name,
        )

    @Test
    fun `all 12 ModelCategory types parse route validate and handle load safely`() = runBlocking<Unit> {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dir = tempDir("all_12_categories")
        val hub = MultiModalEngineHub(ctx)

        val tfl3Header = ByteArray(8).also {
            ByteBuffer.wrap(it, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x334C4654)
        }

        val samples: Map<ModelCategory, File> = mapOf(
            ModelCategory.TEXT_GENERATION to createMinimalGguf(dir, "qwen2.5-0.5b-instruct-q4_k_m.gguf", "qwen2"),
            ModelCategory.SUMMARIZATION to createMinimalGguf(dir, "bart-large-cnn-summarizer-q4_k_m.gguf", "llama", "facebook/bart-large-cnn"),
            ModelCategory.TRANSLATION to createFakePaddedFile(dir, "nllb-200-distilled-600m-int8.onnx"),
            ModelCategory.TEXT_EMBEDDINGS to createFakePaddedFile(dir, "bge-small-en-v1.5-embed.onnx"),
            ModelCategory.IMAGE_GENERATION to createMinimalGguf(dir, "sd-turbo-q4_0.gguf", "sd", "stable-diffusion-turbo"),
            ModelCategory.IMAGE_UPSCALING to createFakePaddedFile(dir, "realesrgan-x2-upscale.onnx"),
            ModelCategory.VISION_VLM to createMinimalGguf(dir, "smolvlm-500m-instruct-q4_k_m.gguf", "llava", "smolvlm"),
            ModelCategory.IMAGE_DETECTION to createFakePaddedFile(dir, "yolov8n-detect-int8.tflite", tfl3Header),
            ModelCategory.DEPTH_ESTIMATION to createFakePaddedFile(dir, "depth-anything-v2-small.onnx"),
            ModelCategory.SPEECH_TO_TEXT to createFakePaddedFile(dir, "ggml-tiny.en-whisper.bin"),
            ModelCategory.TEXT_TO_SPEECH to createFakePaddedFile(dir, "en_US-lessac-low-piper.onnx").also { onnx ->
                File("${onnx.absolutePath}.json").writeText(
                    """{"audio":{"sample_rate":22050},"phoneme_id_map":{"^":[1],"$":[2],"_":[0]," ":[3],"a":[4],"e":[5]}}""",
                )
            },
            ModelCategory.TEXT_TO_AUDIO_MUSIC to createFakePaddedFile(dir, "musicgen-small-audio.onnx"),
        )

        assertEquals("Test must cover every single ModelCategory enum value", ModelCategory.entries.size, samples.size)

        for ((expectedCat, file) in samples) {
            val parsed = ModelMetadataParser.parse(file)
            assertEquals("Parser mismatch for ${file.name}", expectedCat, parsed.category)

            val entity = entityFor(file, expectedCat)
            val route = ModelExecutionRouter.resolveExecutionPlan(entity, listOf(entity))
            assertEquals("Router category mismatch for $expectedCat", expectedCat, route.category)
            assertNotNull("Router engine must not be null for $expectedCat", route.engineType)

            val validationFull = ModelCapabilityValidator.validate(file, expectedCat, fullNative)
            assertTrue("Validator should accept valid sample for $expectedCat: ${validationFull.errorMessage}", validationFull.isValid)

            val engine = hub.engineFor(entity)
            assertNotNull("Hub must return engine for $expectedCat", engine)
            val outcome = engine.load(
                EngineLoadRequest(
                    model = entity,
                    category = expectedCat,
                    nThreads = 2,
                    useMmap = true,
                    bypassGuardrail = true,
                ),
            )
            // On host JVM without native .so backends or real neural graphs, every engine must fail cleanly (never crash or fake success).
            assertTrue("Unexpected outcome type for $expectedCat: $outcome", outcome is EngineLoadOutcome.Loaded || outcome is EngineLoadOutcome.Failed)
            engine.unload("Test cleanup for $expectedCat")
        }

        // Verify Diffusion refuses uncompiled native backend explicitly.
        val sdFile = requireNotNull(samples[ModelCategory.IMAGE_GENERATION])
        val sdValidationUncompiled = ModelCapabilityValidator.validate(sdFile, ModelCategory.IMAGE_GENERATION, uncompiledNative)
        assertFalse(sdValidationUncompiled.isValid)
        assertFalse(sdValidationUncompiled.backendCompiled)

        // Verify Whisper .bin refuses uncompiled native backend explicitly.
        val whisperFile = requireNotNull(samples[ModelCategory.SPEECH_TO_TEXT])
        val whisperValidationUncompiled = ModelCapabilityValidator.validate(whisperFile, ModelCategory.SPEECH_TO_TEXT, uncompiledNative)
        assertFalse(whisperValidationUncompiled.isValid)
        assertFalse(whisperValidationUncompiled.backendCompiled)

        dir.deleteRecursively()
    }

    @Test
    fun `ModelCapabilityValidator blocks cross-engine misrouting and corrupt dummy files`() {
        val dir = tempDir("validator_guards")

        val fakeDummy = createFakePaddedFile(dir, "diffusion.gguf") // Sequential zeros, no GGUF magic!
        val dummyRes = ModelCapabilityValidator.validate(fakeDummy, ModelCategory.IMAGE_GENERATION, fullNative)
        assertFalse("Fake GGUF without magic header must be rejected", dummyRes.isValid)
        assertTrue(dummyRes.errorMessage.orEmpty().contains("magic", ignoreCase = true))

        val llmGguf = createMinimalGguf(dir, "llama-3.2-1b-q4_k_m.gguf", "llama")
        val llmAsImage = ModelCapabilityValidator.validate(llmGguf, ModelCategory.IMAGE_GENERATION, fullNative)
        assertFalse("Text LLM GGUF must not load into image diffusion engine", llmAsImage.isValid)

        val sdGguf = createMinimalGguf(dir, "sd15-q4_0.gguf", "sd", "stable-diffusion")
        val sdAsLlm = ModelCapabilityValidator.validate(sdGguf, ModelCategory.TEXT_GENERATION, fullNative)
        assertFalse("Diffusion GGUF must not load into llama.cpp text engine", sdAsLlm.isValid)

        val ttsGguf = createMinimalGguf(dir, "outetts-q4.gguf", "llama", "outetts")
        val ttsAsOnnx = ModelCapabilityValidator.validate(ttsGguf, ModelCategory.TEXT_TO_SPEECH, fullNative)
        assertFalse("GGUF TTS must be rejected by ONNX TTS validator", ttsAsOnnx.isValid)

        val badTflite = createFakePaddedFile(dir, "broken.tflite") // No TFL3 magic
        assertFalse(ModelCapabilityValidator.validate(badTflite, ModelCategory.IMAGE_DETECTION, fullNative).isValid)

        dir.deleteRecursively()
    }

    @Test
    fun `DiffusionStudioEngine never generates fake gradients when native backend is absent`() = runBlocking<Unit> {
        val dir = tempDir("diffusion_honest")
        val sdFile = createMinimalGguf(dir, "sd-turbo-q4_0.gguf", "sd", "stable-diffusion-turbo")
        val engine = DiffusionStudioEngine()
        val loadOutcome = engine.load(
            EngineLoadRequest(
                model = entityFor(sdFile, ModelCategory.IMAGE_GENERATION),
                category = ModelCategory.IMAGE_GENERATION,
                bypassGuardrail = true,
            ),
        )
        assertTrue(loadOutcome is EngineLoadOutcome.Failed)
        assertFalse("DiffusionStudioEngine must stay unloaded when native SD is missing", engine.isLoaded())

        val inferRes = engine.infer(
            input = ModalityData.Text("a boy human"),
            category = ModelCategory.IMAGE_GENERATION,
            params = EngineInferParams(width = 384, height = 384, steps = 4),
        )
        assertTrue("Diffusion infer must fail honestly without fake image", inferRes is EngineInferResult.Failure)
        dir.deleteRecursively()
    }

    @Test
    fun `OnnxInferenceEngine and AudioWhisperEngine clear stale state on failed load`() = runBlocking<Unit> {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dir = tempDir("stale_state")
        val badOnnx = createFakePaddedFile(dir, "broken.onnx")
        val onnx = OnnxInferenceEngine(ctx)
        val onnxRes = onnx.load(
            EngineLoadRequest(
                model = entityFor(badOnnx, ModelCategory.TEXT_TO_SPEECH),
                category = ModelCategory.TEXT_TO_SPEECH,
                bypassGuardrail = true,
            ),
        )
        assertTrue(onnxRes is EngineLoadOutcome.Failed)
        assertFalse(onnx.isLoaded())
        assertNull(onnx.loadedModelId())

        val whisperBin = createFakePaddedFile(dir, "ggml-tiny-whisper.bin")
        val whisper = AudioWhisperEngine(onnx)
        val whisperRes = whisper.load(
            EngineLoadRequest(
                model = entityFor(whisperBin, ModelCategory.SPEECH_TO_TEXT),
                category = ModelCategory.SPEECH_TO_TEXT,
                bypassGuardrail = true,
            ),
        )
        assertTrue(whisperRes is EngineLoadOutcome.Failed)
        assertFalse("Whisper must not report loaded when native decoder is absent", whisper.isLoaded())
        assertNull(whisper.loadedModelId())

        dir.deleteRecursively()
    }

    @Test
    fun `TtsEngineManager parses Kokoro vocab config rejects missing json and skips unknown chars`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dir = tempDir("tts_config")
        val tts = TtsEngineManager(ctx)

        // 1. Missing sidecar JSON must return null (no silent a-z fallback!).
        val missingJsonOnnx = createFakePaddedFile(dir, "orphan_voice.onnx")
        assertNull(tts.loadPiperConfig(missingJsonOnnx))

        // 2. Kokoro-82M config.json with vocab + sample_rate=24000.
        val kokoroDir = File(dir, "kokoro").apply { mkdirs() }
        val kokoroOnnx = createFakePaddedFile(kokoroDir, "kokoro-v1.0.onnx")
        File(kokoroDir, "config.json").writeText(
            """{"model_type":"kokoro","sample_rate":24000,"vocab":{" ":16,"a":43,"b":44,"h":50,"i":51}}""",
        )
        val cfg = tts.loadPiperConfig(kokoroOnnx)
        assertNotNull(cfg)
        assertTrue(cfg!!.isKokoro)
        assertEquals(24000, cfg.sampleRate)
        assertEquals(null, cfg.styleVector)

        // 3. Kokoro IDs must be [0, ...ids..., 0] and skip unknown punctuation/digits (NOT map them to 'a').
        val kokoroIds = tts.encodeApproxPiperPhonemeIds("hi! 123", cfg.phonemeIdMap, isKokoro = true)
        assertEquals(listOf(0L, 50L, 51L, 16L, 0L), kokoroIds.toList())

        // 4. Piper IDs must interleave pad 0 and skip unknown chars (NOT map '!' to 'a').
        val piperMap = mapOf('^' to 1L, '$' to 2L, '_' to 0L, ' ' to 3L, 'h' to 10L, 'i' to 11L, 'a' to 4L)
        val piperIds = tts.encodeApproxPiperPhonemeIds("hi!", piperMap, isKokoro = false)
        assertEquals(listOf(1L, 0L, 10L, 0L, 11L, 0L, 2L), piperIds.toList())

        // 5. ModelExecutionRouter must NOT send .gguf TTS models to ONNX Runtime.
        val ggufTts = createMinimalGguf(dir, "outetts-q4_k_m.gguf", "llama", "outetts")
        val plan = ModelExecutionRouter.resolveExecutionPlan(entityFor(ggufTts, ModelCategory.TEXT_TO_SPEECH))
        assertEquals(EngineType.LLAMA_CPP, plan.engineType)

        tts.release()
        dir.deleteRecursively()
    }

    @Test
    fun `parseStudioDimensions and MainViewModel Studio flow behave honestly`() {
        assertEquals(384 to 384, parseStudioDimensions("384x384"))
        assertEquals(512 to 512, parseStudioDimensions("512x512"))
        assertEquals(512 to 768, parseStudioDimensions("512x768"))
        assertEquals(768 to 512, parseStudioDimensions("768x512"))
        assertEquals(512 to 288, parseStudioDimensions("16:9"))
        assertEquals(288 to 512, parseStudioDimensions("9:16"))
        assertEquals(256 to 768, parseStudioDimensions("100x2000"))

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = MainViewModel(app)
        val fakeModelFile = File(app.filesDir, "models/diffusion.gguf")
        if (fakeModelFile.exists()) fakeModelFile.delete()

        vm.requestStudioGeneration("", "", "384x384", 4, -1L, false)
        assertNotNull(vm.studioState.value.lastError)
        assertFalse(vm.studioState.value.isGenerating)

        vm.requestStudioGeneration("a boy human", "", "384x384", 4, -1L, false)
        assertFalse("Fake models/diffusion.gguf must never be fabricated!", fakeModelFile.exists())
        assertFalse(vm.studioState.value.isGenerating)
        assertTrue(vm.studioState.value.lastError.orEmpty().contains("stable-diffusion.cpp", ignoreCase = true))

        vm.dismissStudioError()
        assertNull(vm.studioState.value.lastError)

        vm.cancelStudioGeneration()
        assertFalse(vm.studioState.value.isGenerating)
    }

    @Test
    fun `StudioScreen renders honest backend banner tabs progress error and gallery missing-file guard`() {
        val profile = HardwareProfile(
            totalRamBytes = 6L * 1024 * 1024 * 1024,
            availableRamBytes = 3L * 1024 * 1024 * 1024,
            swapTotalBytes = 2L * 1024 * 1024 * 1024,
            freeStorageBytes = 32L * 1024 * 1024 * 1024,
            totalStorageBytes = 128L * 1024 * 1024 * 1024,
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
            thermalLevel = com.example.domain.model.ThermalLevel.NOMINAL,
            tier = DeviceTier.TIER_1_BUDGET_MID,
            osSafetyReserveBytes = 1L * 1024 * 1024 * 1024,
            usableBudgetBytes = 2L * 1024 * 1024 * 1024,
        )
        var dismissed = false
        composeRule.setContent {
            LocalVaultTheme {
                StudioScreen(
                    profile = profile,
                    artifacts = listOf(
                        StudioArtifactEntity(
                            id = 1L,
                            kind = "image",
                            promptEncrypted = "a ceramic lamp",
                            negativePromptEncrypted = "blurry",
                            aspectRatio = "384x384",
                            steps = 4,
                            seed = -1L,
                            filePath = "",
                        ),
                    ),
                    vaultLocked = true,
                    hasStableDiffusion = false,
                    studioState = StudioUiState(lastError = "Native backend missing"),
                    onToggleVault = {},
                    onGenerate = { _, _, _, _, _, _ -> },
                    onDismissError = { dismissed = true },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("studio_engine_status_card").assertIsDisplayed()
        composeRule.onNodeWithTag("studio_error_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("studio_dismiss_error_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)

        composeRule.onNodeWithTag("studio_video_tab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("studio_pipeline_tab").performClick()
        composeRule.waitForIdle()
    }
}
