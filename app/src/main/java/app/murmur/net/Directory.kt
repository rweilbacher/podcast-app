package app.murmur.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

data class SearchResult(
    val title: String, val author: String, val feedUrl: String?, val artworkUrl: String?,
    val sources: Set<Source>, val appleId: String? = null,
)

enum class Source(val label: String) { APPLE("Apple"), PODCAST_INDEX("Podcast Index"), FYYD("fyyd"), GPODDER("gpodder") }

data class SearchOutcome(val results: List<SearchResult>, val failed: Set<Source>)

/** Searches public podcast directories. None of these needs an account or key. */
class Directory(private val http: OkHttpClient) {

    suspend fun search(term: String, sources: Set<Source>): SearchOutcome = coroutineScope {
        val answers = sources.sorted().map { source ->
            async { source to runCatching { withContext(Dispatchers.IO) { query(source, term) } } }
        }.awaitAll()
        SearchOutcome(
            merge(answers.map { it.second.getOrDefault(emptyList()) }),
            answers.filter { it.second.isFailure }.mapTo(LinkedHashSet()) { it.first },
        )
    }

    private fun query(source: Source, term: String): List<SearchResult> = when (source) {
        Source.APPLE -> apple(
            get("https://itunes.apple.com/search".toHttpUrl().newBuilder().addQueryParameter("media", "podcast")
                .addQueryParameter("country", country()).addQueryParameter("limit", "40")
                .addQueryParameter("term", term).build()), source,
        )
        Source.PODCAST_INDEX ->
            apple(get("https://api.podcastindex.org/search".toHttpUrl().newBuilder().addQueryParameter("term", term).build()), source)
        Source.FYYD -> {
            val url = "https://api.fyyd.de/0.2/search/podcast".toHttpUrl().newBuilder()
                .addQueryParameter("title", term).addQueryParameter("count", "30").build()
            JSONObject(get(url)).optJSONArray("data").objects().map {
                SearchResult(
                    it.text("title").orEmpty(), it.text("author").orEmpty(), it.text("xmlURL"),
                    it.text("layoutImageURL") ?: it.text("imgURL"), setOf(source),
                )
            }
        }
        Source.GPODDER -> {
            val url = "https://gpodder.net/search.json".toHttpUrl().newBuilder().addQueryParameter("q", term).build()
            JSONArray(get(url)).objects().map {
                SearchResult(
                    it.text("title").orEmpty(), it.text("author").orEmpty(), it.text("url"),
                    it.text("logo_url"), setOf(source),
                )
            }
        }
    }

    private fun apple(json: String, source: Source): List<SearchResult> =
        JSONObject(json).optJSONArray("results").objects().map {
            SearchResult(
                it.text("collectionName") ?: it.text("trackName").orEmpty(), it.text("artistName").orEmpty(),
                it.text("feedUrl"), it.text("artworkUrl600") ?: it.text("artworkUrl100"), setOf(source),
            )
        }

    /** Apple's chart lists ids only, so the feed address is looked up when a show is opened. */
    suspend fun top(): List<SearchResult> = withContext(Dispatchers.IO) {
        val json = JSONObject(get("https://itunes.apple.com/${country()}/rss/toppodcasts/limit=30/json".toHttpUrl()))
        json.getJSONObject("feed").optJSONArray("entry").objects().map {
            SearchResult(
                it.getJSONObject("im:name").getString("label"),
                it.optJSONObject("im:artist")?.text("label").orEmpty(), null,
                it.optJSONArray("im:image").objects().lastOrNull()?.text("label")?.replace(Regex("/\\d+x\\d+bb"), "/400x400bb"),
                setOf(Source.APPLE), it.getJSONObject("id").getJSONObject("attributes").getString("im:id"),
            )
        }
    }

    suspend fun feedForAppleId(id: String): String = withContext(Dispatchers.IO) {
        val url = "https://itunes.apple.com/lookup".toHttpUrl().newBuilder().addQueryParameter("id", id).build()
        JSONObject(get(url)).optJSONArray("results").objects().firstNotNullOfOrNull { it.text("feedUrl") }
            ?: throw IOException("Apple doesn't list a public feed for this show")
    }

    private fun get(url: HttpUrl): String =
        http.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            it.body.string()
        }

    private fun country() = Locale.getDefault().country.lowercase(Locale.ROOT).ifBlank { "us" }.takeIf { it.length == 2 } ?: "us"

    companion object {
        /** Interleaves the directories by rank and folds the same show into one result. */
        fun merge(lists: List<List<SearchResult>>): List<SearchResult> {
            val merged = LinkedHashMap<String, SearchResult>()
            // Shows move hosts, and directories then list the same show under old and new addresses.
            val keyByName = HashMap<String, String>()
            for (rank in 0 until (lists.maxOfOrNull { it.size } ?: 0)) {
                for (list in lists) {
                    val result = list.getOrNull(rank) ?: continue
                    if (result.title.isBlank() || result.feedUrl == null) continue
                    val feed = feedKey(result.feedUrl)
                    val name = nameKey(result)
                    val key = if (feed in merged) feed else name?.let(keyByName::get) ?: feed
                    val seen = merged[key]
                    merged[key] = seen?.copy(
                        sources = seen.sources + result.sources, artworkUrl = seen.artworkUrl ?: result.artworkUrl,
                        author = seen.author.ifBlank { result.author },
                    ) ?: result
                    if (name != null) keyByName.putIfAbsent(name, key)
                }
            }
            return merged.values.toList()
        }

        /** Title and author together, or null without an author, because titles alone are often shared. */
        private fun nameKey(result: SearchResult): String? {
            fun bare(s: String) = s.substringBefore(" (").lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
            val author = bare(result.author).ifEmpty { return null }
            return bare(result.title) + "/" + author
        }

        fun feedKey(url: String) = url.trim().lowercase(Locale.ROOT).substringAfter("://").removePrefix("www.").trimEnd('/')

        fun appleId(url: String): String? =
            Regex("(?:podcasts|itunes)\\.apple\\.com/.*?/id(\\d+)").find(url)?.groupValues?.get(1)
    }
}

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).trim().ifBlank { null }
