package org.loka.lite.web

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class Note(val id: Long, val content: String, val createdAt: Long)
data class Reminder(val id: Long, val title: String, val triggerAtMillis: Long, val createdAt: Long)

/**
 * The web preview's stand-in for the phone's local SQLite database (LokaDatabase).
 * Notes and reminders persist as one JSON file in the Docker volume; nothing leaves the container.
 */
class DeviceStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private val notes = mutableListOf<Note>()
    private val reminders = mutableListOf<Reminder>()
    private var nextId = 1L

    init {
        load()
    }

    fun notes(): List<Note> = synchronized(lock) { notes.sortedByDescending { it.createdAt } }

    fun reminders(): List<Reminder> = synchronized(lock) { reminders.sortedBy { it.triggerAtMillis } }

    fun addNote(content: String): Note = synchronized(lock) {
        Note(nextId++, content.trim().take(MAX_TEXT), clock()).also {
            notes += it
            save()
        }
    }

    fun addReminder(title: String, triggerAtMillis: Long): Reminder = synchronized(lock) {
        Reminder(nextId++, title.trim().take(MAX_TEXT), triggerAtMillis, clock()).also {
            reminders += it
            save()
        }
    }

    fun deleteNote(id: Long): Boolean = synchronized(lock) { notes.removeIf { it.id == id }.also { if (it) save() } }

    fun deleteReminder(id: Long): Boolean =
        synchronized(lock) { reminders.removeIf { it.id == id }.also { if (it) save() } }

    /** Same matching rule as the app: "all"/blank clears everything, otherwise every query word must appear. */
    fun notesMatching(query: String): List<Note> = synchronized(lock) { notes.filter { matches(it.content, query) } }

    fun remindersMatching(query: String): List<Reminder> =
        synchronized(lock) { reminders.filter { matches(it.title, query) } }

    fun deleteNotesMatching(query: String): Int = synchronized(lock) {
        val before = notes.size
        notes.removeAll { matches(it.content, query) }
        (before - notes.size).also { if (it > 0) save() }
    }

    fun deleteRemindersMatching(query: String): Int = synchronized(lock) {
        val before = reminders.size
        reminders.removeAll { matches(it.title, query) }
        (before - reminders.size).also { if (it > 0) save() }
    }

    private fun matches(text: String, query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || trimmed.equals("all", ignoreCase = true)) return true
        val haystack = normalize(text)
        return normalize(trimmed).split(' ').filter { it.isNotEmpty() }.all { haystack.contains(it) }
    }

    private fun normalize(text: String) = text.lowercase(Locale.ROOT)
        .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private fun load() {
        if (!file.isFile) return
        runCatching {
            val root = JSONObject(file.readText())
            root.optJSONArray("notes")?.forEachObject {
                notes += Note(it.getLong("id"), it.getString("content"), it.getLong("createdAt"))
            }
            root.optJSONArray("reminders")?.forEachObject {
                reminders += Reminder(
                    it.getLong("id"), it.getString("title"), it.getLong("triggerAtMillis"), it.getLong("createdAt")
                )
            }
            nextId = (notes.map { it.id } + reminders.map { it.id }).maxOrNull()?.plus(1) ?: 1L
        }.onFailure { System.err.println("Ignoring unreadable store ${file.path}: ${it.message}") }
    }

    private fun save() {
        val root = JSONObject()
            .put("notes", JSONArray(notes.map { it.toJson() }))
            .put("reminders", JSONArray(reminders.map { it.toJson() }))
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(root.toString(2))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private inline fun JSONArray.forEachObject(block: (JSONObject) -> Unit) {
        for (i in 0 until length()) optJSONObject(i)?.let(block)
    }

    companion object {
        private const val MAX_TEXT = 500
    }
}

fun Note.toJson(): JSONObject = JSONObject().put("id", id).put("content", content).put("createdAt", createdAt)

fun Reminder.toJson(): JSONObject = JSONObject()
    .put("id", id).put("title", title).put("triggerAtMillis", triggerAtMillis).put("createdAt", createdAt)
