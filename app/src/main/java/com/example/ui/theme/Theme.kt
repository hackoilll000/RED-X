package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

object StudioSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 18.dp
    val xl = 28.dp
    val xxl = 40.dp
}

private val ColorBorderBlend = androidx.compose.ui.graphics.Color(0xFF252A33)

private val StudioDarkColorScheme = darkColorScheme(
    primary = TallyCrimson,
    onPrimary = TextPrimaryDark,
    primaryContainer = TallyCrimsonDim,
    onPrimaryContainer = TallyCrimson,
    secondary = FocusTeal,
    onSecondary = ObsidianCanvas,
    secondaryContainer = FocusTealDim,
    onSecondaryContainer = FocusTeal,
    tertiary = SignalAmber,
    onTertiary = ObsidianCanvas,
    tertiaryContainer = SignalAmberDim,
    onTertiaryContainer = SignalAmber,
    background = ObsidianCanvas,
    onBackground = TextPrimaryDark,
    surface = DeckSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = DeckSurfaceHigh,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = DeckSurface,
    surfaceContainer = DeckSurfaceHigh,
    surfaceContainerHigh = DeckSurfaceHighest,
    surfaceContainerHighest = ColorBorderBlend,
    outline = HairlineBorder,
    outlineVariant = SubtleDivider,
    error = TallyCrimson,
    onError = TextPrimaryDark,
    errorContainer = TallyCrimsonDim,
    onErrorContainer = TallyCrimson,
)

private val StudioLightColorScheme = lightColorScheme(
    primary = TallyCrimsonLight,
    onPrimary = AluminumSurface,
    primaryContainer = androidx.compose.ui.graphics.Color(0xFFFFE4E6),
    onPrimaryContainer = TallyCrimsonLight,
    secondary = FocusTealLight,
    onSecondary = AluminumSurface,
    secondaryContainer = androidx.compose.ui.graphics.Color(0xFFD5F5F0),
    onSecondaryContainer = FocusTealLight,
    tertiary = SignalAmberLight,
    onTertiary = AluminumSurface,
    tertiaryContainer = androidx.compose.ui.graphics.Color(0xFFFEF3C7),
    onTertiaryContainer = SignalAmberLight,
    background = AluminumCanvas,
    onBackground = TextPrimaryLight,
    surface = AluminumSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = AluminumSurfaceHigh,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = AluminumSurface,
    surfaceContainerLow = AluminumCanvas,
    surfaceContainer = AluminumSurfaceHigh,
    surfaceContainerHigh = AluminumSurfaceHighest,
    surfaceContainerHighest = AluminumBorder,
    outline = AluminumBorder,
    outlineVariant = AluminumSurfaceHighest,
    error = TallyCrimsonLight,
    onError = AluminumSurface,
    errorContainer = androidx.compose.ui.graphics.Color(0xFFFFE4E6),
    onErrorContainer = TallyCrimsonLight,
)

@Composable
fun CaptureStudioTheme(
    themeMode: String = "dark", // "dark", "light", "system"
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }
    MaterialTheme(
        colorScheme = if (useDark) StudioDarkColorScheme else StudioLightColorScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content,
    )
}
