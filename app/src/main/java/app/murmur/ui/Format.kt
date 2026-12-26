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

fun size(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.getDefault(), "%.1f GB", bytes / 1e9)
    else -> "${(bytes / 1e6).toLong().coerceAtLeast(1)} MB"
}

fun plain(html: String): String =
    HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().replace("\uFFFC", "").trim()

/** The line under an episode title. */
fun EpisodeRow.detail(positionMs: Long = this.positionMs): String = listOf(
    if (local) "" else date(publishedAt),
    when {
        played -> "Played"
        positionMs > 0 && durationMs > 0 -> "${length((durationMs - positionMs).coerceAtLeast(0))} left"
        durationMs > 0 -> length(durationMs)
        else -> ""
    },
).filter { it.isNotEmpty() }.joinToString("  ·  ")
