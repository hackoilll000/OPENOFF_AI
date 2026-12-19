package com.example.core.audio

import android.content.Context

/**
 * Compatibility facade delegating to the lightweight SoundPool-based [UiSoundEngine].
 * Disabled by default and automatically skipped on TIER_LOW devices.
 */
object UiSoundEffects {
    var enabled: Boolean
        get() = UiSoundEngine.enabled
        set(value) { UiSoundEngine.enabled = value }

    fun playStartupChime(context: Context) = UiSoundEngine.play(context, UiSoundEngine.Cue.COMPLETE)
    fun playSoftTick(context: Context) = UiSoundEngine.play(context, UiSoundEngine.Cue.TAP)
    fun playStepChime(context: Context) = UiSoundEngine.play(context, UiSoundEngine.Cue.SEND)
    fun playCompleteChime(context: Context) = UiSoundEngine.play(context, UiSoundEngine.Cue.COMPLETE)
    fun playError(context: Context) = UiSoundEngine.play(context, UiSoundEngine.Cue.ERROR)
}
