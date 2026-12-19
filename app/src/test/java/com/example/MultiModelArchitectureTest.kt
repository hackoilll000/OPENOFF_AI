package com.example

import com.example.core.engines.ModelSlotRouter
import com.example.core.engines.MultiModelCoordinator
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.DeviceTier
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.GgufModelRole
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModelSlot
import com.example.domain.model.MultiModelSlotSnapshot
import com.example.domain.model.SecondaryLoadAction
import com.example.domain.model.SlotRuntimeState
import com.example.domain.model.ThermalLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MultiModelArchitectureTest {

    private val mib = 1024L * 1024L
    private val gib = 1024L * 1024L * 1024L

    private fun entity(
        id: String,
        fileName: String,
        repoId: String = "test/repo",
        sizeBytes: Long = 64L * mib,
        architecture: String = "qwen2",
        modality: String = "LLM",
        modelRole: String = GgufModelRole.TEXT_LLM.key,
    ) = InstalledModelEntity(
        id = id,
        repoId = repoId,
        displayName = fileName.substringBeforeLast('.'),
        fileName = fileName,
        localPath = "/data/user/0/com.example/files/models/$fileName",
        sizeBytes = sizeBytes,
        quantLabel = fileName.substringAfterLast('.', "GGUF").uppercase(),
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

    private fun simulated6GbPhone(availableRamBytes: Long): HardwareProfile = HardwareProfile(
        totalRamBytes = 6L * gib,
        availableRamBytes = availableRamBytes,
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
        hasVulkan = true,
        vulkanVersion = "Vulkan 1.1",
        thermalLevel = ThermalLevel.NOMINAL,
        tier = DeviceTier.TIER_1_BUDGET_MID,
        osSafetyReserveBytes = 750L * mib,
        usableBudgetBytes = (availableRamBytes - 750L * mib).coerceAtLeast(0L),
    )

    @Test
    fun `smart slot router separates Piper ONNX, Whisper STT, mmproj Vision, and Text LLM`() {
        val piperOnnx = entity(
            id = "tts1",
            fileName = "en_US-lessac-medium.onnx",
            repoId = "rhasspy/piper-voices",
            sizeBytes = 63L * mib,
            architecture = "onnx",
            modality = "Audio",
            modelRole = GgufModelRole.AUDIO_TTS.key,
        )
        val ttsRoute = ModelSlotRouter.classify(piperOnnx)
        assertEquals(ModelSlot.VOICE_TTS, ttsRoute.targetSlot)
        assertTrue(ttsRoute.canKeepChatLlmActive)
        assertTrue(ttsRoute.autoRerouted)
        assertTrue(ttsRoute.diagnosticMessage.contains("Voice (TTS)", ignoreCase = true))

        val whisperBin = entity(
            id = "stt1",
            fileName = "ggml-tiny.bin",
            repoId = "ggerganov/whisper.cpp",
            sizeBytes = 75L * mib,
            architecture = "whisper",
            modality = "Audio",
            modelRole = GgufModelRole.AUDIO_TTS.key,
        )
        val sttRoute = ModelSlotRouter.classify(whisperBin)
        assertEquals(ModelSlot.SPEECH_STT, sttRoute.targetSlot)
        assertTrue(sttRoute.canKeepChatLlmActive)
        assertTrue(sttRoute.autoRerouted)

        val mmproj = entity(
            id = "vis1",
            fileName = "mmproj-Qwen2-VL-2B-f16.gguf",
            repoId = "ggml-org/Qwen2-VL-2B-Instruct-GGUF",
            sizeBytes = 580L * mib,
            architecture = "clip",
            modality = "Vision",
            modelRole = GgufModelRole.VISION_PROJECTOR.key,
        )
        val visRoute = ModelSlotRouter.classify(mmproj)
        assertEquals(ModelSlot.VISION, visRoute.targetSlot)
        assertTrue(visRoute.canKeepChatLlmActive)
        assertTrue(visRoute.autoRerouted)

        val chatLlm = entity(
            id = "llm1",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            repoId = "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            sizeBytes = 1050L * mib,
            architecture = "qwen2",
            modality = "LLM",
            modelRole = GgufModelRole.TEXT_LLM.key,
        )
        val llmRoute = ModelSlotRouter.classify(chatLlm)
        assertEquals(ModelSlot.CHAT_LLM, llmRoute.targetSlot)
        assertFalse(llmRoute.autoRerouted)

        val rawOnnxRoute = ModelSlotRouter.classifyFilePath(File("kokoro-v0_19.onnx"))
        assertEquals(ModelSlot.VOICE_TTS, rawOnnxRoute.targetSlot)
        assertTrue(rawOnnxRoute.diagnosticMessage.contains("ONNX", ignoreCase = true))
    }

    @Test
    fun `split shard is blocked cleanly with slot router diagnostic`() {
        val split = entity(
            id = "split1",
            fileName = "qwen2.5-7b-00001-of-00002.gguf",
            modelRole = GgufModelRole.SPLIT_SHARD.key,
        )
        val route = ModelSlotRouter.classify(split)
        assertFalse(route.isCompatibleWithAssignedEngine)
        assertTrue(route.diagnosticTitle.contains("Split", ignoreCase = true))
    }

    @Test
    fun `6GB coordinator allows concurrent TTS alongside active Chat LLM when headroom suffices`() {
        // 1450 MiB available - 750 MiB OS reserve = 700 MiB freeAfterReserve.
        // 150 MiB ONNX session leaves 550 MiB >= 280 MiB 6GB safety cushion.
        val profile = simulated6GbPhone(availableRamBytes = 1450L * mib)
        val snapshot = MultiModelSlotSnapshot(
            chatSlot = SlotRuntimeState(
                slot = ModelSlot.CHAT_LLM,
                assignedModelId = "llm1",
                assignedModelName = "Qwen2.5-1.5B",
                engineLabel = "llama.cpp",
                residency = EngineResidencyState.ACTIVE_IN_RAM,
                estimatedRamBytes = 1400L * mib,
            ),
        )
        val decision = MultiModelCoordinator.evaluateSecondaryLoad(
            targetSlot = ModelSlot.VOICE_TTS,
            targetModelBytes = 150L * mib,
            profile = profile,
            snapshot = snapshot,
        )
        assertEquals(SecondaryLoadAction.ALLOW_CONCURRENT, decision.action)
    }

    @Test
    fun `6GB coordinator evicts idle STT before loading TTS to keep Chat LLM safe`() {
        // 900 MiB available - 750 MiB OS reserve = 150 MiB freeAfterReserve.
        // Requesting 120 MiB TTS leaves only 30 MiB (< 280 MiB cushion),
        // but evicting idle 280 MiB STT brings headroom up to 310 MiB >= 280 MiB cushion!
        val profile = simulated6GbPhone(availableRamBytes = 900L * mib)
        val snapshot = MultiModelSlotSnapshot(
            chatSlot = SlotRuntimeState(
                slot = ModelSlot.CHAT_LLM,
                assignedModelId = "llm1",
                assignedModelName = "Qwen2.5-3B",
                engineLabel = "llama.cpp",
                residency = EngineResidencyState.ACTIVE_IN_RAM,
                estimatedRamBytes = 2200L * mib,
            ),
            sttSlot = SlotRuntimeState(
                slot = ModelSlot.SPEECH_STT,
                assignedModelId = "stt1",
                assignedModelName = "Whisper-Small",
                engineLabel = "Whisper Audio Engine",
                residency = EngineResidencyState.ACTIVE_IN_RAM,
                estimatedRamBytes = 280L * mib,
            ),
        )
        val decision = MultiModelCoordinator.evaluateSecondaryLoad(
            targetSlot = ModelSlot.VOICE_TTS,
            targetModelBytes = 120L * mib,
            profile = profile,
            snapshot = snapshot,
        )
        assertEquals(SecondaryLoadAction.UNLOAD_OTHER_SECONDARY_THEN_LOAD, decision.action)
        assertEquals(listOf(ModelSlot.SPEECH_STT), decision.slotsToUnloadFirst)
    }

    @Test
    fun `6GB coordinator switches to low-RAM fallback instead of crashing OOM when memory is tight`() {
        val profile = simulated6GbPhone(availableRamBytes = 820L * mib) // 70 MiB free after OS reserve
        val snapshot = MultiModelSlotSnapshot(
            chatSlot = SlotRuntimeState(
                slot = ModelSlot.CHAT_LLM,
                assignedModelId = "llm1",
                assignedModelName = "Llama-3.2-3B",
                engineLabel = "llama.cpp",
                residency = EngineResidencyState.ACTIVE_IN_RAM,
                estimatedRamBytes = 2600L * mib,
            ),
        )
        val decision = MultiModelCoordinator.evaluateSecondaryLoad(
            targetSlot = ModelSlot.VOICE_TTS,
            targetModelBytes = 150L * mib,
            profile = profile,
            snapshot = snapshot,
        )
        assertEquals(SecondaryLoadAction.USE_LOW_RAM_FALLBACK, decision.action)
    }

    @Test
    fun `loading heavy Chat LLM on 6GB device auto-evicts active secondary TTS and STT slots`() {
        val profile = simulated6GbPhone(availableRamBytes = 2500L * mib)
        val snapshot = MultiModelSlotSnapshot(
            ttsSlot = SlotRuntimeState(
                slot = ModelSlot.VOICE_TTS,
                assignedModelId = "tts1",
                residency = EngineResidencyState.ACTIVE_IN_RAM,
                estimatedRamBytes = 160L * mib,
            ),
            sttSlot = SlotRuntimeState(
                slot = ModelSlot.SPEECH_STT,
                assignedModelId = "stt1",
                residency = EngineResidencyState.ACTIVE_IN_RAM,
                estimatedRamBytes = 200L * mib,
            ),
        )
        val toEvict = MultiModelCoordinator.secondarySlotsToEvictBeforeLlmLoad(
            llmRequiredRamBytes = 1800L * mib,
            profile = profile,
            snapshot = snapshot,
        )
        assertEquals(listOf(ModelSlot.VOICE_TTS, ModelSlot.SPEECH_STT), toEvict)
    }
}
