package app.murmur.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.murmur.data.Settings

/** Starting points: the current colour, Podcast Addict's orange, and a few neighbours. */
private val suggestions = listOf(Settings.DEFAULT_ACCENT, 0xF4842D, 0xEA6D14, 0xF26B1D, 0xD9480F, 0xF59E0B)

private fun hsv(rgb: Int) = FloatArray(3).also { android.graphics.Color.colorToHSV(rgb or OPAQUE, it) }
private fun code(rgb: Int) = "#%06X".format(rgb and 0xFFFFFF)

/** Changes the whole app while a finger is on a slider, and shows the code of the colour. */
@Composable
fun ColourPicker(model: AppModel) {
    val setting = model.settings.accent
    val accent by setting.flow.collectAsStateWithLifecycle()
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    // Kept apart from the setting, because grey and black have no hue to come back to.
    var parts by remember { mutableStateOf(hsv(accent).toList()) }
    fun pick(new: List<Float>) {
        parts = new
        setting.value = Color.hsv(new[0], new[1], new[2]).toArgb() and 0xFFFFFF
    }
    fun pick(rgb: Int) {
        parts = hsv(rgb).toList()
        setting.value = rgb
    }

    Column(Modifier.padding(horizontal = 20.dp)) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconPreview(Color(accent or OPAQUE))
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(code(accent), style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Changes the app at once, but not the icon on your home screen.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton({
                clipboard.setPrimaryClip(ClipData.newPlainText("Colour", code(accent)))
                model.say("Copied ${code(accent)}")
            }) { Text("Copy") }
        }
        Row(Modifier.padding(top = 14.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (rgb in suggestions) Box(
                Modifier.size(40.dp).clip(CircleShape).background(Color(rgb or OPAQUE))
                    .then(if (rgb == accent) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                    .clickable(onClickLabel = "Use this colour") { pick(rgb) }.semantics { contentDescription = code(rgb) },
            )
        }
        val (hue, strength, light) = parts
        Part("Hue", hue, 360f, List(13) { Color.hsv(it * 30f % 360f, 1f, 1f) }) { pick(listOf(it % 360f, strength, light)) }
        Part("Strength", strength, 1f, listOf(Color.hsv(hue, 0f, light), Color.hsv(hue, 1f, light))) { pick(listOf(hue, it, light)) }
        Part("Brightness", light, 1f, listOf(Color.Black, Color.hsv(hue, strength, 1f))) { pick(listOf(hue, strength, it)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Part(label: String, value: Float, end: Float, colours: List<Color>, onChange: (Float) -> Unit) {
    Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
    val state = remember { SliderState() }
    state.value = value / end
    Slider(
        state, { onChange(it * end) }, Modifier.semantics { contentDescription = label },
        thumb = {
            Box(
                Modifier.size(26.dp).background(Color.White, CircleShape)
                    .border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape),
            )
        },
        track = {
            Box(
                Modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(Brush.horizontalGradient(colours))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            )
        },
    )
}

/** The home screen icon as it would look in this colour. The measures are those of ic_launcher_foreground.xml. */
@Composable
private fun IconPreview(colour: Color) = Canvas(Modifier.size(64.dp).clip(CircleShape).background(colour)) {
    val unit = size.width / 72
    fun at(x: Float, y: Float) = Offset((x - 18) * unit, (y - 18) * unit)
    drawCircle(Color.White, 26 * unit, at(54f, 54f))
    drawCircle(colour, 4.7f * unit, at(45.2f, 62.8f))
    for (radius in listOf(13f, 22f)) drawArc(
        colour, -90f, 90f, useCenter = false, topLeft = at(45.2f - radius, 62.8f - radius),
        size = Size(2 * radius * unit, 2 * radius * unit), style = Stroke(5.2f * unit, cap = StrokeCap.Round),
    )
}
