package org.loka.lite.web

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.loka.lite.speech.AssistantLanguage
import java.io.File
import java.net.InetSocketAddress
import java.time.DateTimeException
import java.time.ZoneId
import java.util.concurrent.Executors

private const val MAX_BODY_BYTES = 64 * 1024
private const val MAX_AUDIO_BYTES = 4 * 1024 * 1024 // ~2 minutes of 16 kHz mono PCM
private const val VERSION = "1.0.0"

private val CONTENT_TYPES = mapOf(
    "html" to "text/html; charset=utf-8",
    "css" to "text/css; charset=utf-8",
    "js" to "text/javascript; charset=utf-8",
    "svg" to "image/svg+xml",
    "png" to "image/png",
    "json" to "application/json; charset=utf-8",
    "webmanifest" to "application/manifest+json"
)

/** HTTP front door for the Loka AI web preview. Uses only the JDK's built-in server. */
class LokaWebServer(private val config: ServerConfig, private val service: AssistantService, private val store: DeviceStore) {
    private val server: HttpServer = HttpServer.create(InetSocketAddress(config.host, config.port), 0)

    init {
        server.executor = Executors.newFixedThreadPool(8)
        server.createContext("/") { exchange -> handle(exchange) }
    }

    fun start() {
        server.start()
        println("Loka AI web preview listening on http://${config.host}:${config.port}")
        println(
            if (config.sarvamConfigured) "Sarvam API key detected: online NLU, chat and news translation enabled."
            else "No Sarvam API key: running the on-device engine. Chat and translation show a 'key not configured' notice."
        )
    }

    fun stop() = server.stop(1)

    private fun handle(exchange: HttpExchange) {
        try {
            exchange.responseHeaders.add("X-Content-Type-Options", "nosniff")
            exchange.responseHeaders.add("Referrer-Policy", "no-referrer")
            route(exchange)
        } catch (e: BadRequest) {
            sendJson(exchange, 400, JSONObject().put("error", e.message))
        } catch (e: Exception) {
            System.err.println("Request ${exchange.requestMethod} ${exchange.requestURI.path} failed: $e")
            sendJson(exchange, 500, JSONObject().put("error", "Something went wrong on the server."))
        } finally {
            exchange.close()
        }
    }

    private fun route(exchange: HttpExchange) {
        val method = exchange.requestMethod.uppercase()
        val path = exchange.requestURI.path
        when {
            method == "GET" && path == "/healthz" -> sendText(exchange, 200, "ok")
            method == "GET" && path == "/api/status" -> sendJson(exchange, 200, status())
            method == "GET" && path == "/api/copy" -> {
                val language = AssistantLanguage.fromPreference(query(exchange)["language"])
                sendJson(exchange, 200, service.uiCopy(language))
            }
            method == "POST" && path == "/api/command" -> {
                val body = readJson(exchange)
                val response = service.handleCommand(
                    CommandRequest(
                        text = body.optString("text"),
                        language = AssistantLanguage.fromPreference(body.optString("language")),
                        zone = zone(body.optString("timeZone")),
                        clarifyFrom = body.optString("clarifyFrom").takeIf { it.isNotBlank() }?.take(500),
                        pendingDelete = pendingDeleteFromJson(body.optJSONObject("pendingDelete"))
                    )
                )
                sendJson(exchange, if (response.has("error")) 400 else 200, response)
            }
            method == "POST" && path == "/api/chat" -> {
                val body = readJson(exchange)
                val history = body.optJSONArray("history") ?: JSONArray()
                val response = service.handleChat(
                    ChatRequest(
                        message = body.optString("message"),
                        history = (0 until history.length()).mapNotNull { i ->
                            history.optJSONObject(i)?.let { it.optString("role") to it.optString("text").take(2000) }
                        },
                        language = AssistantLanguage.fromPreference(body.optString("language")),
                        zone = zone(body.optString("timeZone"))
                    )
                )
                sendJson(exchange, if (response.has("error")) 400 else 200, response)
            }
            method == "POST" && path == "/api/transcribe" -> {
                val audio = exchange.requestBody.use { it.readNBytes(MAX_AUDIO_BYTES + 1) }
                if (audio.size > MAX_AUDIO_BYTES) throw BadRequest("Recording is too long")
                if (audio.size < 44 || String(audio, 0, 4, Charsets.US_ASCII) != "RIFF") throw BadRequest("Expected a WAV recording")
                val language = AssistantLanguage.fromPreference(query(exchange)["language"])
                val response = service.transcribe(audio, language)
                sendJson(exchange, if (response.has("error") && !response.has("apiKeyMissing")) 502 else 200, response)
            }
            method == "GET" && path == "/api/notes" ->
                sendJson(exchange, 200, JSONObject().put("notes", JSONArray(store.notes().map { it.toJson() })))
            method == "GET" && path == "/api/reminders" ->
                sendJson(exchange, 200, JSONObject().put("reminders", JSONArray(store.reminders().map { it.toJson() })))
            method == "DELETE" && path.startsWith("/api/notes/") ->
                deleteById(exchange, path.removePrefix("/api/notes/"), store::deleteNote)
            method == "DELETE" && path.startsWith("/api/reminders/") ->
                deleteById(exchange, path.removePrefix("/api/reminders/"), store::deleteReminder)
            method == "GET" && path == "/download/loka-ai.apk" -> sendApk(exchange)
            method == "GET" || method == "HEAD" -> sendStatic(exchange, path)
            else -> sendJson(exchange, 405, JSONObject().put("error", "Method not allowed"))
        }
    }

    private fun status(): JSONObject = JSONObject()
        .put("version", VERSION)
        .put("apiKeyConfigured", config.sarvamConfigured)
        .putOpt("apiKeyMessage", if (config.sarvamConfigured) null else AssistantService.API_KEY_MISSING)
        .put("apk", JSONObject()
            .put("available", config.apkFile != null)
            .put("sizeBytes", config.apkFile?.length() ?: 0)
            .put("url", "/download/loka-ai.apk"))
        .put("languages", JSONArray(AssistantLanguage.values().map {
            JSONObject().put("id", it.name).put("name", it.displayName).put("code", it.code)
        }))

    private fun deleteById(exchange: HttpExchange, rawId: String, delete: (Long) -> Boolean) {
        val id = rawId.toLongOrNull() ?: throw BadRequest("Invalid id")
        sendJson(exchange, if (delete(id)) 200 else 404, JSONObject().put("deleted", id))
    }

    private fun sendApk(exchange: HttpExchange) {
        val apk = config.apkFile
        if (apk == null || !apk.isFile) {
            sendJson(exchange, 404, JSONObject().put("error", "APK not bundled in this build."))
            return
        }
        exchange.responseHeaders.add("Content-Type", "application/vnd.android.package-archive")
        exchange.responseHeaders.add("Content-Disposition", "attachment; filename=\"loka-ai-v1.0.apk\"")
        exchange.sendResponseHeaders(200, apk.length())
        exchange.responseBody.use { out -> apk.inputStream().use { it.copyTo(out) } }
    }

    private fun sendStatic(exchange: HttpExchange, rawPath: String) {
        val path = if (rawPath == "/" || rawPath.isEmpty()) "/index.html" else rawPath
        if (path.contains("..") || path.contains('\\')) throw BadRequest("Invalid path")
        val resource = javaClass.getResourceAsStream("/static$path")
        if (resource == null) {
            sendJson(exchange, 404, JSONObject().put("error", "Not found"))
            return
        }
        val bytes = resource.use { it.readBytes() }
        val extension = path.substringAfterLast('.', "")
        exchange.responseHeaders.add("Content-Type", CONTENT_TYPES[extension] ?: "application/octet-stream")
        exchange.responseHeaders.add("Cache-Control", if (extension == "html") "no-cache" else "public, max-age=300")
        if (extension == "html") {
            exchange.responseHeaders.add(
                "Content-Security-Policy",
                "default-src 'self'; img-src 'self' https: data:; style-src 'self'; script-src 'self'; connect-src 'self'; frame-ancestors 'self'"
            )
        }
        if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
            exchange.sendResponseHeaders(200, -1)
            return
        }
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun readJson(exchange: HttpExchange): JSONObject {
        val bytes = exchange.requestBody.use { it.readNBytes(MAX_BODY_BYTES + 1) }
        if (bytes.size > MAX_BODY_BYTES) throw BadRequest("Request is too large")
        return try {
            JSONObject(String(bytes, Charsets.UTF_8).ifBlank { "{}" })
        } catch (e: JSONException) {
            throw BadRequest("Request body must be JSON")
        }
    }

    private fun query(exchange: HttpExchange): Map<String, String> =
        exchange.requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }.associate {
            val (key, value) = it.split('=', limit = 2)
            java.net.URLDecoder.decode(key, Charsets.UTF_8) to java.net.URLDecoder.decode(value, Charsets.UTF_8)
        }

    private fun zone(id: String): ZoneId = try {
        if (id.isBlank()) ZoneId.systemDefault() else ZoneId.of(id)
    } catch (e: DateTimeException) {
        ZoneId.systemDefault()
    }

    private fun sendJson(exchange: HttpExchange, status: Int, body: JSONObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun sendText(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private class BadRequest(message: String) : RuntimeException(message)
}

fun main() {
    val config = ServerConfig.fromEnvironment()
    val store = DeviceStore(File(config.dataDir, "loka-device.json"))
    val server = LokaWebServer(config, AssistantService(config, store), store)
    Runtime.getRuntime().addShutdownHook(Thread { server.stop() })
    server.start()
}
