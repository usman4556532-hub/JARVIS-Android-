package com.jarvis.ai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

// The chat screen shown when the JARVIS AI icon is tapped.
class ChatScreen(private val activity: Activity) {

    val root = LinearLayout(activity)
    private val list = LinearLayout(activity)
    private val scroll = ScrollView(activity)
    private val input = EditText(activity)
    private val send = TextView(activity)
    private val ai = ChatAi()
    private val history = ArrayList<ChatMessage>()
    private val prefs = activity.getSharedPreferences("jarvis_chat", Context.MODE_PRIVATE)
    private val dp = activity.resources.displayMetrics.density
    private var busy = false
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private val match = ViewGroup.LayoutParams.MATCH_PARENT

    private fun px(v: Int): Int = (v * dp).toInt()

    init {
        build()
        load()
    }

    private fun chipView(label: String): TextView {
        val t = TextView(activity)
        t.text = label
        t.textSize = 13f
        t.setTextColor(SOFT_WHITE)
        t.setPadding(px(14), px(8), px(14), px(8))
        val b = GradientDrawable()
        b.cornerRadius = px(18).toFloat()
        b.setColor(Color.parseColor("#1B1B33"))
        b.setStroke(px(1), Color.parseColor("#34345A"))
        t.background = b
        return t
    }

    private fun build() {
        val top = LinearLayout(activity)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(px(16), px(14), px(16), px(10))

        val title = TextView(activity)
        title.text = "JARVIS AI"
        title.textSize = 18f
        title.setTextColor(SOFT_WHITE)
        top.addView(title, LinearLayout.LayoutParams(0, wrap, 1f))

        val newChat = chipView("Naya")
        newChat.setOnClickListener { clear() }
        val p1 = LinearLayout.LayoutParams(wrap, wrap)
        p1.leftMargin = px(8)
        top.addView(newChat, p1)

        val setup = chipView("Setup")
        setup.setOnClickListener { showSetup() }
        val p2 = LinearLayout.LayoutParams(wrap, wrap)
        p2.leftMargin = px(8)
        top.addView(setup, p2)

        list.orientation = LinearLayout.VERTICAL
        list.setPadding(px(12), px(8), px(12), px(8))
        scroll.addView(list)

        val bar = LinearLayout(activity)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.BOTTOM
        bar.setPadding(px(12), px(8), px(12), px(12))

        input.hint = "Message likhein"
        input.setHintTextColor(Color.parseColor("#8A8FB5"))
        input.setTextColor(SOFT_WHITE)
        input.textSize = 16f
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.maxLines = 4
        input.setPadding(px(16), px(10), px(16), px(10))
        val ib = GradientDrawable()
        ib.cornerRadius = px(22).toFloat()
        ib.setColor(Color.parseColor("#12122A"))
        ib.setStroke(px(1), Color.parseColor("#34345A"))
        input.background = ib
        bar.addView(input, LinearLayout.LayoutParams(0, wrap, 1f))

        send.text = "↑"
        send.textSize = 22f
        send.gravity = Gravity.CENTER
        send.setTextColor(SOFT_WHITE)
        val sendBg = GradientDrawable()
        sendBg.shape = GradientDrawable.OVAL
        sendBg.setColor(VIOLET)
        send.background = sendBg
        send.setOnClickListener { sendMessage() }
        val sp = LinearLayout.LayoutParams(px(44), px(44))
        sp.leftMargin = px(8)
        bar.addView(send, sp)

        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.parseColor("#0A0A18"))
        root.addView(top)
        root.addView(scroll, LinearLayout.LayoutParams(match, 0, 1f))
        root.addView(bar)

        activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    private fun bubble(text: String, fromUser: Boolean): TextView {
        val t = TextView(activity)
        t.text = text
        t.textSize = 16f
        t.setTextColor(SOFT_WHITE)
        t.setTextIsSelectable(true)
        t.textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        t.setPadding(px(14), px(10), px(14), px(10))
        t.maxWidth = (activity.resources.displayMetrics.widthPixels * 0.82f).toInt()
        val b = GradientDrawable()
        b.cornerRadius = px(18).toFloat()
        if (fromUser) {
            b.setColor(Color.parseColor("#2B2B5A"))
        } else {
            b.setColor(Color.parseColor("#12122A"))
            b.setStroke(px(1), Color.parseColor("#1B1B33"))
        }
        t.background = b
        val lp = LinearLayout.LayoutParams(wrap, wrap)
        lp.topMargin = px(6)
        lp.bottomMargin = px(6)
        lp.gravity = if (fromUser) Gravity.END else Gravity.START
        list.addView(t, lp)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        return t
    }

    private fun sendMessage() {
        if (busy) return
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        bubble(text, true)
        history.add(ChatMessage(true, text))
        val wait = bubble("…", false)
        busy = true
        val snapshot = ArrayList(history)
        Thread {
            var answer = ""
            var problem = ""
            try {
                answer = ai.reply(snapshot)
            } catch (e: Exception) {
                problem = e.message ?: "masla"
            }
            activity.runOnUiThread {
                busy = false
                if (answer.isNotEmpty()) {
                    wait.text = answer
                    history.add(ChatMessage(false, answer))
                    save()
                } else {
                    wait.text = "Jawab nahi mila. " + problem
                    if (history.isNotEmpty()) history.removeAt(history.size - 1)
                }
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }.start()
    }

    private fun clear() {
        if (busy) return
        history.clear()
        list.removeAllViews()
        prefs.edit().remove("msgs").apply()
        bubble("Naya chat shuru. Poochiye!", false)
    }

    private fun save() {
        val arr = JSONArray()
        for (m in history.takeLast(60)) {
            arr.put(JSONObject().put("u", m.fromUser).put("t", m.text))
        }
        prefs.edit().putString("msgs", arr.toString()).apply()
    }

    private fun load() {
        val s = prefs.getString("msgs", null)
        if (s != null) {
            try {
                val arr = JSONArray(s)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val m = ChatMessage(o.getBoolean("u"), o.getString("t"))
                    history.add(m)
                    bubble(m.text, m.fromUser)
                }
            } catch (e: Exception) {
                history.clear()
                list.removeAllViews()
            }
        }
        if (history.isEmpty()) bubble("Salam! Main JARVIS hoon. Mujhse kuch bhi poochein.", false)
    }

    private fun showSetup() {
        val items = arrayOf("Mic ki ijazat dein", "Default assistant chunein", "Popup kholo")
        AlertDialog.Builder(activity)
            .setTitle("Setup")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
                    }
                    1 -> {
                        try {
                            activity.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                        } catch (e: Exception) {
                            activity.startActivity(Intent(Settings.ACTION_SETTINGS))
                        }
                    }
                    else -> openPopup()
                }
            }
            .show()
    }

    private fun openPopup() {
        val svc = JarvisService.instance
        if (svc == null) {
            Toast.makeText(activity, "Pehle JARVIS ko default assistant chunein", Toast.LENGTH_LONG).show()
            return
        }
        try {
            svc.showSession(Bundle(), 0)
        } catch (e: Exception) {
            Toast.makeText(activity, "Popup nahi khula", Toast.LENGTH_LONG).show()
        }
    }
}

// FILE KHATAM
