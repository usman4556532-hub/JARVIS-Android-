package com.jarvis.ai

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ChatMessage(val fromUser: Boolean, val text: String)

// Talks to Gemini for the chat screen, with Google Search for fresh information.
// Call reply() from a background thread.
class ChatAi {

    private val models = listOf(
        "gemini-flash-latest",
        "gemini-flash-lite-latest",
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite"
    )
    private var working: String? = null

    private fun system(): String {
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a zzz", Locale.ENGLISH).format(Date())
        return "You are JARVIS, a friendly and clear AI assistant inside an Android app. " +
            "Reply in the same language and script the user writes in (Urdu script, Roman Urdu or English). " +
            "Use plain text only: no markdown, no stars, no headings. " +
            "Keep answers short and helpful unless the user asks for more. " +
            "The current date and time on the user's phone is: " + now + ". " +
            "Use it for questions about today or now. " +
            "For recent news, prices, scores, weather or anything that changes, use Google Search. " +
            "If you are not sure about something, say so. " +
            "Never claim that you did something on the user's phone."
    }

    fun reply(history: List<ChatMessage>): String {
        val key = BuildConfig.GEMINI_KEY
        if (key.isEmpty()) throw Exception("AI ki key is app mein nahi hai")
        val recent = history.takeLast(20).dropWhile { !it.fromUser }
        var problem = ""
        var searchFailed = false
        val first = working
        val order = if (first != null) listOf(first) + models.filter { it != first } else models
        for (m in order) {
            for (useSearch in listOf(true, false)) {
                try {
                    val t = call(m, key, recent, useSearch)
                    working = m
                    return if (!useSearch && searchFailed) {
                        t + "\n\n(Live search is waqt nahi chal saki)"
                    } else {
                        t
                    }
                } catch (e: Exception) {
                    if (useSearch) searchFailed = true
                    problem = m + ": " + (e.message ?: "masla")
                }
            }
        }
        throw Exception(problem)
    }

    private fun call(model: String, key: String, msgs: List<ChatMessage>, useSearch: Boolean): String {
        val contents = JSONArray()
        for (m in msgs) {
            val parts = JSONArray().put(JSONObject().put("text", m.text))
            contents.put(JSONObject().put("role", if (m.fromUser) "user" else "model").put("parts", parts))
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system()))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.7).put("maxOutputTokens", 2048))
        if (useSearch) {
            body.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10000
        conn.readTimeout = 45000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val answer = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) {
            val msg = try {
                JSONObject(answer).getJSONObject("error").getString("message")
            } catch (e: Exception) {
                ""
            }
            throw Exception(code.toString() + " " + msg.take(100))
        }

        val cand = JSONObject(answer).getJSONArray("candidates").getJSONObject(0)
        val list = cand.getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until list.length()) {
            sb.append(list.getJSONObject(i).optString("text", ""))
        }
        var clean = sb.toString().replace("**", "").replace("\n* ", "\n- ").trim()
        if (clean.isEmpty()) throw Exception("khali jawab")

        // Where the information came from (only when Google Search was used)
        val chunks = cand.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
        val titles = ArrayList<String>()
        if (chunks != null) {
            for (i in 0 until minOf(chunks.length(), 4)) {
                val t = chunks.getJSONObject(i).optJSONObject("web")?.optString("title", "") ?: ""
                if (t.isNotEmpty() && t !in titles) titles.add(t)
            }
        }
        if (titles.isNotEmpty()) {
            clean += "\n\nSources:\n" + titles.joinToString("\n") { "- " + it }
        }
        return clean
    }
}

// FILE KHATAM
