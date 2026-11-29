package org.loka.lite.news

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL

/** Downloads bounded HTTPS feed thumbnails while validating any redirects. */
object NewsImageLoader {
    private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
    private const val MAX_REDIRECTS = 3

    fun load(imageUrl: String): Bitmap? {
        var currentUrl = imageUrl
        repeat(MAX_REDIRECTS + 1) { redirectCount ->
            val uri = runCatching { URI(currentUrl) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null || !isPublicHost(host)) return null
            val connection = runCatching { (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 5_000
                instanceFollowRedirects = false
                setRequestProperty("Accept", "image/*")
                setRequestProperty("User-Agent", "LOKA-Lite/1.0")
            } }.getOrNull() ?: return null
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    if (redirectCount == MAX_REDIRECTS) return null
                    val location = connection.getHeaderField("Location") ?: return null
                    currentUrl = uri.resolve(location).toString()
                    return@repeat
                }
                if (status !in 200..299 ||
                    !connection.contentType.orEmpty().startsWith("image/", ignoreCase = true) ||
                    connection.contentLengthLong > MAX_IMAGE_BYTES
                ) return null
                val output = ByteArrayOutputStream()
                connection.inputStream.use { input ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (output.size() + count > MAX_IMAGE_BYTES) return null
                        output.write(buffer, 0, count)
                    }
                }
                val bytes = output.toByteArray()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val options = BitmapFactory.Options().apply {
                    inSampleSize = calculateSampleSize(bounds.outWidth, bounds.outHeight, 420, 360)
                }
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            } catch (_: Exception) {
                return null
            } finally {
                connection.disconnect()
            }
        }
        return null
    }

    private fun calculateSampleSize(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Int {
        var sampleSize = 1
        if (width > 0 && height > 0) {
            while (width / sampleSize > maxWidth || height / sampleSize > maxHeight) sampleSize *= 2
        }
        return sampleSize
    }

    private fun isPublicHost(host: String): Boolean = try {
        val addresses = InetAddress.getAllByName(host)
        addresses.isNotEmpty() && addresses.all { address ->
            !address.isAnyLocalAddress && !address.isLoopbackAddress && !address.isLinkLocalAddress &&
                !address.isSiteLocalAddress && !address.isMulticastAddress
        }
    } catch (_: Exception) {
        false
    }
}
