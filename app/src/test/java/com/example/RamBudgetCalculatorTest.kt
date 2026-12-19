package com.example

import com.example.core.hardware.RamBudgetCalculator
import com.example.domain.model.CompatibilityBadge
import com.example.domain.model.DeviceTier
import com.example.domain.model.KvCacheType
import com.example.domain.model.ModelArchEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RamBudgetCalculatorTest {

    private val gib = 1024L * 1024L * 1024L

    @Test
    fun `classifyTier maps real kernel RAM accurately across Tier 0 to Tier 3`() {
        assertEquals(DeviceTier.TIER_0_ULTRA_LOW, RamBudgetCalculator.classifyTier((3.8 * gib).toLong()))
        assertEquals(DeviceTier.TIER_1_BUDGET_MID, RamBudgetCalculator.classifyTier((5.7 * gib).toLong()))
        assertEquals(DeviceTier.TIER_2_UPPER_MID, RamBudgetCalculator.classifyTier((7.6 * gib).toLong()))
        assertEquals(DeviceTier.TIER_3_FLAGSHIP, RamBudgetCalculator.classifyTier((11.5 * gib).toLong()))
    }

    @Test
    fun `safety reserve matches specification for each tier`() {
        assertEquals(kotlin.math.round(1.2 * gib).toLong(), RamBudgetCalculator.computeOsSafetyReserveBytes(DeviceTier.TIER_0_ULTRA_LOW))
        assertEquals(kotlin.math.round(1.5 * gib).toLong(), RamBudgetCalculator.computeOsSafetyReserveBytes(DeviceTier.TIER_1_BUDGET_MID))
        assertEquals(kotlin.math.round(2.0 * gib).toLong(), RamBudgetCalculator.computeOsSafetyReserveBytes(DeviceTier.TIER_2_UPPER_MID))
        assertEquals(kotlin.math.round(2.0 * gib).toLong(), RamBudgetCalculator.computeOsSafetyReserveBytes(DeviceTier.TIER_3_FLAGSHIP))
    }

    @Test
    fun `kv cache formula scales linearly with context and precision`() {
        val f16 = RamBudgetCalculator.computeKvCacheBytes(28, 4, 128, 2048, KvCacheType.F16)
        val q8 = RamBudgetCalculator.computeKvCacheBytes(28, 4, 128, 2048, KvCacheType.Q8_0)
        val q4 = RamBudgetCalculator.computeKvCacheBytes(28, 4, 128, 2048, KvCacheType.Q4_0)
        assertTrue(f16 > q8 && q8 > q4)
        // Exact F16 check: 2 * 28 * 4 * 128 * 2048 * 2 bytes = 117,440,512
        assertEquals(117_440_512L, f16)
    }

    @Test
    fun `auto adjustment steps down context and KV cache to fit tight RAM`() {
        val decision = RamBudgetCalculator.evaluate(
            modelFileBytes = (2.2 * gib).toLong(),
            usableBudgetBytes = (2.85 * gib).toLong(),
            tier = DeviceTier.TIER_1_BUDGET_MID,
            requestedCtx = 4096,
            requestedKvType = KvCacheType.F16,
            arch = ModelArchEstimate(nLayers = 32, nKvHeads = 8, headDim = 128),
            requestedGpuOffload = true,
        )
        assertTrue(decision.canLoad)
        assertTrue(decision.autoAdjusted)
        assertTrue(decision.disableGpuOffload)
        assertTrue(decision.adjustedCtx <= 4096)
    }

    @Test
    fun `oversized model on Tier 0 is blocked with recommendation`() {
        val decision = RamBudgetCalculator.evaluate(
            modelFileBytes = (5.0 * gib).toLong(),
            usableBudgetBytes = (1.6 * gib).toLong(),
            tier = DeviceTier.TIER_0_ULTRA_LOW,
        )
        assertFalse(decision.canLoad)
        assertEquals(CompatibilityBadge.UNSUPPORTED, decision.badge)
        assertTrue(!decision.recommendedAlternative.isNullOrBlank())
    }
}
