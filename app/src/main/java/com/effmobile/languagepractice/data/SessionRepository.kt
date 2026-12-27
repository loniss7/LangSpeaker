package com.effmobile.languagepractice.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SessionSettings(val language: String, val level: String, val topic: String)

data class Session(val id: Long, val createdAt: Long, val settings: SessionSettings)

data class DialogueTurn(val id: Long, val message: String, val answer: String? = null)

class SessionRepository(context: Context) : SQLiteOpenHelper(context, "sessions.db", null, 2) {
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
        createDialogueTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion == 1 && newVersion == 2) { "No migration from $oldVersion to $newVersion" }
        createDialogueTable(db)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    private fun createDialogueTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE dialogue_turns (
                id INTEGER PRIMARY KEY,
                session_id INTEGER NOT NULL REFERENCES sessions(id),
                message TEXT NOT NULL,
                answer TEXT
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX dialogue_session ON dialogue_turns(session_id, id)")
    }

    suspend fun loadTurns(sessionId: Long): List<DialogueTurn> = withContext(Dispatchers.IO) {
        readableDatabase.query(
            "dialogue_turns", arrayOf("id", "message", "answer"),
            "session_id = ?", arrayOf(sessionId.toString()), null, null, "id",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(DialogueTurn(cursor.getLong(0), cursor.getString(1), cursor.getString(2)))
                }
            }
        }
    }

    suspend fun addTurn(sessionId: Long, message: String): DialogueTurn = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("session_id", sessionId)
            put("message", message)
        }
        DialogueTurn(writableDatabase.insertOrThrow("dialogue_turns", null, values), message)
    }

    suspend fun finishTurn(turnId: Long, answer: String) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply { put("answer", answer) }
        val updated = writableDatabase.update(
            "dialogue_turns", values, "id = ? AND answer IS NULL", arrayOf(turnId.toString()),
        )
        if (updated != 1) throw android.database.sqlite.SQLiteException("Turn already completed or missing")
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
