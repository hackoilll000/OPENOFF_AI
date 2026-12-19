package com.example.core.hardware

import com.example.domain.model.CompatibilityBadge
import com.example.domain.model.DeviceTier
import com.example.domain.model.HardwareProfile
import com.example.domain.model.KvCacheType
import com.example.domain.model.ModelArchEstimate
import com.example.domain.model.PowerMode
import com.example.domain.model.RamGuardrailDecision
import com.example.domain.model.ThermalLevel
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Deterministic mathematical guardrail engine enforcing zero-OOM model loading
 * across Tier 0 (<= 4 GB) through Tier 3 (10+ GB) Android devices.
 */
object RamBudgetCalculator {

    private const val MIB = 1024L * 1024L
    private const val GIB = 1024L * 1024L * 1024L
    const val WEIGHT_OVERHEAD_MULTIPLIER = 1.15

    /**
     * Classifies total physical RAM into Tier 0..3 using slightly forgiving thresholds
     * because Android kernels report ~3.6–3.9 GB for marketed "4 GB" devices, ~5.5–5.9 GB
     * for "6 GB", ~7.2–7.8 GB for "8 GB", and ~11–11.8 GB for "12 GB".
     */
    fun classifyTier(totalRamBytes: Long): DeviceTier {
        val totalGiB = totalRamBytes.toDouble() / GIB.toDouble()
        return when {
            totalGiB <= 4.3 -> DeviceTier.TIER_0_ULTRA_LOW
            totalGiB <= 6.5 -> DeviceTier.TIER_1_BUDGET_MID
            totalGiB <= 9.5 -> DeviceTier.TIER_2_UPPER_MID
            else -> DeviceTier.TIER_3_FLAGSHIP
        }
    }

    /**
     * OS_Safety_Reserve_Bytes:
     * - Tier 0 (<= 4 GB): 1.2 GiB
     * - Tier 1 (6 GB):    1.5 GiB
     * - Tier 2/3 (8 GB+): 2.0 GiB
     */
    fun computeOsSafetyReserveBytes(tier: DeviceTier): Long = when (tier) {
        DeviceTier.TIER_0_ULTRA_LOW -> (1.2 * GIB).roundToLong()
        DeviceTier.TIER_1_BUDGET_MID -> (1.5 * GIB).roundToLong()
        DeviceTier.TIER_2_UPPER_MID, DeviceTier.TIER_3_FLAGSHIP -> (2.0 * GIB).roundToLong()
    }

    /**
     * Usable_Budget = max(0, MemAvailable - OS_Safety_Reserve_Bytes)
     */
    fun computeUsableBudgetBytes(memAvailableBytes: Long, tier: DeviceTier): Long {
        val reserve = computeOsSafetyReserveBytes(tier)
        return max(0L, memAvailableBytes - reserve)
    }

    /**
     * KV_Cache_Bytes = 2 * n_layers * n_kv_heads * head_dim * n_ctx * bytes_per_kv_element
     */
    fun computeKvCacheBytes(
        nLayers: Int,
        nKvHeads: Int,
        headDim: Int,
        nCtx: Int,
        kvType: KvCacheType,
    ): Long {
        val elements = 2.0 * nLayers.toDouble() * nKvHeads.toDouble() * headDim.toDouble() * nCtx.toDouble()
        return ceil(elements * kvType.bytesPerElement).toLong()
    }

    /**
     * Compute scratch buffer scales by context window and tier:
     * base 128 MiB + proportional activation workspace for attention/prefill batches.
     */
    fun computeScratchBufferBytes(modelFileBytes: Long, nCtx: Int, tier: DeviceTier): Long {
        val base = when (tier) {
            DeviceTier.TIER_0_ULTRA_LOW -> 96L * MIB
            DeviceTier.TIER_1_BUDGET_MID -> 128L * MIB
            DeviceTier.TIER_2_UPPER_MID -> 192L * MIB
            DeviceTier.TIER_3_FLAGSHIP -> 256L * MIB
        }
        val ctxTerm = (nCtx.toLong() / 1024L) * 24L * MIB
        val weightTerm = (modelFileBytes * 0.03).roundToLong().coerceAtMost(256L * MIB)
        return base + ctxTerm + weightTerm
    }

    /**
     * Required_RAM = (Model_File_Size * 1.15) + KV_Cache_Bytes + Compute_Scratch_Buffer
     */
    fun computeRequiredRamBytes(
        modelFileBytes: Long,
        arch: ModelArchEstimate,
        nCtx: Int,
        kvType: KvCacheType,
        tier: DeviceTier,
    ): Triple<Long, Long, Long> {
        val weightsWithOverhead = ceil(modelFileBytes.toDouble() * WEIGHT_OVERHEAD_MULTIPLIER).toLong()
        val kvBytes = computeKvCacheBytes(arch.nLayers, arch.nKvHeads, arch.headDim, nCtx, kvType)
        val scratchBytes = computeScratchBufferBytes(modelFileBytes, nCtx, tier)
        return Triple(weightsWithOverhead + kvBytes + scratchBytes, kvBytes, scratchBytes)
    }

    /**
     * When `mmap` is enabled, the Linux/Android kernel maps the GGUF/TFLite/ONNX file pages lazily
     * instead of copying 100% of weights into anonymous heap. Typical active RSS working set sits
     * around ~38%–45% of weights plus active KV cache & scratch buffers.
     */
    const val MMAP_ACTIVE_WORKING_SET_RATIO = 0.42

    /**
     * Computes Android zRAM/swap headroom bonus (bounded at 45% of reported swapTotal and
     * capped at 1.5 GiB so swap thrashing never tricks the estimator into runaway allocations).
     */
    fun computeZramCreditBytes(swapTotalBytes: Long, tier: DeviceTier): Long {
        if (swapTotalBytes <= 0L) return 0L
        val maxCap = when (tier) {
            DeviceTier.TIER_0_ULTRA_LOW -> 768L * MIB
            DeviceTier.TIER_1_BUDGET_MID -> 1280L * MIB
            DeviceTier.TIER_2_UPPER_MID, DeviceTier.TIER_3_FLAGSHIP -> 1536L * MIB
        }
        return (swapTotalBytes * 0.45).roundToLong().coerceAtMost(maxCap)
    }

    /**
     * Effective memory budget combining free RAM minus OS reserve plus bounded zRAM credit.
     */
    fun computeEffectiveAvailableWithZram(
        memAvailableBytes: Long,
        swapTotalBytes: Long,
        tier: DeviceTier,
    ): Long {
        val baseUsable = computeUsableBudgetBytes(memAvailableBytes, tier)
        return baseUsable + computeZramCreditBytes(swapTotalBytes, tier)
    }

    /**
     * Computes resident RAM requirements factoring in `useMmap` when requested.
     * Returns Triple(totalResidentBytes, kvBytes, scratchBytes).
     */
    fun computeRequiredRamBytesMmap(
        modelFileBytes: Long,
        arch: ModelArchEstimate,
        nCtx: Int,
        kvType: KvCacheType,
        tier: DeviceTier,
        useMmap: Boolean,
    ): Triple<Long, Long, Long> {
        val ratio = if (useMmap) MMAP_ACTIVE_WORKING_SET_RATIO else WEIGHT_OVERHEAD_MULTIPLIER
        val weightResident = ceil(modelFileBytes.toDouble() * ratio).toLong()
        val kvBytes = computeKvCacheBytes(arch.nLayers, arch.nKvHeads, arch.headDim, nCtx, kvType)
        val scratchBytes = computeScratchBufferBytes(modelFileBytes, nCtx, tier)
        return Triple(weightResident + kvBytes + scratchBytes, kvBytes, scratchBytes)
    }

    /**
     * Policy-aware guardrail evaluator factoring in `mmap` page residency, Android `zRAM`/swap,
     * and the persistent `disableGuardrail` override toggle.
     */
    fun evaluateWithPolicy(
        modelFileBytes: Long,
        availableRamBytes: Long,
        swapTotalBytes: Long,
        tier: DeviceTier,
        requestedCtx: Int = defaultCtxForTier(tier),
        requestedKvType: KvCacheType = defaultKvForTier(tier),
        arch: ModelArchEstimate = estimateArchitectureFromSize(modelFileBytes),
        requestedGpuOffload: Boolean = tier == DeviceTier.TIER_3_FLAGSHIP,
        useMmap: Boolean = true,
        disableGuardrail: Boolean = false,
    ): RamGuardrailDecision {
        val zramCredit = computeZramCreditBytes(swapTotalBytes, tier)
        val effectiveBudget = computeEffectiveAvailableWithZram(availableRamBytes, swapTotalBytes, tier)
        val (residentWithMmap, kv, scratch) = computeRequiredRamBytesMmap(
            modelFileBytes = modelFileBytes,
            arch = arch,
            nCtx = requestedCtx,
            kvType = requestedKvType,
            tier = tier,
            useMmap = useMmap,
        )

        if (disableGuardrail) {
            return RamGuardrailDecision(
                badge = if (residentWithMmap <= effectiveBudget) CompatibilityBadge.USABLE_SLOWER else CompatibilityBadge.HIGH_RAM_RISK,
                canLoad = true,
                requiredRamBytes = residentWithMmap,
                kvCacheBytes = kv,
                scratchBufferBytes = scratch,
                adjustedCtx = requestedCtx,
                adjustedKvType = requestedKvType,
                disableGpuOffload = !requestedGpuOffload,
                autoAdjusted = false,
                explanation = "RAM Guardrail disabled by user override. mmap resident ~${formatBytes(residentWithMmap)} (zRAM +${formatBytes(zramCredit)}).",
                recommendedAlternative = null,
                usedMmap = useMmap,
                mmapResidentBytes = residentWithMmap,
                effectiveZramCreditBytes = zramCredit,
                bypassedByPolicy = true,
            )
        }

        // Fast-path: fits cleanly using mmap + zRAM
        if (effectiveBudget > 0L && residentWithMmap <= (effectiveBudget * 0.85).toLong()) {
            return RamGuardrailDecision(
                badge = CompatibilityBadge.OPTIMAL,
                canLoad = true,
                requiredRamBytes = residentWithMmap,
                kvCacheBytes = kv,
                scratchBufferBytes = scratch,
                adjustedCtx = requestedCtx,
                adjustedKvType = requestedKvType,
                disableGpuOffload = !requestedGpuOffload,
                autoAdjusted = false,
                explanation = "Fits cleanly with mmap (~${formatBytes(residentWithMmap)} active RSS) + ${formatBytes(zramCredit)} zRAM.",
                recommendedAlternative = null,
                usedMmap = useMmap,
                mmapResidentBytes = residentWithMmap,
                effectiveZramCreditBytes = zramCredit,
            )
        }

        // Auto-step context/KV ladder with mmap + zRAM
        val ctxSteps = listOf(requestedCtx, 4096, 2048, 1024).filter { it <= requestedCtx }.distinct().sortedDescending()
        val kvSteps = listOf(requestedKvType, KvCacheType.Q8_0, KvCacheType.Q4_0).distinctBy { it.ordinalCode }
        for (kvCandidate in kvSteps) {
            for (ctxCandidate in ctxSteps) {
                val (req, candKv, candScratch) = computeRequiredRamBytesMmap(
                    modelFileBytes, arch, ctxCandidate, kvCandidate, tier, useMmap,
                )
                if (effectiveBudget > 0L && req <= effectiveBudget) {
                    val didAdjust = ctxCandidate != requestedCtx || kvCandidate != requestedKvType
                    return RamGuardrailDecision(
                        badge = if (req <= (effectiveBudget * 0.90).toLong()) {
                            CompatibilityBadge.USABLE_SLOWER
                        } else {
                            CompatibilityBadge.HIGH_RAM_RISK
                        },
                        canLoad = true,
                        requiredRamBytes = req,
                        kvCacheBytes = candKv,
                        scratchBufferBytes = candScratch,
                        adjustedCtx = ctxCandidate,
                        adjustedKvType = kvCandidate,
                        disableGpuOffload = requestedGpuOffload && req > (effectiveBudget * 0.82).toLong(),
                        autoAdjusted = didAdjust,
                        explanation = "mmap active (~${formatBytes(req)} RSS, zRAM +${formatBytes(zramCredit)}). ${if (didAdjust) "Auto-tuned ctx=$ctxCandidate KV=${kvCandidate.label}." else ""}",
                        recommendedAlternative = null,
                        usedMmap = useMmap,
                        mmapResidentBytes = req,
                        effectiveZramCreditBytes = zramCredit,
                    )
                }
            }
        }

        // Exceeds safe budget even with mmap + zRAM -> show warning with Load Anyway option
        val (minReq, minKv, minScratch) = computeRequiredRamBytesMmap(
            modelFileBytes, arch, 1024, KvCacheType.Q4_0, tier, useMmap,
        )
        val withinRiskBand = effectiveBudget > 0L && minReq <= (effectiveBudget * 1.15).toLong()
        val recommendation = when (tier) {
            DeviceTier.TIER_0_ULTRA_LOW -> "Use a 0.5B–1.5B model or tap Load Anyway (Risk Crash)."
            DeviceTier.TIER_1_BUDGET_MID -> "Use a 1.5B–4B model in Q4_K_M/IQ4_XS, or tap Load Anyway with mmap."
            DeviceTier.TIER_2_UPPER_MID -> "Use Q4_K_M / IQ3_M quant or tap Load Anyway."
            DeviceTier.TIER_3_FLAGSHIP -> "Close background apps or tap Load Anyway."
        }
        return RamGuardrailDecision(
            badge = if (withinRiskBand) CompatibilityBadge.HIGH_RAM_RISK else CompatibilityBadge.UNSUPPORTED,
            canLoad = withinRiskBand,
            requiredRamBytes = minReq,
            kvCacheBytes = minKv,
            scratchBufferBytes = minScratch,
            adjustedCtx = 1024,
            adjustedKvType = KvCacheType.Q4_0,
            disableGpuOffload = true,
            autoAdjusted = true,
            explanation = "Estimated mmap working set is ${formatBytes(minReq)} (vs ${formatBytes(effectiveBudget)} free RAM + zRAM). You can Cancel or Load Anyway (Risk Crash).",
            recommendedAlternative = recommendation,
            usedMmap = useMmap,
            mmapResidentBytes = minReq,
            effectiveZramCreditBytes = zramCredit,
        )
    }

    /**
     * Evaluates compatibility and auto-steps down context length, KV precision, and GPU
     * offloading if the requested config exceeds Usable_Budget.
     */
    fun evaluate(
        modelFileBytes: Long,
        usableBudgetBytes: Long,
        tier: DeviceTier,
        requestedCtx: Int = defaultCtxForTier(tier),
        requestedKvType: KvCacheType = defaultKvForTier(tier),
        arch: ModelArchEstimate = estimateArchitectureFromSize(modelFileBytes),
        requestedGpuOffload: Boolean = tier == DeviceTier.TIER_3_FLAGSHIP,
    ): RamGuardrailDecision {
        val safeBudget = max(0L, usableBudgetBytes)
        val initial = computeRequiredRamBytes(modelFileBytes, arch, requestedCtx, requestedKvType, tier)

        if (safeBudget > 0L && initial.first <= (safeBudget * 0.80).toLong()) {
            return RamGuardrailDecision(
                badge = CompatibilityBadge.OPTIMAL,
                canLoad = true,
                requiredRamBytes = initial.first,
                kvCacheBytes = initial.second,
                scratchBufferBytes = initial.third,
                adjustedCtx = requestedCtx,
                adjustedKvType = requestedKvType,
                disableGpuOffload = !requestedGpuOffload,
                autoAdjusted = false,
                explanation = "Fits comfortably with >=20% RAM headroom.",
                recommendedAlternative = null,
            )
        }

        if (safeBudget > 0L && initial.first <= safeBudget) {
            return RamGuardrailDecision(
                badge = CompatibilityBadge.USABLE_SLOWER,
                canLoad = true,
                requiredRamBytes = initial.first,
                kvCacheBytes = initial.second,
                scratchBufferBytes = initial.third,
                adjustedCtx = requestedCtx,
                adjustedKvType = requestedKvType,
                disableGpuOffload = !requestedGpuOffload,
                autoAdjusted = false,
                explanation = "Fits inside usable RAM budget with tight headroom.",
                recommendedAlternative = null,
            )
        }

        // Auto-adjustment ladder: step down n_ctx (4096 -> 2048 -> 1024), switch KV to q4_0, disable GPU offload.
        val ctxSteps = listOf(requestedCtx, 4096, 2048, 1024)
            .filter { it <= requestedCtx }
            .distinct()
            .sortedDescending()
        val kvSteps = listOf(requestedKvType, KvCacheType.Q8_0, KvCacheType.Q4_0)
            .distinctBy { it.ordinalCode }
            .sortedBy { it.bytesPerElement }
            .reversed()

        for (kv in kvSteps) {
            for (ctx in ctxSteps) {
                val candidate = computeRequiredRamBytes(modelFileBytes, arch, ctx, kv, tier)
                if (safeBudget > 0L && candidate.first <= safeBudget) {
                    val didAdjust = ctx != requestedCtx || kv != requestedKvType || requestedGpuOffload
                    return RamGuardrailDecision(
                        badge = if (candidate.first <= (safeBudget * 0.90).toLong()) {
                            CompatibilityBadge.USABLE_SLOWER
                        } else {
                            CompatibilityBadge.HIGH_RAM_RISK
                        },
                        canLoad = true,
                        requiredRamBytes = candidate.first,
                        kvCacheBytes = candidate.second,
                        scratchBufferBytes = candidate.third,
                        adjustedCtx = ctx,
                        adjustedKvType = kv,
                        disableGpuOffload = true,
                        autoAdjusted = didAdjust,
                        explanation = "Auto-tuned context to $ctx and KV cache to ${kv.label} (CPU-only) to fit RAM budget.",
                        recommendedAlternative = null,
                    )
                }
            }
        }

        // Still exceeds safe budget: check if within 1.15x (risky) vs clearly unsupported.
        val minConfig = computeRequiredRamBytes(modelFileBytes, arch, 1024, KvCacheType.Q4_0, tier)
        val withinRiskBand = safeBudget > 0L && minConfig.first <= (safeBudget * 1.12).toLong()
        val recommendation = when (tier) {
            DeviceTier.TIER_0_ULTRA_LOW -> "Use a 0.5B–1.5B model in IQ3_XS or Q4_K_M quantization."
            DeviceTier.TIER_1_BUDGET_MID -> "Use a 1.5B–3B model in IQ4_XS or Q4_K_M quantization."
            DeviceTier.TIER_2_UPPER_MID -> "Use a 3B–7B model in IQ3_M or Q4_K_M quantization."
            DeviceTier.TIER_3_FLAGSHIP -> "Use a smaller quantization (IQ3_M / Q4_K_M) or close background apps."
        }

        return RamGuardrailDecision(
            badge = if (withinRiskBand) CompatibilityBadge.HIGH_RAM_RISK else CompatibilityBadge.UNSUPPORTED,
            canLoad = withinRiskBand,
            requiredRamBytes = minConfig.first,
            kvCacheBytes = minConfig.second,
            scratchBufferBytes = minConfig.third,
            adjustedCtx = 1024,
            adjustedKvType = KvCacheType.Q4_0,
            disableGpuOffload = true,
            autoAdjusted = true,
            explanation = if (withinRiskBand) {
                "Exceeds safe budget even at n_ctx=1024 / Q4_0; may stutter or trigger Android LMKD."
            } else {
                "Requires ${formatBytes(minConfig.first)}, exceeding usable RAM budget (${formatBytes(safeBudget)})."
            },
            recommendedAlternative = recommendation,
        )
    }

    fun defaultCtxForTier(tier: DeviceTier): Int = when (tier) {
        DeviceTier.TIER_0_ULTRA_LOW -> 1024
        DeviceTier.TIER_1_BUDGET_MID -> 2048
        DeviceTier.TIER_2_UPPER_MID -> 4096
        DeviceTier.TIER_3_FLAGSHIP -> 4096
    }

    fun defaultKvForTier(tier: DeviceTier): KvCacheType = when (tier) {
        DeviceTier.TIER_0_ULTRA_LOW -> KvCacheType.Q4_0
        DeviceTier.TIER_1_BUDGET_MID -> KvCacheType.Q8_0
        DeviceTier.TIER_2_UPPER_MID, DeviceTier.TIER_3_FLAGSHIP -> KvCacheType.Q8_0
    }

    /**
     * Heuristic architecture sizing when remote GGUF header metadata is not yet fetched.
     */
    fun estimateArchitectureFromSize(fileSizeBytes: Long): ModelArchEstimate {
        val gb = fileSizeBytes.toDouble() / GIB.toDouble()
        return when {
            gb < 0.8 -> ModelArchEstimate(nLayers = 22, nKvHeads = 2, headDim = 64)
            gb < 1.6 -> ModelArchEstimate(nLayers = 28, nKvHeads = 2, headDim = 128)
            gb < 3.0 -> ModelArchEstimate(nLayers = 28, nKvHeads = 4, headDim = 128)
            gb < 5.5 -> ModelArchEstimate(nLayers = 32, nKvHeads = 8, headDim = 128)
            else -> ModelArchEstimate(nLayers = 40, nKvHeads = 8, headDim = 128)
        }
    }

    /**
     * big.LITTLE Thread Policy:
     * - Decode uses P-cores only (avoids E-core memory-bandwidth contention).
     * - Prefill uses P-cores + E-cores.
     * - Thermal throttle smoothly steps down threads.
     */
    fun computeThreadPolicy(
        profile: HardwareProfile,
        powerMode: PowerMode,
    ): Pair<Int, Int> {
        val baseDecode = max(1, profile.perfCores)
        val basePrefill = max(baseDecode, profile.logicalCores)
        val thermalFactor = when (profile.thermalLevel) {
            ThermalLevel.NOMINAL -> 1.0f
            ThermalLevel.MODERATE -> 0.75f
            ThermalLevel.SEVERE -> 0.5f
            ThermalLevel.CRITICAL -> 0.25f
        }
        val combined = powerMode.threadFactor * thermalFactor
        val decodeThreads = max(1, (baseDecode * combined).toInt())
        val prefillThreads = max(decodeThreads, (basePrefill * combined).toInt())
        return decodeThreads to prefillThreads
    }

    fun formatBytes(bytes: Long): String {
        val gb = bytes / GIB.toDouble()
        if (gb >= 1.0) return String.format(java.util.Locale.US, "%.2f GB", gb)
        val mb = bytes / MIB.toDouble()
        return String.format(java.util.Locale.US, "%.0f MB", mb)
    }
}
