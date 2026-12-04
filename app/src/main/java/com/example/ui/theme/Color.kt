package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Strict Monochrome Palette — Light Mode
val InkBlack = Color(0xFF09090B)
val PureBlack = Color(0xFF000000)
val PureWhite = Color(0xFFFFFFFF)
val PaperWhite = Color(0xFFFAFAFA)
val MistSurface = Color(0xFFF4F4F5)
val Zinc200 = Color(0xFFE4E4E7)
val Zinc300 = Color(0xFFD4D4D8)
val Zinc500 = Color(0xFF71717A)
val Zinc600 = Color(0xFF52525B)

// Strict Monochrome & Hero Canvas Palette — Dark Mode
val HeroCanvasBlack = Color(0xFF0A0A0A)
val OledSurface = Color(0xFF101014)
val CharcoalElevated = Color(0xFF16161C)
val CharcoalHigh = Color(0xFF1F1F26)
val Zinc700 = Color(0xFF3F3F46)
val Zinc800 = Color(0xFF27272A)
val Zinc400 = Color(0xFFA1A1AA)

// Obsidian Active & Stop Accents
val ObsidianPurple = Color(0xFF5227FF)
val ObsidianLavender = Color(0xFFB6C4FF)
val EmberDark = Color(0xFF2A0402)
val EmberMuted = Color(0xFF8D706F)

// Semantic State Colors ONLY (Error / Success / Warning)
val SuccessLight = Color(0xFF16A34A)
val SuccessContainerLight = Color(0xFFDCFCE7)
val SuccessDark = Color(0xFF22C55E)
val SuccessContainerDark = Color(0xFF052E16)

val WarningLight = Color(0xFFD97706)
val WarningContainerLight = Color(0xFFFEF3C7)
val WarningDark = Color(0xFFF59E0B)
val WarningContainerDark = Color(0xFF451A03)

val ErrorLight = Color(0xFFDC2626)
val ErrorContainerLight = Color(0xFFFEE2E2)
val ErrorDark = Color(0xFFEF4444)
val ErrorContainerDark = Color(0xFF450A0A)

@Immutable
data class ObsyncSemanticColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
)

val LightObsyncSemanticColors = ObsyncSemanticColors(
    success = SuccessLight,
    onSuccess = PureWhite,
    successContainer = SuccessContainerLight,
    warning = WarningLight,
    onWarning = PureWhite,
    warningContainer = WarningContainerLight,
    error = ErrorLight,
    onError = PureWhite,
    errorContainer = ErrorContainerLight,
)

val DarkObsyncSemanticColors = ObsyncSemanticColors(
    success = SuccessDark,
    onSuccess = PureBlack,
    successContainer = SuccessContainerDark,
    warning = WarningDark,
    onWarning = PureBlack,
    warningContainer = WarningContainerDark,
    error = ErrorDark,
    onError = PureBlack,
    errorContainer = ErrorContainerDark,
)

val LocalObsyncSemanticColors = staticCompositionLocalOf { LightObsyncSemanticColors }
