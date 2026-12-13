package com.agon.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

val Lime = Color(0xFFCCF868)
val Ink = Color(0xFF121510)
val Sun = Color(0xFFFFB949)
val LightColors = lightColorScheme(
    primary = Color(0xFF42650C), onPrimary = Color.White, primaryContainer = Color(0xFFE5F8C2), onPrimaryContainer = Color(0xFF294900),
    secondary = Color(0xFF47634B), onSecondary = Color.White, secondaryContainer = Color(0xFFE6EDD9), onSecondaryContainer = Ink,
    tertiary = Color(0xFFAD541A), background = Color(0xFFF5F6F2), onBackground = Ink,
    surface = Color.White, onSurface = Ink, onSurfaceVariant = Color(0xFF62675F), surfaceVariant = Color(0xFFE8EBE2),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF4F6F1), surfaceContainer = Color(0xFFEDF0E8),
    surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE1E6D9), surfaceTint = Color.Transparent,
    outline = Color(0xFF868C80), outlineVariant = Color(0xFFE1E5DB), error = Color(0xFFB82A35),
    inverseSurface = Color(0xFF23251F), inverseOnSurface = Color.White, inversePrimary = Lime
)
val DarkColors = darkColorScheme(
    primary = Lime, onPrimary = Ink, primaryContainer = Color(0xFF303E21), onPrimaryContainer = Color(0xFFDAFE94),
    secondary = Color(0xFFBDD8B0), onSecondary = Ink, secondaryContainer = Color(0xFF384335), onSecondaryContainer = Color(0xFFE3EBD9),
    tertiary = Sun, background = Color(0xFF101112), onBackground = Color(0xFFF6F7F4),
    surface = Color(0xFF1D1F21), onSurface = Color(0xFFF6F7F4), onSurfaceVariant = Color(0xFFA6AAAA), surfaceVariant = Color(0xFF333637),
    surfaceContainerLowest = Color(0xFF0A0B0C), surfaceContainerLow = Color(0xFF232527), surfaceContainer = Color(0xFF2B2D2F),
    surfaceContainerHigh = Color(0xFF202224), surfaceContainerHighest = Color(0xFF393C3E), surfaceTint = Color.Transparent,
    outline = Color(0xFF878D8E), outlineVariant = Color(0xFF303335), error = Color(0xFFFF8B88),
    inverseSurface = Color(0xFFE9EEE3), inverseOnSurface = Ink, inversePrimary=Color(0xFF365912)
)
