package app.murmur.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.murmur.R

private fun Color.towards(other: Color, share: Float) = lerp(this, other, share)

private fun contrast(a: Color, b: Color): Float {
    val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
    return (light + 0.05f) / (dark + 0.05f)
}

/** The nearest shade that can be read as small text on [paper]. */
private fun Color.readableOn(paper: Color): Color {
    val ink = if (paper.luminance() > 0.5f) Color.Black else Color.White
    return (0..20).map { towards(ink, it * 0.05f) }.first { contrast(it, paper) >= 4.5f }
}

/** White on the accent, as podcast apps do it, unless the accent is too light for that. */
private fun inkOn(accent: Color) = if (contrast(accent, Color.White) >= 2.3f) Color.White else accent.towards(Color.Black, 0.85f)

/**
 * Everything coloured comes from the one colour chosen in the settings. `tertiary` is that colour itself, for areas such as
 * the bar at the top and the play button, and `primary` is the shade of it that stays readable as text.
 */
private fun night(accent: Color): ColorScheme {
    val paper = Color(0xFF141211)
    val primary = accent.readableOn(Color(0xFF211D1B))
    return darkColorScheme(
        primary = primary, onPrimary = accent.towards(Color.Black, 0.8f),
        primaryContainer = accent.towards(paper, 0.65f), onPrimaryContainer = accent.towards(Color.White, 0.8f),
        secondaryContainer = accent.towards(Color(0xFF352F2C), 0.85f), onSecondaryContainer = accent.towards(Color.White, 0.85f),
        tertiary = accent, onTertiary = inkOn(accent),
        background = paper, onBackground = Color(0xFFEFEAE7), surface = paper, onSurface = Color(0xFFEFEAE7),
        surfaceVariant = Color(0xFF322D2A), onSurfaceVariant = Color(0xFFB0A7A1),
        surfaceContainerLowest = Color(0xFF0E0C0B), surfaceContainerLow = Color(0xFF1B1817),
        surfaceContainer = Color(0xFF211D1B), surfaceContainerHigh = Color(0xFF2A2523),
        surfaceContainerHighest = Color(0xFF352F2C), outline = Color(0xFF857A74), outlineVariant = Color(0xFF3B3431),
        error = Color(0xFFFFA4A4), onError = Color(0xFF4A0808),
    )
}

private fun day(accent: Color) = lightColorScheme(
    primary = accent.readableOn(Color.White), onPrimary = Color.White,
    primaryContainer = accent.towards(Color.White, 0.78f), onPrimaryContainer = accent.towards(Color.Black, 0.7f),
    secondaryContainer = accent.towards(Color.White, 0.84f), onSecondaryContainer = accent.towards(Color.Black, 0.7f),
    tertiary = accent, onTertiary = inkOn(accent),
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF221D1A),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF221D1A),
    surfaceVariant = Color(0xFFEDE8E5), onSurfaceVariant = Color(0xFF685F5A),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFFBF9F8),
    surfaceContainer = Color(0xFFF6F3F1), surfaceContainerHigh = Color(0xFFF0ECE9),
    surfaceContainerHighest = Color(0xFFE8E2DE), outline = Color(0xFF8C817B), outlineVariant = Color(0xFFDDD5D0),
    error = Color(0xFFB3142B), onError = Color(0xFFFFFFFF),
)

/** The bar at the top and the status bar above it: coloured by day, and dark with coloured writing at night. */
val barColor @Composable get() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.tertiary
val onBarColor @Composable get() = if (isSystemInDarkTheme()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onTertiary

@OptIn(ExperimentalTextApi::class)
private fun family(res: Int) = FontFamily(
    listOf(400, 500, 600, 700).map {
        Font(res, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it)))
    },
)

val Display = family(R.font.bricolage)
private val Body = family(R.font.figtree)

private fun display(size: Int, line: Int, weight: Int = 600) =
    TextStyle(fontFamily = Display, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = (-0.01 * size).sp)

private fun body(size: Int, line: Int, weight: Int = 400) =
    TextStyle(fontFamily = Body, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp)

private val Type = Typography(
    displaySmall = display(34, 38, 700), headlineLarge = display(30, 34, 700), headlineMedium = display(26, 30),
    headlineSmall = display(22, 27), titleLarge = display(20, 25), titleMedium = body(16, 21, 600),
    titleSmall = body(14, 18, 600), bodyLarge = body(16, 24), bodyMedium = body(14, 20), bodySmall = body(13, 17),
    labelLarge = body(14, 18, 600), labelMedium = body(12, 16, 500), labelSmall = body(11, 14, 500),
)

@Composable
fun MurmurTheme(accent: Int, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = remember(accent, dark) { Color(accent or OPAQUE).let { if (dark) night(it) else day(it) } }
    MaterialTheme(scheme, shapes, Type, content)
}

const val OPAQUE = 0xFF shl 24

private val shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(20.dp))
