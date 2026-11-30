package com.jarvis.ai

import android.text.Html
import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

class SearchResult(val text: String, val sources: List<String>)

// Free search with no key: Google News, DuckDuckGo web results and Wikipedia.
// The three run at the same time. Call run() from a background thread.
object FreeSearch {

    private const val APP_UA = "JARVIS-AI/1.0 (personal Android assistant)"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 11; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private fun get(url: String, ua: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 7000
        conn.setRequestProperty("User-Agent", ua)
        conn.setRequestProperty("Accept-Language", "en,ur;q=0.8")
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

    private fun plain(html: String): String =
        Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()

    private fun news(query: String): List<String> {
        val q = URLEncoder.encode(query.take(100), "UTF-8")
        val url = if (isUrdu(query)) {
            "https://news.google.com/rss/search?q=" + q + "&hl=ur&gl=PK&ceid=PK:ur"
        } else {
            "https://news.google.com/rss/search?q=" + q + "&hl=en-PK&gl=PK&ceid=PK:en"
        }
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(get(url, APP_UA)))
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

    private fun hostOf(href: String): String {
        return try {
            val m = Regex("uddg=([^&]+)").find(href)
            val real = if (m != null) URLDecoder.decode(m.groupValues[1], "UTF-8") else href
            URL(if (real.startsWith("//")) "https:" + real else real).host.removePrefix("www.")
        } catch (e: Exception) {
            ""
        }
    }

    private fun web(query: String): List<String> {
        val q = URLEncoder.encode(query.take(150), "UTF-8")
        val html = get("https://html.duckduckgo.com/html/?q=" + q, BROWSER_UA)
        val link = Regex("<a[^>]*class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        val snip = Regex("<a[^>]*class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        val links = link.findAll(html).toList()
        val snips = snip.findAll(html).toList()
        val out = ArrayList<String>()
        for (i in links.indices) {
            if (out.size >= 5) break
            val title = plain(links[i].groupValues[2])
            val snippet = if (i < snips.size) plain(snips[i].groupValues[1]) else ""
            val host = hostOf(links[i].groupValues[1])
            if (title.isEmpty()) continue
            var line = title
            if (snippet.isNotEmpty()) line += " - " + snippet.take(220)
            if (host.isNotEmpty()) line += " (" + host + ")"
            out.add(line)
        }
        return out
    }

    private fun wiki(query: String): String? {
        val host = if (isUrdu(query)) "ur" else "en"
        val q = URLEncoder.encode(query.take(100), "UTF-8")
        val url = "https://" + host + ".wikipedia.org/w/api.php?action=query&format=json&generator=search&gsrsearch=" + q +
            "&gsrlimit=1&prop=extracts&exintro=1&explaintext=1&exchars=900"
        val pages = JSONObject(get(url, APP_UA)).optJSONObject("query")?.optJSONObject("pages") ?: return null
        val key = pages.keys().asSequence().firstOrNull() ?: return null
        val page = pages.getJSONObject(key)
        val extract = page.optString("extract", "").trim()
        if (extract.isEmpty()) return null
        return page.optString("title", "") + ": " + extract
    }

    fun run(query: String): SearchResult {
        var newsItems: List<String> = emptyList()
        var wikiText: String? = null
        var webItems: List<String> = emptyList()

        val t1 = Thread {
            try {
                newsItems = news(query)
            } catch (e: Exception) {
            }
        }
        val t2 = Thread {
            try {
                wikiText = wiki(query)
            } catch (e: Exception) {
            }
        }
        val t3 = Thread {
            try {
                webItems = web(query)
            } catch (e: Exception) {
            }
        }
        t1.start()
        t2.start()
        t3.start()
        t1.join(9000)
        t2.join(9000)
        t3.join(9000)

        val n = newsItems
        val w = wikiText
        val ws = webItems
        val sb = StringBuilder()
        val sources = ArrayList<String>()

        if (n.isNotEmpty()) {
            sb.append("Google News headlines (newest first):\n")
            for (i in n) sb.append("- ").append(i).append("\n")
            sources.add("Google News")
        }
        if (ws.isNotEmpty()) {
            sb.append("\nWeb search results (DuckDuckGo):\n")
            for (i in ws) sb.append("- ").append(i).append("\n")
            sources.add("DuckDuckGo")
        }
        if (w != null) {
            sb.append("\nWikipedia:\n").append(w).append("\n")
            sources.add("Wikipedia")
        }
        if (sources.isEmpty()) throw Exception("kuch nahi mila")
        return SearchResult(sb.toString(), sources)
    }
}

// FILE KHATAM
