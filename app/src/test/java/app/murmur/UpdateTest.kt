package app.murmur

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.murmur.update.UpdateState
import app.murmur.update.UpdateWorker
import app.murmur.update.Updates
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.security.MessageDigest
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpdateTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val server = MockWebServer().apply { start() }
    private val apk = ByteArray(200_000) { (it % 251).toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    @After fun stop() = server.close()

    private fun updates(current: String) = Updates(app, OkHttpClient(), current, server.url("/latest").toString())

    private fun answer(version: String, digest: String = "\"sha256:$hash\"") = server.enqueue(
        MockResponse.Builder().body(
            """{"tag_name":"v$version","assets":[{"name":"notes.txt","size":1,"browser_download_url":"x"},
            {"name":"podcasts-$version.apk","size":${apk.size},"digest":$digest,"browser_download_url":"${server.url("/app.apk")}"}]}""",
        ).build(),
    )

    private fun file(bytes: ByteArray = apk) = server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())

    @Test fun `versions compare by number`() {
        assertTrue(Updates.isNewer("0.10.0", "0.9.0"))
        assertTrue(Updates.isNewer("1.0", "0.9.9"))
        assertTrue(Updates.isNewer("0.9.1", "0.9"))
        assertFalse(Updates.isNewer("0.9.0", "0.9.0"))
        assertFalse(Updates.isNewer("0.9.0", "0.10.0"))
    }

    /** Otherwise the app would install the same version again every night. */
    @Test fun `the app knows its own version`() =
        assertEquals(app.packageManager.getPackageInfo(app.packageName, 0).versionName, BuildInfo.VERSION)

    @Test fun `only a newer version counts`() = runBlocking {
        answer("0.9.0")
        assertNull(updates("0.9.0").newer())
        answer("0.9.1")
        assertEquals("0.9.1", updates("0.9.0").newer()?.version)
    }

    @Test fun `a download is checked and then kept`() = runBlocking {
        answer("0.9.1")
        file()
        val updates = updates("0.9.0")
        val release = updates.newer()!!
        assertArrayEquals(apk, updates.download(release).readBytes())
        assertArrayEquals(apk, updates.download(release).readBytes())
        assertEquals(2, server.requestCount)
    }

    @Test fun `a damaged download isn't used`() {
        answer("0.9.1")
        file(apk.copyOf().also { it[500] = 0 })
        val updates = updates("0.9.0")
        assertThrows(Updates.UpdateException::class.java) { runBlocking { updates.download(updates.newer()!!) } }
    }

    @Test fun `a release without a digest still installs`() = runBlocking {
        answer("0.9.1", "null")
        assertNull(updates("0.9.0").newer()!!.sha256)
    }

    @Test fun `nothing is installed at night without permission or while the app is in use`() = runBlocking {
        val updates = updates("0.9.0")
        answer("0.9.1")
        file()
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        assertEquals(Updates.Night.NOT_ALLOWED, updates.nightly().first)
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        updates.visible = true
        answer("0.9.1")
        assertEquals(Updates.Night.BUSY, updates.nightly().first)
        assertTrue(app.packageManager.packageInstaller.mySessions.isEmpty())
        assertEquals(UpdateState.Idle, updates.state.value)
        updates.visible = false
        answer("0.9.1")
        assertEquals(Updates.Night.DONE, updates.nightly().first)
        assertEquals(UpdateState.Installing("0.9.1"), updates.state.value)
        assertFalse(updates.asked)
    }

    @Test fun `the check waits for the next four in the morning`() {
        val zone = ZoneId.of("Europe/Berlin")
        assertEquals(60, UpdateWorker.untilFour(ZonedDateTime.of(2026, 12, 28, 3, 0, 0, 0, zone)).toMinutes())
        assertEquals(24 * 60, UpdateWorker.untilFour(ZonedDateTime.of(2026, 12, 28, 4, 0, 0, 0, zone)).toMinutes())
        assertEquals(11 * 60, UpdateWorker.untilFour(ZonedDateTime.of(2026, 12, 28, 17, 0, 0, 0, zone)).toMinutes())
    }
}
