package app.murmur

import android.app.Application
import androidx.room.Room
import app.murmur.data.Direction
import app.murmur.data.MurmurDb
import app.murmur.data.Repository
import app.murmur.data.Settings
import app.murmur.download.Downloads
import app.murmur.net.Directory
import app.murmur.playback.PlaybackLog
import app.murmur.update.UpdateWorker
import app.murmur.update.Updates
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class MurmurApp : Application(), SingletonImageLoader.Factory {
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder().header("User-Agent", "Murmur/${BuildInfo.VERSION} (Android podcast app)").build(),
                )
            }
            .build()
    }
    val db: MurmurDb by lazy {
        Room.databaseBuilder(this, MurmurDb::class.java, "murmur.db")
            .addMigrations(MurmurDb.MIGRATION_1_2, MurmurDb.migration2to3(settings.direction.value == Direction.UP), MurmurDb.MIGRATION_3_4).build()
    }
    val settings: Settings by lazy { Settings(this) }
    val directory: Directory by lazy { Directory(http) }
    val repo: Repository by lazy { Repository(this, db, http, directory, settings) }
    val updates: Updates by lazy { Updates(this, http) }

    override fun onCreate() {
        super.onCreate()
        PlaybackLog.start(this)
        Downloads.scheduleRefresh(this)
        UpdateWorker.schedule(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
            .crossfade(true)
            .build()
}

object BuildInfo {
    const val VERSION = "0.9.0"
}
