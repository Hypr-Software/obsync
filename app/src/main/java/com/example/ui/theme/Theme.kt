package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.unit.dp

private val ObsyncDarkColorScheme = darkColorScheme(
    primary = PaperWhite,
    onPrimary = InkBlack,
    primaryContainer = CharcoalHigh,
    onPrimaryContainer = PaperWhite,
    secondary = Zinc400,
    onSecondary = PureBlack,
    secondaryContainer = CharcoalElevated,
    onSecondaryContainer = PaperWhite,
    tertiary = Zinc300,
    onTertiary = PureBlack,
    background = HeroCanvasBlack,
    onBackground = PaperWhite,
    surface = HeroCanvasBlack,
    onSurface = PaperWhite,
    surfaceVariant = CharcoalElevated,
    onSurfaceVariant = Zinc400,
    surfaceContainerLowest = HeroCanvasBlack,
    surfaceContainerLow = OledSurface,
    surfaceContainer = CharcoalElevated,
    surfaceContainerHigh = CharcoalHigh,
    surfaceContainerHighest = Zinc800,
    outline = Zinc700,
    outlineVariant = Zinc800,
    error = ErrorDark,
    onError = PureBlack,
    errorContainer = ErrorContainerDark,
    onErrorContainer = ErrorDark,
)

private val ObsyncLightColorScheme = lightColorScheme(
    primary = InkBlack,
    onPrimary = PureWhite,
    primaryContainer = MistSurface,
    onPrimaryContainer = InkBlack,
    secondary = Zinc600,
    onSecondary = PureWhite,
    secondaryContainer = MistSurface,
    onSecondaryContainer = InkBlack,
    tertiary = Zinc500,
    onTertiary = PureWhite,
    background = PureWhite,
    onBackground = InkBlack,
    surface = PureWhite,
    onSurface = InkBlack,
    surfaceVariant = MistSurface,
    onSurfaceVariant = Zinc600,
    surfaceContainerLowest = PureWhite,
    surfaceContainerLow = PaperWhite,
    surfaceContainer = MistSurface,
    surfaceContainerHigh = Zinc200,
    surfaceContainerHighest = Zinc300,
    outline = Zinc300,
    outlineVariant = Zinc200,
    error = ErrorLight,
    onError = PureWhite,
    errorContainer = ErrorContainerLight,
    onErrorContainer = ErrorLight,
)

val ObsyncShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

object ObsyncTheme {
    val semantic: ObsyncSemanticColors
        @Composable
        @ReadOnlyComposable
        get() = LocalObsyncSemanticColors.current
}

@Composable
fun ObsyncTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) ObsyncDarkColorScheme else ObsyncLightColorScheme
    val semanticColors = if (darkTheme) DarkObsyncSemanticColors else LightObsyncSemanticColors

    CompositionLocalProvider(LocalObsyncSemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ObsyncTypography,
            shapes = ObsyncShapes,
            content = content,
        )
    }
}
