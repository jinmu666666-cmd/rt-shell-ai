package com.rtshell.aiworkbench.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object WorkbenchColors {
    val Background = Color(0xFF090C10)
    val Surface = Color(0xFF11161D)
    val SurfaceElevated = Color(0xFF1A222D)
    val SurfaceHighlight = Color(0xFF212B38)
    val Border = Color(0xFF26303D)
    val BorderSubtle = Color(0xFF1B232E)

    val Emerald = Color(0xFF10B981)
    val EmeraldDim = Color(0xFF064E3B)
    val Cyan = Color(0xFF06B6D4)
    val CyanDim = Color(0xFF164E63)
    val Amber = Color(0xFFF59E0B)
    val AmberDim = Color(0xFF78350F)
    val Red = Color(0xFFF87171)
    val RedDim = Color(0xFF7F1D1D)
    val Crimson = Color(0xFFDC2626)

    val TextPrimary = Color(0xFFE6EDF3)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)

    val HeaderGradient = Brush.horizontalGradient(
        colors = listOf(Color(0xFF11161D), Color(0xFF13222A), Color(0xFF11161D))
    )
    val AccentBannerGradient = Brush.horizontalGradient(
        colors = listOf(Color(0xFF0D2821), Color(0xFF0F2532))
    )
}

private val WorkbenchDarkColorScheme = darkColorScheme(
    primary = WorkbenchColors.Emerald,
    onPrimary = Color(0xFF041F17),
    primaryContainer = WorkbenchColors.EmeraldDim,
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = WorkbenchColors.Cyan,
    onSecondary = Color(0xFF042229),
    secondaryContainer = WorkbenchColors.CyanDim,
    onSecondaryContainer = Color(0xFFA5F3FC),
    tertiary = WorkbenchColors.Amber,
    onTertiary = Color(0xFF261500),
    background = WorkbenchColors.Background,
    onBackground = WorkbenchColors.TextPrimary,
    surface = WorkbenchColors.Surface,
    onSurface = WorkbenchColors.TextPrimary,
    surfaceVariant = WorkbenchColors.SurfaceElevated,
    onSurfaceVariant = WorkbenchColors.TextSecondary,
    surfaceContainerLowest = Color(0xFF070A0E),
    surfaceContainerLow = Color(0xFF0D1117),
    surfaceContainer = WorkbenchColors.Surface,
    surfaceContainerHigh = WorkbenchColors.SurfaceElevated,
    surfaceContainerHighest = WorkbenchColors.SurfaceHighlight,
    outline = WorkbenchColors.Border,
    outlineVariant = WorkbenchColors.BorderSubtle,
    inverseSurface = WorkbenchColors.SurfaceHighlight,
    inverseOnSurface = WorkbenchColors.TextPrimary,
    inversePrimary = WorkbenchColors.Emerald,
    error = WorkbenchColors.Red,
    onError = Color(0xFF2B0707),
    errorContainer = WorkbenchColors.RedDim,
    onErrorContainer = Color(0xFFFECACA)
)

val WorkbenchTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        color = WorkbenchColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        color = WorkbenchColors.TextPrimary
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = WorkbenchColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        color = WorkbenchColors.TextPrimary
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = WorkbenchColors.TextSecondary
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        color = WorkbenchColors.TextPrimary
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        color = WorkbenchColors.TextSecondary
    )
)

val TerminalTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 17.sp,
    color = WorkbenchColors.TextPrimary
)

@Composable
fun RtShellAiTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = WorkbenchDarkColorScheme,
        typography = WorkbenchTypography,
        content = content
    )
}
