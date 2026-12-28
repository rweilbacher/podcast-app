package app.murmur

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.FakeClock
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.CapturingRenderersFactory
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import app.murmur.playback.Streams
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeoutException

/** Plays from servers that answer in awkward ways. Whatever they do, the listener must not end up back at the start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StreamTest {
    @get:Rule val codecs: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    private val audio = javaClass.getResource("/two-minutes.mp3")!!.readBytes()
    private val server = MockWebServer().apply { start() }
    private val clock = FakeClock(/* isAutoAdvancing = */ true)
    private lateinit var player: ExoPlayer

    @After fun stop() {
        if (::player.isInitialized) player.release()
        server.close()
    }

    /** [ranges] says whether the server can send part of a file, and [length] whether it says how long the file is. */
    private fun play(ranges: Boolean, length: Boolean, drops: Boolean = false, startMs: Long = 0, failures: Int = 0, code: Int = 503) {
        server.dispatcher = object : Dispatcher() {
            var first = true
            var failed = 0
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (failed++ < failures) return MockResponse.Builder().code(code).build()
                val from = request.headers["Range"]?.let { Regex("bytes=(\\d+)-").find(it) }?.groupValues?.get(1)?.toInt()
                val part = ranges && from != null
                val start = if (part) from!! else 0
                val broken = drops && first
                val body = Buffer().write(audio, start, if (broken) audio.size / 2 else audio.size - start)
                val response = MockResponse.Builder().code(if (part) 206 else 200)
                if (length) response.body(body).setHeader("Content-Length", audio.size - start) else response.chunkedBody(body, 8_000)
                // Everything up to the middle arrives, and then the connection ends without the rest.
                if (broken) response.onResponseEnd(SocketEffect.CloseSocket())
                if (part) response.addHeader("Content-Range", "bytes $from-${audio.size - 1}/${audio.size}")
                first = false
                return response.build()
            }
        }
        load(startMs)
    }

    private fun load(startMs: Long) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        player = TestExoPlayerBuilder(context).setClock(clock)
            .setRenderersFactory(CapturingRenderersFactory(context, clock))
            .setMediaSourceFactory(Streams.sources(context, OkHttpClient())).build()
        player.setMediaItem(MediaItem.fromUri(server.url("/a.mp3").toString()), startMs)
        player.prepare()
        run { untilState(Player.STATE_READY) }
    }

    /**
     * The fake clock sometimes stops while real network threads are at work, and mostly goes on after a nudge. In about one
     * run in ten it stays stopped, whatever the app does, and the test for a dropped connection fails with "state 2".
     */
    private fun run(until: TestPlayerRunHelper.PlayerRunResult.() -> Unit) {
        repeat(20) {
            try {
                return TestPlayerRunHelper.run(player).ignoringNonFatalErrors().withTimeoutMs(5_000).until()
            } catch (_: TimeoutException) {
                clock.advanceTime(10)
            }
        }
        error("state ${player.playbackState} at ${player.currentPosition}, buffered ${player.bufferedPosition}")
    }

    private fun assertAt(ms: Long) =
        assertTrue("at ${player.currentPosition}, expected about $ms", player.currentPosition in ms - 1_500..ms + 1_500)

    private fun resumesAndSkips(ranges: Boolean, length: Boolean) {
        play(ranges, length, startMs = 40_000)
        assertAt(40_000)
        player.seekTo(player.currentPosition + 30_000)
        run { untilState(Player.STATE_READY) }
        assertAt(70_000)
        player.play()
        run { (this as TestPlayerRunHelper.ExoPlayerRunResult).untilPositionAtLeast(75_000) }
        assertAt(75_000)
    }

    @Test fun `an ordinary server`() = resumesAndSkips(ranges = true, length = true)
    @Test fun `no length, but parts on request`() = resumesAndSkips(ranges = true, length = false)
    @Test fun `a length, but only whole files`() = resumesAndSkips(ranges = false, length = true)
    @Test fun `no length and only whole files`() = resumesAndSkips(ranges = false, length = false)

    @Test fun `keeps trying while the server can't be reached`() {
        play(ranges = true, length = true, startMs = 40_000, failures = 12)
        assertAt(40_000)
    }

    @Test fun `carries on without a network after the app was stopped`() {
        play(ranges = true, length = true, startMs = 40_000)
        player.play()
        run { (this as TestPlayerRunHelper.ExoPlayerRunResult).untilPositionAtLeast(45_000) }
        player.release()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().code(404).build()
        }
        load(45_000)
        player.play()
        run { (this as TestPlayerRunHelper.ExoPlayerRunResult).untilPositionAtLeast(60_000) }
        assertAt(60_000)
    }

    @Test fun `gives up at once when the episode is gone`() {
        assertThrows(ExoPlaybackException::class.java) { play(ranges = true, length = true, failures = 1, code = 404) }
    }

    @Test fun `a dropped connection`() {
        play(ranges = true, length = true, drops = true)
        player.play()
        run { untilState(Player.STATE_ENDED) }
        assertTrue("ended at ${player.currentPosition}", player.currentPosition > 115_000)
    }
}
