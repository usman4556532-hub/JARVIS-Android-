package com.jarvis.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class Conversation(val id: Long, var title: String, var updated: Long, val messages: ArrayList<ChatMessage>)

// Keeps all chats on the phone only (nothing is sent anywhere).
class ChatStore(context: Context) {

    private val prefs = context.getSharedPreferences("jarvis_chat", Context.MODE_PRIVATE)
    private val all = ArrayList<Conversation>()

    init {
        load()
    }

    // A new chat is not saved until it has a message.
    fun create(): Conversation {
        val now = System.currentTimeMillis()
        return Conversation(now, "Naya chat", now, ArrayList())
    }

    fun sorted(): List<Conversation> = all.sortedByDescending { it.updated }

    fun newest(): Conversation? = sorted().firstOrNull()

    fun save(c: Conversation) {
        if (c.messages.isEmpty()) return
        val firstUser = c.messages.firstOrNull { it.fromUser }?.text ?: "Chat"
        c.title = firstUser.replace("\n", " ").trim().take(40)
        c.updated = System.currentTimeMillis()
        if (all.none { it.id == c.id }) all.add(c)
        while (all.size > 50) {
            val oldest = all.minByOrNull { it.updated } ?: break
            all.remove(oldest)
        }
        persist()
    }

    fun delete(c: Conversation) {
        all.removeAll { it.id == c.id }
        persist()
    }

    fun dateLabel(ms: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance()
        then.timeInMillis = ms
        val diff = startOfDay(now) - startOfDay(then)
        val days = Math.round(diff / 86400000.0).toInt()
        return when {
            days <= 0 -> "Aaj"
            days == 1 -> "Kal"
            days < 7 -> days.toString() + " din pehle"
            else -> SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(ms)
        }
    }

    private fun startOfDay(c: Calendar): Long {
        val x = c.clone() as Calendar
        x.set(Calendar.HOUR_OF_DAY, 0)
        x.set(Calendar.MINUTE, 0)
        x.set(Calendar.SECOND, 0)
        x.set(Calendar.MILLISECOND, 0)
        return x.timeInMillis
    }

    private fun persist() {
        val arr = JSONArray()
        for (c in all) {
            val msgs = JSONArray()
            for (m in c.messages.takeLast(100)) {
                msgs.put(JSONObject().put("u", m.fromUser).put("t", m.text))
            }
            arr.put(
                JSONObject()
                    .put("id", c.id)
                    .put("title", c.title)
                    .put("updated", c.updated)
                    .put("msgs", msgs)
            )
        }
        prefs.edit().putString("convs", arr.toString()).apply()
    }

    private fun load() {
        try {
            val s = prefs.getString("convs", null)
            if (s != null) {
                val arr = JSONArray(s)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val list = ArrayList<ChatMessage>()
                    val msgs = o.getJSONArray("msgs")
                    for (j in 0 until msgs.length()) {
                        val m = msgs.getJSONObject(j)
                        list.add(ChatMessage(m.getBoolean("u"), m.getString("t")))
                    }
                    all.add(Conversation(o.getLong("id"), o.getString("title"), o.getLong("updated"), list))
                }
            } else {
                migrateOld()
            }
        } catch (e: Exception) {
            all.clear()
        }
    }

    // The old single chat becomes the first saved chat.
    private fun migrateOld() {
        val s = prefs.getString("msgs", null) ?: return
        val arr = JSONArray(s)
        val list = ArrayList<ChatMessage>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(ChatMessage(o.getBoolean("u"), o.getString("t")))
        }
        if (list.isNotEmpty()) {
            val c = create()
            c.messages.addAll(list)
            save(c)
        }
        prefs.edit().remove("msgs").apply()
    }
}

// FILE KHATAM
