package org.loka.lite.news

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

data class NewsItem(
    val title: String,
    val summary: String,
    val source: String = "",
    val imageUrl: String? = null,
    val articleUrl: String? = null,
    val imageIsPublisherIcon: Boolean = false
)

sealed class NewsFetchResult {
    data class Success(
        val query: String,
        val requestUrl: String,
        val items: List<NewsItem>
    ) : NewsFetchResult()

    data class Failure(
        val query: String,
        val requestUrl: String,
        val reason: Reason
    ) : NewsFetchResult()

    enum class Reason { EMPTY_QUERY, NETWORK, HTTP, INVALID_FEED }
}

/**
 * Fetches a single Google News RSS search feed. Its only input is a public news query;
 * this class has no Context, database, contacts, transcript history, or model dependency.
 */
class RestrictedNewsGateway {
    fun fetch(query: String, languageCode: String = "en-IN"): NewsFetchResult {
        val safeQuery = sanitizeQuery(query)
        if (safeQuery.isEmpty()) {
            return NewsFetchResult.Failure("", "", NewsFetchResult.Reason.EMPTY_QUERY)
        }
        val requestUrl = buildRequestUrl(safeQuery, languageCode)
        var currentUrl = requestUrl
        for (redirectCount in 0..MAX_REDIRECTS) {
            val connection = try {
                (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    instanceFollowRedirects = false
                    setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml")
                    setRequestProperty("User-Agent", "Loka-AI/1.0 RSS reader")
                }
            } catch (_: Exception) {
                return NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.NETWORK)
            }

            try {
                val status = connection.responseCode
                if (status in REDIRECT_STATUSES) {
                    if (redirectCount == MAX_REDIRECTS) {
                        return NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.HTTP)
                    }
                    val location = connection.getHeaderField("Location")
                        ?: return NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.HTTP)
                    currentUrl = safeRedirectUrl(currentUrl, location)
                        ?: return NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.HTTP)
                    continue
                }
                if (status !in 200..299) {
                    return NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.HTTP)
                }

                val bytes = connection.inputStream.use { readBounded(it, MAX_FEED_BYTES) }
                val items = parseRss(bytes)
                return if (items.isEmpty()) {
                    NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.INVALID_FEED)
                } else {
                    NewsFetchResult.Success(safeQuery, requestUrl, items)
                }
            } catch (e: IOException) {
                java.util.logging.Logger.getLogger("RestrictedNewsGateway")
                    .warning("News network error: ${e.javaClass.simpleName}")
                return NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.NETWORK)
            } catch (e: Exception) {
                java.util.logging.Logger.getLogger("RestrictedNewsGateway")
                    .warning("News feed parse error: ${e.javaClass.simpleName}: ${e.message}")
                return NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.INVALID_FEED)
            } finally {
                connection.disconnect()
            }
        }
        return NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.HTTP)
    }

    companion object {
        private const val RSS_ENDPOINT = "https://news.google.com/rss/search"
        private const val MAX_QUERY_LENGTH = 120
        private const val MAX_FEED_BYTES = 512 * 1024
        private const val MAX_ITEMS = 10
        private const val MAX_REDIRECTS = 3
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        private const val MAX_SUMMARY_CHARS = 220
        private const val MAX_SOURCE_CHARS = 80
        private const val MAX_IMAGE_URL_CHARS = 2048
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 10_000

        /** Removes controls and URL syntax while preserving ordinary multilingual search words. */
        internal fun sanitizeQuery(query: String): String = query
            .replace(Regex("[\\p{Cntrl}<>\\\"`\\\\]"), " ")
            .replace(Regex("[^\\p{L}\\p{N}\\s.,'’:-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_QUERY_LENGTH)
            .trim()

        internal fun buildRequestUrl(query: String, languageCode: String = "en-IN"): String {
            val safeQuery = sanitizeQuery(query)
            require(safeQuery.isNotEmpty()) { "News query is empty" }
            val encoded = URLEncoder.encode(safeQuery, StandardCharsets.UTF_8.name())
            val language = GOOGLE_NEWS_LANGUAGES[languageCode.substringBefore('-').lowercase()] ?: "en"
            return "$RSS_ENDPOINT?q=$encoded&hl=$language-IN&gl=IN&ceid=IN%3A$language"
        }

        private val GOOGLE_NEWS_LANGUAGES = mapOf(
            "en" to "en",
            "hi" to "hi",
            "bn" to "bn",
            "gu" to "gu",
            "kn" to "kn",
            "ml" to "ml",
            "mr" to "mr",
            "od" to "or",
            "pa" to "pa",
            "ta" to "ta",
            "te" to "te"
        )

        internal fun parseRss(feedBytes: ByteArray): List<NewsItem> {
            require(feedBytes.size <= MAX_FEED_BYTES) { "RSS feed is too large" }
            val withoutCdata = String(feedBytes, StandardCharsets.UTF_8)
                .replace(Regex("(?s)<!\\[CDATA\\[.*?\\]\\]>"), "")
            require(!Regex("(?i)<!\\s*(DOCTYPE|ENTITY)\\b").containsMatchIn(withoutCdata)) {
                "DOCTYPE and ENTITY declarations are not allowed in RSS feeds"
            }
            val factory = DocumentBuilderFactory.newInstance().apply {
                runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { isXIncludeAware = false }
                runCatching { isExpandEntityReferences = false }
            }
            val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(feedBytes))
            val nodes = document.getElementsByTagName("item")
            return buildList {
                for (index in 0 until minOf(nodes.length, MAX_ITEMS)) {
                    val element = nodes.item(index) as? Element ?: continue
                    val title = cleanText(element.getElementsByTagName("title").item(0)?.textContent.orEmpty())
                    if (title.isBlank()) continue
                    val rawDescription = element.getElementsByTagName("description").item(0)?.textContent.orEmpty()
                    val summary = cleanText(rawDescription)
                        .take(MAX_SUMMARY_CHARS)
                    val source = cleanText(element.getElementsByTagName("source").item(0)?.textContent.orEmpty())
                        .take(MAX_SOURCE_CHARS)
                    val articleUrl = safeHttpsUrl(
                        element.getElementsByTagName("link").item(0)?.textContent?.trim()
                            .takeUnless { it.isNullOrBlank() }
                            ?: element.getElementsByTagName("guid").item(0)?.textContent?.trim()
                    )
                    val imageUrl = findImageUrl(element, rawDescription)
                    val publisherIconUrl = if (imageUrl == null) findPublisherIconUrl(element) else null
                    add(
                        NewsItem(
                            title = title.take(MAX_SUMMARY_CHARS),
                            summary = summary,
                            source = source,
                            imageUrl = imageUrl ?: publisherIconUrl,
                            articleUrl = articleUrl,
                            imageIsPublisherIcon = publisherIconUrl != null
                        )
                    )
                }
            }
        }

        private fun cleanText(raw: String): String {
            // Decode before stripping markup so encoded tags (including double-encoded
            // tags left after XML parsing) cannot reappear in the plain-text result.
            val decoded = decodeHtmlEntities(raw)
            val withoutActiveMarkup = decoded
                .replace(Regex("(?is)<\\s*(script|style)[^>]*>.*?<\\s*/\\s*\\1\\s*>"), " ")
                .replace(Regex("(?is)<[^>]+>"), " ")
            return withoutActiveMarkup
                .replace(Regex("[\\p{Cntrl}&&[^\\r\\n\\t]]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        private fun findImageUrl(item: Element, description: String): String? {
            val mediaNodes = item.getElementsByTagName("*")
            for (index in 0 until mediaNodes.length) {
                val node = mediaNodes.item(index) as? Element ?: continue
                val localName = node.localName ?: node.tagName.substringAfter(':')
                if (localName.equals("thumbnail", ignoreCase = true) ||
                    localName.equals("content", ignoreCase = true) ||
                    (localName.equals("enclosure", ignoreCase = true) && node.getAttribute("type").startsWith("image/", ignoreCase = true))
                ) {
                    safeHttpsUrl(node.getAttribute("url").ifBlank { node.getAttribute("href") })?.let { return it }
                }
            }
            val decoded = decodeHtmlEntities(description)
            val imgSrc = Regex("(?is)<\\s*img\\b[^>]*?\\bsrc\\s*=\\s*['\\\"]([^'\\\"]+)['\\\"]")
                .find(decoded)?.groupValues?.getOrNull(1)
            return safeHttpsUrl(imgSrc) ?: Regex("(?is)<\\s*img\\b[^>]*?\\bsrc\\s*=\\s*([^\\s>]+)")
                .find(decoded)?.groupValues?.getOrNull(1)?.trim('"', '\'')?.let(::safeHttpsUrl)
        }

        private fun findPublisherIconUrl(item: Element): String? {
            val source = item.getElementsByTagName("source").item(0) as? Element ?: return null
            val sourceUri = runCatching { java.net.URI(source.getAttribute("url")) }.getOrNull() ?: return null
            val host = sourceUri.host?.lowercase(Locale.ROOT) ?: return null
            if (!sourceUri.scheme.equals("https", ignoreCase = true) ||
                sourceUri.userInfo != null ||
                host.length > 253 ||
                !host.matches(Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}"""))
            ) return null
            val encodedHost = URLEncoder.encode(host, StandardCharsets.UTF_8.name())
            return "https://www.google.com/s2/favicons?domain=$encodedHost&sz=128"
        }

        private fun safeHttpsUrl(raw: String?): String? {
            if (raw.isNullOrBlank() || raw.length > MAX_IMAGE_URL_CHARS) return null
            val uri = runCatching { java.net.URI(raw.trim()) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank() || uri.userInfo != null) return null
            return uri.toASCIIString()
        }

        private fun safeRedirectUrl(fromUrl: String, location: String): String? {
            val from = runCatching { java.net.URI(fromUrl) }.getOrNull() ?: return null
            val next = runCatching { from.resolve(location.trim()) }.getOrNull() ?: return null
            if (!next.scheme.equals("https", ignoreCase = true) ||
                !next.host.equals("news.google.com", ignoreCase = true) ||
                next.userInfo != null || !next.path.startsWith("/rss/")
            ) return null
            return next.toASCIIString()
        }

        private fun decodeHtmlEntities(text: String): String = Regex("&(#x[0-9a-fA-F]+|#\\d+|amp|lt|gt|quot|apos|nbsp);?")
            .replace(text) { match ->
                val entity = match.groupValues[1]
                when {
                    entity.equals("amp", ignoreCase = true) -> "&"
                    entity.equals("lt", ignoreCase = true) -> "<"
                    entity.equals("gt", ignoreCase = true) -> ">"
                    entity.equals("quot", ignoreCase = true) -> "\""
                    entity.equals("apos", ignoreCase = true) -> "'"
                    entity.equals("nbsp", ignoreCase = true) -> " "
                    entity.startsWith("#x", ignoreCase = true) -> entity.substring(2).toIntOrNull(16)?.toCharSafe() ?: " "
                    entity.startsWith("#") -> entity.substring(1).toIntOrNull()?.toCharSafe() ?: " "
                    else -> match.value
                }
            }

        private fun Int.toCharSafe(): String = if (this in 0..0xFFFF && !Character.isSurrogate(this.toChar())) {
            this.toChar().toString()
        } else {
            " "
        }

        private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > limit) throw IOException("RSS response exceeds size limit")
                output.write(buffer, 0, read)
            }
            return output.toByteArray()
        }
    }
}
