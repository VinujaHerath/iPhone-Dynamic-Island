package com.vinujaherath.dynamicisland.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD),
    onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF444746),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3E7EE),
    onSecondaryContainer = Color(0xFF1F1F1F),
    background = Color(0xFFF3F6FA),
    onBackground = Color(0xFF111318),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111318),
    surfaceVariant = Color(0xFFE7ECF4),
    onSurfaceVariant = Color(0xFF44474E),
    outline = Color(0xFFC4C9D4),
    outlineVariant = Color(0xFFE0E4EC),
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFA8C7FA),
    onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF0842A0),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFFC4C7C5),
    onSecondary = Color(0xFF2D302F),
    secondaryContainer = Color(0xFF21262E),
    onSecondaryContainer = Color(0xFFE3E3E3),
    background = Color(0xFF0E1014),
    onBackground = Color(0xFFE8ECF2),
    surface = Color(0xFF161920),
    onSurface = Color(0xFFE8ECF2),
    surfaceVariant = Color(0xFF20252E),
    onSurfaceVariant = Color(0xFFB4BAC5),
    outline = Color(0xFF39404D),
    outlineVariant = Color(0xFF262B34),
)

private val IslandTypography = Typography(
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.1).sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

@Composable
fun DynamicIslandTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = IslandTypography,
        content = content,
    )
}
