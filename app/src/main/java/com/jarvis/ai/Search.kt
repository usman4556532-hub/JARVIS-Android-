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
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class SearchResult(val text: String, val sources: List<String>)

private class NewsItem(val title: String, val date: String, val desc: String, val publisher: String)

// Free search with no key: many news websites, Google News, DuckDuckGo web results and Wikipedia.
// Everything runs at the same time. Call run() from a background thread.
object FreeSearch {

    private const val APP_UA = "JARVIS-AI/1.0 (personal Android assistant)"
    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 11; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    // If a website changes or closes its feed, it is simply skipped.
    private val feeds = listOf(
        Pair("BBC Urdu", "https://feeds.bbci.co.uk/urdu/rss.xml"),
        Pair("BBC World", "https://feeds.bbci.co.uk/news/world/rss.xml"),
        Pair("Dawn", "https://www.dawn.com/feeds/home"),
        Pair("Express Tribune", "https://tribune.com.pk/feed/home"),
        Pair("The News", "https://www.thenews.com.pk/rss/1/1"),
        Pair("ARY News", "https://arynews.tv/feed/"),
        Pair("Al Jazeera", "https://www.aljazeera.com/xml/rss/all.xml"),
        Pair("DW", "https://rss.dw.com/xml/rss-en-all"),
        Pair("Times of India", "https://timesofindia.indiatimes.com/rssfeedstopstories.cms"),
        Pair("The Hindu", "https://www.thehindu.com/news/national/feeder/default.rss"),
        Pair("NDTV", "https://feeds.feedburner.com/ndtvnews-top-stories"),
        Pair("Hindustan Times", "https://www.hindustantimes.com/feeds/rss/india-news/rssfeed.xml")
    )

    private val generic = setOf(
        "pakistan", "news", "khabar", "khabrein", "headlines", "headline", "latest",
        "خبر", "خبریں", "نیوز", "پاکستان"
    )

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

    private fun parseFeed(xml: String, limit: Int): List<NewsItem> {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val out = ArrayList<NewsItem>()
        var inItem = false
        var title = ""
        var date = ""
        var desc = ""
        var pub = ""
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT && out.size < limit) {
            if (event == XmlPullParser.START_TAG) {
                val n = parser.name
                if (n == "item" || n == "entry") {
                    inItem = true
                    title = ""
                    date = ""
                    desc = ""
                    pub = ""
                } else if (inItem) {
                    when (n) {
                        "title" -> title = parser.nextText().trim()
                        "pubDate", "published", "updated" -> {
                            val v = parser.nextText().trim()
                            if (date.isEmpty()) date = v
                        }
                        "description", "summary" -> desc = parser.nextText()
                        "source" -> pub = parser.nextText().trim()
                    }
                }
            } else if (event == XmlPullParser.END_TAG && (parser.name == "item" || parser.name == "entry")) {
                if (title.isNotEmpty()) out.add(NewsItem(plain(title), date.take(16), plain(desc).take(160), pub))
                inItem = false
            }
            event = parser.next()
        }
        return out
    }

    private fun news(query: String): List<NewsItem> {
        val q = URLEncoder.encode(query.take(100), "UTF-8")
        val url = if (isUrdu(query)) {
            "https://news.google.com/rss/search?q=" + q + "&hl=ur&gl=PK&ceid=PK:ur"
        } else {
            "https://news.google.com/rss/search?q=" + q + "&hl=en-PK&gl=PK&ceid=PK:en"
        }
        return parseFeed(get(url, APP_UA), 6)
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

    private fun keywords(query: String): List<String> =
        query.lowercase().split(" ").map { it.trim() }.filter { it.length >= 3 && it !in generic }

    private fun task(block: () -> Unit): Callable<Unit> = Callable {
        try {
            block()
        } catch (e: Exception) {
        }
        Unit
    }

    fun run(query: String): SearchResult {
        val feedItems = ConcurrentHashMap<String, List<NewsItem>>()
        val newsRef = AtomicReference<List<NewsItem>>(emptyList())
        val wikiRef = AtomicReference<String?>(null)
        val webRef = AtomicReference<List<String>>(emptyList())

        val tasks = ArrayList<Callable<Unit>>()
        for (f in feeds) {
            tasks.add(task { feedItems[f.first] = parseFeed(get(f.second, APP_UA), 8) })
        }
        tasks.add(task { newsRef.set(news(query)) })
        tasks.add(task { wikiRef.set(wiki(query)) })
        tasks.add(task { webRef.set(web(query)) })

        val pool = Executors.newFixedThreadPool(16)
        try {
            pool.invokeAll(tasks, 9, TimeUnit.SECONDS)
        } finally {
            pool.shutdown()
        }

        val kw = keywords(query)
        val sb = StringBuilder()
        val sources = ArrayList<String>()

        val sites = StringBuilder()
        for (f in feeds) {
            val items = feedItems[f.first] ?: continue
            val picked = if (kw.isEmpty()) {
                items.take(3)
            } else {
                items.filter { n ->
                    val t = (n.title + " " + n.desc).lowercase()
                    kw.any { k -> t.contains(k) }
                }.take(3)
            }
            if (picked.isEmpty()) continue
            for (p in picked) {
                sites.append("- [").append(f.first).append("] ").append(p.title)
                if (p.date.isNotEmpty()) sites.append(" (").append(p.date).append(")")
                sites.append("\n")
            }
            sources.add(f.first)
        }
        if (sites.isNotEmpty()) {
            sb.append("News from many websites:\n").append(sites)
        }

        val n = newsRef.get()
        if (n.isNotEmpty()) {
            sb.append("\nGoogle News headlines (newest first):\n")
            for (i in n) {
                sb.append("- ").append(i.title)
                if (i.publisher.isNotEmpty()) sb.append(" (").append(i.publisher).append(")")
                if (i.date.isNotEmpty()) sb.append(" [").append(i.date).append("]")
                sb.append("\n")
            }
            sources.add("Google News")
        }

        val ws = webRef.get()
        if (ws.isNotEmpty()) {
            sb.append("\nWeb search results (DuckDuckGo):\n")
            for (i in ws) sb.append("- ").append(i).append("\n")
            sources.add("DuckDuckGo")
        }

        val w = wikiRef.get()
        if (w != null) {
            sb.append("\nWikipedia:\n").append(w).append("\n")
            sources.add("Wikipedia")
        }

        if (sources.isEmpty()) throw Exception("kuch nahi mila")
        return SearchResult(sb.toString(), sources)
    }
}

// FILE KHATAM
