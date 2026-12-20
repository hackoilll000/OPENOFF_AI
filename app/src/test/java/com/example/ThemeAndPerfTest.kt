package com.example

import androidx.compose.ui.graphics.Color
import com.example.core.performance.UiPerformanceProfile
import com.example.core.performance.UiPerformanceTier
import com.example.domain.model.AccentPreset
import com.example.domain.model.AppAppearanceConfig
import com.example.domain.model.GraphicsMode
import com.example.domain.model.ThemeMode
import com.example.ui.components.MarkdownAstCache
import com.example.ui.components.parseMarkdownBlocks
import com.example.ui.theme.AppThemeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeAndPerfTest {

    private val gib = 1024L * 1024L * 1024L

    @Test
    fun performanceProfile_classifiesLowBalancedHighAccurately() {
        val lowRam = UiPerformanceProfile.classify(3L * gib, sdkInt = 31, powerSaveOn = false, reduceMotionOn = false, graphicsMode = GraphicsMode.AUTO)
        assertEquals(UiPerformanceTier.TIER_LOW, lowRam.tier)
        assertFalse(lowRam.allowSprings)
        assertFalse(lowRam.allowSoundPreload)
        assertFalse(lowRam.allowShimmer)

        val powerSave = UiPerformanceProfile.classify(8L * gib, sdkInt = 34, powerSaveOn = true, reduceMotionOn = false, graphicsMode = GraphicsMode.AUTO)
        assertEquals(UiPerformanceTier.TIER_LOW, powerSave.tier)

        val reduceMotion = UiPerformanceProfile.classify(8L * gib, sdkInt = 34, powerSaveOn = false, reduceMotionOn = true, graphicsMode = GraphicsMode.AUTO)
        assertEquals(UiPerformanceTier.TIER_LOW, reduceMotion.tier)

        val batteryOverride = UiPerformanceProfile.classify(12L * gib, sdkInt = 34, powerSaveOn = false, reduceMotionOn = false, graphicsMode = GraphicsMode.BATTERY_LITE)
        assertEquals(UiPerformanceTier.TIER_LOW, batteryOverride.tier)

        val balanced = UiPerformanceProfile.classify(6L * gib, sdkInt = 33, powerSaveOn = false, reduceMotionOn = false, graphicsMode = GraphicsMode.AUTO)
        assertEquals(UiPerformanceTier.TIER_BALANCED, balanced.tier)
        assertTrue(balanced.allowSprings)
        assertFalse(balanced.allowBlur)

        val high = UiPerformanceProfile.classify(8L * gib, sdkInt = 34, powerSaveOn = false, reduceMotionOn = false, graphicsMode = GraphicsMode.AUTO)
        assertEquals(UiPerformanceTier.TIER_HIGH, high.tier)
        assertTrue(high.allowBlur)
        assertTrue(high.allowLiveHud)
    }

    @Test
    fun themeEngine_preservesSignatureGunmetalCreamAndCreamyGunmetalHexes() {
        val defaultDark = AppThemeEngine.resolvePalette(AppAppearanceConfig(), systemDark = false)
        assertTrue(defaultDark.isDark)
        assertFalse(defaultDark.isAmoled)
        assertEquals(Color(0xFF141619), defaultDark.background)
        assertEquals(Color(0xFF1E2126), defaultDark.sandSurface)
        assertEquals(Color(0xFF252930), defaultDark.card)
        assertEquals(Color(0xFF343942), defaultDark.border)
        assertEquals(Color(0xFFF5F1E8), defaultDark.inkPrimary)
        assertEquals(Color(0xFFF5F1E8), defaultDark.actionBg)
        assertEquals(Color(0xFF141619), defaultDark.actionFg)
        assertEquals(Color(0xFFA3A8B3), defaultDark.slateSecondary)

        val light = AppThemeEngine.resolvePalette(AppAppearanceConfig(themeMode = ThemeMode.LIGHT), systemDark = true)
        assertFalse(light.isDark)
        assertEquals(Color(0xFFF5F1E8), light.background)
        assertEquals(Color(0xFFECE6DA), light.sandSurface)
        assertEquals(Color(0xFFFCFBF7), light.card)
        assertEquals(Color(0xFFD8D1C3), light.border)
        assertEquals(Color(0xFF16191E), light.inkPrimary)
        assertEquals(Color(0xFF16191E), light.actionBg)
        assertEquals(Color(0xFFF5F1E8), light.actionFg)
        assertEquals(Color(0xFF545A66), light.slateSecondary)

        val amoled = AppThemeEngine.resolvePalette(AppAppearanceConfig(themeMode = ThemeMode.AMOLED), systemDark = false)
        assertTrue(amoled.isDark)
        assertTrue(amoled.isAmoled)
        assertEquals(Color(0xFF000000), amoled.background)
        assertEquals(Color(0xFF0D0D0F), amoled.card)

        val goldAccent = AppThemeEngine.resolvePalette(
            AppAppearanceConfig(themeMode = ThemeMode.DARK, accentPreset = AccentPreset.OBSIDIAN_GOLD),
            systemDark = true,
        )
        assertEquals(Color(0xFFD4AF37), goldAccent.actionBg)
    }

    @Test
    fun markdownAstCache_cachesAndEvictsAtMaxEntries() {
        MarkdownAstCache.clear()
        val parsed = parseMarkdownBlocks("# Hello\n\n**LocalVault** offline test.")
        MarkdownAstCache.put("msg_0", parsed)
        assertNotNull(MarkdownAstCache.get("msg_0"))
        assertEquals(parsed, MarkdownAstCache.get("msg_0"))

        for (i in 1..70) {
            MarkdownAstCache.put("msg_$i", parsed)
        }
        assertTrue(MarkdownAstCache.size() <= 64)
        assertNull(MarkdownAstCache.get("msg_0"))
        assertNotNull(MarkdownAstCache.get("msg_70"))
        MarkdownAstCache.clear()
    }

    @Test
    fun optimizeMode_disablesAllAnimationsSoundHapticsAndBlur() {
        val opt = UiPerformanceProfile.classify(
            totalRamBytes = 12L * gib,
            sdkInt = 35,
            powerSaveOn = false,
            reduceMotionOn = false,
            graphicsMode = GraphicsMode.OPTIMIZE,
        )
        assertEquals(UiPerformanceTier.TIER_ULTRA_LITE, opt.tier)
        assertTrue(opt.isUltraLite)
        assertFalse(opt.allowAnimations)
        assertFalse(opt.allowSprings)
        assertFalse(opt.allowBlur)
        assertFalse(opt.allowShimmer)
        assertFalse(opt.allowSoundPreload)
        assertFalse(opt.allowHaptics)
        assertFalse(opt.allowTranslucentBars)
        assertFalse(opt.allowLiveHud)
        assertEquals(0, opt.transitionMs)
    }

    @Test
    fun colorScheme_fixesWhitePopupContrastInDarkAndLightModes() {
        val darkPalette = AppThemeEngine.resolvePalette(AppAppearanceConfig(themeMode = ThemeMode.DARK), true)
        val darkScheme = AppThemeEngine.toColorScheme(darkPalette)
        // Must NEVER be default bright white inverseSurface on dark mode!
        assertEquals(darkPalette.sandSurface, darkScheme.inverseSurface)
        assertEquals(darkPalette.inkPrimary, darkScheme.inverseOnSurface)
        assertEquals(Color(0xFFF5F1E8), darkScheme.inverseOnSurface)

        val lightPalette = AppThemeEngine.resolvePalette(AppAppearanceConfig(themeMode = ThemeMode.LIGHT), false)
        val lightScheme = AppThemeEngine.toColorScheme(lightPalette)
        assertEquals(Color(0xFF252930), lightScheme.inverseSurface)
        assertEquals(Color(0xFFF5F1E8), lightScheme.inverseOnSurface)
    }

    @Test
    fun newAccentPresets_resolveDistinctHighContrastColors() {
        val nordic = AppThemeEngine.resolvePalette(AppAppearanceConfig(themeMode = ThemeMode.DARK, accentPreset = AccentPreset.NORDIC_ICE), true)
        val amber = AppThemeEngine.resolvePalette(AppAppearanceConfig(themeMode = ThemeMode.DARK, accentPreset = AccentPreset.AMBER_SAND), true)
        val mint = AppThemeEngine.resolvePalette(AppAppearanceConfig(themeMode = ThemeMode.DARK, accentPreset = AccentPreset.CYBER_MINT), true)
        assertEquals(Color(0xFF38BDF8), nordic.actionBg)
        assertEquals(Color(0xFFF59E0B), amber.actionBg)
        assertEquals(Color(0xFF34D399), mint.actionBg)
    }
}
