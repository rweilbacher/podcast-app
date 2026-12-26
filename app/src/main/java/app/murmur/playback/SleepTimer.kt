package app.murmur.playback

import kotlinx.coroutines.flow.MutableStateFlow

sealed interface Sleep {
    data object Off : Sleep
    data object EndOfEpisode : Sleep
    /** [atMs] is on the `SystemClock.elapsedRealtime` clock. */
    data class At(val atMs: Long) : Sleep
}

/** Shared by the app and the playback service, which run in one process. */
object SleepTimer {
    val state = MutableStateFlow<Sleep>(Sleep.Off)
}
