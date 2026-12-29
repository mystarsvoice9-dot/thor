package ai.skydive.agent

import ai.skydive.agent.brain.MarketPulseRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class MarketPulseTest {
    @Test
    fun rssItemsKeepPublisherAndOnlyTrustedFreshArticleLinks() {
        val now = Instant.parse("2026-12-29T10:00:00Z").toEpochMilli()
        val feed = MarketPulseRepository.feeds.first { it.name == "CoinDesk" }
        val xml = """
            <rss><channel>
              <item><title>Bitcoin market update</title><link>https://www.coindesk.com/markets/bitcoin/</link><pubDate>Tue, 29 Dec 2026 09:30:00 GMT</pubDate></item>
              <item><title>Untrusted redirect</title><link>https://example.org/story</link><pubDate>Tue, 29 Dec 2026 09:30:00 GMT</pubDate></item>
              <item><title>Old story</title><link>https://www.coindesk.com/markets/old/</link><pubDate>Tue, 01 Dec 2026 09:30:00 GMT</pubDate></item>
              <item><title>Unsafe scheme</title><link>javascript:alert(1)</link><pubDate>Tue, 29 Dec 2026 09:30:00 GMT</pubDate></item>
            </channel></rss>
        """.trimIndent()

        val result = MarketPulseRepository.parse(xml, feed, now)

        assertEquals(1, result.size)
        assertEquals("Bitcoin market update", result.single().title)
        assertEquals("CoinDesk", result.single().source)
        assertEquals(MarketPulseRepository.Category.CRYPTO, result.single().category)
    }

    @Test
    fun atomEntriesAreParsedAndEntityDeclarationsAreRejected() {
        val now = Instant.parse("2026-12-29T10:00:00Z").toEpochMilli()
        val feed = MarketPulseRepository.feeds.first { it.name == "BBC Business" }
        val xml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <title>Global markets</title>
                <link href="https://www.bbc.com/news/business-123"/>
                <updated>2026-12-29T09:30:00Z</updated>
              </entry>
            </feed>
        """.trimIndent()

        assertEquals(1, MarketPulseRepository.parse(xml, feed, now).size)
        assertTrue(
            runCatching {
                MarketPulseRepository.parse(
                    "<!DOCTYPE rss [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><rss>&x;</rss>",
                    feed,
                    now
                )
            }.isFailure
        )
    }
}
