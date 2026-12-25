package com.cailin.assistant.ui.theme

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
import com.cailin.assistant.data.PersonalizationStore
import com.cailin.assistant.data.ThemePreset

data class CailinPalette(
    val background: Color,
    val foreground: Color,
    val secondary: Color,
    val divider: Color,
    val accent: Color,
    val isDark: Boolean
)

val DarkCailinPalette = CailinPalette(
    background = Color(0xFF000000),
    foreground = Color(0xFFFFFFFF),
    secondary = Color(0xFF808080),
    divider = Color(0xFF262626),
    accent = Color(0xFFFFFFFF),
    isDark = true
)

val LightCailinPalette = CailinPalette(
    background = Color(0xFFFFFFFF),
    foreground = Color(0xFF000000),
    secondary = Color(0xFF808080),
    divider = Color(0xFFD9D9D9),
    accent = Color(0xFF000000),
    isDark = false
)

val LocalCailinPalette = staticCompositionLocalOf { DarkCailinPalette }

object CailinTextStyles {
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

fun resolveCailinPalette(
    darkTheme: Boolean,
    preset: ThemePreset = if (darkTheme) ThemePreset.OBSIDIAN else ThemePreset.PAPER,
    customAccentHex: String = "#38BDF8"
): CailinPalette {
    return when (preset) {
        ThemePreset.OBSIDIAN -> DarkCailinPalette
        ThemePreset.PAPER -> LightCailinPalette
        ThemePreset.CUSTOM -> {
            val accentColor = Color(PersonalizationStore.parseColorLong(customAccentHex))
            if (darkTheme) {
                DarkCailinPalette.copy(accent = accentColor)
            } else {
                LightCailinPalette.copy(accent = accentColor)
            }
        }
        else -> CailinPalette(
            background = Color(preset.bgHex),
            foreground = Color(preset.fgHex),
            secondary = Color(preset.secondaryHex),
            divider = Color(preset.dividerHex),
            accent = Color(preset.accentHex),
            isDark = preset.isDark
        )
    }
}

@Composable
fun CailinTheme(
    darkTheme: Boolean,
    themePreset: ThemePreset = if (darkTheme) ThemePreset.OBSIDIAN else ThemePreset.PAPER,
    customAccentHex: String = "#38BDF8",
    content: @Composable () -> Unit
) {
    val palette = resolveCailinPalette(darkTheme, themePreset, customAccentHex)
    val colorScheme = if (palette.isDark) {
        darkColorScheme(
            background = palette.background,
            surface = palette.background,
            primary = palette.accent,
            onBackground = palette.foreground,
            onSurface = palette.foreground,
            outline = palette.divider
        )
    } else {
        lightColorScheme(
            background = palette.background,
            surface = palette.background,
            primary = palette.accent,
            onBackground = palette.foreground,
            onSurface = palette.foreground,
            outline = palette.divider
        )
    }

    CompositionLocalProvider(LocalCailinPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            content = content
        )
    }
}
