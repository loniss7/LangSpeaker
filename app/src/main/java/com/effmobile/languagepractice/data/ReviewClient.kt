package com.effmobile.languagepractice.data

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.json.JSONException

internal class InvalidReviewException : IOException("Invalid review")

internal class ReviewClient {
    suspend fun review(settings: SessionSettings, turns: List<DialogueTurn>, token: String): SessionReview {
        val request = withContext(Dispatchers.Default) { buildRequest(settings, turns, token) }
        val messages = turns.associate { it.id to it.message }
        return suspendCancellableCoroutine { continuation ->
            val call = proxyHttp.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            val source = it.body?.source() ?: throw InvalidReviewException()
                            if (source.request(256L * 1024 + 1)) throw InvalidReviewException()
                            val content = source.readUtf8()
                            if (!it.isSuccessful) {
                                val code = runCatching { JSONObject(content).optString("code") }.getOrNull()
                                if (code == "invalid_review") throw InvalidReviewException()
                                throw DialogueRequestException(it.code)
                            }
                            parse(content, messages)
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    private fun buildRequest(settings: SessionSettings, turns: List<DialogueTurn>, token: String): Request {
        val recent = turns.takeLast(30).toMutableList()
        val payload = JSONObject()
            .put("language", settings.language)
            .put("level", settings.level)
            .put("totalTurns", turns.size)
        var body: String
        while (true) {
            val history = JSONArray()
            recent.forEach { turn ->
                history.put(
                    JSONObject().put("id", turn.id.toString())
                        .put("message", turn.message)
                        .put("answer", turn.answer ?: JSONObject.NULL),
                )
            }
            body = payload.put("turns", history).toString()
            if (body.toByteArray().size <= 48 * 1024 || recent.size == 1) break
            recent.removeAt(0)
        }
        return Request.Builder()
            .url("$PROXY_URL/v1/review")
            .header("Authorization", "Bearer $token")
            .header("Connection", "close")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
    }

    private fun parse(content: String, messages: Map<Long, String>): SessionReview {
        try {
            val tokenizer = JSONTokener(content)
            val result = tokenizer.nextValue() as? JSONObject ?: throw InvalidReviewException()
            if (tokenizer.nextClean() != '\u0000' || result.length() != 2) throw InvalidReviewException()
            val errors = result.getJSONArray("errors")
            val partial = result.get("partial") as? Boolean ?: throw InvalidReviewException()
            if (errors.length() > 12) throw InvalidReviewException()
            return SessionReview(
                List(errors.length()) { index ->
                    val error = errors.getJSONObject(index)
                    if (error.length() != 4) throw InvalidReviewException()
                    val turnId = error.requireText("turnId", 19).toLongOrNull() ?: throw InvalidReviewException()
                    val original = error.requireText("original", 2000)
                    if (messages[turnId]?.contains(original) != true) throw InvalidReviewException()
                    LearnerError(turnId, original, error.requireText("correction", 2000), error.requireText("explanation", 1000))
                },
                partial,
            )
        } catch (_: JSONException) {
            throw InvalidReviewException()
        }
    }

    private fun JSONObject.requireText(key: String, maxLength: Int): String =
        (get(key) as? String)?.takeIf { it.isNotBlank() && it.length <= maxLength } ?: throw InvalidReviewException()
}
