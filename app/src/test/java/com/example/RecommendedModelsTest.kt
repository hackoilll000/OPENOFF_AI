package com.example

import com.example.data.hub.HubModelFile
import com.example.data.hub.ModelCategory
import com.example.data.hub.RecommendedModels
import com.example.domain.model.DeviceTier
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ThermalLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecommendedModelsTest {

    private fun profile(totalMb: Long, freeMb: Long, tier: DeviceTier) = HardwareProfile(
        totalRamBytes = totalMb * 1024L * 1024L,
        availableRamBytes = freeMb * 1024L * 1024L,
        swapTotalBytes = 0L,
        freeStorageBytes = 20L * 1024L * 1024L * 1024L,
        totalStorageBytes = 64L * 1024L * 1024L * 1024L,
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
        tier = tier,
        osSafetyReserveBytes = 1200L * 1024L * 1024L,
        usableBudgetBytes = (freeMb * 0.60).toLong() * 1024L * 1024L,
    )

    @Test
    fun `pickForDevice recommends Qwen2_5 0_5B as best fit for 4GB phone with 1045MB free`() {
        val (picks, best) = RecommendedModels.pickForDevice(profile(3587, 1045, DeviceTier.TIER_0_ULTRA_LOW))
        assertEquals("qwen2.5-0.5b-instruct-q4_k_m.gguf", best)
        assertTrue(picks.any { it.file.fileName == "SmolLM2-135M-Instruct-Q4_K_M.gguf" })
        assertTrue(picks.any { it.file.fileName == "Llama-3.2-1B-Instruct-Q4_K_M.gguf" })
        assertTrue(picks.all { it.file.downloadUrl.startsWith("https://huggingface.co/") && it.file.sizeBytes > 0L })
    }

    @Test
    fun `pickForDevice upgrades best fit on 8GB phone with 4GB free`() {
        val (_, best) = RecommendedModels.pickForDevice(profile(7800, 4000, DeviceTier.TIER_2_UPPER_MID))
        assertEquals("qwen2.5-3b-instruct-q4_k_m.gguf", best)
    }

    @Test
    fun `pickDefaultShowcase returns exactly one optimized pick for every category`() {
        val showcase = RecommendedModels.pickDefaultShowcase(profile(6000, 2600, DeviceTier.TIER_1_BUDGET_MID))
        assertEquals(RecommendedModels.orderedCategories.size, showcase.size)
        assertEquals(
            RecommendedModels.orderedCategories.toSet(),
            showcase.map { it.category }.toSet(),
        )
        assertTrue(showcase.all { it.preset.file.repoId.isNotBlank() && it.preset.file.sizeBytes > 0L })
    }

    @Test
    fun `image and video recommendations are strictly separate`() {
        val dev = profile(8000, 4500, DeviceTier.TIER_2_UPPER_MID)
        val imageIds = RecommendedModels.pickForCategory(ModelCategory.IMAGE, dev).items
            .map { "${it.file.repoId}::${it.file.fileName}" }.toSet()
        val videoIds = RecommendedModels.pickForCategory(ModelCategory.VIDEO, dev).items
            .map { "${it.file.repoId}::${it.file.fileName}" }.toSet()
        assertTrue(imageIds.isNotEmpty() && videoIds.isNotEmpty())
        assertTrue(imageIds.intersect(videoIds).isEmpty())
    }

    @Test
    fun `pickForCategory scales bestFit across 4GB 6GB and 12GB phones`() {
        val low = RecommendedModels.pickForCategory(ModelCategory.IMAGE, profile(4000, 1200, DeviceTier.TIER_0_ULTRA_LOW))
        val mid = RecommendedModels.pickForCategory(ModelCategory.IMAGE, profile(6000, 2600, DeviceTier.TIER_1_BUDGET_MID))
        val high = RecommendedModels.pickForCategory(ModelCategory.IMAGE, profile(12000, 7000, DeviceTier.TIER_3_FLAGSHIP))
        assertTrue(low.bestFit.minFreeRamMb <= mid.bestFit.minFreeRamMb)
        assertTrue(mid.bestFit.minFreeRamMb <= high.bestFit.minFreeRamMb)
        assertEquals("sdxl-turbo-Q4_0.gguf", high.bestFit.file.fileName)
    }

    @Test
    fun `selectBestFileForPreset prefers exact match and skips mmproj and split shards`() {
        val preset = RecommendedModels.allCategoryPresets.first { it.category == ModelCategory.VISION }
        val files = listOf(
            HubModelFile(
                repoId = preset.file.repoId,
                path = "mmproj-model-f16.gguf",
                fileName = "mmproj-model-f16.gguf",
                sizeBytes = 200_000_000L,
                sha256Oid = null,
                quantLabel = "F16",
                downloadUrl = "https://huggingface.co/test/mmproj.gguf",
            ),
            HubModelFile(
                repoId = preset.file.repoId,
                path = "model-00001-of-00002.gguf",
                fileName = "model-00001-of-00002.gguf",
                sizeBytes = 500_000_000L,
                sha256Oid = null,
                quantLabel = "Q4_K_M",
                downloadUrl = "https://huggingface.co/test/split1.gguf",
            ),
            HubModelFile(
                repoId = preset.file.repoId,
                path = "SmolVLM-500M-Instruct-Q4_K_M.gguf",
                fileName = "SmolVLM-500M-Instruct-Q4_K_M.gguf",
                sizeBytes = 520_000_000L,
                sha256Oid = null,
                quantLabel = "Q4_K_M",
                downloadUrl = "https://huggingface.co/test/smolvlm-q4km.gguf",
            ),
        )
        val picked = RecommendedModels.selectBestFileForPreset(files, preset)
        assertEquals("SmolVLM-500M-Instruct-Q4_K_M.gguf", picked?.fileName)
    }

    @Test
    fun `selectBestFileForPreset matches exact target filename over alternatives`() {
        val preset = RecommendedModels.catalog.first { it.file.fileName == "qwen2.5-0.5b-instruct-q4_k_m.gguf" }
        val files = listOf(
            HubModelFile(
                repoId = preset.file.repoId,
                path = "qwen2.5-0.5b-instruct-q8_0.gguf",
                fileName = "qwen2.5-0.5b-instruct-q8_0.gguf",
                sizeBytes = 670_000_000L,
                sha256Oid = null,
                quantLabel = "Q8_0",
                downloadUrl = "https://huggingface.co/test/q8.gguf",
            ),
            preset.file,
        )
        assertEquals(preset.file.fileName, RecommendedModels.selectBestFileForPreset(files, preset)?.fileName)
    }
}
