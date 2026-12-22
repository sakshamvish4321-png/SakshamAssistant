package com.saksham.cailin.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

data class SakshamPalette(
    val background: Color,
    val foreground: Color,
    val secondary: Color,
    val divider: Color,
    val isDark: Boolean
)

val DarkSakshamPalette = SakshamPalette(
    background = Color(0xFF000000),
    foreground = Color(0xFFFFFFFF),
    secondary = Color(0xFF808080),
    divider = Color(0xFF262626),
    isDark = true
)

val LightSakshamPalette = SakshamPalette(
    background = Color(0xFFFFFFFF),
    foreground = Color(0xFF000000),
    secondary = Color(0xFF808080),
    divider = Color(0xFFD9D9D9),
    isDark = false
)

val LocalSakshamPalette = staticCompositionLocalOf { DarkSakshamPalette }

object SakshamTextStyles {
    val body = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Light,
        fontSize = 16.sp,
        lineHeight = 22.sp
    )

    val rowTitle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Light,
        fontSize = 17.sp,
        lineHeight = 22.sp
    )

    val caption = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Light,
        fontSize = 13.sp,
        lineHeight = 18.sp
    )

    val statusMono = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        letterSpacing = 2.4.sp,
        lineHeight = 16.sp
    )

    val actionMono = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        letterSpacing = 1.6.sp
    )
}

@Composable
fun SakshamTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkSakshamPalette else LightSakshamPalette
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            background = palette.background,
            surface = palette.background,
            onBackground = palette.foreground,
            onSurface = palette.foreground,
            outline = palette.divider
        )
    } else {
        lightColorScheme(
            background = palette.background,
            surface = palette.background,
            onBackground = palette.foreground,
            onSurface = palette.foreground,
            outline = palette.divider
        )
    }

    CompositionLocalProvider(LocalSakshamPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
