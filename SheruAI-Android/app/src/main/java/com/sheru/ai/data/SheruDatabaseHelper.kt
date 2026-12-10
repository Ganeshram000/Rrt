package com.sheru.ai.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class ChatEntry(
    val id: Long,
    val speaker: String,
    val message: String,
    val language: String,
    val timestamp: Long
)

data class ReminderEntry(
    val id: Long,
    val title: String,
    val triggerAt: Long,
    val isDone: Boolean
)

class SheruDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context, "sheru_ai.db", null, 3) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS user_memory (" +
                "mem_key TEXT PRIMARY KEY, " +
                "mem_value TEXT NOT NULL, " +
                "updated_at INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS chat_history (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "speaker TEXT NOT NULL, " +
                "message TEXT NOT NULL, " +
                "language TEXT NOT NULL, " +
                "timestamp INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS reminders (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "title TEXT NOT NULL, " +
                "trigger_at INTEGER NOT NULL, " +
                "is_done INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS expenses (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "amount REAL NOT NULL, " +
                "note TEXT NOT NULL, " +
                "created_at INTEGER NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS reminders (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "title TEXT NOT NULL, " +
                    "trigger_at INTEGER NOT NULL, " +
                    "is_done INTEGER NOT NULL DEFAULT 0)"
            )
        }
        if (oldVersion < 3) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS expenses (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "amount REAL NOT NULL, " +
                    "note TEXT NOT NULL, " +
                    "created_at INTEGER NOT NULL)"
            )
        }
    }

    fun addExpense(amount: Double, note: String) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("amount", amount)
            put("note", note)
            put("created_at", System.currentTimeMillis())
        }
        db.insert("expenses", null, cv)
    }

    fun getExpenseTotalSince(sinceMillis: Long): Double {
        val db = readableDatabase
        db.rawQuery(
            "SELECT COALESCE(SUM(amount), 0) FROM expenses WHERE created_at >= ?",
            arrayOf(sinceMillis.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.getDouble(0) else 0.0
        }
    }

    fun saveMemory(key: String, value: String) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("mem_key", key)
            put("mem_value", value)
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("user_memory", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getMemory(key: String): String? {
        val db = readableDatabase
        db.rawQuery("SELECT mem_value FROM user_memory WHERE mem_key = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    fun addReminder(title: String, triggerAt: Long): Long {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("title", title)
            put("trigger_at", triggerAt)
            put("is_done", 0)
        }
        return db.insert("reminders", null, cv)
    }

    fun getPendingReminders(): List<ReminderEntry> {
        val list = mutableListOf<ReminderEntry>()
        val db = readableDatabase
        db.rawQuery(
            "SELECT id, title, trigger_at, is_done FROM reminders WHERE is_done = 0 ORDER BY trigger_at ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    ReminderEntry(
                        id = c.getLong(0),
                        title = c.getString(1),
                        triggerAt = c.getLong(2),
                        isDone = c.getInt(3) == 1
                    )
                )
            }
        }
        return list
    }

    fun markReminderDone(id: Long) {
        val db = writableDatabase
        val cv = ContentValues().apply { put("is_done", 1) }
        db.update("reminders", cv, "id = ?", arrayOf(id.toString()))
    }

    fun addChat(speaker: String, message: String, language: String) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("speaker", speaker)
            put("message", message)
            put("language", language)
            put("timestamp", System.currentTimeMillis())
        }
        db.insert("chat_history", null, cv)
    }

    fun getRecentChats(limit: Int = 30): List<ChatEntry> {
        val list = mutableListOf<ChatEntry>()
        val db = readableDatabase
        db.rawQuery(
            "SELECT id, speaker, message, language, timestamp FROM chat_history ORDER BY id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    ChatEntry(
                        id = c.getLong(0),
                        speaker = c.getString(1),
                        message = c.getString(2),
                        language = c.getString(3),
                        timestamp = c.getLong(4)
                    )
                )
            }
        }
        return list.reversed()
    }
}
