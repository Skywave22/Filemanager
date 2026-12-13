package com.agon.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.agon.app.R

val ValeFont = FontFamily(
    Font(R.font.dm_regular, FontWeight.Normal), Font(R.font.dm_medium, FontWeight.Medium),
    Font(R.font.dm_semibold, FontWeight.SemiBold), Font(R.font.dm_bold, FontWeight.Bold), Font(R.font.dm_heavy, FontWeight.ExtraBold)
)
private fun type(size: Int, line: Int, weight: FontWeight, spacing: Float = 0f) = TextStyle(
    fontFamily = ValeFont, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.sp
)
private val Fonts = Typography(
    headlineLarge = type(30, 38, FontWeight.ExtraBold, -1.2f), headlineMedium = type(27, 34, FontWeight.ExtraBold, -.95f),
    headlineSmall = type(23, 30, FontWeight.Bold, -.72f), titleLarge = type(20, 26, FontWeight.Bold, -.58f),
    titleMedium = type(16, 22, FontWeight.SemiBold, -.28f), titleSmall = type(14, 20, FontWeight.SemiBold, -.18f),
    bodyLarge = type(16, 24, FontWeight.Normal), bodyMedium = type(14, 20, FontWeight.Normal),
    bodySmall = type(13, 18, FontWeight.Normal), labelLarge = type(15, 20, FontWeight.SemiBold, -.1f),
    labelMedium = type(13, 18, FontWeight.Medium, -.08f), labelSmall = type(12, 16, FontWeight.Medium, -.06f)
)

@Composable
fun AgonAppTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, typography = Fonts, content = content)
}
