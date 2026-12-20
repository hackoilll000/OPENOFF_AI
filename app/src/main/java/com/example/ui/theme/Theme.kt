package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.example.domain.model.AccentPreset
import com.example.domain.model.AppAppearanceConfig
import com.example.domain.model.CodeBlockTheme
import com.example.domain.model.MessageStyle
import com.example.domain.model.ThemeMode

@Immutable
data class VaultColors(
    val isDark: Boolean,
    val isAmoled: Boolean,
    val background: Color,
    val card: Color,
    val sandSurface: Color,
    val sandPressed: Color,
    val border: Color,
    val actionBg: Color,
    val actionFg: Color,
    val inkPrimary: Color,
    val slateSecondary: Color,
    val mutedCaption: Color,
    val optimalFg: Color,
    val optimalBg: Color,
    val usableFg: Color,
    val usableBg: Color,
    val riskFg: Color,
    val riskBg: Color,
    val blockedFg: Color,
    val blockedBg: Color,
    val accentTeal: Color,
    val accentTealBg: Color,
    val codeBg: Color,
    val codeHeaderBg: Color,
    val codeText: Color,
    val chatTintBg: Color,
    val glassBorder: Color,
)

/**
 * Pure factory used by both Compose and unit tests to resolve any combination of
 * Surface Mode + Accent Preset + Code Block Theme while keeping signature
 * Gunmetal Cream & Creamy Gunmetal exact defaults.
 */
object AppThemeEngine {

    fun isDarkForMode(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }

    fun resolvePalette(
        config: AppAppearanceConfig,
        systemDark: Boolean,
    ): VaultColors {
        val isDark = isDarkForMode(config.themeMode, systemDark)
        val isAmoled = config.themeMode == ThemeMode.AMOLED

        val base = when {
            isAmoled -> VaultColors(
                isDark = true,
                isAmoled = true,
                background = AmoledBg,
                card = AmoledCard,
                sandSurface = AmoledSurface,
                sandPressed = AmoledPressed,
                border = AmoledBorder,
                actionBg = AmoledTextPrimary,
                actionFg = AmoledBg,
                inkPrimary = AmoledTextPrimary,
                slateSecondary = AmoledTextSecondary,
                mutedCaption = AmoledTextMuted,
                optimalFg = OptimalGreenDark,
                optimalBg = OptimalBgDark,
                usableFg = UsableAmberDark,
                usableBg = UsableBgDark,
                riskFg = RiskOrangeDark,
                riskBg = RiskBgDark,
                blockedFg = BlockedRedDark,
                blockedBg = BlockedBgDark,
                accentTeal = AccentTealDark,
                accentTealBg = AccentTealBgDark,
                codeBg = Color(0xFF050608),
                codeHeaderBg = AmoledSurface,
                codeText = AmoledTextPrimary,
                chatTintBg = Color(0xFF07080A),
                glassBorder = Color(0x28F5F1E8),
            )
            isDark -> VaultColors(
                isDark = true,
                isAmoled = false,
                background = GunmetalCreamBg,
                card = GunmetalCreamCard,
                sandSurface = GunmetalCreamSurface,
                sandPressed = GunmetalCreamPressed,
                border = GunmetalCreamBorder,
                actionBg = GunmetalCreamPrimary,
                actionFg = GunmetalCreamBg,
                inkPrimary = GunmetalCreamPrimary,
                slateSecondary = GunmetalCreamSecondary,
                mutedCaption = GunmetalCreamMuted,
                optimalFg = OptimalGreenDark,
                optimalBg = OptimalBgDark,
                usableFg = UsableAmberDark,
                usableBg = UsableBgDark,
                riskFg = RiskOrangeDark,
                riskBg = RiskBgDark,
                blockedFg = BlockedRedDark,
                blockedBg = BlockedBgDark,
                accentTeal = AccentTealDark,
                accentTealBg = AccentTealBgDark,
                codeBg = Color(0xFF0E1013),
                codeHeaderBg = GunmetalCreamSurface,
                codeText = GunmetalCreamPrimary,
                chatTintBg = Color(0xFF171A1F),
                glassBorder = Color(0x24F5F1E8),
            )
            else -> VaultColors(
                isDark = false,
                isAmoled = false,
                background = CreamyGunmetalBg,
                card = CreamyGunmetalCard,
                sandSurface = CreamyGunmetalSurface,
                sandPressed = CreamyGunmetalPressed,
                border = CreamyGunmetalBorder,
                actionBg = CreamyGunmetalPrimary,
                actionFg = CreamyGunmetalBg,
                inkPrimary = CreamyGunmetalPrimary,
                slateSecondary = CreamyGunmetalSecondary,
                mutedCaption = CreamyGunmetalMuted,
                optimalFg = OptimalGreen,
                optimalBg = OptimalBg,
                usableFg = UsableAmber,
                usableBg = UsableBg,
                riskFg = RiskOrange,
                riskBg = RiskBg,
                blockedFg = BlockedRed,
                blockedBg = BlockedBg,
                accentTeal = AccentTeal,
                accentTealBg = AccentTealBg,
                codeBg = Color(0xFF16191E),
                codeHeaderBg = Color(0xFF21252C),
                codeText = CreamyGunmetalBg,
                chatTintBg = Color(0xFFF0EBE0),
                glassBorder = Color(0x2216191E),
            )
        }

        // Apply optional accent preset (Signature keeps exact Gunmetal/Cream untouched)
        val accented = when (config.accentPreset) {
            AccentPreset.SIGNATURE -> base
            AccentPreset.OBSIDIAN_GOLD -> base.copy(
                actionBg = if (isDark) AccentObsidianGold else Color(0xFF8C6D14),
                actionFg = if (isDark) Color(0xFF141619) else CreamyGunmetalBg,
                accentTeal = if (isDark) AccentObsidianGold else Color(0xFF8C6D14),
            )
            AccentPreset.ROSE_QUARTZ -> base.copy(
                actionBg = if (isDark) AccentRoseQuartz else Color(0xFF9C544B),
                actionFg = if (isDark) Color(0xFF141619) else CreamyGunmetalBg,
                accentTeal = if (isDark) AccentRoseQuartz else Color(0xFF9C544B),
            )
            AccentPreset.DEEP_EMERALD -> base.copy(
                actionBg = if (isDark) AccentDeepEmerald else Color(0xFF047857),
                actionFg = if (isDark) Color(0xFF071A13) else Color(0xFFFCFBF7),
                accentTeal = if (isDark) AccentDeepEmerald else Color(0xFF047857),
            )
            AccentPreset.MONOCHROME -> base.copy(
                actionBg = if (isDark) Color(0xFFFFFFFF) else Color(0xFF000000),
                actionFg = if (isDark) Color(0xFF000000) else Color(0xFFFFFFFF),
            )
            AccentPreset.ELECTRIC_SLATE -> base.copy(
                actionBg = if (isDark) Color(0xFF818CF8) else AccentElectricSlate,
                actionFg = if (isDark) Color(0xFF0F1124) else Color(0xFFFFFFFF),
                accentTeal = if (isDark) Color(0xFF38BDF8) else AccentElectricSlate,
            )
            AccentPreset.NORDIC_ICE -> base.copy(
                actionBg = if (isDark) AccentNordicIceDark else AccentNordicIceLight,
                actionFg = if (isDark) Color(0xFF082032) else Color(0xFFF5F1E8),
                accentTeal = if (isDark) AccentNordicIceDark else AccentNordicIceLight,
            )
            AccentPreset.AMBER_SAND -> base.copy(
                actionBg = if (isDark) AccentAmberSandDark else AccentAmberSandLight,
                actionFg = if (isDark) Color(0xFF1A1205) else Color(0xFFFCFBF7),
                accentTeal = if (isDark) AccentAmberSandDark else AccentAmberSandLight,
            )
            AccentPreset.CYBER_MINT -> base.copy(
                actionBg = if (isDark) AccentCyberMintDark else AccentCyberMintLight,
                actionFg = if (isDark) Color(0xFF042218) else Color(0xFFFCFBF7),
                accentTeal = if (isDark) AccentCyberMintDark else AccentCyberMintLight,
            )
        }

        // Apply optional Code Block Theme override
        val codeThemed = when (config.codeBlockTheme) {
            CodeBlockTheme.OBSIDIAN -> accented
            CodeBlockTheme.HIGH_CONTRAST -> accented.copy(
                codeBg = Color(0xFF000000),
                codeHeaderBg = Color(0xFF16191E),
                codeText = Color(0xFFFFFFFF),
            )
            CodeBlockTheme.WARM_SEPIA -> accented.copy(
                codeBg = Color(0xFF231F1A),
                codeHeaderBg = Color(0xFF2F2922),
                codeText = Color(0xFFF5F1E8),
            )
        }

        return if (config.subtleChatTint) {
            codeThemed.copy(background = codeThemed.chatTintBg)
        } else {
            codeThemed
        }
    }

    fun toColorScheme(palette: VaultColors): ColorScheme = if (palette.isDark) {
        darkColorScheme(
            primary = palette.actionBg,
            onPrimary = palette.actionFg,
            primaryContainer = palette.sandSurface,
            onPrimaryContainer = palette.inkPrimary,
            secondary = palette.slateSecondary,
            onSecondary = palette.background,
            secondaryContainer = palette.sandSurface,
            onSecondaryContainer = palette.inkPrimary,
            tertiary = palette.accentTeal,
            onTertiary = palette.background,
            tertiaryContainer = palette.accentTealBg,
            onTertiaryContainer = palette.accentTeal,
            background = palette.background,
            onBackground = palette.inkPrimary,
            surface = palette.card,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.sandSurface,
            onSurfaceVariant = palette.slateSecondary,
            outline = palette.border,
            outlineVariant = palette.sandPressed,
            error = palette.blockedFg,
            onError = palette.background,
            errorContainer = palette.blockedBg,
            onErrorContainer = palette.blockedFg,
            inverseSurface = palette.sandSurface,
            inverseOnSurface = palette.inkPrimary,
            inversePrimary = palette.actionBg,
            surfaceContainerLowest = palette.background,
            surfaceContainerLow = palette.sandSurface,
            surfaceContainer = palette.card,
            surfaceContainerHigh = palette.sandPressed,
            surfaceContainerHighest = palette.border,
            scrim = Color(0x99000000),
        )
    } else {
        lightColorScheme(
            primary = palette.actionBg,
            onPrimary = palette.actionFg,
            primaryContainer = palette.sandSurface,
            onPrimaryContainer = palette.inkPrimary,
            secondary = palette.slateSecondary,
            onSecondary = palette.actionFg,
            secondaryContainer = palette.sandSurface,
            onSecondaryContainer = palette.inkPrimary,
            tertiary = palette.accentTeal,
            onTertiary = palette.card,
            tertiaryContainer = palette.accentTealBg,
            onTertiaryContainer = palette.accentTeal,
            background = palette.background,
            onBackground = palette.inkPrimary,
            surface = palette.card,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.sandSurface,
            onSurfaceVariant = palette.slateSecondary,
            outline = palette.border,
            outlineVariant = palette.sandPressed,
            error = palette.blockedFg,
            onError = palette.card,
            errorContainer = palette.blockedBg,
            onErrorContainer = palette.blockedFg,
            inverseSurface = GunmetalCreamCard,
            inverseOnSurface = GunmetalCreamPrimary,
            inversePrimary = GunmetalCreamPrimary,
            surfaceContainerLowest = CreamyGunmetalCard,
            surfaceContainerLow = CreamyGunmetalBg,
            surfaceContainer = CreamyGunmetalSurface,
            surfaceContainerHigh = CreamyGunmetalPressed,
            surfaceContainerHighest = CreamyGunmetalBorder,
            scrim = Color(0x66141619),
        )
    }

    private fun TextStyle.scaledBy(factor: Float): TextStyle = copy(
        fontSize = if (fontSize.isSp) fontSize * factor else fontSize,
        lineHeight = if (lineHeight.isSp) lineHeight * factor else lineHeight,
    )

    fun scaleTypography(
        base: Typography = LocalVaultTypography,
        fontScale: Float,
    ): Typography {
        if (fontScale in 0.99f..1.01f) return base
        val s = fontScale.coerceIn(0.85f, 1.30f)
        return base.copy(
            displayLarge = base.displayLarge.scaledBy(s),
            displayMedium = base.displayMedium.scaledBy(s),
            displaySmall = base.displaySmall.scaledBy(s),
            headlineLarge = base.headlineLarge.scaledBy(s),
            headlineMedium = base.headlineMedium.scaledBy(s),
            headlineSmall = base.headlineSmall.scaledBy(s),
            titleLarge = base.titleLarge.scaledBy(s),
            titleMedium = base.titleMedium.scaledBy(s),
            titleSmall = base.titleSmall.scaledBy(s),
            bodyLarge = base.bodyLarge.scaledBy(s),
            bodyMedium = base.bodyMedium.scaledBy(s),
            bodySmall = base.bodySmall.scaledBy(s),
            labelLarge = base.labelLarge.scaledBy(s),
            labelMedium = base.labelMedium.scaledBy(s),
            labelSmall = base.labelSmall.scaledBy(s),
        )
    }
}

private val DefaultDarkColors = AppThemeEngine.resolvePalette(AppAppearanceConfig(themeMode = ThemeMode.DARK), true)

val LocalVaultColors = staticCompositionLocalOf { DefaultDarkColors }
val LocalVaultAppearance = staticCompositionLocalOf { AppAppearanceConfig() }

object VaultTheme {
    val colors: VaultColors
        @Composable
        @ReadOnlyComposable
        get() = LocalVaultColors.current

    val appearance: AppAppearanceConfig
        @Composable
        @ReadOnlyComposable
        get() = LocalVaultAppearance.current

    val messageStyle: MessageStyle
        @Composable
        @ReadOnlyComposable
        get() = LocalVaultAppearance.current.messageStyle
}

val LocalVaultShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun LocalVaultTheme(
    appearance: AppAppearanceConfig = AppAppearanceConfig(),
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val basePalette = AppThemeEngine.resolvePalette(appearance, systemDark)
    val context = LocalContext.current

    val useDynamic = appearance.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val dynamicScheme = if (useDynamic) {
        if (basePalette.isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        null
    }
    val palette = if (dynamicScheme != null) {
        basePalette.copy(
            actionBg = dynamicScheme.primary,
            actionFg = dynamicScheme.onPrimary,
            accentTeal = dynamicScheme.tertiary,
            accentTealBg = dynamicScheme.tertiaryContainer,
        )
    } else {
        basePalette
    }
    val colorScheme = if (dynamicScheme != null) {
        dynamicScheme.copy(
            background = palette.background,
            onBackground = palette.inkPrimary,
            surface = palette.card,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.sandSurface,
            onSurfaceVariant = palette.slateSecondary,
            inverseSurface = if (palette.isDark) palette.sandSurface else GunmetalCreamCard,
            inverseOnSurface = if (palette.isDark) palette.inkPrimary else GunmetalCreamPrimary,
            error = palette.blockedFg,
            errorContainer = palette.blockedBg,
            onErrorContainer = palette.blockedFg,
        )
    } else {
        AppThemeEngine.toColorScheme(palette)
    }

    val scaledTypography = AppThemeEngine.scaleTypography(
        base = LocalVaultTypography,
        fontScale = appearance.fontScale,
    )

    CompositionLocalProvider(
        LocalVaultColors provides palette,
        LocalVaultAppearance provides appearance,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = scaledTypography,
            shapes = LocalVaultShapes,
            content = content,
        )
    }
}

@Composable
fun LocalVaultTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) = LocalVaultTheme(appearance = AppAppearanceConfig(themeMode = themeMode), content = content)
