package com.aaron.nasmoviestv.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import com.aaron.nasmoviestv.data.AppSettings
import com.aaron.nasmoviestv.data.ThemePreset

/** Palette-specific structural surfaces of the Guide: no fixed blue chrome on other themes. */
@Immutable
data class GuideColors(
    val canvas: Color, val drawer: Color, val channel: Color, val programme: Color,
    val onAir: Color, val header: Color, val focus: Color, val onFocus: Color, val muted: Color,
)

/** Shared palette and semantic colors. Errors, live badges and recording dots retain their signal colors. */
@Immutable
data class AppColors(
    val accent: Color,
    val bgTop: Color, val bgMid: Color, val bgBottom: Color, val glow: Color,
    val guide: GuideColors,
    val card: Color = Color.White.copy(alpha = 0.07f),
    val cardStroke: Color = Color.White.copy(alpha = 0.10f),
    val muted: Color = Color(0xFFB8C2CC).copy(alpha = 0.68f),
    val dim: Color = Color(0xFFB8C2CC).copy(alpha = 0.5f),
    val live: Color = Color(0xFFE5484D),
    val record: Color = Color(0xFFFF5A5F),
    val favorite: Color = Color(0xFF6EE7E0),
    val success: Color = Color(0xFF4CD38A),
    val nowLine: Color = Color(0xFF39DDCF),
    val focus: Color = Color(0xFF6EE7E0),
    val cell: Color = Color(0xFF28545C).copy(alpha = 0.60f),
    val cellNow: Color = Color(0xFF287C77).copy(alpha = 0.65f),
) {
    val onAccent get() = accessibleInk(accent)
    val onFocus get() = accessibleInk(focus)
    val cellSelected get() = Brush.verticalGradient(listOf(accent, lerp(accent, bgBottom, 0.28f)))
}

val LocalAppColors = staticCompositionLocalOf { colorsFor(AppSettings()) }

private fun accessibleInk(background: Color): Color =
    if (background.luminance() > 0.179f) Color.Black else Color.White

fun colorsFor(s: AppSettings): AppColors {
    val p = s.themePreset
    val accent = Color(s.customAccent ?: p.accent)
    val top = Color(p.bgTop)
    val mid = Color(p.bgMid)
    val bottom = Color(p.bgBottom)
    val glow = Color(p.glow)
    val focus = lerp(accent, Color.White, 0.34f)
    val stockBlue = p == ThemePreset.DEEP_BLUE
    val guideFocus = if (stockBlue && s.customAccent == null) Color(0xFFE1EFFC) else lerp(accent, Color.White, 0.52f)
    val guide = if (stockBlue) GuideColors(
        canvas = Color(0xFF0B2146), drawer = Color(0xFF0D2955), channel = Color(0xFF15355E),
        programme = Color(0xFF174177), onAir = Color(0xFF205998), header = Color(0xFF214C80),
        focus = guideFocus, onFocus = accessibleInk(guideFocus), muted = Color(0xFFB9D7F1),
    ) else GuideColors(
        canvas = lerp(bottom, glow, 0.14f),
        drawer = lerp(mid, glow, 0.23f),
        channel = lerp(mid, glow, 0.36f),
        programme = lerp(mid, glow, 0.48f),
        onAir = lerp(lerp(mid, glow, 0.60f), accent, 0.14f),
        header = lerp(mid, glow, 0.63f),
        focus = guideFocus,
        onFocus = accessibleInk(guideFocus),
        muted = lerp(accent, Color.White, 0.70f),
    )
    return AppColors(
        accent = accent, bgTop = top, bgMid = mid, bgBottom = bottom, glow = glow, guide = guide,
        card = lerp(mid, glow, 0.34f), cardStroke = lerp(glow, accent, 0.38f).copy(alpha = 0.45f),
        muted = lerp(accent, Color.White, 0.72f), dim = lerp(lerp(accent, Color.White, 0.62f), mid, 0.24f),
        focus = focus, favorite = focus, nowLine = focus, cell = guide.programme, cellNow = guide.onAir,
    )
}

@Composable
fun NASMoviesTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val c = colorsFor(settings)
    val scheme = darkColorScheme(
        primary = c.accent, onPrimary = c.onAccent, secondary = c.accent, onSecondary = c.onAccent, background = c.bgBottom, surface = c.bgMid,
        onSurface = Color.White, onBackground = Color.White, surfaceVariant = c.card, onSurfaceVariant = c.muted,
        border = c.accent, inverseSurface = Color.White, inverseOnSurface = c.bgBottom,
    )
    // No colour in the styles: Text then follows LocalContentColor (white by default, dark on white buttons).
    val base = TextStyle()
    val typo = Typography(
        displayMedium = base.copy(fontSize = 40.sp, fontWeight = FontWeight.Bold),
        headlineLarge = base.copy(fontSize = 34.sp, fontWeight = FontWeight.Bold),
        headlineMedium = base.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold),
        headlineSmall = base.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
        titleLarge = base.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = base.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
        titleSmall = base.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = base.copy(fontSize = 18.sp),
        bodyMedium = base.copy(fontSize = 16.sp),
        bodySmall = base.copy(fontSize = 14.sp),
        labelLarge = base.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        labelMedium = base.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
        labelSmall = base.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    )
    CompositionLocalProvider(LocalAppColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = typo) {
            CompositionLocalProvider(androidx.tv.material3.LocalContentColor provides Color.White, content = content)
        }
    }
}

/** App background: radial highlight top-right over a navy vertical gradient (mockup BASE_CSS). */
@Composable
fun Backdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val c = LocalAppColors.current
    Box(
        modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(c.bgTop, c.bgMid, c.bgBottom)))
            .background(Brush.radialGradient(listOf(c.glow, c.glow.copy(alpha = 0f)), center = Offset(1650f, 0f), radius = 1100f)),
        content = content,
    )
}

/** Stable two-colour gradient per name (channel logo placeholders / posters without art). */
fun gradientFor(name: String): Brush {
    val palettes = listOf(
        0xFFE5484D to 0xFFA4161A, 0xFF30A46C to 0xFF18794E, 0xFFF5A524 to 0xFFC26A00, 0xFFE93D82 to 0xFFA61E5C,
        0xFF12A594 to 0xFF0B6E63, 0xFF46A758 to 0xFF2A7E3B, 0xFFF76B15 to 0xFFBD4B00, 0xFF3E63DD to 0xFF2742A6,
        0xFF8E4EC6 to 0xFF5F2D91, 0xFF0090FF to 0xFF0062B1, 0xFFD6409F to 0xFF9E1C6E, 0xFF2B9A66 to 0xFF136B45,
    )
    val h = name.fold(0) { acc, ch -> acc * 31 + ch.code }
    val (a, b) = palettes[Math.floorMod(h, palettes.size)]
    return Brush.linearGradient(listOf(Color(a), Color(b)))
}
