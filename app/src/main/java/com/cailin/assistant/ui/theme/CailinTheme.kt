package com.cailin.assistant.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cailin.assistant.data.PersonalizationStore
import com.cailin.assistant.data.ThemePreset

data class CailinPalette(
    val background: Color,
    val foreground: Color,
    val secondary: Color,
    val divider: Color,
    val accent: Color,
    val isDark: Boolean,
    val sakuraPink: Color = Color(0xFFFF8FAB),
    val glowCyan: Color = Color(0xFF22D3EE),
    val glassSurface: Color = Color(0xFF0D1422),
    val isLiquidGlass: Boolean = false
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
    preset: ThemePreset = if (darkTheme) ThemePreset.LIQUID_SAKURA_CYAN else ThemePreset.PAPER,
    customAccentHex: String = "#22D3EE"
): CailinPalette {
    return when (preset) {
        ThemePreset.OBSIDIAN -> DarkCailinPalette
        ThemePreset.PAPER -> LightCailinPalette
        ThemePreset.LIQUID_SAKURA_CYAN -> CailinPalette(
            background = Color(preset.bgHex),
            foreground = Color(preset.fgHex),
            secondary = Color(preset.secondaryHex),
            divider = Color(preset.dividerHex),
            accent = Color(preset.accentHex),
            isDark = true,
            sakuraPink = Color(0xFFFF8FAB),
            glowCyan = Color(0xFF22D3EE),
            glassSurface = Color(0xB80E1627),
            isLiquidGlass = true
        )
        ThemePreset.CUSTOM -> {
            val accentColor = Color(PersonalizationStore.parseColorLong(customAccentHex))
            if (darkTheme) {
                DarkCailinPalette.copy(accent = accentColor, glowCyan = accentColor, isLiquidGlass = true)
            } else {
                LightCailinPalette.copy(accent = accentColor, glowCyan = accentColor)
            }
        }
        else -> CailinPalette(
            background = Color(preset.bgHex),
            foreground = Color(preset.fgHex),
            secondary = Color(preset.secondaryHex),
            divider = Color(preset.dividerHex),
            accent = Color(preset.accentHex),
            isDark = preset.isDark,
            isLiquidGlass = preset.isDark
        )
    }
}

@Composable
fun Modifier.liquidGlassSurface(
    shape: Shape = RoundedCornerShape(16.dp),
    borderWidth: Dp = 1.dp,
    highlight: Boolean = false
): Modifier {
    val palette = LocalCailinPalette.current
    val fillBrush = if (palette.isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xCC121B2E),
                Color(0xA6090E1A)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                palette.background.copy(alpha = 0.96f),
                palette.background.copy(alpha = 0.88f)
            )
        )
    }
    val borderBrush = Brush.linearGradient(
        colors = if (highlight) {
            listOf(
                palette.sakuraPink.copy(alpha = 0.72f),
                palette.glowCyan.copy(alpha = 0.68f),
                palette.sakuraPink.copy(alpha = 0.48f)
            )
        } else {
            listOf(
                palette.sakuraPink.copy(alpha = 0.36f),
                palette.glowCyan.copy(alpha = 0.32f),
                palette.divider.copy(alpha = 0.55f)
            )
        }
    )
    return this
        .clip(shape)
        .background(fillBrush, shape)
        .border(borderWidth, borderBrush, shape)
}

@Composable
fun CailinTheme(
    darkTheme: Boolean,
    themePreset: ThemePreset = if (darkTheme) ThemePreset.LIQUID_SAKURA_CYAN else ThemePreset.PAPER,
    customAccentHex: String = "#22D3EE",
    content: @Composable () -> Unit
) {
    val targetPalette = resolveCailinPalette(darkTheme, themePreset, customAccentHex)
    val animSpec = tween<Color>(durationMillis = 360, easing = FastOutSlowInEasing)
    val bg by animateColorAsState(targetPalette.background, animSpec, label = "theme_bg")
    val fg by animateColorAsState(targetPalette.foreground, animSpec, label = "theme_fg")
    val sec by animateColorAsState(targetPalette.secondary, animSpec, label = "theme_sec")
    val div by animateColorAsState(targetPalette.divider, animSpec, label = "theme_div")
    val acc by animateColorAsState(targetPalette.accent, animSpec, label = "theme_acc")
    val palette = targetPalette.copy(
        background = bg,
        foreground = fg,
        secondary = sec,
        divider = div,
        accent = acc
    )
    val colorScheme = if (palette.isDark) {
        darkColorScheme(
            background = palette.background,
            surface = palette.glassSurface,
            primary = palette.accent,
            secondary = palette.glowCyan,
            onBackground = palette.foreground,
            onSurface = palette.foreground,
            outline = palette.divider
        )
    } else {
        lightColorScheme(
            background = palette.background,
            surface = palette.background,
            primary = palette.accent,
            secondary = palette.glowCyan,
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
