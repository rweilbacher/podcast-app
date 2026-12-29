package app.murmur.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Which way the playing list moves when an episode ends. */
enum class Direction { DOWN, UP }

/** What a headset's next and previous buttons do. */
enum class HeadsetSkip { TIME, EPISODE }

class Setting<T>(initial: T, private val save: (T) -> Unit) {
    private val state = MutableStateFlow(initial)
    val flow: StateFlow<T> = state.asStateFlow()
    var value: T
        get() = state.value
        set(new) {
            state.value = new
            save(new)
        }
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun int(key: String, default: Int) = Setting(prefs.getInt(key, default)) { prefs.edit { putInt(key, it) } }
    private fun bool(key: String, default: Boolean) =
        Setting(prefs.getBoolean(key, default)) { prefs.edit { putBoolean(key, it) } }

    private inline fun <reified E : Enum<E>> enum(key: String, default: E): Setting<E> {
        val stored = prefs.getString(key, null)
        return Setting(enumValues<E>().firstOrNull { it.name == stored } ?: default) {
            prefs.edit { putString(key, it.name) }
        }
    }

    val skipForwardSec = int("skipForward", 30)
    val skipBackSec = int("skipBack", 15)
    /** Which way the current playing list runs. Set from the show when its list starts. */
    val direction = enum("direction", Direction.DOWN)
    val headsetSkip = enum("headsetSkip", HeadsetSkip.TIME)
    val speed = Setting(prefs.getFloat("speed", 1f)) { prefs.edit { putFloat("speed", it) } }
    val skipSilence = bool("skipSilence", false)
    val continuous = bool("continuous", true)
    val wifiOnlyDownloads = bool("wifiOnly", true)
    val deletePlayedDownloads = bool("deletePlayed", false)
    val nightlyUpdates = bool("nightlyUpdates", true)

    /** The episode last loaded in the player. Survives restarts, so it is what a headset press resumes. */
    val currentEpisode = Setting(prefs.getLong("current", 0L)) { prefs.edit { putLong("current", it) } }

    /** The colour of the app, as RRGGBB. */
    val accent = int("accent", DEFAULT_ACCENT)

    /** Where the playing list came from, such as `show:12:desc`. */
    val queueSource = Setting(prefs.getString("queueSource", "").orEmpty()) {
        prefs.edit { putString("queueSource", it) }
    }

    companion object {
        const val DEFAULT_ACCENT = 0xE0570F
    }
}
