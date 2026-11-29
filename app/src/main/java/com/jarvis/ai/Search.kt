package com.jarvis.ai

import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class SearchResult(val text: String, val sources: List<String>)

// Free search with no key: Google News headlines and Wikipedia.
// Call run() from a background thread.
object FreeSearch {

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "JARVIS-AI/1.0 (personal Android assistant)")
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw Exception("HTTP " + code)
        }
        val s = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        return s
    }

    private fun isUrdu(s: String): Boolean = s.any { it in '\u0600'..'\u06FF' }

    private fun news(query: String): List<String> {
        val q = URLEncoder.encode(query.take(100), "UTF-8")
        val url = if (isUrdu(query)) {
            "https://news.google.com/rss/search?q=" + q + "&hl=ur&gl=PK&ceid=PK:ur"
        } else {
            "https://news.google.com/rss/search?q=" + q + "&hl=en-PK&gl=PK&ceid=PK:en"
        }
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(get(url)))
        val out = ArrayList<String>()
        var inItem = false
        var title = ""
        var date = ""
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && out.size < 6) {
            if (event == XmlPullParser.START_TAG) {
                if (parser.name == "item") {
                    inItem = true
                    title = ""
                    date = ""
                } else if (inItem && parser.name == "title") {
                    title = parser.nextText().trim()
                } else if (inItem && parser.name == "pubDate") {
                    date = parser.nextText().trim()
                }
            } else if (event == XmlPullParser.END_TAG && parser.name == "item") {
                if (title.isNotEmpty()) {
                    out.add(if (date.isNotEmpty()) title + " [" + date.take(22) + "]" else title)
                }
                inItem = false
            }
            event = parser.next()
        }
        return out
    }

    private fun wiki(query: String): String? {
        val host = if (isUrdu(query)) "ur" else "en"
        val q = URLEncoder.encode(query.take(100), "UTF-8")
        val url = "https://" + host + ".wikipedia.org/w/api.php?action=query&format=json&generator=search&gsrsearch=" + q +
            "&gsrlimit=1&prop=extracts&exintro=1&explaintext=1&exchars=900"
        val pages = JSONObject(get(url)).optJSONObject("query")?.optJSONObject("pages") ?: return null
        val key = pages.keys().asSequence().firstOrNull() ?: return null
        val page = pages.getJSONObject(key)
        val extract = page.optString("extract", "").trim()
        if (extract.isEmpty()) return null
        return page.optString("title", "") + ": " + extract
    }

    fun run(query: String): SearchResult {
        val sb = StringBuilder()
        val sources = ArrayList<String>()
        try {
            val items = news(query)
            if (items.isNotEmpty()) {
                sb.append("Google News headlines (newest first):\n")
                for (i in items) {
                    sb.append("- ").append(i).append("\n")
                }
                sources.add("Google News")
            }
        } catch (e: Exception) {
            // news not available this time
        }
        try {
            val w = wiki(query)
            if (w != null) {
                sb.append("\nWikipedia:\n").append(w).append("\n")
                sources.add("Wikipedia")
            }
        } catch (e: Exception) {
            // wikipedia not available this time
        }
        if (sources.isEmpty()) throw Exception("kuch nahi mila")
        return SearchResult(sb.toString(), sources)
    }
}

// FILE KHATAM
