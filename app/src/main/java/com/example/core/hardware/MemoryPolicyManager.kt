package com.example.core.hardware

import android.content.ComponentCallbacks2
import com.example.domain.model.DeviceTier
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.HardwareProfile
import com.example.domain.model.KvCacheType
import com.example.domain.model.ModelArchEstimate
import com.example.domain.model.RamGuardrailDecision
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class MmapTelemetryStatus(
    val mmapEnabled: Boolean = true,
    val mappedFileBytes: Long = 0L,
    val estimatedResidentBytes: Long = 0L,
    val zramCreditBytes: Long = 0L,
    val effectiveBudgetBytes: Long = 0L,
    val executionPolicy: ExecutionMemoryPolicy = ExecutionMemoryPolicy.MEMORY_SAVER,
    val guardrailDisabled: Boolean = false,
    val lastTrimEvent: String? = null,
)

/**
 * Centralized memory & lifecycle policy manager for multi-model mobile execution.
 *
 * - Evaluates mmap + zRAM/swap model budgets instead of hard-blocking on heap alone.
 * - Supports persistent `disableRamGuardrail` override + per-load bypass.
 * - Coordinates `Memory-Saver` (auto-unload after step) vs `Keep-Warm` execution.
 * - Hooks into Android `onTrimMemory(level)` to shed caches/secondary models gracefully before OOM.
 */
object MemoryPolicyManager {

    private val _status = MutableStateFlow(MmapTelemetryStatus())
    val status: StateFlow<MmapTelemetryStatus> = _status.asStateFlow()
    val mmapTelemetry: StateFlow<MmapTelemetryStatus> = _status.asStateFlow()

    private val _executionPolicy = MutableStateFlow(ExecutionMemoryPolicy.MEMORY_SAVER)
    val executionPolicy: StateFlow<ExecutionMemoryPolicy> = _executionPolicy.asStateFlow()

    private val _disableRamGuardrail = MutableStateFlow(false)
    val disableRamGuardrail: StateFlow<Boolean> = _disableRamGuardrail.asStateFlow()

    private val trimListeners = mutableListOf<(Int) -> Unit>()

    fun configure(
        executionPolicy: ExecutionMemoryPolicy,
        guardrailDisabled: Boolean,
        zramTotalBytes: Long,
    ) {
        _executionPolicy.value = executionPolicy
        _disableRamGuardrail.value = guardrailDisabled
        _status.update {
            it.copy(
                executionPolicy = executionPolicy,
                guardrailDisabled = guardrailDisabled,
                zramCreditBytes = zramTotalBytes,
            )
        }
    }

    fun setDisableRamGuardrail(disabled: Boolean) {
        _disableRamGuardrail.value = disabled
        _status.update { it.copy(guardrailDisabled = disabled) }
    }

    fun setExecutionPolicy(policy: ExecutionMemoryPolicy) {
        _executionPolicy.value = policy
        _status.update { it.copy(executionPolicy = policy) }
    }

    fun updateMmapTelemetry(
        useMmap: Boolean,
        estimatedResidentBytes: Long,
        zramCreditBytes: Long,
        effectiveBudgetBytes: Long,
    ) {
        _status.update {
            it.copy(
                mmapEnabled = useMmap,
                estimatedResidentBytes = estimatedResidentBytes,
                zramCreditBytes = zramCreditBytes,
                effectiveBudgetBytes = effectiveBudgetBytes,
            )
        }
    }

    fun recordMmapState(
        mmapEnabled: Boolean,
        mappedFileBytes: Long,
        residentWorkingSetBytes: Long,
    ) {
        _status.update {
            it.copy(
                mmapEnabled = mmapEnabled,
                mappedFileBytes = mappedFileBytes,
                estimatedResidentBytes = residentWorkingSetBytes,
            )
        }
    }

    fun evaluateLoad(
        modelFileBytes: Long,
        profile: HardwareProfile,
        requestedCtx: Int,
        requestedKvType: KvCacheType,
        arch: ModelArchEstimate,
        requestedGpuOffload: Boolean,
        useMmap: Boolean = true,
        forceBypass: Boolean = false,
    ): RamGuardrailDecision {
        val overrideActive = forceBypass || _disableRamGuardrail.value
        return RamBudgetCalculator.evaluateWithPolicy(
            modelFileBytes = modelFileBytes,
            availableRamBytes = profile.availableRamBytes,
            swapTotalBytes = profile.swapTotalBytes,
            tier = profile.tier,
            requestedCtx = requestedCtx,
            requestedKvType = requestedKvType,
            arch = arch,
            requestedGpuOffload = requestedGpuOffload,
            useMmap = useMmap,
            disableGuardrail = overrideActive,
        )
    }

    fun shouldUnloadAfterStep(isLightweight: Boolean): Boolean =
        when (_executionPolicy.value) {
            ExecutionMemoryPolicy.MEMORY_SAVER -> true
            ExecutionMemoryPolicy.KEEP_WARM -> !isLightweight
        }

    fun defaultPolicyForTier(tier: DeviceTier): ExecutionMemoryPolicy =
        if (tier.code <= DeviceTier.TIER_1_BUDGET_MID.code) {
            ExecutionMemoryPolicy.MEMORY_SAVER
        } else {
            ExecutionMemoryPolicy.KEEP_WARM
        }

    fun registerTrimListener(listener: (Int) -> Unit) {
        synchronized(trimListeners) {
            if (!trimListeners.contains(listener)) trimListeners.add(listener)
        }
    }

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        val label = when {
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> "TRIM_COMPLETE ($level)"
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE -> "TRIM_MODERATE ($level)"
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> "TRIM_RUNNING_CRITICAL ($level)"
            else -> "TRIM_LOW ($level)"
        }
        _status.update { it.copy(lastTrimEvent = label) }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            val snapshot = synchronized(trimListeners) { trimListeners.toList() }
            snapshot.forEach { listener -> runCatching { listener(level) } }
        }
    }
}
