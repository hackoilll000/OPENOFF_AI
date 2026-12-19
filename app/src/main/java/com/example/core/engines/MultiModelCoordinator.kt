package com.example.core.engines

import com.example.core.hardware.RamBudgetCalculator
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.DeviceTier
import com.example.domain.model.EngineResidencyState
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModelSlot
import com.example.domain.model.MultiModelMemoryDecision
import com.example.domain.model.MultiModelSlotSnapshot
import com.example.domain.model.SecondaryLoadAction
import com.example.domain.model.SlotRuntimeState
import kotlin.math.ceil
import kotlin.math.max

/**
 * Pure-Kotlin Multi-Model RAM & Lifecycle Coordinator.
 *
 * Ensures multiple offline AI engines (Chat LLM + Voice TTS + Speech STT + Vision)
 * coexist safely on 6 GB RAM phones (`TIER_1_BUDGET_MID`) without Android LMKD OOM kills:
 * - Keeps the **Chat LLM resident** (highest priority).
 * - Reserves a strict concurrent safety buffer on top of [HardwareProfile.osSafetyReserveBytes].
 * - Grants TTS/STT lazy on-demand RAM only when safe headroom permits; otherwise automatically
 *   evicts competing idle secondary slots or switches to zero-overhead OS fallbacks.
 */
object MultiModelCoordinator {

    private const val MIB = 1024L * 1024L
    private const val GIB = 1024L * 1024L * 1024L

    /**
     * Extra safety cushion kept free beyond the OS reserve so Android foreground/audio buffers
     * don't spike past LMKD limits during concurrent LLM + TTS/STT inference.
     */
    fun concurrentSafetyCushionBytes(tier: DeviceTier): Long = when (tier) {
        DeviceTier.TIER_0_ULTRA_LOW -> 384L * MIB
        DeviceTier.TIER_1_BUDGET_MID -> 280L * MIB // ~6 GB RAM devices
        DeviceTier.TIER_2_UPPER_MID -> 256L * MIB
        DeviceTier.TIER_3_FLAGSHIP -> 256L * MIB
    }

    /**
     * Estimates native RAM footprint for a secondary engine model (`TTS` ONNX, `STT` Whisper, `Vision` mmproj).
     */
    fun estimateSecondaryRamBytes(model: InstalledModelEntity): Long {
        val fileBytes = model.sizeBytes.coerceAtLeast(16L * MIB)
        val ext = model.fileName.substringAfterLast('.', "").lowercase()
        val factor = when {
            ext == "onnx" -> 1.65 // ONNX weights + arena/phoneme scratch
            "whisper" in model.fileName.lowercase() -> 1.45
            "mmproj" in model.fileName.lowercase() -> 1.30
            else -> 1.35
        }
        return ceil(fileBytes.toDouble() * factor).toLong() + 48L * MIB
    }

    /**
     * Computes total AI RAM currently resident across all 4 slots.
     */
    fun totalActiveAiRamBytes(snapshot: MultiModelSlotSnapshot): Long =
        snapshot.allSlots
            .filter { it.residency == EngineResidencyState.ACTIVE_IN_RAM || it.residency == EngineResidencyState.LOADING }
            .sumOf { it.estimatedRamBytes.coerceAtLeast(0L) }

    /**
     * Computes how much safe RAM headroom remains for activating secondary engines (TTS/STT/Vision)
     * without threatening the resident Chat LLM on a [HardwareProfile].
     */
    fun computeConcurrentHeadroomBytes(
        profile: HardwareProfile,
        snapshot: MultiModelSlotSnapshot,
    ): Long {
        val cushion = concurrentSafetyCushionBytes(profile.tier)
        // If usableBudgetBytes already reflects current availableRamBytes after Chat LLM was loaded,
        // subtract any secondary buffers that are active on top of usableBudgetBytes.
        val secondaryActive = listOf(snapshot.ttsSlot, snapshot.sttSlot, snapshot.visionSlot)
            .filter { it.residency == EngineResidencyState.ACTIVE_IN_RAM }
            .sumOf { it.estimatedRamBytes }
        // Guard against double counting: ensure available RAM stays above (osSafetyReserve + cushion).
        val rawHeadroom = profile.availableRamBytes - profile.osSafetyReserveBytes - cushion
        return max(0L, rawHeadroom - (secondaryActive / 4L))
    }

    /**
     * Decides whether a secondary engine ([ModelSlot.VOICE_TTS], [ModelSlot.SPEECH_STT], [ModelSlot.VISION])
     * can safely lazy-load alongside the active Chat LLM, needs another secondary slot unloaded first,
     * or must switch to Low-RAM OS Fallback to protect the Chat LLM from OOM.
     */
    fun evaluateSecondaryLoad(
        targetSlot: ModelSlot,
        targetModelBytes: Long,
        profile: HardwareProfile,
        snapshot: MultiModelSlotSnapshot,
    ): MultiModelMemoryDecision {
        require(targetSlot != ModelSlot.CHAT_LLM) { "Use prepareMemoryForChatLlm for CHAT_LLM slot" }

        val cushion = concurrentSafetyCushionBytes(profile.tier)
        val freeAfterReserve = max(0L, profile.availableRamBytes - profile.osSafetyReserveBytes)

        // Check if target already loaded in RAM
        val currentState = snapshot.slotState(targetSlot)
        if (currentState.residency == EngineResidencyState.ACTIVE_IN_RAM &&
            currentState.estimatedRamBytes >= targetModelBytes * 0.9
        ) {
            return MultiModelMemoryDecision(
                action = SecondaryLoadAction.ALLOW_CONCURRENT,
                reason = "Engine already warm in RAM (${RamBudgetCalculator.formatBytes(freeAfterReserve)} headroom).",
                projectedTotalRamBytes = snapshot.totalActiveAiRamBytes,
                remainingHeadroomBytes = max(0L, freeAfterReserve - cushion),
            )
        }

        // Case 1: Fits cleanly alongside all currently active engines with safety cushion preserved.
        if (freeAfterReserve - targetModelBytes >= cushion) {
            return MultiModelMemoryDecision(
                action = SecondaryLoadAction.ALLOW_CONCURRENT,
                reason = "Safe concurrent RAM (${RamBudgetCalculator.formatBytes(targetModelBytes)} needed, " +
                    "${RamBudgetCalculator.formatBytes(freeAfterReserve - targetModelBytes)} left free).",
                projectedTotalRamBytes = snapshot.totalActiveAiRamBytes + targetModelBytes,
                remainingHeadroomBytes = freeAfterReserve - targetModelBytes,
            )
        }

        // Case 2: Unload the *other* secondary engine(s) (e.g. unload STT before loading TTS) while keeping Chat LLM intact!
        val evictableSecondary = listOf(ModelSlot.SPEECH_STT, ModelSlot.VOICE_TTS, ModelSlot.VISION)
            .filter { it != targetSlot }
            .map { snapshot.slotState(it) }
            .filter { it.residency == EngineResidencyState.ACTIVE_IN_RAM && it.estimatedRamBytes > 0L }
            .sortedByDescending { it.estimatedRamBytes }

        var reclaimed = 0L
        val toUnload = mutableListOf<ModelSlot>()
        for (slotState in evictableSecondary) {
            toUnload += slotState.slot
            reclaimed += slotState.estimatedRamBytes
            if (freeAfterReserve + reclaimed - targetModelBytes >= cushion) {
                return MultiModelMemoryDecision(
                    action = SecondaryLoadAction.UNLOAD_OTHER_SECONDARY_THEN_LOAD,
                    reason = "Freed ${toUnload.joinToString { it.shortLabel }} (${RamBudgetCalculator.formatBytes(reclaimed)}) " +
                        "so ${targetSlot.shortLabel} runs cleanly without unloading Chat LLM.",
                    slotsToUnloadFirst = toUnload,
                    projectedTotalRamBytes = max(0L, snapshot.totalActiveAiRamBytes - reclaimed + targetModelBytes),
                    remainingHeadroomBytes = freeAfterReserve + reclaimed - targetModelBytes,
                )
            }
        }

        // Case 3: Not enough free headroom even after freeing secondary slots — use low-RAM OS fallback instead of crashing OOM!
        return MultiModelMemoryDecision(
            action = SecondaryLoadAction.USE_LOW_RAM_FALLBACK,
            reason = "Chat LLM active on ${profile.tier.label}; only ${RamBudgetCalculator.formatBytes(freeAfterReserve)} " +
                "headroom left (need ${RamBudgetCalculator.formatBytes(targetModelBytes + cushion)}). Using lightweight OS fallback.",
            slotsToUnloadFirst = toUnload,
            projectedTotalRamBytes = max(0L, snapshot.totalActiveAiRamBytes - reclaimed),
            remainingHeadroomBytes = freeAfterReserve + reclaimed,
        )
    }

    /**
     * Returns secondary slots that should be auto-unloaded BEFORE loading a new/larger Chat LLM
     * so the primary LLM never triggers an OOM kill.
     */
    fun secondarySlotsToEvictBeforeLlmLoad(
        llmRequiredRamBytes: Long,
        profile: HardwareProfile,
        snapshot: MultiModelSlotSnapshot,
    ): List<ModelSlot> {
        val activeSecondary = listOf(snapshot.ttsSlot, snapshot.sttSlot)
            .filter { it.residency == EngineResidencyState.ACTIVE_IN_RAM }
        if (activeSecondary.isEmpty()) return emptyList()

        val cushion = concurrentSafetyCushionBytes(profile.tier)
        val freeUsable = profile.usableBudgetBytes
        return if (llmRequiredRamBytes + cushion > freeUsable || profile.tier.code <= DeviceTier.TIER_1_BUDGET_MID.code) {
            activeSecondary.map { it.slot }
        } else {
            emptyList()
        }
    }
}
