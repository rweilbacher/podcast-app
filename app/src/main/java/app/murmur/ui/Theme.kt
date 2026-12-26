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

private val Night = darkColorScheme(
    primary = Color(0xFFD6E66B), onPrimary = Color(0xFF1B2106),
    primaryContainer = Color(0xFF2E3A1C), onPrimaryContainer = Color(0xFFE3EFA0),
    secondaryContainer = Color(0xFF26312C), onSecondaryContainer = Color(0xFFDDE7E0),
    background = Color(0xFF0F1513), onBackground = Color(0xFFE9EFEA),
    surface = Color(0xFF0F1513), onSurface = Color(0xFFE9EFEA),
    surfaceVariant = Color(0xFF26312C), onSurfaceVariant = Color(0xFF9DABA3),
    surfaceContainerLowest = Color(0xFF0B100E), surfaceContainerLow = Color(0xFF151C19),
    surfaceContainer = Color(0xFF19211E), surfaceContainerHigh = Color(0xFF1F2925),
    surfaceContainerHighest = Color(0xFF27322D), outline = Color(0xFF6F7D75), outlineVariant = Color(0xFF2B3631),
    error = Color(0xFFFF9C8A), onError = Color(0xFF4A0D04),
)

private val Day = lightColorScheme(
    primary = Color(0xFF2B5B43), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCEB8A), onPrimaryContainer = Color(0xFF1E2A08),
    secondaryContainer = Color(0xFFDFE8DC), onSecondaryContainer = Color(0xFF1D2A22),
    background = Color(0xFFF4F7F1), onBackground = Color(0xFF16201B),
    surface = Color(0xFFF4F7F1), onSurface = Color(0xFF16201B),
    surfaceVariant = Color(0xFFE1E8DE), onSurfaceVariant = Color(0xFF57655D),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFFAFCF8),
    surfaceContainer = Color(0xFFECF1E9), surfaceContainerHigh = Color(0xFFE5EBE2),
    surfaceContainerHighest = Color(0xFFDDE5DA), outline = Color(0xFF7B8981), outlineVariant = Color(0xFFD2DBCF),
    error = Color(0xFFB3301B), onError = Color(0xFFFFFFFF),
)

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
