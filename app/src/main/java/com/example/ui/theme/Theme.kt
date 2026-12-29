package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val MonoDarkColorScheme = darkColorScheme(
    primary = PureWhite,
    onPrimary = PureBlack,
    primaryContainer = GraphiteSurface,
    onPrimaryContainer = PureWhite,
    secondary = SecondaryTextDark,
    onSecondary = PureBlack,
    secondaryContainer = CarbonSurface,
    onSecondaryContainer = PureWhite,
    tertiary = MutedTextDark,
    onTertiary = PureBlack,
    background = PureBlack,
    onBackground = PureWhite,
    surface = PureBlack,
    onSurface = PureWhite,
    surfaceVariant = CarbonSurface,
    onSurfaceVariant = MutedTextDark,
    surfaceContainerLowest = PureBlack,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = CarbonSurface,
    surfaceContainerHigh = GraphiteSurface,
    surfaceContainerHighest = BorderDark,
    outline = BorderDark,
    outlineVariant = HairlineDark,
    error = PureWhite,
    onError = PureBlack,
    errorContainer = GraphiteSurface,
    onErrorContainer = PureWhite,
)

private val MonoLightColorScheme = lightColorScheme(
    primary = PureBlack,
    onPrimary = PureWhite,
    primaryContainer = StoneSurface,
    onPrimaryContainer = PureBlack,
    secondary = SecondaryTextLight,
    onSecondary = PureWhite,
    secondaryContainer = MistSurface,
    onSecondaryContainer = PureBlack,
    tertiary = MutedTextLight,
    onTertiary = PureWhite,
    background = PureWhite,
    onBackground = PureBlack,
    surface = PureWhite,
    onSurface = PureBlack,
    surfaceVariant = MistSurface,
    onSurfaceVariant = MutedTextLight,
    surfaceContainerLowest = PureWhite,
    surfaceContainerLow = PaperSurface,
    surfaceContainer = MistSurface,
    surfaceContainerHigh = StoneSurface,
    surfaceContainerHighest = BorderLight,
    outline = BorderLight,
    outlineVariant = HairlineLight,
    error = PureBlack,
    onError = PureWhite,
    errorContainer = StoneSurface,
    onErrorContainer = PureBlack,
)

private val MonoShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun MonoCallTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) MonoDarkColorScheme else MonoLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = MonoTypography,
        shapes = MonoShapes,
        content = content,
    )
}
