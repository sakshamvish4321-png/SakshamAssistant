package com.cailin.assistant.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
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
    val glowCyan: Color = Color(0xFF7DD3FC),
    val glassSurface: Color = Color(0xCC132033),
    val isLiquidGlass: Boolean = true
)

val DarkCailinPalette = CailinPalette(
    background = Color(0xFF0A111E),
    foreground = Color(0xFFF4F8FF),
    secondary = Color(0xFF9FB3C8),
    divider = Color(0xFF23344D),
    accent = Color(0xFF7DD3FC),
    isDark = true,
    sakuraPink = Color(0xFFFF8FAB),
    glowCyan = Color(0xFF38BDF8),
    glassSurface = Color(0xC2132033),
    isLiquidGlass = true
)

val LightCailinPalette = CailinPalette(
    background = Color(0xFFF2F6FC),
    foreground = Color(0xFF0F172A),
    secondary = Color(0xFF52637A),
    divider = Color(0xFFCFE0F5),
    accent = Color(0xFF0284C7),
    isDark = false,
    sakuraPink = Color(0xFFEC4899),
    glowCyan = Color(0xFF0EA5E9),
    glassSurface = Color(0xD9FFFFFF),
    isLiquidGlass = true
)

val LocalCailinPalette = staticCompositionLocalOf { DarkCailinPalette }

object CailinTextStyles {
    val pixelTitle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    )

    val pixelSection = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        letterSpacing = 0.8.sp,
        lineHeight = 16.sp
    )

    val body = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.sp
    )

    val rowTitle = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp
    )

    val statusMono = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.4.sp,
        lineHeight = 16.sp
    )

    val actionMono = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        letterSpacing = 0.3.sp
    )
}

fun resolveCailinPalette(
    darkTheme: Boolean,
    preset: ThemePreset = if (darkTheme) ThemePreset.PIXEL_WATER_GLASS else ThemePreset.PAPER,
    customAccentHex: String = "#7DD3FC"
): CailinPalette {
    return when (preset) {
        ThemePreset.PIXEL_WATER_GLASS -> DarkCailinPalette
        ThemePreset.OBSIDIAN -> CailinPalette(
            background = Color(preset.bgHex),
            foreground = Color(preset.fgHex),
            secondary = Color(preset.secondaryHex),
            divider = Color(preset.dividerHex),
            accent = Color(preset.accentHex),
            isDark = true,
            glassSurface = Color(0xBD101622),
            isLiquidGlass = true
        )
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
                LightCailinPalette.copy(accent = accentColor, glowCyan = accentColor, isLiquidGlass = true)
            }
        }
        else -> CailinPalette(
            background = Color(preset.bgHex),
            foreground = Color(preset.fgHex),
            secondary = Color(preset.secondaryHex),
            divider = Color(preset.dividerHex),
            accent = Color(preset.accentHex),
            isDark = preset.isDark,
            isLiquidGlass = true
        )
    }
}

/**
 * Google Pixel + Water Glassical (Liquid Glass) backdrop gradient.
 */
@Composable
fun Modifier.waterGlassBackground(): Modifier {
    val palette = LocalCailinPalette.current
    val brush = if (palette.isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF0E1B2E),
                palette.background,
                Color(0xFF08101C)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFFE7F2FF),
                palette.background,
                Color(0xFFF9FBFF)
            )
        )
    }
    return this.background(brush)
}

/**
 * Translucent Water-Glass surface with top specular rim, refractive cyan/sakura tint,
 * and smooth Pixel card geometry. Works cleanly in both Dark and Light modes.
 */
@Composable
fun Modifier.liquidGlassSurface(
    shape: Shape = RoundedCornerShape(24.dp),
    borderWidth: Dp = 1.dp,
    highlight: Boolean = false
): Modifier {
    val palette = LocalCailinPalette.current
    val fillBrush = if (palette.isDark) {
        if (highlight) {
            Brush.verticalGradient(
                colors = listOf(
                    Color(0xCC1E3554),
                    Color(0xA6132238),
                    Color(0xBA182D47)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    Color(0xB818273E),
                    Color(0x940E1828),
                    Color(0xA6122034)
                )
            )
        }
    } else {
        if (highlight) {
            Brush.verticalGradient(
                colors = listOf(
                    Color(0xEBFFFFFF),
                    Color(0xCCF0F8FF),
                    Color(0xDEE3F1FF)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    Color(0xD9FFFFFF),
                    Color(0xBFF3F8FF),
                    Color(0xCCF8FBFF)
                )
            )
        }
    }

    val borderBrush = if (palette.isDark) {
        Brush.linearGradient(
            colors = if (highlight) {
                listOf(
                    Color.White.copy(alpha = 0.34f),
                    palette.glowCyan.copy(alpha = 0.68f),
                    palette.sakuraPink.copy(alpha = 0.42f)
                )
            } else {
                listOf(
                    Color.White.copy(alpha = 0.22f),
                    palette.glowCyan.copy(alpha = 0.28f),
                    palette.divider.copy(alpha = 0.55f)
                )
            }
        )
    } else {
        Brush.linearGradient(
            colors = if (highlight) {
                listOf(
                    Color.White.copy(alpha = 0.95f),
                    palette.accent.copy(alpha = 0.55f),
                    palette.glowCyan.copy(alpha = 0.35f)
                )
            } else {
                listOf(
                    Color.White.copy(alpha = 0.88f),
                    palette.divider.copy(alpha = 0.85f),
                    palette.glowCyan.copy(alpha = 0.22f)
                )
            }
        )
    }

    return this
        .clip(shape)
        .background(fillBrush, shape)
        .border(borderWidth, borderBrush, shape)
}

@Composable
fun Modifier.waterGlassPill(highlight: Boolean = false): Modifier =
    liquidGlassSurface(shape = CircleShape, borderWidth = 1.dp, highlight = highlight)

@Composable
fun CailinTheme(
    darkTheme: Boolean,
    themePreset: ThemePreset = if (darkTheme) ThemePreset.PIXEL_WATER_GLASS else ThemePreset.PAPER,
    customAccentHex: String = "#7DD3FC",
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
            surface = palette.glassSurface,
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
