package app.murmur.ui

import android.text.format.DateUtils
import androidx.core.text.HtmlCompat
import app.murmur.data.EpisodeRow
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** `1:02:03` or `4:05`. */
fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

/** `1 hr 5 min` or `42 min`. */
fun length(ms: Long): String {
    val min = (ms + 30_000) / 60_000
    return when {
        min < 1 -> "under a min"
        min < 60 -> "$min min"
        min % 60 == 0L -> "${min / 60} hr"
        else -> "${min / 60} hr ${min % 60} min"
    }
}

fun date(ms: Long): String {
    if (ms <= 0) return ""
    if (DateUtils.isToday(ms)) return "Today"
    if (DateUtils.isToday(ms + DateUtils.DAY_IN_MILLIS)) return "Yesterday"
    val sameYear = Calendar.getInstance().get(Calendar.YEAR) == Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.YEAR)
    return SimpleDateFormat(if (sameYear) "d MMM" else "d MMM yyyy", Locale.getDefault()).format(Date(ms))
}

/** `Aug 2024`. */
fun month(ms: Long): String =
    if (ms <= 0) "" else SimpleDateFormat("MMM yyyy", Locale.getDefault()).format(Date(ms))

fun size(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.getDefault(), "%.1f GB", bytes / 1e9)
    else -> "${(bytes / 1e6).toLong().coerceAtLeast(1)} MB"
}

fun plain(html: String): String =
    HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().replace("\uFFFC", "").trim()

fun count(n: Int, thing: String) = "$n $thing${if (n == 1) "" else "s"}"

/** `#12`, or `S2 E12` in shows with seasons. */
fun EpisodeRow.numberLabel(): String? = number?.let { if (season != null) "S$season E$it" else "#$it" }

/** The line under an episode title. Places with a check mark leave out the word with [sayPlayed]. */
fun EpisodeRow.detail(positionMs: Long = this.positionMs, sayPlayed: Boolean = true): String = listOf(
    numberLabel().orEmpty(),
    if (local) "" else date(publishedAt),
    when {
        played && sayPlayed -> "Played"
        !played && positionMs > 0 && durationMs > 0 -> "${length((durationMs - positionMs).coerceAtLeast(0))} left"
        durationMs > 0 -> length(durationMs)
        else -> ""
    },
).filter { it.isNotEmpty() }.joinToString("  ·  ")
