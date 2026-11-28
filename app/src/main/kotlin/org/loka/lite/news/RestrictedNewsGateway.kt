package org.loka.lite.news

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

data class NewsItem(val title: String, val summary: String)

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
    fun fetch(query: String): NewsFetchResult {
        val safeQuery = sanitizeQuery(query)
        if (safeQuery.isEmpty()) {
            return NewsFetchResult.Failure("", "", NewsFetchResult.Reason.EMPTY_QUERY)
        }
        val requestUrl = buildRequestUrl(safeQuery)
        val connection = try {
            (URL(requestUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml")
                setRequestProperty("User-Agent", "LOKA-Lite/1.0 RSS reader")
            }
        } catch (_: Exception) {
            return NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.NETWORK)
        }

        return try {
            val status = connection.responseCode
            if (status !in 200..299) {
                NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.HTTP)
            } else {
                val bytes = connection.inputStream.use { readBounded(it, MAX_FEED_BYTES) }
                val items = parseRss(bytes)
                if (items.isEmpty()) {
                    NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.INVALID_FEED)
                } else {
                    NewsFetchResult.Success(safeQuery, requestUrl, items)
                }
            }
        } catch (_: IOException) {
            NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.NETWORK)
        } catch (_: Exception) {
            NewsFetchResult.Failure(safeQuery, requestUrl, NewsFetchResult.Reason.INVALID_FEED)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val RSS_ENDPOINT = "https://news.google.com/rss/search"
        private const val MAX_QUERY_LENGTH = 120
        private const val MAX_FEED_BYTES = 512 * 1024
        private const val MAX_ITEMS = 3
        private const val MAX_SUMMARY_CHARS = 220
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

        internal fun buildRequestUrl(query: String): String {
            val safeQuery = sanitizeQuery(query)
            require(safeQuery.isNotEmpty()) { "News query is empty" }
            val encoded = URLEncoder.encode(safeQuery, StandardCharsets.UTF_8.name())
            return "$RSS_ENDPOINT?q=$encoded&hl=en-IN&gl=IN&ceid=IN%3Aen"
        }

        internal fun parseRss(feedBytes: ByteArray): List<NewsItem> {
            require(feedBytes.size <= MAX_FEED_BYTES) { "RSS feed is too large" }
            val factory = DocumentBuilderFactory.newInstance().apply {
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                isXIncludeAware = false
                isExpandEntityReferences = false
            }
            val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(feedBytes))
            val nodes = document.getElementsByTagName("item")
            return buildList {
                for (index in 0 until minOf(nodes.length, MAX_ITEMS)) {
                    val element = nodes.item(index) as? Element ?: continue
                    val title = cleanText(element.getElementsByTagName("title").item(0)?.textContent.orEmpty())
                    if (title.isBlank()) continue
                    val summary = cleanText(element.getElementsByTagName("description").item(0)?.textContent.orEmpty())
                        .take(MAX_SUMMARY_CHARS)
                    add(NewsItem(title.take(MAX_SUMMARY_CHARS), summary))
                }
            }
        }

        private fun cleanText(raw: String): String {
            val withoutActiveMarkup = raw
                .replace(Regex("(?is)<\\s*(script|style)[^>]*>.*?<\\s*/\\s*\\1\\s*>"), " ")
                .replace(Regex("(?is)<[^>]+>"), " ")
            return decodeHtmlEntities(withoutActiveMarkup)
                .replace(Regex("[\\p{Cntrl}&&[^\\r\\n\\t]]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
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
