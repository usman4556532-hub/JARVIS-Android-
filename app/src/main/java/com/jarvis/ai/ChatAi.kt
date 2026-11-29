package com.jarvis.ai

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ChatMessage(val fromUser: Boolean, val text: String)

// Talks to Gemini for the chat screen. Google Search is used only for questions about fresh information.
// Call reply() from a background thread.
class ChatAi {

    // The small fast model goes first.
    private val models = listOf(
        "gemini-flash-lite-latest",
        "gemini-flash-latest",
        "gemini-2.5-flash-lite",
        "gemini-2.5-flash"
    )
    private var working: String? = null

    private val freshWords = listOf(
        "aaj", "آج", "abhi", "ابھی", "kal ", "کل", "taaza", "tazah", "تازہ", "latest", "news", "khabar", "خبر", "نیوز",
        "price", "qeemat", "قیمت", "rate", "ریٹ", "score", "سکور", "match", "میچ", "weather", "mausam", "موسم",
        "today", "current", "right now", "dollar", "ڈالر", "gold", "sona", "سونا", "petrol", "پیٹرول", "2026"
    )

    private fun needsSearch(text: String): Boolean {
        val t = text.lowercase(Locale.ROOT)
        return freshWords.any { t.contains(it) }
    }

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
        val last = recent.lastOrNull { it.fromUser }?.text ?: ""

        val first = working
        val order = if (first != null) listOf(first) + models.filter { it != first } else models

        var note = ""
        if (needsSearch(last)) {
            try {
                val t = call(order[0], key, recent, true)
                working = order[0]
                return t
            } catch (e: Exception) {
                note = "\n\n(Live search nahi chali: " + (e.message ?: "masla").take(70) + ")"
            }
        }

        var problem = ""
        for (m in order) {
            try {
                val t = call(m, key, recent, false)
                working = m
                return t + note
            } catch (e: Exception) {
                problem = m + ": " + (e.message ?: "masla")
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
        conn.connectTimeout = 8000
        conn.readTimeout = if (useSearch) 40000 else 25000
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
            throw Exception(code.toString() + " " + msg)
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
