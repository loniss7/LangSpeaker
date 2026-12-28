package com.effmobile.languagepractice.data

import java.io.IOException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class ReplyHint(val text: String, val translation: String)

internal class AssistClient {
    suspend fun translate(language: String, text: String, context: String, token: String): String {
        val body = JSONObject()
            .put("language", language)
            .put("text", text)
            .put("context", context)
            .toString()
        val json = postJson("$PROXY_URL/v1/translate", body, token)
        return json.optString("translation").trim().takeIf { it.isNotEmpty() }
            ?: throw IOException("Empty translation")
    }

    suspend fun hint(settings: SessionSettings, turns: List<DialogueTurn>, token: String): ReplyHint {
        val messages = JSONArray()
        turns.filter { it.answer != null }.takeLast(4).forEach { turn ->
            messages.put(JSONObject().put("role", "user").put("text", turn.message))
            messages.put(JSONObject().put("role", "model").put("text", checkNotNull(turn.answer)))
        }
        val body = JSONObject()
            .put("language", settings.language)
            .put("level", settings.level)
            .put("topic", settings.topic)
            .put("messages", messages)
            .toString()
        val json = postJson("$PROXY_URL/v1/hint", body, token)
        val hintText = json.optString("hint").trim()
        val translation = json.optString("translation").trim()
        if (hintText.isEmpty() || translation.isEmpty()) throw IOException("Invalid hint")
        return ReplyHint(hintText, translation)
    }

    private suspend fun postJson(url: String, body: String, token: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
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
                            val content = it.body?.string().orEmpty()
                            if (!it.isSuccessful) throw DialogueRequestException(it.code)
                            try {
                                JSONObject(content)
                            } catch (_: JSONException) {
                                throw IOException("Malformed JSON")
                            }
                        }
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }
}
