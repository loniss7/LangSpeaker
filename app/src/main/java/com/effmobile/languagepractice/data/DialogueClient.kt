package com.effmobile.languagepractice.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

class DialogueClient {
    fun stream(settings: SessionSettings, turns: List<DialogueTurn>, token: String) = callbackFlow {
        fun message(role: String, text: String) = JSONObject().put("role", role).put("text", text)
        val history = turns.dropLast(1).filter {
            it.answer != null && it.answer.toByteArray().size <= 8192
        }.takeLast(10).toMutableList()
        val latest = message("user", turns.last().message)
        val payload = JSONObject()
            .put("language", settings.language)
            .put("level", settings.level)
            .put("topic", settings.topic)
        var body: String
        while (true) {
            val messages = JSONArray()
            history.forEach {
                messages.put(message("user", it.message))
                messages.put(message("model", checkNotNull(it.answer)))
            }
            messages.put(latest)
            body = payload.put("messages", messages).toString()
            if (body.toByteArray().size <= 48 * 1024 || history.isEmpty()) break
            history.removeAt(0)
        }
        val request = Request.Builder()
            .url("http://127.0.0.1:8787/v1/dialogue")
            .header("Authorization", "Bearer $token")
            .header("Accept", "text/event-stream")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        val call = http.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(e)
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!it.isSuccessful) throw DialogueRequestException(it.code)
                        val source = it.body?.source() ?: throw IOException("Missing response")
                        var event = ""
                        while (true) {
                            val line = source.readUtf8Line() ?: throw IOException("Interrupted SSE")
                            when {
                                line.startsWith("event:") -> event = line.substringAfter(':').trim()
                                line.startsWith("data:") -> {
                                    val data = JSONObject(line.substringAfter(':'))
                                    when (event) {
                                        "delta" -> {
                                            val value = data.getString("text")
                                            if (!trySendBlocking(value).isSuccess) return
                                        }
                                        "done" -> break
                                        "error" -> throw DialogueRequestException(
                                            if (data.optString("code") == "gemini_quota") 429 else 502,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    close()
                } catch (error: Exception) {
                    close(error)
                }
            }
        })
        awaitClose { call.cancel() }
    }

    companion object {
        private val http = OkHttpClient.Builder()
            .readTimeout(100, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
}

class DialogueRequestException(val status: Int) : IOException()
