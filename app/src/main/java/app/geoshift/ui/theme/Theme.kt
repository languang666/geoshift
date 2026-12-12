package app.geoshift.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.geoshift.data.ThemeMode

/*
 * Geoshift design theme — see DESIGN.md at the repo root.
 * Colours: periwinkle brand + mint "simulating" green (matches the launcher icon).
 * Structure (after Uber's map-first system): pill-shaped controls, flat hairline cards,
 * solid floating surfaces with a short shadow only for things that sit on the map.
 */

/** Tint colours (Fresh & Energetic palette, light / dark variants picked by [Palette]). */
class Palette(
    val blue: Color, val green: Color, val red: Color, val orange: Color, val yellow: Color,
    val teal: Color, val indigo: Color, val purple: Color, val pink: Color, val gray: Color,
    /** Hairline separators inside grouped lists. */
    val separator: Color,
    /** Fill behind controls (segmented control track, search field). */
    val fill: Color,
    /** Solid surfaces floating over the map (search bar, tool groups, bottom cards) and their hairline rim. */
    val glass: Color,
    val glassEdge: Color,
    val dark: Boolean,
)

private val LightPalette = Palette(
    blue = Color(0xFF5367E8), green = Color(0xFF008F70), red = Color(0xFFD93645), orange = Color(0xFFFF9F43),
    yellow = Color(0xFFFFD166), teal = Color(0xFF06D6A0), indigo = Color(0xFF6C5CE7), purple = Color(0xFFA29BFE),
    pink = Color(0xFFFF6584), gray = Color(0xFF8C8CA1),
    separator = Color(0xFFE8EAF0), fill = Color(0x0D283B63),
    glass = Color(0xFFFFFFFF), glassEdge = Color(0x1417191F), dark = false,
)

private val DarkPalette = Palette(
    blue = Color(0xFF8999FF), green = Color(0xFF36D6A4), red = Color(0xFFFF747C), orange = Color(0xFFFFA94D),
    yellow = Color(0xFFFFE066), teal = Color(0xFF38D9A9), indigo = Color(0xFF9775FA), purple = Color(0xFFB197FC),
    pink = Color(0xFFFF8787), gray = Color(0xFFA6A7B5),
    separator = Color(0xFF2C3038), fill = Color(0x1A8999FF),
    glass = Color(0xFF1B1D22), glassEdge = Color(0x1AFFFFFF), dark = true,
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

/** Brand / action colour (Energetic Periwinkle). */
val Indigo = Color(0xFF5367E8)
/** "Simulating" green: vibrant fresh mint green. */
val Success = Color(0xFF008F70)
val Warning = Color(0xFFFF9F43)
val Danger = Color(0xFFD93645)


private val Light = lightColorScheme(
    primary = LightPalette.blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEEF0FE),
    onPrimaryContainer = Color(0xFF2C3575),
    secondary = Color(0xFF8C8CA1),
    secondaryContainer = Color(0xFFEFF1F8),
    onSecondaryContainer = Color(0xFF2D2E3A),
    tertiary = LightPalette.green,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE2F9F3),
    onTertiaryContainer = Color(0xFF005B44),
    background = Color(0xFFF5F6F8),
    onBackground = Color(0xFF17191F),
    surface = Color.White,
    onSurface = Color(0xFF17191F),
    surfaceVariant = Color(0xFFF0F2FA),
    onSurfaceVariant = Color(0xFF646C7A),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFF5F6F8),
    surfaceContainerHigh = Color(0xFFEFF1F8),
    surfaceContainerHighest = Color(0xFFE5E8F3),
    outline = Color(0xFFC7CBDD),
    outlineVariant = Color(0xFFE8EAF0),
    error = LightPalette.red,
)

private val Dark = darkColorScheme(
    primary = DarkPalette.blue,
    onPrimary = Color(0xFF101634),
    primaryContainer = Color(0xFF252F53),
    onPrimaryContainer = Color(0xFFD8DCFF),
    secondary = Color(0xFFA6A7B5),
    secondaryContainer = Color(0xFF262A33),
    onSecondaryContainer = Color(0xFFEDEDF5),
    tertiary = DarkPalette.green,
    onTertiary = Color.Black,
    tertiaryContainer = Color(0xFF0E382D),
    onTertiaryContainer = Color(0xFFB8F3E2),
    background = Color(0xFF101114),
    onBackground = Color.White,
    surface = Color(0xFF1B1D22),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF24262D),
    onSurfaceVariant = Color(0xFFA1A7B3),
    surfaceContainerLowest = Color(0xFF0D0E11),
    surfaceContainerLow = Color(0xFF1B1D22),
    surfaceContainer = Color(0xFF1B1D22),
    surfaceContainerHigh = Color(0xFF262931),
    surfaceContainerHighest = Color(0xFF30343D),
    outline = Color(0xFF606674),
    outlineVariant = Color(0xFF2C3038),
    error = DarkPalette.red,
)

/** Interactive elements are pills (CircleShape); cards 18, bottom sheets 24 (DESIGN.md §3). */
private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** iOS text styles: Large Title 30, Title 28/22/20, Headline 17 semibold, Body 17, Subhead 15, Footnote 13, Caption 12. */
private val AppType = Typography().let { t ->
    fun s(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, track: Double = 0.0) =
        TextStyle(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = track.sp)
    t.copy(
        displaySmall = s(30, 37, FontWeight.Bold, 0.4),
        headlineLarge = s(30, 37, FontWeight.Bold, 0.4),
        headlineMedium = s(28, 34, FontWeight.Bold, 0.36),
        headlineSmall = s(30, 37, FontWeight.Bold, 0.37),
        titleLarge = s(22, 28, FontWeight.Bold, 0.35),
        titleMedium = s(17, 22, FontWeight.SemiBold, -0.41),
        titleSmall = s(15, 20, FontWeight.SemiBold, -0.24),
        bodyLarge = s(17, 22, track = -0.41),
        bodyMedium = s(15, 20, track = -0.24),
        bodySmall = s(13, 18, track = -0.08),
        labelLarge = s(15, 20, FontWeight.SemiBold, -0.24),
        labelMedium = s(13, 18, FontWeight.Normal, -0.08),
        labelSmall = s(12, 16, FontWeight.Medium, 0.07),
    )
}

@Composable
fun isDark(theme: ThemeMode): Boolean = when (theme) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@Composable
fun GeoshiftTheme(theme: ThemeMode, content: @Composable () -> Unit) {
    val dark = isDark(theme)
    CompositionLocalProvider(LocalPalette provides if (dark) DarkPalette else LightPalette) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, shapes = AppShapes, typography = AppType, content = content)
    }
}

/** The current system palette. */
val palette: Palette @Composable get() = LocalPalette.current
