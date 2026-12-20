package com.example.core.performance

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.domain.model.GraphicsMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class UiPerformanceTier(val label: String, val summary: String) {
    TIER_ULTRA_LITE("Optimize (Zero-FX)", "0ms tabs · no animations · no sound · no vibration"),
    TIER_LOW("Fast (Anti-Lag)", "Flat surfaces · 90ms fades · sound pool skipped"),
    TIER_BALANCED("Balanced", "Crisp springs · subtle translucent surfaces · smart haptics"),
    TIER_HIGH("Smooth", "Frosted glass bars · 90/120Hz springs · live HUD"),
}

@Immutable
data class PerformanceSnapshot(
    val tier: UiPerformanceTier = UiPerformanceTier.TIER_BALANCED,
    val totalRamGb: Double = 4.0,
    val sdkInt: Int = 26,
    val powerSaveOn: Boolean = false,
    val reduceMotionOn: Boolean = false,
    val graphicsMode: GraphicsMode = GraphicsMode.AUTO,
) {
    val isUltraLite: Boolean get() = tier == UiPerformanceTier.TIER_ULTRA_LITE
    val allowBlur: Boolean get() = tier == UiPerformanceTier.TIER_HIGH && sdkInt >= Build.VERSION_CODES.S
    val allowSprings: Boolean get() = tier != UiPerformanceTier.TIER_LOW && tier != UiPerformanceTier.TIER_ULTRA_LITE && !reduceMotionOn
    val allowTranslucentBars: Boolean get() = tier != UiPerformanceTier.TIER_LOW && tier != UiPerformanceTier.TIER_ULTRA_LITE
    val allowShimmer: Boolean get() = tier != UiPerformanceTier.TIER_LOW && tier != UiPerformanceTier.TIER_ULTRA_LITE && !reduceMotionOn
    val allowSoundPreload: Boolean get() = tier != UiPerformanceTier.TIER_LOW && tier != UiPerformanceTier.TIER_ULTRA_LITE
    val allowHaptics: Boolean get() = tier != UiPerformanceTier.TIER_ULTRA_LITE
    val allowLiveHud: Boolean get() = tier == UiPerformanceTier.TIER_HIGH
    val allowAnimations: Boolean get() = tier != UiPerformanceTier.TIER_ULTRA_LITE && !reduceMotionOn
    val transitionMs: Int
        get() = when (tier) {
            UiPerformanceTier.TIER_ULTRA_LITE -> 0
            UiPerformanceTier.TIER_LOW -> 90
            UiPerformanceTier.TIER_BALANCED -> 170
            UiPerformanceTier.TIER_HIGH -> 200
        }

    fun <T> motionSpec(): AnimationSpec<T> = when {
        !allowAnimations -> snap()
        allowSprings -> spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
        else -> tween(durationMillis = transitionMs)
    }

    fun floatPressSpec(): AnimationSpec<Float> = when {
        !allowAnimations -> snap()
        allowSprings -> spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
        else -> tween(durationMillis = 90)
    }
}

/**
 * Adaptive Visual Performance Engine (Anti-Lag Core).
 * Evaluates device RAM, SDK level, Power Saver, Reduce Motion, and manual user override
 * once on launch and updates reactively when settings change.
 */
object UiPerformanceProfile {
    private val _state = MutableStateFlow(PerformanceSnapshot())
    val state: StateFlow<PerformanceSnapshot> = _state.asStateFlow()

    val current: PerformanceSnapshot get() = _state.value

    private var lastTotalRamBytes: Long = 4L * 1024L * 1024L * 1024L
    private var lastSdkInt: Int = Build.VERSION.SDK_INT
    private var lastPowerSave: Boolean = false
    private var lastReduceMotion: Boolean = false

    fun evaluate(context: Context, manualOverride: GraphicsMode = GraphicsMode.AUTO): PerformanceSnapshot {
        val totalRam = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }.totalMem
        }.getOrDefault(lastTotalRamBytes).coerceAtLeast(512L * 1024L * 1024L)

        val powerSave = runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isPowerSaveMode == true
        }.getOrDefault(false)

        val reduceMotion = runCatching {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
            scale <= 0.05f
        }.getOrDefault(false)

        lastTotalRamBytes = totalRam
        lastSdkInt = Build.VERSION.SDK_INT
        lastPowerSave = powerSave
        lastReduceMotion = reduceMotion

        val snap = classify(totalRam, lastSdkInt, powerSave, reduceMotion, manualOverride)
        _state.value = snap
        return snap
    }

    fun applyOverride(manualOverride: GraphicsMode): PerformanceSnapshot {
        val snap = classify(lastTotalRamBytes, lastSdkInt, lastPowerSave, lastReduceMotion, manualOverride)
        _state.value = snap
        return snap
    }

    fun classify(
        totalRamBytes: Long,
        sdkInt: Int,
        powerSaveOn: Boolean,
        reduceMotionOn: Boolean,
        graphicsMode: GraphicsMode,
    ): PerformanceSnapshot {
        val gib = 1024.0 * 1024.0 * 1024.0
        val totalGb = totalRamBytes / gib
        val resolvedTier = when (graphicsMode) {
            GraphicsMode.OPTIMIZE -> UiPerformanceTier.TIER_ULTRA_LITE
            GraphicsMode.BATTERY_LITE -> UiPerformanceTier.TIER_LOW
            GraphicsMode.SMOOTH -> if (totalGb >= 5.5 && sdkInt >= Build.VERSION_CODES.S) {
                UiPerformanceTier.TIER_HIGH
            } else {
                UiPerformanceTier.TIER_BALANCED
            }
            GraphicsMode.AUTO -> when {
                totalGb <= 3.5 || powerSaveOn || reduceMotionOn -> UiPerformanceTier.TIER_LOW
                totalGb >= 7.5 && sdkInt >= Build.VERSION_CODES.S -> UiPerformanceTier.TIER_HIGH
                else -> UiPerformanceTier.TIER_BALANCED
            }
        }
        return PerformanceSnapshot(
            tier = resolvedTier,
            totalRamGb = totalGb,
            sdkInt = sdkInt,
            powerSaveOn = powerSaveOn,
            reduceMotionOn = reduceMotionOn,
            graphicsMode = graphicsMode,
        )
    }
}

val LocalUiPerformanceProfile = staticCompositionLocalOf { PerformanceSnapshot() }
