package com.example.core.feedback

import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Smart Haptics Manager honoring user toggle, system haptic setting, and graceful API fallbacks.
 */
object FeedbackController {
    @Volatile
    var hapticsEnabled: Boolean = true

    fun onSend(view: View?) = perform(view, modernConstant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        HapticFeedbackConstants.CONFIRM
    } else {
        HapticFeedbackConstants.KEYBOARD_TAP
    })

    fun onStop(view: View?) = perform(view, modernConstant = HapticFeedbackConstants.KEYBOARD_TAP)

    fun onCopy(view: View?) = perform(view, modernConstant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        HapticFeedbackConstants.CONFIRM
    } else {
        HapticFeedbackConstants.VIRTUAL_KEY
    })

    fun onToggle(view: View?) = perform(view, modernConstant = HapticFeedbackConstants.CLOCK_TICK)

    fun onComplete(view: View?) = perform(view, modernConstant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        HapticFeedbackConstants.CONFIRM
    } else {
        HapticFeedbackConstants.LONG_PRESS
    })

    fun onError(view: View?) = perform(view, modernConstant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        HapticFeedbackConstants.REJECT
    } else {
        HapticFeedbackConstants.LONG_PRESS
    })

    private fun perform(view: View?, modernConstant: Int) {
        if (!hapticsEnabled || !com.example.core.performance.UiPerformanceProfile.current.allowHaptics || view == null) return
        runCatching {
            val sysEnabled = Settings.System.getInt(
                view.context.contentResolver,
                Settings.System.HAPTIC_FEEDBACK_ENABLED,
                1,
            ) == 1
            if (sysEnabled && view.isHapticFeedbackEnabled) {
                view.performHapticFeedback(modernConstant)
            }
        }
    }
}
