package app.murmur.data

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Audio that comes from the phone instead of a feed. */
object LocalFiles {
    const val MY_FILES = "local:files"
    private const val FOLDER = "local:folder:"
    private val audioExtensions = setOf("mp3", "m4a", "m4b", "aac", "ogg", "oga", "opus", "flac", "wav", "mp4", "webm", "mka", "3gp")

    /** Adds single files. Picked files stay where they are; shared ones are copied because access to them expires. */
    suspend fun addFiles(context: Context, repo: Repository, uris: List<Uri>): Long = withContext(Dispatchers.IO) {
        val podcast = repo.localCollection(MY_FILES, "My files")
        val now = System.currentTimeMillis()
        val episodes = uris.mapIndexed { index, uri ->
            val name = DocumentFile.fromSingleUri(context, uri)?.name ?: uri.lastPathSegment ?: "Audio file"
            val kept = runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.isSuccess
            val copy = if (kept) null else copyIn(context, uri, name)
            val source = copy?.let(Uri::fromFile) ?: uri
            // The oldest addition sorts first when the listener picks several files at once.
            describe(context, source, name, podcast, now - index).copy(
                guid = uri.toString(), filePath = copy?.path,
            )
        }
        repo.db.episodes().insert(episodes)
        podcast
    }

    /** Adds a folder as its own collection. Refreshing the library picks up files added to it later. */
    suspend fun addFolder(context: Context, repo: Repository, tree: Uri): Long = withContext(Dispatchers.IO) {
        context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val name = DocumentFile.fromTreeUri(context, tree)?.name ?: "Folder"
        val id = repo.localCollection(FOLDER + tree, name)
        rescan(context, repo, repo.db.podcasts().get(id)!!)
        id
    }

    suspend fun rescan(context: Context, repo: Repository, podcast: Podcast): List<Long> = withContext(Dispatchers.IO) {
        if (!podcast.feedUrl.startsWith(FOLDER)) return@withContext emptyList()
        val root = DocumentFile.fromTreeUri(context, Uri.parse(podcast.feedUrl.removePrefix(FOLDER)))
        if (root == null || !root.canRead()) return@withContext emptyList()
        val known = repo.db.episodes().guids(podcast.id).associate { it.guid to it.id }
        val files = audioIn(root)
        val present = files.mapTo(HashSet()) { it.uri.toString() }
        known.filterKeys { it !in present }.values.forEach { repo.db.episodes().delete(it) }
        val new = files.filter { it.uri.toString() !in known }
            .map { describe(context, it.uri, it.name ?: "Audio file", podcast.id, it.lastModified()) }
        val ids = repo.db.episodes().insert(new)
        if (podcast.artworkUrl == null) {
            new.firstNotNullOfOrNull { it.artworkUrl }?.let { art ->
                repo.db.podcasts().get(podcast.id)?.let { repo.db.podcasts().update(it.copy(artworkUrl = art)) }
            }
        }
        ids.filter { it > 0 }
    }

    fun release(context: Context, copies: List<Episode>, podcast: Podcast) {
        copies.forEach { it.filePath?.let { path -> File(path).delete() } }
        if (podcast.feedUrl.startsWith(FOLDER)) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(podcast.feedUrl.removePrefix(FOLDER)), Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
    }

    private fun audioIn(dir: DocumentFile): List<DocumentFile> = dir.listFiles().flatMap { file ->
        when {
            file.isDirectory -> audioIn(file)
            file.type?.startsWith("audio/") == true -> listOf(file)
            file.name?.substringAfterLast('.', "")?.lowercase() in audioExtensions -> listOf(file)
            else -> emptyList()
        }
    }

    private fun copyIn(context: Context, uri: Uri, name: String): File {
        val dir = File(context.filesDir, "imported").apply { mkdirs() }
        val extension = name.substringAfterLast('.', "").filter(Char::isLetterOrDigit).take(5)
        val target = File(dir, "${UUID.randomUUID()}.${extension.ifEmpty { "audio" }}")
        try {
            context.contentResolver.openInputStream(uri)!!.use { from -> target.outputStream().use(from::copyTo) }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        return target
    }

    private fun describe(context: Context, uri: Uri, fileName: String, podcastId: Long, date: Long): Episode {
        var title: String? = null
        var artist: String? = null
        var duration = 0L
        var art: String? = null
        val retriever = MediaMetadataRetriever()
        // A file the retriever can't read may still play, so it is added under its file name.
        runCatching {
            retriever.setDataSource(context, uri)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            retriever.embeddedPicture?.let { bytes ->
                val dir = File(context.filesDir, "artwork").apply { mkdirs() }
                // Tracks of one album share a picture, so the name comes from its content.
                val file = File(dir, "${bytes.contentHashCode()}.img")
                if (!file.exists()) file.writeBytes(bytes)
                art = Uri.fromFile(file).toString()
            }
        }
        runCatching { retriever.release() }
        return Episode(
            podcastId = podcastId, guid = uri.toString(),
            title = title?.ifBlank { null } ?: fileName.substringBeforeLast('.'),
            description = artist.orEmpty(), audioUrl = uri.toString(), artworkUrl = art, publishedAt = date,
            durationMs = duration,
        )
    }

    /** Orders "Part 2" before "Part 10". */
    val naturalOrder: Comparator<String> = Comparator { a, b ->
        val left = chunks(a)
        val right = chunks(b)
        for (i in 0 until minOf(left.size, right.size)) {
            val x = left[i].toBigIntegerOrNull()
            val y = right[i].toBigIntegerOrNull()
            val order = if (x != null && y != null) x.compareTo(y) else left[i].compareTo(right[i], ignoreCase = true)
            if (order != 0) return@Comparator order
        }
        left.size - right.size
    }

    private fun chunks(s: String) = Regex("\\d+|\\D+").findAll(s).map { it.value }.toList()
}
