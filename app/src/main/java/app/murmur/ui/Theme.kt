package app.murmur.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.murmur.R

/**
 * Podcasts are orange. `primary` is the darker shade that stays readable as text, and `tertiary` the bright one for larger
 * areas with something white on it, such as the bar at the top and the play button.
 */
private val Night = darkColorScheme(
    primary = Color(0xFFFF9360), onPrimary = Color(0xFF3A1700),
    primaryContainer = Color(0xFF5A2510), onPrimaryContainer = Color(0xFFFFDBCB),
    secondaryContainer = Color(0xFF40302A), onSecondaryContainer = Color(0xFFF6E3D9),
    tertiary = Color(0xFFF0702A), onTertiary = Color(0xFF2B1000),
    background = Color(0xFF141211), onBackground = Color(0xFFEFEAE7),
    surface = Color(0xFF141211), onSurface = Color(0xFFEFEAE7),
    surfaceVariant = Color(0xFF322D2A), onSurfaceVariant = Color(0xFFB0A7A1),
    surfaceContainerLowest = Color(0xFF0E0C0B), surfaceContainerLow = Color(0xFF1B1817),
    surfaceContainer = Color(0xFF211D1B), surfaceContainerHigh = Color(0xFF2A2523),
    surfaceContainerHighest = Color(0xFF352F2C), outline = Color(0xFF857A74), outlineVariant = Color(0xFF3B3431),
    error = Color(0xFFFFA4A4), onError = Color(0xFF4A0808),
)

private val Day = lightColorScheme(
    primary = Color(0xFFB84209), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDACA), onPrimaryContainer = Color(0xFF4A1C00),
    secondaryContainer = Color(0xFFFFE4D8), onSecondaryContainer = Color(0xFF4A2510),
    tertiary = Color(0xFFE0570F), onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFFFFFFF), onBackground = Color(0xFF221D1A),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF221D1A),
    surfaceVariant = Color(0xFFEDE8E5), onSurfaceVariant = Color(0xFF685F5A),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFFBF9F8),
    surfaceContainer = Color(0xFFF6F3F1), surfaceContainerHigh = Color(0xFFF0ECE9),
    surfaceContainerHighest = Color(0xFFE8E2DE), outline = Color(0xFF8C817B), outlineVariant = Color(0xFFDDD5D0),
    error = Color(0xFFB3142B), onError = Color(0xFFFFFFFF),
)

/** The bar at the top and the status bar above it: orange by day, and dark with orange writing at night. */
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
fun MurmurTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (isSystemInDarkTheme()) Night else Day,
    typography = Type,
    shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(20.dp)),
    content = content,
)
