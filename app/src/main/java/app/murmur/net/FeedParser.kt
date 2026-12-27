package app.murmur.net

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class ParsedFeed(
    val title: String, val author: String, val description: String, val artworkUrl: String?,
    val episodes: List<ParsedEpisode>,
    /** False when neither the feed nor the titles number the episodes. */
    val numbered: Boolean = false,
)

data class ParsedEpisode(
    val guid: String, val title: String, val description: String, val audioUrl: String, val artworkUrl: String?,
    val publishedAt: Long, val durationMs: Long, val sizeBytes: Long,
    val number: Int? = null, val season: Int? = null,
)

class NotAFeedException : Exception("This address isn't a podcast feed")

object FeedParser {
    fun parse(input: InputStream): ParsedFeed {
        val parser = Xml.newPullParser()
        // Real feeds contain undeclared entities and sloppy markup.
        runCatching { parser.setFeature(Xml.FEATURE_RELAXED, true) }
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                if (parser.name.equals("channel", true)) return channel(parser)
                if (parser.name.equals("html", true)) throw NotAFeedException()
            }
        }
        throw NotAFeedException()
    }

    private fun channel(p: XmlPullParser): ParsedFeed {
        var title = ""
        var author = ""
        var description = ""
        var artwork: String? = null
        val episodes = ArrayList<ParsedEpisode>()
        children(p) { name ->
            when (name) {
                "title" -> title = text(p)
                "itunes:author" -> author = text(p)
                "description" -> text(p).let { if (it.isNotBlank()) description = it }
                "itunes:summary" -> text(p).let { if (description.isBlank()) description = it }
                "itunes:image" -> {
                    p.getAttributeValue(null, "href")?.trim()?.ifBlank { null }?.let { artwork = it }
                    skip(p)
                }
                "image" -> children(p) { if (it == "url") text(p).let { url -> artwork = artwork ?: url } else skip(p) }
                "item" -> item(p)?.let(episodes::add)
                else -> skip(p)
            }
        }
        if (title.isBlank() && episodes.isEmpty()) throw NotAFeedException()
        val numbered = EpisodeNumbers.assign(episodes)
        return ParsedFeed(title.ifBlank { "Untitled podcast" }, author, description, artwork, numbered ?: episodes, numbered != null)
    }

    private fun item(p: XmlPullParser): ParsedEpisode? {
        var guid = ""
        var title = ""
        var notes = ""
        var audio: String? = null
        var artwork: String? = null
        var published = 0L
        var duration = 0L
        var size = 0L
        var number: Int? = null
        var season: Int? = null
        children(p) { name ->
            when (name) {
                "guid" -> guid = text(p)
                "title" -> title = text(p)
                "itunes:title" -> text(p).let { if (title.isBlank()) title = it }
                "description", "content:encoded", "itunes:summary" ->
                    text(p).let { if (it.length > notes.length) notes = it }
                "pubdate" -> published = parseDate(text(p))
                "itunes:duration" -> duration = parseDuration(text(p))
                "itunes:episode" -> number = text(p).toIntOrNull()?.takeIf { it > 0 }
                "itunes:season" -> season = text(p).toIntOrNull()?.takeIf { it > 0 }
                "itunes:image" -> {
                    artwork = p.getAttributeValue(null, "href")?.trim()?.ifBlank { null }
                    skip(p)
                }
                "enclosure" -> {
                    val url = p.getAttributeValue(null, "url")?.trim().orEmpty()
                    val type = p.getAttributeValue(null, "type").orEmpty()
                    val playable = !type.startsWith("image") && !type.startsWith("text")
                    if (audio == null && url.isNotEmpty() && playable) {
                        audio = url
                        size = p.getAttributeValue(null, "length")?.trim()?.toLongOrNull() ?: 0
                    }
                    skip(p)
                }
                else -> skip(p)
            }
        }
        val url = audio ?: return null
        return ParsedEpisode(
            guid.ifBlank { url }, title.ifBlank { "Untitled episode" }, notes, url, artwork, published, duration, size,
            number, season,
        )
    }

    /** Calls [block] for each child of the current tag. The block must consume the child up to its end tag. */
    private inline fun children(p: XmlPullParser, block: (String) -> Unit) {
        val depth = p.depth
        while (true) {
            when (p.next()) {
                XmlPullParser.END_DOCUMENT -> return
                XmlPullParser.END_TAG -> if (p.depth <= depth) return
                XmlPullParser.START_TAG -> block(p.name.lowercase(Locale.ROOT))
            }
        }
    }

    private fun text(p: XmlPullParser): String {
        val depth = p.depth
        val out = StringBuilder()
        while (true) {
            when (p.next()) {
                XmlPullParser.END_DOCUMENT -> break
                XmlPullParser.END_TAG -> if (p.depth <= depth) break
                XmlPullParser.TEXT -> out.append(p.text)
            }
        }
        return out.toString().trim()
    }

    private fun skip(p: XmlPullParser) {
        text(p)
    }

    /** Accepts `3723`, `62:03` and `1:02:03`. */
    fun parseDuration(raw: String): Long {
        val parts = raw.trim().split(":").map { it.trim().substringBefore('.').toLongOrNull() ?: return 0 }
        return parts.fold(0L) { total, part -> total * 60 + part } * 1000
    }

    private val datePatterns = listOf(
        "d MMM yyyy HH:mm:ss Z", "d MMM yyyy HH:mm:ss zzz", "d MMM yyyy HH:mm Z", "d MMM yyyy HH:mm zzz",
        "d MMM yyyy HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd", "d MMM yyyy",
    )

    fun parseDate(raw: String): Long {
        // The weekday is optional and sometimes wrong, so it is dropped.
        val clean = raw.substringAfter(',').trim().replace(Regex("\\s+"), " ").replace("Sept ", "Sep ")
        for (pattern in datePatterns) {
            val format = SimpleDateFormat(pattern, Locale.US)
            format.timeZone = TimeZone.getTimeZone("UTC")
            runCatching { format.parse(clean) }.getOrNull()?.let { return it.time }
        }
        return 0
    }
}

object EpisodeNumbers {
    /** `#12`, `Ep. 12`, `Episode 12` anywhere, or `12:`, `12.`, `12 -` at the start. */
    private val inTitle = Regex(
        "(?:#|\\b(?:ep|eps|episode|folge|no|nr)\\b\\.?\\s*#?\\s*)(\\d{1,5})\\b|^\\s*(\\d{1,5})(?:[:.|)]\\s|\\s+[-|\u2013\u2014]\\s)",
        RegexOption.IGNORE_CASE,
    )

    fun fromTitle(title: String): Int? =
        inTitle.find(title)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toInt()?.takeIf { it > 0 }

    /** Settles the numbers of one feed. Returns null when it has none, and its episodes can only be counted. */
    fun assign(episodes: List<ParsedEpisode>): List<ParsedEpisode>? {
        if (episodes.any { it.number != null }) {
            val seasons = episodes.mapNotNullTo(HashSet()) { it.season }.size > 1
            return episodes.map { it.copy(number = it.number ?: fromTitle(it.title), season = it.season.takeIf { seasons }) }
        }
        // A number in a few titles is more likely part of a name, and one that keeps coming back part of a date.
        val titled = episodes.map { it.copy(number = fromTitle(it.title), season = null) }
        return titled.takeIf { list ->
            val numbers = list.mapNotNull { it.number }
            numbers.isNotEmpty() && numbers.size * 2 >= list.size && numbers.distinct().size * 10 >= numbers.size * 9
        }
    }
}

object Opml {
    fun parse(input: InputStream): List<Pair<String, String>> {
        val parser = Xml.newPullParser()
        runCatching { parser.setFeature(Xml.FEATURE_RELAXED, true) }
        parser.setInput(input, null)
        val feeds = LinkedHashMap<String, String>()
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG || !parser.name.equals("outline", true)) continue
            val attrs = (0 until parser.attributeCount)
                .associate { parser.getAttributeName(it).lowercase(Locale.ROOT) to parser.getAttributeValue(it) }
            val url = attrs["xmlurl"]?.trim().orEmpty()
            if (url.isNotEmpty()) feeds[url] = attrs["title"] ?: attrs["text"] ?: url
        }
        return feeds.map { it.key to it.value }
    }

    fun write(feeds: List<Pair<String, String>>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n")
        append("<head><title>Podcast subscriptions</title></head>\n<body>\n")
        for ((url, title) in feeds) {
            append("<outline type=\"rss\" text=\"${esc(title)}\" title=\"${esc(title)}\" xmlUrl=\"${esc(url)}\"/>\n")
        }
        append("</body>\n</opml>\n")
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
