package ai.skydive.agent.brain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

internal object MarketPulseRepository {
    internal data class Feed(
        val name: String,
        val category: Category,
        val url: String,
        val hosts: Set<String>
    )

    internal enum class Category {
        CRYPTO,
        MARKETS
    }

    internal data class Article(
        val title: String,
        val url: String,
        val source: String,
        val category: Category,
        val publishedAt: Long
    )

    internal data class Snapshot(
        val articles: List<Article>,
        val unavailableSources: List<String>
    )

    internal val feeds = listOf(
        Feed(
            name = "CoinDesk",
            category = Category.CRYPTO,
            url = "https://www.coindesk.com/arc/outboundfeeds/rss/",
            hosts = setOf("coindesk.com", "www.coindesk.com")
        ),
        Feed(
            name = "Cointelegraph",
            category = Category.CRYPTO,
            url = "https://cointelegraph.com/rss",
            hosts = setOf("cointelegraph.com", "www.cointelegraph.com")
        ),
        Feed(
            name = "BBC Business",
            category = Category.MARKETS,
            url = "https://feeds.bbci.co.uk/news/business/rss.xml",
            hosts = setOf("feeds.bbci.co.uk", "www.bbc.co.uk", "www.bbc.com")
        )
    )

    suspend fun load(now: Long = System.currentTimeMillis()): Snapshot = coroutineScope {
        val results = feeds.map { feed ->
            async(Dispatchers.IO) {
                feed to runCatching { fetch(feed, now) }
            }
        }.awaitAll()
        val articles = results.flatMap { (_, result) -> result.getOrDefault(emptyList()) }
            .distinctBy { it.url }
            .sortedByDescending { it.publishedAt }
        Snapshot(
            articles = articles,
            unavailableSources = results.mapNotNull { (feed, result) ->
                feed.name.takeIf { result.isFailure }
            }
        )
    }

    internal fun parse(xml: String, feed: Feed, now: Long): List<Article> {
        require(xml.length <= MAX_FEED_SIZE)
        require(!xml.contains("<!DOCTYPE", ignoreCase = true) && !xml.contains("<!ENTITY", ignoreCase = true))
        val factory = DocumentBuilderFactory.newInstance().apply {
            isExpandEntityReferences = false
        }
        val document = factory.newDocumentBuilder().parse(xml.byteInputStream())
        val items = document.getElementsByTagName("item").let { rssItems ->
            if (rssItems.length > 0) rssItems else document.getElementsByTagName("entry")
        }
        return (0 until minOf(items.length, MAX_ITEMS)).mapNotNull { index ->
            val entry = items.item(index) as? org.w3c.dom.Element ?: return@mapNotNull null
            fun field(vararg names: String): String = names.firstNotNullOfOrNull { name ->
                entry.getElementsByTagName(name).item(0)?.textContent?.trim()?.takeIf(String::isNotEmpty)
            }.orEmpty()

            val title = field("title")
            val linkNode = entry.getElementsByTagName("link").item(0)
            val link = linkNode?.attributes?.getNamedItem("href")?.nodeValue
                ?: linkNode?.textContent?.trim().orEmpty()
            val published = parseTimestamp(field("pubDate", "published", "updated", "dc:date"))
                ?: return@mapNotNull null
            val uri = runCatching { URI(link) }.getOrNull() ?: return@mapNotNull null
            val host = uri.host?.lowercase(Locale.ROOT) ?: return@mapNotNull null
            if (
                title.isBlank() || title.length > MAX_TITLE_LENGTH ||
                link.length > MAX_URL_LENGTH ||
                uri.scheme != "https" || uri.userInfo != null ||
                host !in feed.hosts ||
                published !in (now - MAX_AGE_MS)..(now + FUTURE_TOLERANCE_MS)
            ) {
                return@mapNotNull null
            }
            Article(title, uri.toString(), feed.name, feed.category, published)
        }.distinctBy { it.url }
    }

    private fun fetch(feed: Feed, now: Long): List<Article> {
        var url = URL(feed.url)
        repeat(MAX_REDIRECTS + 1) { attempt ->
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml")
                connection.setRequestProperty("User-Agent", "ThorMarketPulse/1.0")
                when (val status = connection.responseCode) {
                    in 200..299 -> {
                        if (!url.host.lowercase(Locale.ROOT).let(feed.hosts::contains)) {
                            throw IOException("Feed redirected to an untrusted host")
                        }
                        val xml = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                            buildString {
                                val buffer = CharArray(8192)
                                while (true) {
                                    val count = reader.read(buffer)
                                    if (count < 0) break
                                    if (length + count > MAX_FEED_SIZE) throw IOException("Feed is too large")
                                    append(buffer, 0, count)
                                }
                            }
                        }
                        return parse(xml, feed, now)
                    }
                    in 300..399 -> {
                        if (attempt == MAX_REDIRECTS) throw IOException("Too many feed redirects")
                        val location = connection.getHeaderField("Location")
                            ?: throw IOException("Feed redirect has no destination")
                        val next = URI(url.toString()).resolve(location)
                        val nextHost = next.host?.lowercase(Locale.ROOT)
                        if (next.scheme != "https" || next.userInfo != null ||
                            nextHost == null || nextHost !in feed.hosts
                        ) {
                            throw IOException("Feed redirected to an untrusted destination")
                        }
                        url = next.toURL()
                    }
                    else -> throw IOException("Feed returned HTTP $status")
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Unable to load feed")
    }

    private fun parseTimestamp(raw: String): Long? {
        if (raw.isBlank()) return null
        return sequenceOf<() -> Long>(
            { ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() },
            { OffsetDateTime.parse(raw).toInstant().toEpochMilli() },
            { Instant.parse(raw).toEpochMilli() }
        ).mapNotNull { parse -> runCatching(parse).getOrNull() }.firstOrNull()
    }

    private const val MAX_FEED_SIZE = 1_000_000
    private const val MAX_ITEMS = 100
    private const val MAX_TITLE_LENGTH = 240
    private const val MAX_URL_LENGTH = 4096
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
    private const val FUTURE_TOLERANCE_MS = 60L * 60 * 1000
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 6500
    private const val MAX_REDIRECTS = 2
}
