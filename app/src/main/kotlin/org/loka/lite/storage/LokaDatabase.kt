package org.loka.lite.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale

data class NoteEntity(
    val id: Long,
    val content: String,
    val createdAtMillis: Long
)

data class ReminderEntity(
    val id: Long,
    val title: String,
    val triggerAtMillis: Long,
    val createdAtMillis: Long,
    val delivered: Boolean
)

/** Device-local SQLite storage for notes and scheduled reminders. */
class LokaDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE $TABLE_NOTES (
                $COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COLUMN_CONTENT TEXT NOT NULL,
                $COLUMN_CREATED_AT INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL(
            """CREATE TABLE $TABLE_REMINDERS (
                $COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COLUMN_TITLE TEXT NOT NULL,
                $COLUMN_TRIGGER_AT INTEGER NOT NULL,
                $COLUMN_CREATED_AT INTEGER NOT NULL,
                $COLUMN_DELIVERED INTEGER NOT NULL DEFAULT 0
            )""".trimIndent()
        )
        db.execSQL("CREATE INDEX reminders_trigger_idx ON $TABLE_REMINDERS ($COLUMN_TRIGGER_AT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 is the initial schema. Future schema changes should use explicit migrations.
    }

    fun saveNote(content: String, createdAtMillis: Long = System.currentTimeMillis()): NoteEntity {
        val values = ContentValues().apply {
            put(COLUMN_CONTENT, content)
            put(COLUMN_CREATED_AT, createdAtMillis)
        }
        val id = writableDatabase.insertOrThrow(TABLE_NOTES, null, values)
        return NoteEntity(id, content, createdAtMillis)
    }

    fun getNotes(): List<NoteEntity> {
        val notes = mutableListOf<NoteEntity>()
        readableDatabase.query(
            TABLE_NOTES,
            arrayOf(COLUMN_ID, COLUMN_CONTENT, COLUMN_CREATED_AT),
            null,
            null,
            null,
            null,
            "$COLUMN_CREATED_AT DESC, $COLUMN_ID DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                notes += NoteEntity(
                    id = cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_ID)),
                    content = cursor.getString(cursor.getColumnIndexOrThrow(COLUMN_CONTENT)),
                    createdAtMillis = cursor.getLong(cursor.getColumnIndexOrThrow(COLUMN_CREATED_AT))
                )
            }
        }
        return notes
    }

    fun saveReminder(title: String, triggerAtMillis: Long, createdAtMillis: Long = System.currentTimeMillis()): ReminderEntity {
        val values = ContentValues().apply {
            put(COLUMN_TITLE, title)
            put(COLUMN_TRIGGER_AT, triggerAtMillis)
            put(COLUMN_CREATED_AT, createdAtMillis)
            put(COLUMN_DELIVERED, 0)
        }
        val id = writableDatabase.insertOrThrow(TABLE_REMINDERS, null, values)
        return ReminderEntity(id, title, triggerAtMillis, createdAtMillis, delivered = false)
    }

    fun deleteReminder(id: Long) {
        writableDatabase.delete(TABLE_REMINDERS, "$COLUMN_ID = ?", arrayOf(id.toString()))
    }

    fun deleteNotesMatching(query: String): Int {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || trimmed.equals("all", ignoreCase = true)) {
            return writableDatabase.delete(TABLE_NOTES, null, null)
        }
        val matchingIds = getNotes()
            .filter { matchesTokens(it.content, trimmed) }
            .map { it.id }
        if (matchingIds.isEmpty()) return 0
        val placeholders = matchingIds.joinToString(",") { "?" }
        return writableDatabase.delete(
            TABLE_NOTES,
            "$COLUMN_ID IN ($placeholders)",
            matchingIds.map { it.toString() }.toTypedArray()
        )
    }

    fun deleteRemindersMatching(query: String): List<Long> {
        val trimmed = query.trim()
        val selectAll = trimmed.isEmpty() || trimmed.equals("all", ignoreCase = true)
        val ids = mutableListOf<Long>()
        readableDatabase.query(TABLE_REMINDERS, arrayOf(COLUMN_ID, COLUMN_TITLE), null, null, null, null, null).use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(COLUMN_ID)
            val titleCol = cursor.getColumnIndexOrThrow(COLUMN_TITLE)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val title = cursor.getString(titleCol)
                if (selectAll || matchesTokens(title, trimmed)) {
                    ids += id
                }
            }
        }
        if (ids.isNotEmpty()) {
            val placeholders = ids.joinToString(",") { "?" }
            writableDatabase.delete(
                TABLE_REMINDERS,
                "$COLUMN_ID IN ($placeholders)",
                ids.map { it.toString() }.toTypedArray()
            )
        }
        return ids
    }

    private fun matchesTokens(target: String, query: String): Boolean {
        val normalizedTarget = normalizeForMatch(target)
        val normalizedQuery = normalizeForMatch(query)
        if (normalizedQuery.isEmpty()) return false
        if (normalizedTarget.contains(normalizedQuery)) return true
        val queryTokens = normalizedQuery.split(" ")
            .filter { it.isNotEmpty() && it !in MATCH_FILLER_WORDS }
            .distinct()
        val targetTokens = normalizedTarget.split(" ").filter { it.isNotEmpty() }.toSet()
        if (queryTokens.isEmpty()) return false

        // A deletion query is usually a description of a note, not a quote from it.
        // Require a meaningful portion of the query to match, rather than every word.
        val matchedCount = queryTokens.count { queryToken ->
            targetTokens.any { targetToken -> tokensMatch(targetToken, queryToken) }
        }
        val requiredMatches = if (queryTokens.size == 1) 1 else (queryTokens.size + 1) / 2
        return matchedCount >= requiredMatches
    }

    private fun tokensMatch(target: String, query: String): Boolean {
        if (target == query || target.startsWith(query) || query.startsWith(target)) return true
        // Voice transcription and natural phrasing can differ by a small typo or inflection.
        return minOf(target.length, query.length) >= 5 && editDistanceAtMostOne(target, query)
    }

    private fun editDistanceAtMostOne(first: String, second: String): Boolean {
        if (kotlin.math.abs(first.length - second.length) > 1) return false
        var left = 0
        var right = 0
        var edits = 0
        while (left < first.length && right < second.length) {
            if (first[left] == second[right]) {
                left++
                right++
            } else {
                if (++edits > 1) return false
                when {
                    first.length > second.length -> left++
                    second.length > first.length -> right++
                    else -> { left++; right++ }
                }
            }
        }
        if (left < first.length || right < second.length) edits++
        return edits <= 1
    }

    private fun normalizeForMatch(text: String): String = text
        .lowercase(Locale.ROOT)
        .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    fun markReminderDelivered(id: Long) {
        val values = ContentValues().apply { put(COLUMN_DELIVERED, 1) }
        writableDatabase.update(TABLE_REMINDERS, values, "$COLUMN_ID = ?", arrayOf(id.toString()))
    }

    companion object {
        private const val DATABASE_NAME = "loka_local.db"
        private const val DATABASE_VERSION = 1

        private const val TABLE_NOTES = "notes"
        private const val TABLE_REMINDERS = "reminders"
        private const val COLUMN_ID = "id"
        private const val COLUMN_CONTENT = "content"
        private const val COLUMN_TITLE = "title"
        private const val COLUMN_TRIGGER_AT = "trigger_at_millis"
        private const val COLUMN_CREATED_AT = "created_at_millis"
        private const val COLUMN_DELIVERED = "delivered"

        private val MATCH_FILLER_WORDS = setOf(
            "a", "an", "and", "about", "for", "from", "i", "in", "is", "it", "me", "my",
            "note", "notes", "of", "on", "please", "that", "the", "this", "to", "where", "with",
            "written", "wrote"
        )
    }
}
