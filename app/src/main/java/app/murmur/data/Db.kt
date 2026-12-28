package app.murmur.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(indices = [Index("feedUrl", unique = true)])
data class Podcast(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** RSS address, or a `local:` key for collections of files. */
    val feedUrl: String,
    val title: String,
    val author: String = "",
    val description: String = "",
    val artworkUrl: String? = null,
    val subscribed: Boolean = false,
    val oldestFirst: Boolean = false,
    val autoDownload: Boolean = false,
    val refreshedAt: Long = 0,
    val etag: String? = null,
    val lastModified: String? = null,
    /** Which way this show's list plays, as shown on its page. */
    val playUp: Boolean = false,
) {
    val direction get() = if (playUp) Direction.UP else Direction.DOWN
    val isLocal get() = feedUrl.startsWith("local:")
}

enum class DownloadState { NONE, QUEUED, DOWNLOADING, DONE, FAILED }

@Entity(
    foreignKeys = [ForeignKey(Podcast::class, ["id"], ["podcastId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("podcastId", "guid", unique = true), Index("publishedAt"), Index("downloadState")],
)
data class Episode(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val podcastId: Long,
    val guid: String,
    val title: String,
    val description: String = "",
    val audioUrl: String,
    val artworkUrl: String? = null,
    val publishedAt: Long = 0,
    val durationMs: Long = 0,
    val sizeBytes: Long = 0,
    val positionMs: Long = 0,
    val played: Boolean = false,
    val lastPlayedAt: Long = 0,
    val downloadState: DownloadState = DownloadState.NONE,
    val filePath: String? = null,
    val number: Int? = null,
    /** Only kept for shows with more than one season. */
    val season: Int? = null,
    /** On the New screen: it came out after the listener subscribed, or they put it there. */
    @ColumnInfo(defaultValue = "0") val isNew: Boolean = false,
    /** When the listener bookmarked it, 0 if they didn't. */
    @ColumnInfo(defaultValue = "0") val savedAt: Long = 0,
    /** Taken off Continue by the listener. Playing it again brings it back. */
    @ColumnInfo(defaultValue = "0") val setAside: Boolean = false,
)

/** One row of the playing list. [added] marks episodes the listener put there by hand. */
@Entity(foreignKeys = [ForeignKey(Episode::class, ["id"], ["episodeId"], onDelete = ForeignKey.CASCADE)])
data class QueueItem(
    @PrimaryKey val episodeId: Long,
    val sortKey: Int,
    val added: Boolean = false,
)

/** List rows leave out show notes, which can run to hundreds of kilobytes per feed. */
data class EpisodeRow(
    val id: Long,
    val podcastId: Long,
    val title: String,
    val audioUrl: String,
    val publishedAt: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    val positionMs: Long,
    val played: Boolean,
    val lastPlayedAt: Long,
    val downloadState: DownloadState,
    val filePath: String?,
    val podcastTitle: String,
    val artworkUrl: String?,
    val local: Boolean,
    val number: Int? = null,
    val season: Int? = null,
    val isNew: Boolean = false,
    val saved: Boolean = false,
) {
    val downloaded get() = downloadState == DownloadState.DONE
    val inProgress get() = !played && positionMs > 0
    val remainingMs get() = (durationMs - positionMs).coerceAtLeast(0)
}

data class PodcastWithCount(@Embedded val podcast: Podcast, val unplayed: Int, val latest: Long?)

private const val ROW = """
    SELECT e.id, e.podcastId, e.title, e.audioUrl, e.publishedAt, e.durationMs, e.sizeBytes, e.positionMs,
           e.played, e.lastPlayedAt, e.downloadState, e.filePath, p.title AS podcastTitle,
           COALESCE(e.artworkUrl, p.artworkUrl) AS artworkUrl, p.feedUrl LIKE 'local:%' AS local,
           e.number, e.season, e.isNew, e.savedAt > 0 AS saved
    FROM Episode e JOIN Podcast p ON p.id = e.podcastId
"""

@Dao
interface PodcastDao {
    @Query(
        """SELECT p.*, (SELECT COUNT(*) FROM Episode e WHERE e.podcastId = p.id AND e.played = 0) AS unplayed,
           (SELECT MAX(publishedAt) FROM Episode e WHERE e.podcastId = p.id) AS latest
           FROM Podcast p WHERE p.subscribed = 1 ORDER BY latest DESC""",
    )
    fun library(): Flow<List<PodcastWithCount>>

    @Query("SELECT * FROM Podcast WHERE id = :id")
    fun observe(id: Long): Flow<Podcast?>

    @Query("SELECT * FROM Podcast WHERE id = :id")
    suspend fun get(id: Long): Podcast?

    @Query("SELECT * FROM Podcast WHERE feedUrl = :url")
    suspend fun byUrl(url: String): Podcast?

    @Query("SELECT * FROM Podcast WHERE subscribed = 1")
    suspend fun subscribed(): List<Podcast>

    @Query("SELECT * FROM Podcast")
    suspend fun all(): List<Podcast>

    @Query("SELECT feedUrl FROM Podcast WHERE subscribed = 1")
    fun subscribedUrls(): Flow<List<String>>

    @Insert
    suspend fun insert(podcast: Podcast): Long

    @Update
    suspend fun update(podcast: Podcast)

    @Query("UPDATE Podcast SET subscribed = :subscribed WHERE id = :id")
    suspend fun setSubscribed(id: Long, subscribed: Boolean)

    @Query("UPDATE Podcast SET refreshedAt = :now WHERE id = :id")
    suspend fun touch(id: Long, now: Long)

    @Query("UPDATE Podcast SET oldestFirst = :oldestFirst WHERE id = :id")
    suspend fun setOldestFirst(id: Long, oldestFirst: Boolean)

    @Query("UPDATE Podcast SET playUp = :up WHERE id = :id")
    suspend fun setPlayUp(id: Long, up: Boolean)

    @Query("UPDATE Podcast SET autoDownload = :on WHERE id = :id")
    suspend fun setAutoDownload(id: Long, on: Boolean)

    @Query("DELETE FROM Podcast WHERE id = :id")
    suspend fun delete(id: Long)

    /** Shows that were only previewed: nothing kept from them, so they can go. */
    @Query(
        """DELETE FROM Podcast WHERE subscribed = 0 AND refreshedAt < :before AND NOT EXISTS
           (SELECT 1 FROM Episode e WHERE e.podcastId = Podcast.id AND (e.downloadState != 'NONE' OR e.lastPlayedAt > 0 OR e.isNew = 1 OR e.savedAt > 0
            OR e.id IN (SELECT episodeId FROM QueueItem)))""",
    )
    suspend fun deletePreviews(before: Long)
}

data class GuidRow(val id: Long, val guid: String)

data class NumberRow(val id: Long, val number: Int?)

/** What is needed to recognise an episode that another app knows too. */
data class MatchRow(
    val id: Long, val guid: String, val audioUrl: String, val title: String, val publishedAt: Long, val played: Boolean,
    val positionMs: Long,
)

@Dao
interface EpisodeDao {
    @Query("$ROW WHERE e.podcastId = :podcastId ORDER BY e.publishedAt DESC, e.id ASC")
    fun ofPodcast(podcastId: Long): Flow<List<EpisodeRow>>

    @Query("$ROW WHERE e.isNew = 1 ORDER BY e.publishedAt DESC LIMIT 300")
    fun latest(): Flow<List<EpisodeRow>>

    /**
     * One unfinished episode per show, the one heard last. Older ones keep their place and stay hidden, also when the
     * listener takes that one off, because another one turning up instead isn't what they asked for.
     */
    @Query(
        """$ROW WHERE e.played = 0 AND e.positionMs > 0 AND e.setAside = 0 AND NOT EXISTS
           (SELECT 1 FROM Episode later WHERE later.podcastId = e.podcastId AND later.played = 0 AND later.positionMs > 0
            AND (later.lastPlayedAt > e.lastPlayedAt OR (later.lastPlayedAt = e.lastPlayedAt AND later.id > e.id)))
           ORDER BY e.lastPlayedAt DESC LIMIT 20""",
    )
    fun inProgress(): Flow<List<EpisodeRow>>

    @Query("$ROW WHERE e.downloadState != 'NONE' ORDER BY e.publishedAt DESC")
    fun downloads(): Flow<List<EpisodeRow>>

    @Query("$ROW WHERE e.savedAt > 0 ORDER BY e.savedAt")
    fun saved(): Flow<List<EpisodeRow>>

    /** The episode of the show that came out right after this one. */
    @Query(
        """$ROW JOIN Episode o ON o.id = :id AND o.podcastId = e.podcastId
           WHERE (e.publishedAt > o.publishedAt OR (e.publishedAt = o.publishedAt AND e.id < o.id))
           AND (NOT :downloadsOnly OR e.downloadState = 'DONE') ORDER BY e.publishedAt ASC, e.id DESC LIMIT 1""",
    )
    fun newer(id: Long, downloadsOnly: Boolean): Flow<EpisodeRow?>

    /** The episode of the show that came out right before this one. */
    @Query(
        """$ROW JOIN Episode o ON o.id = :id AND o.podcastId = e.podcastId
           WHERE (e.publishedAt < o.publishedAt OR (e.publishedAt = o.publishedAt AND e.id > o.id))
           AND (NOT :downloadsOnly OR e.downloadState = 'DONE') ORDER BY e.publishedAt DESC, e.id ASC LIMIT 1""",
    )
    fun older(id: Long, downloadsOnly: Boolean): Flow<EpisodeRow?>

    @Query("$ROW WHERE e.id = :id")
    fun observe(id: Long): Flow<EpisodeRow?>

    @Query("$ROW WHERE e.id = :id")
    suspend fun row(id: Long): EpisodeRow?

    @Query("SELECT description FROM Episode WHERE id = :id")
    suspend fun notes(id: Long): String?

    @Query("SELECT * FROM Episode WHERE id = :id")
    suspend fun get(id: Long): Episode?

    @Query("SELECT id, guid FROM Episode WHERE podcastId = :podcastId")
    suspend fun guids(podcastId: Long): List<GuidRow>

    @Query("SELECT id, number FROM Episode WHERE podcastId = :podcastId ORDER BY publishedAt ASC, id DESC")
    suspend fun numbers(podcastId: Long): List<NumberRow>

    @Query("UPDATE Episode SET number = :number, season = NULL WHERE id = :id")
    suspend fun setNumber(id: Long, number: Int)

    @Query("SELECT id, guid, audioUrl, title, publishedAt, played, positionMs FROM Episode WHERE podcastId = :podcastId")
    suspend fun forMatching(podcastId: Long): List<MatchRow>

    @Query("UPDATE Episode SET isNew = :isNew WHERE id = :id")
    suspend fun setNew(id: Long, isNew: Boolean)

    @Query("UPDATE Episode SET isNew = 0 WHERE podcastId = :podcastId")
    suspend fun clearNew(podcastId: Long)

    /** Bookmarks an episode unless there are [limit] already. Returns how many rows changed, so 0 means there was no room. */
    @Query(
        """UPDATE Episode SET savedAt = CASE WHEN savedAt > 0 THEN savedAt ELSE :now END
           WHERE id = :id AND (savedAt > 0 OR (SELECT COUNT(*) FROM Episode WHERE savedAt > 0) < :limit)""",
    )
    suspend fun save(id: Long, now: Long, limit: Int): Int

    @Query("UPDATE Episode SET savedAt = 0 WHERE id = :id")
    suspend fun unsave(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(episodes: List<Episode>): List<Long>

    /** Refreshes what the feed owns and keeps listening state. With [counted] the feed has no numbers of its own. */
    @Query(
        """UPDATE Episode SET title = :title, description = :description, audioUrl = :audioUrl, artworkUrl = :artworkUrl,
           publishedAt = :publishedAt, durationMs = CASE WHEN durationMs > 0 THEN durationMs ELSE :durationMs END,
           sizeBytes = CASE WHEN downloadState = 'DONE' THEN sizeBytes ELSE :sizeBytes END,
           number = CASE WHEN :counted THEN number ELSE :number END,
           season = CASE WHEN :counted THEN season ELSE :season END
           WHERE id = :id""",
    )
    suspend fun updateFromFeed(
        id: Long, title: String, description: String, audioUrl: String, artworkUrl: String?,
        publishedAt: Long, durationMs: Long, sizeBytes: Long, number: Int?, season: Int?, counted: Boolean,
    )

    @Query(
        """UPDATE Episode SET positionMs = :positionMs, lastPlayedAt = :now,
           setAside = CASE WHEN positionMs = :positionMs THEN setAside ELSE 0 END WHERE id = :id""",
    )
    suspend fun savePosition(id: Long, positionMs: Long, now: Long)

    @Query("UPDATE Episode SET setAside = 1 WHERE id = :id")
    suspend fun setAside(id: Long)

    @Query("UPDATE Episode SET durationMs = :durationMs WHERE id = :id")
    suspend fun saveDuration(id: Long, durationMs: Long)

    /** An episode that has been played gives its bookmark back. */
    @Query("UPDATE Episode SET played = :played, positionMs = 0, savedAt = CASE WHEN :played THEN 0 ELSE savedAt END WHERE id IN (:ids)")
    suspend fun setPlayed(ids: List<Long>, played: Boolean)

    @Query("UPDATE Episode SET played = 1, positionMs = 0, savedAt = 0, lastPlayedAt = MAX(lastPlayedAt, :at) WHERE id = :id")
    suspend fun importPlayed(id: Long, at: Long)

    @Query("UPDATE Episode SET played = 0 WHERE id = :id")
    suspend fun clearPlayed(id: Long)

    @Query("UPDATE Episode SET downloadState = :state WHERE id = :id")
    suspend fun setDownloadState(id: Long, state: DownloadState)

    @Query("UPDATE Episode SET downloadState = 'DONE', filePath = :path, sizeBytes = :size WHERE id = :id")
    suspend fun setDownloaded(id: Long, path: String, size: Long)

    @Query("UPDATE Episode SET downloadState = 'NONE', filePath = NULL WHERE id = :id")
    suspend fun clearDownload(id: Long)

    @Query("SELECT * FROM Episode WHERE downloadState = 'DONE'")
    suspend fun downloaded(): List<Episode>

    @Query("SELECT * FROM Episode WHERE podcastId = :podcastId AND filePath IS NOT NULL")
    suspend fun withFiles(podcastId: Long): List<Episode>

    @Query("DELETE FROM Episode WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface QueueDao {
    @Query("SELECT * FROM QueueItem ORDER BY sortKey")
    suspend fun items(): List<QueueItem>

    @Query("$ROW JOIN QueueItem q ON q.episodeId = e.id ORDER BY q.sortKey")
    fun observe(): Flow<List<EpisodeRow>>

    @Query("$ROW JOIN QueueItem q ON q.episodeId = e.id ORDER BY q.sortKey")
    suspend fun rows(): List<EpisodeRow>

    @Query("DELETE FROM QueueItem")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(items: List<QueueItem>)

    @Transaction
    suspend fun replace(items: List<QueueItem>) {
        clear()
        insert(items.mapIndexed { index, item -> item.copy(sortKey = index) })
    }
}

@Database(entities = [Podcast::class, Episode::class, QueueItem::class], version = 4, exportSchema = false)
abstract class MurmurDb : RoomDatabase() {
    abstract fun podcasts(): PodcastDao
    abstract fun episodes(): EpisodeDao
    abstract fun queue(): QueueDao

    companion object {
        /** Episode numbers, and a New screen without the back catalogue. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Episode ADD COLUMN number INTEGER")
                db.execSQL("ALTER TABLE Episode ADD COLUMN season INTEGER")
                db.execSQL("ALTER TABLE Episode ADD COLUMN isNew INTEGER NOT NULL DEFAULT 0")
                // The numbers come from the feeds, so every feed has to be read in full once more, and soon.
                db.execSQL("UPDATE Podcast SET etag = NULL, lastModified = NULL")
                db.execSQL("UPDATE Podcast SET refreshedAt = refreshedAt - 3600000 WHERE refreshedAt > 3600000")
            }
        }

        /** The direction used to be one setting for the whole app. [up] is what it was, and every show starts with it. */
        fun migration2to3(up: Boolean) = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Podcast ADD COLUMN playUp INTEGER NOT NULL DEFAULT 0")
                if (up) db.execSQL("UPDATE Podcast SET playUp = 1")
            }
        }

        /** Bookmarks, and taking episodes off Continue. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE Episode ADD COLUMN savedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE Episode ADD COLUMN setAside INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
