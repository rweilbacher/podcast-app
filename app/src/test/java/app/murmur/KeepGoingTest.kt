package app.murmur

import android.app.Application
import android.net.ConnectivityManager
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.test.utils.robolectric.CapturingRenderersFactory
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.media3.common.util.Clock
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import app.murmur.playback.KeepGoing
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** A morning without a connection: whoever has pressed play gets to hear something in the end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class KeepGoingTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val audio = javaClass.getResource("/two-minutes.mp3")!!.readBytes()
    private val scope = MainScope()
    @Volatile private var online = false
    private lateinit var player: ExoPlayer
    private lateinit var keepGoing: KeepGoing

    /** With [tries], the player itself gives up after that many. */
    private fun start(tries: Int) {
        val sources = DataSource.Factory {
            object : DataSource by ByteArrayDataSource(audio) {
                private val data = ByteArrayDataSource(audio)
                override fun open(spec: DataSpec): Long = if (online) data.open(spec) else throw UnknownHostException("no network")
                override fun read(buffer: ByteArray, offset: Int, length: Int) = data.read(buffer, offset, length)
                override fun getUri() = data.uri
                override fun close() = data.close()
            }
        }
        // Waits an hour between tries, so that only a fresh start can help.
        val stubborn = object : DefaultLoadErrorHandlingPolicy(tries) {
            override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo) = 3600_000L
        }
        player = ExoPlayer.Builder(app, CapturingRenderersFactory(app, Clock.DEFAULT))
            .setMediaSourceFactory(DefaultMediaSourceFactory(sources, DefaultExtractorsFactory()).setLoadErrorHandlingPolicy(stubborn)).build()
        keepGoing = KeepGoing(app, player, scope).also { it.start() }
        player.setMediaItem(MediaItem.fromUri("http://x/a.mp3"))
        player.prepare()
        player.play()
    }

    @After fun stop() {
        keepGoing.stop()
        player.release()
        scope.cancel()
    }

    private fun wait(ms: Long, until: () -> Boolean = { false }) {
        var left = ms
        while (left > 0 && !until()) {
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            // The player's own thread runs in real time.
            Thread.sleep(15)
            left -= 100
        }
    }

    /** Sound is on its way. The fake decoder sometimes gets stuck with everything loaded, so this doesn't wait for "ready". */
    private fun assertPlays() {
        wait(20_000) { player.bufferedPosition > 10_000 }
        assertTrue("loaded to ${player.bufferedPosition}", player.bufferedPosition > 10_000)
        assertTrue(player.playWhenReady)
    }

    @Test fun `starts as soon as the network is back`() {
        start(tries = 1_000)
        wait(10_000)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        online = true
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).networkCallbacks.forEach {
            it.onAvailable(app.getSystemService(ConnectivityManager::class.java).activeNetwork!!)
        }
        assertPlays()
    }

    @Test fun `tries again after the player has given up`() {
        start(tries = 0)
        wait(3_000) { player.playerError != null }
        assertNotNull(player.playerError)
        online = true
        assertPlays()
    }

    @Test fun `pressing play while it waits tries again, and pressing twice doesn't`() {
        start(tries = 1_000)
        wait(1_000)
        assertFalse("only just begun", keepGoing.pressed())
        wait(6_000)
        assertTrue(keepGoing.pressed())
        assertFalse("a second press right after means stop", keepGoing.pressed())
        wait(6_000)
        online = true
        assertTrue(keepGoing.pressed())
        assertPlays()
    }

    @Test fun `stays quiet when the listener paused meanwhile`() {
        start(tries = 0)
        wait(3_000) { player.playerError != null }
        player.pause()
        online = true
        wait(20_000)
        assertFalse(player.playWhenReady)
        assertEquals(Player.STATE_IDLE, player.playbackState)
    }
}
