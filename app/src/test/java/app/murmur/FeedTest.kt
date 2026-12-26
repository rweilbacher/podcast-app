package app.murmur

import app.murmur.data.Repository
import app.murmur.net.Directory
import app.murmur.net.FeedParser
import app.murmur.net.NotAFeedException
import app.murmur.net.Opml
import app.murmur.net.SearchResult
import app.murmur.net.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FeedTest {
    private val feed = """<?xml version="1.0" encoding="UTF-8"?>
        <rss xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" version="2.0"><channel>
        <title>Caf&eacute; &amp; Co</title><itunes:author>Ann</itunes:author><itunes:image href="http://x/art.jpg"/>
        <description><![CDATA[<p>About</p>]]></description>
        <image><url>http://x/small.jpg</url><title>Not the show title</title></image>
        <item><title>One</title><guid isPermaLink="false">g1</guid><pubDate>Tue, 03 Mar 2026 10:00:00 GMT</pubDate>
          <itunes:duration>1:02:03</itunes:duration><enclosure url="http://x/1.mp3?a=1&amp;b=2" length="1234" type="audio/mpeg"/>
          <description>short</description><content:encoded><![CDATA[<b>much longer notes</b>]]></content:encoded></item>
        <item><title>No audio</title></item>
        <item><title>Two</title><pubDate>Mon, 2 Mar 2026 08:30:00 +0200</pubDate><itunes:duration>95</itunes:duration>
          <enclosure url="http://x/2.mp3" length="" type="audio/mpeg"/></item>
        </channel></rss>"""

    @Test fun `reads a feed`() {
        val parsed = FeedParser.parse(feed.byteInputStream())
        assertTrue(parsed.title, parsed.title.endsWith("& Co"))
        assertEquals("Ann", parsed.author)
        assertEquals("http://x/art.jpg", parsed.artworkUrl)
        assertEquals(listOf("One", "Two"), parsed.episodes.map { it.title })
        val (one, two) = parsed.episodes
        assertEquals("http://x/1.mp3?a=1&b=2", one.audioUrl)
        assertEquals("<b>much longer notes</b>", one.description)
        assertEquals(3_723_000, one.durationMs)
        assertEquals(1_772_532_000_000, one.publishedAt)
        assertEquals("http://x/2.mp3", two.guid)
        assertEquals(1_772_433_000_000, two.publishedAt)
    }

    @Test fun `refuses a web page`() {
        assertThrows(NotAFeedException::class.java) { FeedParser.parse("<html><body>hi</body></html>".byteInputStream()) }
    }

    @Test fun `opml survives a round trip`() {
        val feeds = listOf("http://x/a?b=1&c=2" to "Q & \"A\"", "http://x/2" to "Two")
        assertEquals(feeds, Opml.parse(Opml.write(feeds).byteInputStream()))
    }

    @Test fun `directories fold the same feed into one result`() {
        fun r(title: String, url: String, source: Source) = SearchResult(title, "", url, null, setOf(source))
        val merged = Directory.merge(
            listOf(
                listOf(r("A", "https://x.com/feed/", Source.APPLE), r("B", "https://y.com", Source.APPLE)),
                listOf(r("C", "https://z.com", Source.FYYD), r("A", "http://www.x.com/feed", Source.FYYD)),
            ),
        )
        assertEquals(listOf("A", "C", "B"), merged.map { it.title })
        assertEquals(setOf(Source.APPLE, Source.FYYD), merged[0].sources)
    }

    @Test fun `a show listed under an old address appears once`() {
        fun r(author: String, url: String, source: Source) = SearchResult("Radiolab", author, url, null, setOf(source))
        val merged = Directory.merge(
            listOf(
                listOf(r("WNYC Studios", "https://new.com/a", Source.APPLE)),
                listOf(r("WNYC Studios (mail@wnyc.org)", "http://old.org/a", Source.GPODDER)),
                listOf(r("Someone else", "http://other.org/a", Source.FYYD), r("", "http://nobody.org/a", Source.FYYD)),
            ),
        )
        assertEquals(listOf("https://new.com/a", "http://other.org/a", "http://nobody.org/a"), merged.map { it.feedUrl })
    }

    @Test fun `recognises addresses`() {
        assertTrue(Repository.looksLikeAddress("feeds.example.com/show"))
        assertTrue(Repository.looksLikeAddress("https://x.com/a"))
        assertFalse(Repository.looksLikeAddress("this american life"))
        assertFalse(Repository.looksLikeAddress("radiolab"))
        assertEquals("https://x.com/f", Repository.normalise("feed://x.com/f"))
        assertEquals("1200361736", Directory.appleId("https://podcasts.apple.com/us/podcast/the-daily/id1200361736?i=1"))
    }
}
