package app.murmur.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.abs

/**
 * Reads the backup Podcast Addict writes under Settings > Backup, Restore & Sync: a zip with its SQLite database inside.
 * The format isn't documented, so columns that are missing are left out instead of failing.
 */
object PodcastAddict {
    data class Show(val feedUrl: String, val title: String, val episodes: List<Heard>)

    /** An episode that was played or started. Untouched ones carry nothing worth importing. */
    data class Heard(
        val guid: String, val audioUrl: String, val title: String, val publishedAt: Long, val played: Boolean,
        val positionMs: Long, val playedAt: Long,
    )

    private val zip = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)
    private val sqlite = "SQLite format 3".toByteArray()

    fun isBackup(input: InputStream): Boolean {
        val head = ByteArray(sqlite.size)
        var read = 0
        while (read < head.size) read += input.read(head, read, head.size - read).also { if (it < 0) return false }
        return head.copyOf(zip.size).contentEquals(zip) || head.contentEquals(sqlite)
    }

    /** The shows the listener was subscribed to there. */
    fun read(input: InputStream, cacheDir: File): List<Show> {
        val dir = File(cacheDir, "import").apply { deleteRecursively(); mkdirs() }
        try {
            val file = File(dir, "backup.db")
            unpack(input, file)
            return SQLiteDatabase.openDatabase(
                file.path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ).use(::shows)
        } catch (e: android.database.sqlite.SQLiteException) {
            throw IOException("This doesn't look like a Podcast Addict backup", e)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun unpack(input: InputStream, target: File) {
        val stream = BufferedInputStream(input)
        stream.mark(16)
        val first = stream.read()
        stream.reset()
        if (first != 'P'.code) return target.outputStream().use { stream.copyTo(it) }
        ZipInputStream(stream).use { archive ->
            var found = false
            while (true) {
                val name = (archive.nextEntry ?: break).name.substringAfterLast('/').lowercase(Locale.ROOT)
                if (!name.startsWith("podcastaddict.db")) continue
                // Changes that weren't folded into the database yet sit in files next to it.
                val suffix = name.removePrefix("podcastaddict.db")
                if (suffix !in listOf("", "-wal", "-journal")) continue
                File(target.path + suffix).outputStream().use { archive.copyTo(it) }
                if (suffix.isEmpty()) found = true
            }
            if (!found) throw IOException("This doesn't look like a Podcast Addict backup")
        }
    }

    private fun shows(db: SQLiteDatabase): List<Show> {
        val podcasts = db.columns("podcasts")
        val episodes = db.columns("episodes")
        if ("feed_url" !in podcasts || "seen_status" !in episodes) throw IOException("This Podcast Addict backup has an unknown format")
        val subscribed = if ("subscribed_status" in podcasts) "WHERE subscribed_status = 1" else ""
        val found = db.rawQuery("SELECT * FROM podcasts $subscribed", null).use { row ->
            row.map { Triple(row.long("_id"), row.text("feed_url").trim(), row.text("name")) }
        }.filter { it.second.startsWith("http", ignoreCase = true) }

        // Show notes make the table large, so only what is needed is read.
        val wanted = listOf(
            "podcast_id", "guid", "download_url", "name", "publication_date", "seen_status", "position_to_resume", "duration_ms",
            "playbackDate",
        ).filter { it in episodes }
        val started = if ("position_to_resume" in episodes) "OR position_to_resume > 0" else ""
        val heard = db.rawQuery("SELECT ${wanted.joinToString()} FROM episodes WHERE seen_status = 1 $started", null).use { row ->
            row.map {
                val played = row.long("seen_status") == 1L
                val position = row.long("position_to_resume")
                val duration = row.long("duration_ms")
                row.long("podcast_id") to Heard(
                    row.text("guid"), row.text("download_url"), row.text("name"), row.long("publication_date"), played,
                    if (played || (duration > 0 && position >= duration)) 0 else position, row.long("playbackDate").coerceAtLeast(0),
                )
            }
        }.filter { it.second.played || it.second.positionMs > 0 }.groupBy({ it.first }, { it.second })
        return found.map { (id, url, title) -> Show(url, title, heard[id].orEmpty()) }
    }

    /** Pairs their episodes with ours: by id, else by audio address, else by title and date. */
    fun match(theirs: List<Heard>, mine: List<MatchRow>): List<Pair<Heard, MatchRow>> {
        val byGuid = mine.associateBy { it.guid }
        // An address without its query is the same for every episode on some hosts, and then says nothing.
        val byUrl = mine.groupBy { address(it.audioUrl) }.filterValues { it.size == 1 }
        val byTitle = mine.groupBy { title(it.title) }
        return theirs.mapNotNull { heard ->
            val episode = byGuid[heard.guid].takeIf { heard.guid.isNotBlank() }
                ?: byUrl[address(heard.audioUrl)]?.single().takeIf { heard.audioUrl.isNotBlank() }
                ?: byTitle[title(heard.title)]?.singleOrNull { abs(it.publishedAt - heard.publishedAt) <= DAY_MS }
            episode?.let { heard to it }
        }.distinctBy { it.second.id }
    }

    private fun address(url: String) = url.substringBefore('?').substringAfter("://")
    private fun title(text: String) = text.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun SQLiteDatabase.columns(table: String): Set<String> =
        rawQuery("PRAGMA table_info($table)", null).use { row -> row.map { row.text("name") }.toSet() }

    private fun <T> Cursor.map(read: () -> T): List<T> = buildList { while (moveToNext()) add(read()) }
    private fun Cursor.text(column: String) = getColumnIndex(column).takeIf { it >= 0 }?.let(::getString).orEmpty()
    private fun Cursor.long(column: String) = getColumnIndex(column).takeIf { it >= 0 }?.let(::getLong) ?: 0

    private const val DAY_MS = 24 * 3600_000L
}
