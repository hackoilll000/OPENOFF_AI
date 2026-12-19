package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val LocalVaultCreamColorScheme = lightColorScheme(
    primary = GunmetalBlack,
    onPrimary = CreamBackground,
    primaryContainer = SandSurface,
    onPrimaryContainer = InkPrimary,
    secondary = GunmetalElevated,
    onSecondary = CreamBackground,
    secondaryContainer = SandSurface,
    onSecondaryContainer = InkPrimary,
    tertiary = AccentTeal,
    onTertiary = CardWhite,
    tertiaryContainer = AccentTealBg,
    onTertiaryContainer = AccentTeal,
    background = CreamBackground,
    onBackground = InkPrimary,
    surface = CardWhite,
    onSurface = InkPrimary,
    surfaceVariant = SandSurface,
    onSurfaceVariant = SlateSecondary,
    outline = HairlineBorder,
    outlineVariant = SandPressed,
    error = BlockedRed,
    onError = CardWhite,
    errorContainer = BlockedBg,
    onErrorContainer = BlockedRed,
)

val LocalVaultShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun LocalVaultTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LocalVaultCreamColorScheme,
        typography = LocalVaultTypography,
        shapes = LocalVaultShapes,
        content = content,
    )
}
