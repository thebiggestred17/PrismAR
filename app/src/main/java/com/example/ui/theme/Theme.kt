package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val PrismDarkColorScheme =
  darkColorScheme(
    primary = OpticalCyan,
    onPrimary = ObsidianVoid,
    primaryContainer = Color(0xFF0C354D),
    onPrimaryContainer = OpticalCyanBright,
    secondary = OpticalTeal,
    onSecondary = ObsidianVoid,
    secondaryContainer = Color(0xFF0C3B38),
    onSecondaryContainer = Color(0xFF99F6E4),
    tertiary = HudAmber,
    onTertiary = ObsidianVoid,
    background = ObsidianVoid,
    onBackground = TextPrimary,
    surface = DeepSpaceSurface,
    onSurface = TextPrimary,
    surfaceVariant = ElevatedGlassSurface,
    onSurfaceVariant = TextSecondary,
    outline = HairlineBorder,
    error = SignalCoral,
    onError = ObsidianVoid,
  )

@Composable
fun PrismARTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = PrismDarkColorScheme,
    typography = PrismTypography,
    content = content,
  )
}
