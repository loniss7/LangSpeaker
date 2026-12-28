package com.effmobile.languagepractice.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SessionSettings(val language: String, val level: String, val topic: String)

data class Session(val id: Long, val createdAt: Long, val settings: SessionSettings)

data class DialogueTurn(
    val id: Long,
    val message: String,
    val answer: String? = null,
    val queued: Boolean = false,
)

data class LearnerError(val turnId: Long, val original: String, val correction: String, val explanation: String)

data class SessionReview(val errors: List<LearnerError>, val partial: Boolean)

class SessionRepository(context: Context) : SQLiteOpenHelper(context, "sessions.db", null, 4) {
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
        createReviewTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1..3 && newVersion == 4) { "No migration from $oldVersion to $newVersion" }
        if (oldVersion == 1) {
            createDialogueTable(db)
            createReviewTables(db)
        } else {
            if (oldVersion == 2) createReviewTables(db)
            db.execSQL("ALTER TABLE dialogue_turns ADD COLUMN queued INTEGER NOT NULL DEFAULT 0")
        }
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
                answer TEXT,
                queued INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX dialogue_session ON dialogue_turns(session_id, id)")
    }

    private fun createReviewTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE session_reviews (
                session_id INTEGER PRIMARY KEY REFERENCES sessions(id),
                reviewed_at INTEGER NOT NULL,
                partial INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE review_errors (
                session_id INTEGER NOT NULL REFERENCES session_reviews(session_id),
                turn_id INTEGER NOT NULL REFERENCES dialogue_turns(id),
                original TEXT NOT NULL,
                correction TEXT NOT NULL,
                explanation TEXT NOT NULL,
                position INTEGER NOT NULL,
                PRIMARY KEY (session_id, position)
            )
            """.trimIndent(),
        )
    }

    suspend fun loadReview(sessionId: Long): SessionReview? = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery(
            """
            SELECT reviews.partial, errors.turn_id, errors.original, errors.correction, errors.explanation
            FROM session_reviews AS reviews
            LEFT JOIN review_errors AS errors USING (session_id)
            WHERE reviews.session_id = ?
            ORDER BY errors.position
            """.trimIndent(),
            arrayOf(sessionId.toString()),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return@withContext null
            val partial = cursor.getInt(0) != 0
            val errors = buildList {
                do {
                    if (!cursor.isNull(1)) {
                        add(LearnerError(cursor.getLong(1), cursor.getString(2), cursor.getString(3), cursor.getString(4)))
                    }
                } while (cursor.moveToNext())
            }
            SessionReview(errors, partial)
        }
    }

    suspend fun loadPersonalErrors(): List<LearnerError> = withContext(Dispatchers.IO) {
        readableDatabase.readErrors(
            """
            SELECT errors.turn_id, errors.original, errors.correction, errors.explanation
            FROM review_errors AS errors
            JOIN session_reviews AS reviews USING (session_id)
            ORDER BY reviews.reviewed_at DESC, reviews.session_id DESC, errors.position
            """.trimIndent(),
            null,
        )
    }

    private fun SQLiteDatabase.readErrors(sql: String, args: Array<String>?): List<LearnerError> =
        rawQuery(sql, args).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(LearnerError(cursor.getLong(0), cursor.getString(1), cursor.getString(2), cursor.getString(3)))
                }
            }
        }

    suspend fun saveReview(sessionId: Long, review: SessionReview): SessionReview = withContext(Dispatchers.IO) {
        val whitespace = Regex("\\s+")
        val errors = review.errors.distinctBy {
            it.original.trim().replace(whitespace, " ") to it.correction.trim().replace(whitespace, " ")
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val header = ContentValues().apply {
                put("session_id", sessionId)
                put("reviewed_at", System.currentTimeMillis())
                put("partial", review.partial)
            }
            val sessionArgs = arrayOf(sessionId.toString())
            if (db.update("session_reviews", header, "session_id = ?", sessionArgs) == 0) {
                db.insertOrThrow("session_reviews", null, header)
            }
            db.delete("review_errors", "session_id = ?", sessionArgs)
            errors.forEachIndexed { index, error ->
                val values = ContentValues().apply {
                    put("session_id", sessionId)
                    put("turn_id", error.turnId)
                    put("original", error.original)
                    put("correction", error.correction)
                    put("explanation", error.explanation)
                    put("position", index)
                }
                db.insertOrThrow("review_errors", null, values)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        review.copy(errors = errors)
    }

    suspend fun loadTurns(sessionId: Long): List<DialogueTurn> = withContext(Dispatchers.IO) {
        readableDatabase.query(
            "dialogue_turns", arrayOf("id", "message", "answer", "queued"),
            "session_id = ?", arrayOf(sessionId.toString()), null, null, "id",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        DialogueTurn(
                            id = cursor.getLong(0),
                            message = cursor.getString(1),
                            answer = cursor.getString(2),
                            queued = cursor.getInt(3) != 0,
                        ),
                    )
                }
            }
        }
    }

    suspend fun addTurn(sessionId: Long, message: String, queued: Boolean = false): DialogueTurn = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("session_id", sessionId)
            put("message", message)
            put("queued", if (queued) 1 else 0)
        }
        DialogueTurn(writableDatabase.insertOrThrow("dialogue_turns", null, values), message, queued = queued)
    }

    suspend fun markQueued(turnId: Long, queued: Boolean) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply { put("queued", if (queued) 1 else 0) }
        writableDatabase.update(
            "dialogue_turns", values, "id = ? AND answer IS NULL", arrayOf(turnId.toString()),
        )
    }

    suspend fun finishTurn(turnId: Long, answer: String) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put("answer", answer)
            put("queued", 0)
        }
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
