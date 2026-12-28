package app.murmur

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.murmur.data.Direction
import app.murmur.data.MurmurDb
import app.murmur.data.Podcast
import app.murmur.data.Repository
import app.murmur.data.Settings
import app.murmur.net.Directory
import app.murmur.net.EpisodeNumbers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Episode numbers, the New screen, moving over from Podcast Addict, and updating from version 0.1. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UpgradeTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = Room.inMemoryDatabaseBuilder(app, MurmurDb::class.java).allowMainThreadQueries().build()
    private val http = OkHttpClient()
    private val settings = Settings(app)
    private val repo = Repository(app, db, http, Directory(http), settings)
    private val server = MockWebServer().apply { start() }
    private val day = 24 * 3600_000L
    private val now = System.currentTimeMillis()

    @After fun stop() {
        db.close()
        server.close()
    }

    /** An item `daysAgo to title`, with its guid taken from the title. */
    private fun feed(vararg items: Pair<Int, String>, extra: (String) -> String = { "" }) = items.joinToString(
        "", "<rss xmlns:itunes=\"http://www.itunes.com/dtds/podcast-1.0.dtd\"><channel><title>Show</title>", "</channel></rss>",
    ) { (ago, title) ->
        val date = SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US).format(Date(now - ago * day))
        "<item><title>$title</title><guid>id-$title</guid><pubDate>$date</pubDate><enclosure url=\"http://x/$title.mp3\"/>${extra(title)}</item>"
    }

    private fun serve(body: String) = server.enqueue(MockResponse.Builder().body(body).build())
    private suspend fun rows(id: Long) = db.episodes().ofPodcast(id).first()
    private suspend fun new() = db.episodes().latest().first().map { it.title }

    @Test fun `only episodes that come out after subscribing are new`() = runBlocking {
        serve(feed(3 to "B", 10 to "A"))
        val id = repo.open(server.url("/f").toString(), subscribe = true)
        assertEquals(emptyList<String>(), new())
        // C just came out. Old was listed again under another id.
        serve(feed(0 to "C", 3 to "B", 10 to "A", 400 to "Old"))
        repo.refresh(db.podcasts().get(id)!!)
        assertEquals(listOf("C"), new())
        // Coming back to a show starts afresh.
        repo.unsubscribe(db.podcasts().get(id)!!)
        repo.subscribe(id)
        assertEquals(emptyList<String>(), new())
    }

    @Test fun `subscribing after a look doesn't fill New`() = runBlocking {
        serve(feed(3 to "A"))
        val url = server.url("/f").toString()
        repo.open(url)
        serve(feed(0 to "B", 3 to "A"))
        repo.open(url, subscribe = true)
        assertEquals(emptyList<String>(), new())
    }

    @Test fun `episodes can be put on New by hand`() = runBlocking {
        serve(feed(3 to "B", 10 to "A"))
        val id = repo.open(server.url("/f").toString())
        val old = rows(id).single { it.title == "A" }
        db.episodes().setNew(old.id, true)
        assertEquals(listOf("A"), new())
        // It outlives the tidying of shows that were only looked at, and subscribing.
        db.podcasts().deletePreviews(now + day)
        repo.subscribe(id)
        assertEquals(listOf("A"), new())
        db.episodes().setNew(old.id, false)
        assertEquals(emptyList<String>(), new())
    }

    @Test fun `bookmarks ten episodes at most, in the order they were added`() = runBlocking {
        suspend fun saved() = db.episodes().saved().first().map { it.title }
        val old = feed(*(1..12).map { 2 * it to "F$it" }.toTypedArray())
        serve(old)
        val first = repo.open(server.url("/f").toString())
        serve(feed(3 to "G"))
        val second = repo.open(server.url("/g").toString())
        val ids = (rows(first) + rows(second)).associate { it.title to it.id }
        for (title in listOf("F1", "F2", "G")) { assertTrue(repo.setSaved(ids.getValue(title), true)); Thread.sleep(2) }
        assertEquals(listOf("F1", "F2", "G"), saved())

        for (n in 3..9) { assertTrue(repo.setSaved(ids.getValue("F$n"), true)); Thread.sleep(2) }
        assertFalse(repo.setSaved(ids.getValue("F10"), true))
        assertTrue("already there", repo.setSaved(ids.getValue("F1"), true))
        assertEquals(10, saved().size)

        // Played or taken off, both make room. Marking as unplayed changes nothing.
        repo.setPlayed(ids.getValue("G"), true)
        repo.setPlayed(ids.getValue("F1"), false)
        assertTrue(repo.setSaved(ids.getValue("F10"), true))
        repo.setSaved(ids.getValue("F2"), false)
        assertEquals(listOf("F1", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10"), saved())

        // They outlive a refresh, and the tidying of shows that were only looked at.
        serve(old)
        repo.refresh(db.podcasts().get(first)!!)
        db.podcasts().deletePreviews(System.currentTimeMillis() + day)
        assertEquals(9, saved().size)
        assertNull(db.podcasts().get(second))
    }

    @Test fun `previous and next go by release whatever the direction`() = runBlocking {
        serve(feed(*(1..5).map { it to "F$it" }.toTypedArray()))
        val show = repo.open(server.url("/f").toString(), subscribe = true)
        val ids = rows(show).associate { it.title to it.id }
        // Settings outlive the other tests of this class.
        suspend fun around() = repo.neighbours.first().let { it.previous?.title to it.next?.title }
        settings.currentEpisode.value = ids.getValue("F3")
        repo.setPlayed(ids.getValue("F4"), true)
        for (up in listOf(false, true)) for (oldest in listOf(false, true)) {
            repo.setPlayUp(show, up)
            repo.setOldestFirst(show, oldest)
            repo.queueShow(show, ids.getValue("F3"))
            assertEquals("up $up, oldest first $oldest", "F4" to "F2", around())
        }
        settings.currentEpisode.value = ids.getValue("F1")
        assertEquals("F2" to null, around())

        // F4 has been played, so playing down leaves it out, but the button still gets there.
        repo.setPlayUp(show, false)
        repo.setOldestFirst(show, false)
        settings.currentEpisode.value = ids.getValue("F3")
        repo.queueShow(show, ids.getValue("F3"))
        assertFalse(db.queue().rows().any { it.title == "F4" })
        repo.ensureQueued(ids.getValue("F4"))
        assertTrue(db.queue().rows().any { it.title == "F4" })

        // In a list of many shows, next is the one below.
        val mixed = listOf("F5", "F3", "F1").map { title -> rows(show).single { it.title == title } }
        repo.setQueue(mixed, ids.getValue("F3"), "latest", Direction.DOWN)
        assertEquals("F5" to "F1", around())
    }

    @Test fun `episodes leave Continue near the end, or when taken off until played again`() = runBlocking {
        suspend fun continuing() = db.episodes().inProgress().first().map { it.title }
        serve(feed(1 to "A", 2 to "B"))
        val ids = rows(repo.open(server.url("/f").toString())).associate { it.title to it.id }
        val (a, b) = ids.getValue("A") to ids.getValue("B")
        ids.values.forEach { db.episodes().saveDuration(it, 3600_000) }
        repo.left(a, 1800_000, now)
        repo.left(b, 3500_000, now)
        assertEquals(listOf("A"), continuing())
        db.episodes().setAside(a)
        assertEquals(emptyList<String>(), continuing())
        // Leaving it where it was isn't playing it.
        repo.left(a, 1800_000, now)
        assertEquals(emptyList<String>(), continuing())
        assertEquals(1800_000L, db.episodes().row(a)!!.positionMs)
        db.episodes().savePosition(a, 1805_000, now)
        assertEquals(listOf("A"), continuing())
    }

    @Test fun `Continue shows one episode per show, the last one heard`() = runBlocking {
        suspend fun continuing() = db.episodes().inProgress().first().map { it.title }
        serve(feed(1 to "A", 2 to "B"))
        val ids = rows(repo.open(server.url("/f").toString())).associate { it.title to it.id }
        serve(feed(1 to "C"))
        val other = rows(repo.open(server.url("/g").toString())).single().id
        val (a, b) = ids.getValue("A") to ids.getValue("B")
        db.episodes().savePosition(a, 1000, now)
        db.episodes().savePosition(other, 1000, now + 1)
        db.episodes().savePosition(b, 1000, now + 2)
        assertEquals(listOf("B", "C"), continuing())
        // Taking it off doesn't bring up the one before.
        db.episodes().setAside(b)
        assertEquals(listOf("C"), continuing())
        db.episodes().savePosition(a, 2000, now + 3)
        assertEquals(listOf("A", "C"), continuing())
        // Finishing it leaves the one before, unless that was taken off.
        repo.setPlayed(a, true)
        assertEquals(listOf("C"), continuing())
    }

    @Test fun `counts episodes when the feed has no numbers`() = runBlocking {
        serve(feed(1 to "Buttons", 8 to "Chairs"))
        val id = repo.open(server.url("/f").toString(), subscribe = true)
        assertEquals(listOf(2, 1), rows(id).map { it.number })
        serve(feed(0 to "String", 1 to "Buttons", 8 to "Chairs"))
        repo.refresh(db.podcasts().get(id)!!)
        assertEquals(listOf(3, 2, 1), rows(id).map { it.number })
    }

    @Test fun `takes numbers from the feed or the titles`() = runBlocking {
        serve(feed(1 to "Bonus", 2 to "Two", 3 to "One") { if (it == "Bonus") "" else "<itunes:season>1</itunes:season><itunes:episode>${if (it == "Two") 42 else 41}</itunes:episode>" })
        val id = repo.open(server.url("/f").toString())
        assertEquals(listOf(null, 42, 41), rows(id).map { it.number })
        // One season for the whole show says nothing.
        assertTrue(rows(id).all { it.season == null })
        serve(feed(1 to "Interview", 2 to "Ep. 12 The sea", 3 to "11: Chairs"))
        assertEquals(listOf(null, 12, 11), rows(repo.open(server.url("/g").toString())).map { it.number })
        assertEquals(7, EpisodeNumbers.fromTitle("The sea (#7)"))
        assertNull(EpisodeNumbers.fromTitle("2026-12-01 News"))
        assertNull(EpisodeNumbers.fromTitle("50 ways to leave"))
    }

    private fun backup(): File {
        val source = File(app.cacheDir, "source.db").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(source, null).use {
            it.execSQL("CREATE TABLE podcasts (_id INTEGER PRIMARY KEY, name TEXT, feed_url TEXT, subscribed_status INTEGER)")
            it.execSQL(
                "CREATE TABLE episodes (_id INTEGER PRIMARY KEY, name TEXT, podcast_id INTEGER, guid TEXT, download_url TEXT, " +
                    "seen_status INTEGER, position_to_resume INTEGER, duration_ms INTEGER, playbackDate INTEGER, publication_date INTEGER)",
            )
            it.execSQL("INSERT INTO podcasts VALUES (1, 'Show', '${server.url("/f")}', 1), (2, 'Left', '${server.url("/left")}', 0)")
            it.execSQL(
                """INSERT INTO episodes VALUES
                (1, 'ByGuid', 1, 'id-ByGuid', '', 1, 0, 60000, 5000, 0),
                (2, 'x', 1, 'other', 'https://x/ByUrl.mp3?t=1', 1, -1, 60000, -1, 0),
                (3, 'by title!', 1, NULL, NULL, 1, 0, 0, 7000, ${now - 3 * day}),
                (4, 'Started', 1, 'id-Started', '', 0, 30000, 60000, 9000, 0),
                (5, 'Unplayed', 1, 'id-Unplayed', '', 0, 0, 60000, -1, 0),
                (6, 'Gone', 1, 'id-Gone', '', 1, 0, 60000, 1, 0),
                (7, 'Heard here', 1, 'id-Here', '', 0, 20000, 60000, 1, 0)""",
            )
        }
        return File(app.cacheDir, "PodcastAddict_autoBackup.backup").also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("settings.xml")); zip.write("<a/>".toByteArray())
                zip.putNextEntry(ZipEntry("podcastAddict.db")); zip.write(source.readBytes())
            }
        }
    }

    @Test fun `brings over what was played in Podcast Addict`() = runBlocking {
        val feed = feed(1 to "ByGuid", 2 to "ByUrl", 3 to "By title", 4 to "Started", 5 to "Unplayed", 6 to "Here")
        serve(feed)
        val id = repo.open(server.url("/f").toString(), subscribe = true)
        val here = rows(id).single { it.title == "Here" }
        db.episodes().setPlayed(listOf(here.id), true)
        serve(feed)
        val result = repo.import(Uri.fromFile(backup()))
        assertEquals(listOf(1, 1, 3, 1), listOf(result.answered, result.shows, result.played, result.started))
        assertEquals(setOf("ByGuid", "ByUrl", "By title", "Here"), rows(id).filter { it.played }.map { it.title }.toSet())
        assertEquals(listOf("Started" to 30_000L), rows(id).filter { it.positionMs > 0 }.map { it.title to it.positionMs })
        assertEquals(listOf("Show"), db.podcasts().subscribed().map { it.title })
        // A second import changes nothing.
        serve(feed)
        assertEquals(0, repo.import(Uri.fromFile(backup())).played)
    }

    @Test fun `still reads opml`() = runBlocking {
        serve(feed(1 to "A"))
        val file = File(app.cacheDir, "a.opml").apply { writeText("<opml><body><outline text=\"Show\" xmlUrl=\"${server.url("/f")}\"/></body></opml>") }
        assertEquals(1, repo.import(Uri.fromFile(file)).answered)
    }

    @Test fun `keeps everything when updating from version 1`() {
        val name = "old.db"
        val path = app.getDatabasePath(name).apply { parentFile!!.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
            version1.forEach(old::execSQL)
            old.execSQL("INSERT INTO Podcast VALUES (1, 'http://x/f', 'Show', '', '', NULL, 1, 0, 0, $now, 'tag', NULL)")
            old.execSQL("INSERT INTO Episode VALUES (1, 1, 'g', 'One', '', 'http://x/1', NULL, 5, 60000, 0, 1234, 0, 99, 'DONE', '/f')")
            old.execSQL("INSERT INTO QueueItem VALUES (1, 0, 0)")
            old.version = 1
        }
        val new = Room.databaseBuilder(app, MurmurDb::class.java, name).addMigrations(MurmurDb.MIGRATION_1_2, MurmurDb.migration2to3(up = true), MurmurDb.MIGRATION_3_4).allowMainThreadQueries().build()
        runBlocking {
            val row = new.queue().rows().single()
            assertEquals(listOf("One", 1234L, "/f", null), listOf(row.title, row.positionMs, row.filePath, row.number))
            val podcast: Podcast = new.podcasts().get(1)!!
            assertNull(podcast.etag)
            assertTrue(podcast.playUp)
            assertTrue(podcast.refreshedAt in 1 until now)
            assertEquals(0, new.episodes().latest().first().size)
            assertEquals(0, new.episodes().saved().first().size)
        }
        new.close()
    }

    /** The tables exactly as version 0.1 made them. */
    private val version1 = listOf(
        "CREATE TABLE IF NOT EXISTS `Podcast` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `feedUrl` TEXT NOT NULL, `title` TEXT NOT NULL, `author` TEXT NOT NULL, `description` TEXT NOT NULL, `artworkUrl` TEXT, `subscribed` INTEGER NOT NULL, `oldestFirst` INTEGER NOT NULL, `autoDownload` INTEGER NOT NULL, `refreshedAt` INTEGER NOT NULL, `etag` TEXT, `lastModified` TEXT)",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_Podcast_feedUrl` ON `Podcast` (`feedUrl`)",
        "CREATE TABLE IF NOT EXISTS `Episode` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `podcastId` INTEGER NOT NULL, `guid` TEXT NOT NULL, `title` TEXT NOT NULL, `description` TEXT NOT NULL, `audioUrl` TEXT NOT NULL, `artworkUrl` TEXT, `publishedAt` INTEGER NOT NULL, `durationMs` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL, `positionMs` INTEGER NOT NULL, `played` INTEGER NOT NULL, `lastPlayedAt` INTEGER NOT NULL, `downloadState` TEXT NOT NULL, `filePath` TEXT, FOREIGN KEY(`podcastId`) REFERENCES `Podcast`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_Episode_podcastId_guid` ON `Episode` (`podcastId`, `guid`)",
        "CREATE INDEX IF NOT EXISTS `index_Episode_publishedAt` ON `Episode` (`publishedAt`)",
        "CREATE INDEX IF NOT EXISTS `index_Episode_downloadState` ON `Episode` (`downloadState`)",
        "CREATE TABLE IF NOT EXISTS `QueueItem` (`episodeId` INTEGER NOT NULL, `sortKey` INTEGER NOT NULL, `added` INTEGER NOT NULL, PRIMARY KEY(`episodeId`), FOREIGN KEY(`episodeId`) REFERENCES `Episode`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
}
