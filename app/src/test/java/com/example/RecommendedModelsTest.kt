package com.example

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
}
