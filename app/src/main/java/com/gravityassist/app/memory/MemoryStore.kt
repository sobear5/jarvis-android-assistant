package com.gravityassist.app.memory

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LogRole { USER, JARVIS, ACTION }

data class LogEntry(
    val id: Long,
    val sessionId: String,
    val role: LogRole,
    val text: String,
    val timestampMs: Long
)

data class MemoryFact(val id: Long, val text: String, val updatedMs: Long)

/**
 * Everything Jarvis remembers, in a private on-device database: the conversation log,
 * facts about the user, and what they call people.
 */
class MemoryStore(context: Context, name: String? = "jarvis_memory.db") :
    SQLiteOpenHelper(context, name, null, 1) {

    private val _version = MutableStateFlow(0)

    /** Changes on every write, so screens showing memory know to reload. */
    val version: StateFlow<Int> = _version.asStateFlow()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE log (id INTEGER PRIMARY KEY AUTOINCREMENT, session_id TEXT NOT NULL, " +
                "role TEXT NOT NULL, text TEXT NOT NULL, ts INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX log_ts ON log(ts)")
        db.execSQL("CREATE TABLE facts (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, updated INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE aliases (alias TEXT PRIMARY KEY, contact_name TEXT NOT NULL, contact_id TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    // Conversation log

    fun log(sessionId: String, role: LogRole, text: String, timestampMs: Long = System.currentTimeMillis()) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        writableDatabase.insert("log", null, ContentValues().apply {
            put("session_id", sessionId)
            put("role", role.name)
            put("text", clean)
            put("ts", timestampMs)
        })
        changed()
    }

    /** The newest [limit] entries, oldest first. */
    fun recentLog(limit: Int, sinceMs: Long = 0L): List<LogEntry> =
        readableDatabase.rawQuery(
            "SELECT id, session_id, role, text, ts FROM log WHERE ts >= ? ORDER BY ts DESC, id DESC LIMIT ?",
            arrayOf(sinceMs.toString(), limit.toString())
        ).mapRows(::toLogEntry).asReversed()

    /** Entries containing any of the words in [query]: best match first, then newest. */
    fun searchLog(query: String, limit: Int = 20): List<LogEntry> {
        val words = searchWords(query)
        if (words.isEmpty()) return emptyList()
        val where = words.joinToString(" OR ") { "text LIKE ? ESCAPE '\\'" }
        return readableDatabase.rawQuery(
            "SELECT id, session_id, role, text, ts FROM log WHERE $where ORDER BY ts DESC, id DESC LIMIT 500",
            words.map { "%${escapeLike(it)}%" }.toTypedArray()
        ).mapRows(::toLogEntry)
            .sortedByDescending { entry -> words.count { entry.text.contains(it, ignoreCase = true) } }
            .take(limit)
    }

    fun clearLog() {
        writableDatabase.delete("log", null, null)
        changed()
    }

    // Facts

    fun addFact(text: String): MemoryFact {
        val clean = text.trim()
        val now = System.currentTimeMillis()
        val existing = facts().firstOrNull { it.text.equals(clean, ignoreCase = true) }
        val values = ContentValues().apply {
            put("text", clean)
            put("updated", now)
        }
        val id = if (existing != null) {
            writableDatabase.update("facts", values, "id = ?", arrayOf(existing.id.toString()))
            existing.id
        } else {
            writableDatabase.insertOrThrow("facts", null, values)
        }
        changed()
        return MemoryFact(id, clean, now)
    }

    fun facts(): List<MemoryFact> =
        readableDatabase.rawQuery("SELECT id, text, updated FROM facts ORDER BY updated DESC, id DESC", null)
            .mapRows { MemoryFact(it.getLong(0), it.getString(1), it.getLong(2)) }

    fun deleteFact(id: Long): Boolean {
        val removed = writableDatabase.delete("facts", "id = ?", arrayOf(id.toString())) > 0
        if (removed) changed()
        return removed
    }

    // What the user calls people

    fun setAlias(alias: ContactAlias) {
        writableDatabase.insertWithOnConflict("aliases", null, ContentValues().apply {
            put("alias", ContactResolver.normalize(alias.alias))
            put("contact_name", alias.contactName)
            put("contact_id", alias.contactId)
        }, SQLiteDatabase.CONFLICT_REPLACE)
        changed()
    }

    fun aliases(): List<ContactAlias> =
        readableDatabase.rawQuery("SELECT alias, contact_name, contact_id FROM aliases ORDER BY alias", null)
            .mapRows { ContactAlias(it.getString(0), it.getString(1), it.getString(2)) }

    fun deleteAlias(alias: String): Boolean {
        val removed = writableDatabase.delete("aliases", "alias = ?", arrayOf(ContactResolver.normalize(alias))) > 0
        if (removed) changed()
        return removed
    }

    private fun changed() {
        synchronized(_version) { _version.value += 1 }
    }

    private fun toLogEntry(c: Cursor) =
        LogEntry(c.getLong(0), c.getString(1), LogRole.valueOf(c.getString(2)), c.getString(3), c.getLong(4))

    private fun <T> Cursor.mapRows(transform: (Cursor) -> T): List<T> = use { c ->
        buildList { while (c.moveToNext()) add(transform(c)) }
    }

    private fun escapeLike(word: String) =
        word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    companion object {
        private val STOP_WORDS = setOf(
            "the", "and", "for", "that", "what", "when", "did", "about", "was", "were", "with", "you", "have", "had", "say", "said"
        )

        internal fun searchWords(query: String): List<String> {
            val all = query.lowercase().split(Regex("[^\\p{L}\\p{N}_%]+")).filter { it.isNotBlank() }.distinct()
            return all.filter { it.length > 2 && it !in STOP_WORDS }.ifEmpty { all }.take(8)
        }
    }
}
