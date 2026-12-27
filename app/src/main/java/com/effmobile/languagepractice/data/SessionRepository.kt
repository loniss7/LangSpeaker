package com.effmobile.languagepractice.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SessionSettings(val language: String, val level: String, val topic: String)

data class Session(val id: Long, val createdAt: Long, val settings: SessionSettings)

class SessionRepository(context: Context) : SQLiteOpenHelper(context, "sessions.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE sessions (
                id INTEGER PRIMARY KEY,
                created_at INTEGER NOT NULL,
                language TEXT NOT NULL,
                level TEXT NOT NULL,
                topic TEXT NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("No migration from $oldVersion to $newVersion")
    }

    suspend fun create(settings: SessionSettings): Session = withContext(Dispatchers.IO) {
        val createdAt = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("created_at", createdAt)
            put("language", settings.language)
            put("level", settings.level)
            put("topic", settings.topic)
        }
        val id = writableDatabase.insertOrThrow("sessions", null, values)
        Session(id, createdAt, settings)
    }

    suspend fun load(): List<Session> = withContext(Dispatchers.IO) {
        val columns = arrayOf("id", "created_at", "language", "level", "topic")
        readableDatabase.query(
            "sessions", columns, null, null, null, null, "created_at DESC, id DESC",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        Session(
                            cursor.getLong(0),
                            cursor.getLong(1),
                            SessionSettings(cursor.getString(2), cursor.getString(3), cursor.getString(4)),
                        ),
                    )
                }
            }
        }
    }
}
