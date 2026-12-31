package com.example.collagemaker.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val StudioBackdrop = Color(0xFF111214)
val StudioSurface = Color(0xFF1B1C1F)
val StudioSurfaceElevated = Color(0xFF25272C)
val StudioBorder = Color(0xFF32353C)
val StudioTextPrimary = Color(0xFFF3F4F6)
val StudioTextSecondary = Color(0xFFA0A5B1)
val StudioAccent = Color(0xFF8AB4FF)
val StudioAccentContainer = Color(0xFF243452)
val StudioDanger = Color(0xFFFF6B6B)

private val CollageDarkColorScheme = darkColorScheme(
    primary = StudioAccent,
    onPrimary = Color(0xFF0A1931),
    primaryContainer = StudioAccentContainer,
    onPrimaryContainer = Color(0xFFDCE8FF),
    secondary = Color(0xFF7CE0C3),
    onSecondary = Color(0xFF062A20),
    background = StudioBackdrop,
    onBackground = StudioTextPrimary,
    surface = StudioSurface,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioSurfaceElevated,
    onSurfaceVariant = StudioTextSecondary,
    outline = StudioBorder,
    error = StudioDanger,
    onError = Color(0xFF2A0404)
)

@Composable
fun CollageMakerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CollageDarkColorScheme,
        content = content
    )
}
