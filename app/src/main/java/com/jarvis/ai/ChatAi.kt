package com.jarvis.ai

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ChatMessage(val fromUser: Boolean, val text: String)

// Talks to Gemini for the chat screen.
// For questions about fresh information or web search it first runs the free search (Search.kt)
// and gives the results to Gemini. Call reply() from a background thread.
class ChatAi {

    // The small fast model goes first.
    private val models = listOf(
        "gemini-flash-lite-latest",
        "gemini-flash-latest",
        "gemini-2.5-flash-lite",
        "gemini-2.5-flash"
    )
    private var working: String? = null

    private val searchWords = listOf(
        "aaj", "آج", "abhi", "ابھی", "kal ", "کل", "taaza", "tazah", "تازہ", "latest", "news", "khab", "khbr", "samachar",
        "خبر", "نیوز", "price", "qeemat", "قیمت", "rate", "ریٹ", "score", "سکور", "match", "میچ", "weather", "mausam",
        "موسم", "today", "current", "right now", "dollar", "ڈالر", "gold", "sona", "سونا", "petrol", "پیٹرول", "2026",
        "search", "سرچ", "dhoond", "dhund", "ڈھونڈ", "web", "internet", "انٹرنیٹ", "google", "گوگل",
        "review", "reviews", "kahan", "کہاں", "address", "who is", "kaun hai", "kon hai", "کون ہے", "link"
    )

    private val filler = setOf(
        "aaj", "ki", "ka", "ke", "ko", "hai", "hain", "kya", "kaisa", "kaisi", "kaise", "batao", "bataiye", "btao",
        "mujhe", "zara", "abhi", "wala", "wali", "taaza", "tazah", "please", "plz", "mein", "main", "se", "par", "pe",
        "per", "me", "kon", "kaun", "kab", "kitna", "kitni", "kitne", "ho", "raha", "rahi", "rahe", "tha", "thi",
        "search", "karo", "kar", "do", "kijiye", "dhoondo", "dhundo", "web", "internet", "google", "on", "for", "the",
        "آج", "کی", "کا", "کے", "کو", "ہے", "ہیں", "کیا", "بتاؤ", "مجھے", "ذرا", "ابھی", "تازہ", "میں", "سے", "پر",
        "کون", "کب", "کتنا", "کتنی", "کتنے", "رہا", "رہی", "رہے", "سرچ", "کرو", "کر", "دو", "ڈھونڈو", "ویب", "انٹرنیٹ"
    )

    private fun needsSearch(text: String): Boolean {
        val t = text.lowercase(Locale.ROOT)
        return searchWords.any { t.contains(it) }
    }

    // khabar, khaber, khabrein, khabren and similar spellings all mean "news".
    private fun isNewsWord(w: String): Boolean =
        w.startsWith("khab") || w.startsWith("khbr") || w == "news" || w == "headline" || w == "headlines" || w == "samachar"

    private fun searchQuery(text: String): String {
        val cleaned = text.lowercase(Locale.ROOT).replace(Regex("[?!.,؟،]"), " ")
        val urdu = text.any { it in '\u0600'..'\u06FF' }
        val words = cleaned.split(" ")
            .filter { it.isNotEmpty() && it !in filler }
            .map { w ->
                when {
                    w.startsWith("خبر") || w.startsWith("نیوز") -> "خبریں"
                    isNewsWord(w) -> "news"
                    else -> w
                }
            }
            .distinct()
        val q = words.joinToString(" ").trim()
        val onlyNews = q.isEmpty() || q == "news" || q == "خبریں"
        return if (onlyNews) (if (urdu) "پاکستان خبریں" else "Pakistan news") else q
    }

    private fun system(): String {
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a zzz", Locale.ENGLISH).format(Date())
        return "You are JARVIS, a friendly and clear AI assistant inside an Android app. " +
            "Reply in the same language and script the user writes in (Urdu script, Roman Urdu or English). " +
            "Use plain text only: no markdown, no stars, no headings. " +
            "Keep answers short and helpful unless the user asks for more. " +
            "The current date and time on the user's phone is: " + now + ". " +
            "Use it for questions about today or now. " +
            "Sometimes the user's message ends with fresh information fetched from the web by the app " +
            "(news from many websites, web search results and Wikipedia). " +
            "Use it, mention the website names for news, and say clearly when it is not enough. " +
            "Do not say that you searched the web yourself. " +
            "If you are not sure about something, say so. " +
            "Never claim that you did something on the user's phone."
    }

    fun reply(history: List<ChatMessage>): String {
        val key = BuildConfig.GEMINI_KEY
        if (key.isEmpty()) throw Exception("AI ki key is app mein nahi hai")
        val recent = history.takeLast(20).dropWhile { !it.fromUser }
        val last = recent.lastOrNull { it.fromUser }?.text ?: ""

        var msgs: List<ChatMessage> = recent
        var footer = ""
        if (needsSearch(last)) {
            try {
                val r = FreeSearch.run(searchQuery(last))
                val asked = last +
                    "\n\n[Fresh information from the web, fetched just now by the app. " +
                    "Use it to answer. If it does not contain the answer, say you could not find it. " +
                    "Do not invent facts.]\n" + r.text
                msgs = recent.dropLast(1) + ChatMessage(true, asked)
                footer = "\n\nSources: " + r.sources.joinToString(", ") + " (sirf headlines aur chhote khulase)"
            } catch (e: Exception) {
                footer = "\n\n(Search nahi chali: " + (e.message ?: "masla").take(60) + ")"
            }
        }

        val first = working
        val order = if (first != null) listOf(first) + models.filter { it != first } else models
        var problem = ""
        for (m in order) {
            try {
                val t = call(m, key, msgs)
                working = m
                return t + footer
            } catch (e: Exception) {
                problem = m + ": " + (e.message ?: "masla")
            }
        }
        throw Exception(problem)
    }

    private fun call(model: String, key: String, msgs: List<ChatMessage>): String {
        val contents = JSONArray()
        for (m in msgs) {
            val parts = JSONArray().put(JSONObject().put("text", m.text))
            contents.put(JSONObject().put("role", if (m.fromUser) "user" else "model").put("parts", parts))
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system()))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.7).put("maxOutputTokens", 2048))

        val url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 8000
        conn.readTimeout = 30000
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
            throw Exception(code.toString() + " " + msg.take(120))
        }

        val list = JSONObject(answer)
            .getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until list.length()) {
            sb.append(list.getJSONObject(i).optString("text", ""))
        }
        val clean = sb.toString().replace("**", "").replace("\n* ", "\n- ").trim()
        if (clean.isEmpty()) throw Exception("khali jawab")
        return clean
    }
}

// FILE KHATAM
