package com.jarvis.ai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

// The chat screen shown when the JARVIS AI icon is tapped.
class ChatScreen(private val activity: Activity) {

    val root = LinearLayout(activity)
    private val list = LinearLayout(activity)
    private val scroll = ScrollView(activity)
    private val chatPane = LinearLayout(activity)
    private val historyList = LinearLayout(activity)
    private val historyScroll = ScrollView(activity)
    private val input = EditText(activity)
    private val send = TextView(activity)
    private val ai = ChatAi()
    private val store = ChatStore(activity)
    private var current: Conversation = store.newest() ?: store.create()
    private val dp = activity.resources.displayMetrics.density
    private var busy = false
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private val match = ViewGroup.LayoutParams.MATCH_PARENT

    private fun px(v: Int): Int = (v * dp).toInt()

    init {
        build()
        renderCurrent()
    }

    private fun chipView(label: String): TextView {
        val t = TextView(activity)
        t.text = label
        t.textSize = 13f
        t.setTextColor(SOFT_WHITE)
        t.setPadding(px(12), px(8), px(12), px(8))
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
        top.setPadding(px(16), px(14), px(12), px(10))

        val title = TextView(activity)
        title.text = "JARVIS AI"
        title.textSize = 18f
        title.setTextColor(SOFT_WHITE)
        top.addView(title, LinearLayout.LayoutParams(0, wrap, 1f))

        fun addChip(label: String, action: () -> Unit) {
            val c = chipView(label)
            c.setOnClickListener { action() }
            val p = LinearLayout.LayoutParams(wrap, wrap)
            p.leftMargin = px(6)
            top.addView(c, p)
        }
        addChip("Chats") { toggleHistory() }
        addChip("Naya") { newChat() }
        addChip("Setup") { showSetup() }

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

        chatPane.orientation = LinearLayout.VERTICAL
        chatPane.addView(scroll, LinearLayout.LayoutParams(match, 0, 1f))
        chatPane.addView(bar)

        historyList.orientation = LinearLayout.VERTICAL
        historyList.setPadding(px(12), px(8), px(12), px(16))
        historyScroll.addView(historyList)
        historyScroll.visibility = View.GONE

        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.parseColor("#0A0A18"))
        root.addView(top)
        root.addView(chatPane, LinearLayout.LayoutParams(match, 0, 1f))
        root.addView(historyScroll, LinearLayout.LayoutParams(match, 0, 1f))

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

    private fun renderCurrent() {
        list.removeAllViews()
        for (m in current.messages) bubble(m.text, m.fromUser)
        if (current.messages.isEmpty()) bubble("Salam! Main JARVIS hoon. Mujhse kuch bhi poochein.", false)
    }

    private fun showChat() {
        historyScroll.visibility = View.GONE
        chatPane.visibility = View.VISIBLE
    }

    private fun toggleHistory() {
        if (historyScroll.visibility == View.VISIBLE) showChat() else showHistory()
    }

    private fun showHistory() {
        historyList.removeAllViews()
        val items = store.sorted()
        if (items.isEmpty()) {
            val t = TextView(activity)
            t.text = "Abhi koi purani chat nahi hai."
            t.textSize = 15f
            t.setTextColor(Color.parseColor("#8A8FB5"))
            t.setPadding(px(8), px(16), px(8), px(8))
            historyList.addView(t)
        }
        for (c in items) {
            val row = LinearLayout(activity)
            row.orientation = LinearLayout.VERTICAL
            row.setPadding(px(16), px(12), px(16), px(12))
            val b = GradientDrawable()
            b.cornerRadius = px(14).toFloat()
            b.setColor(Color.parseColor("#12122A"))
            b.setStroke(px(1), Color.parseColor("#1B1B33"))
            row.background = b

            val title = TextView(activity)
            title.text = c.title
            title.textSize = 16f
            title.setTextColor(SOFT_WHITE)
            title.maxLines = 1
            title.ellipsize = TextUtils.TruncateAt.END
            title.textDirection = View.TEXT_DIRECTION_FIRST_STRONG

            val sub = TextView(activity)
            sub.text = store.dateLabel(c.updated)
            sub.textSize = 12f
            sub.setTextColor(Color.parseColor("#8A8FB5"))

            row.addView(title)
            row.addView(sub)
            row.setOnClickListener { openChat(c) }
            row.setOnLongClickListener {
                confirmDelete(c)
                true
            }
            val lp = LinearLayout.LayoutParams(match, wrap)
            lp.topMargin = px(5)
            lp.bottomMargin = px(5)
            historyList.addView(row, lp)
        }
        chatPane.visibility = View.GONE
        historyScroll.visibility = View.VISIBLE
    }

    private fun openChat(c: Conversation) {
        if (busy) {
            Toast.makeText(activity, "Jawab aane tak ruken", Toast.LENGTH_SHORT).show()
            return
        }
        current = c
        renderCurrent()
        showChat()
    }

    private fun newChat() {
        if (busy) {
            Toast.makeText(activity, "Jawab aane tak ruken", Toast.LENGTH_SHORT).show()
            return
        }
        current = store.create()
        renderCurrent()
        showChat()
    }

    private fun confirmDelete(c: Conversation) {
        AlertDialog.Builder(activity)
            .setTitle("Ye chat mita dein?")
            .setMessage(c.title)
            .setPositiveButton("Haan") { _, _ ->
                store.delete(c)
                if (c.id == current.id) {
                    current = store.create()
                    renderCurrent()
                }
                showHistory()
            }
            .setNegativeButton("Nahi", null)
            .show()
    }

    private fun sendMessage() {
        if (busy) return
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        bubble(text, true)
        current.messages.add(ChatMessage(true, text))
        val wait = bubble("…", false)
        busy = true
        val conv = current
        val snapshot = ArrayList(conv.messages)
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
                    conv.messages.add(ChatMessage(false, answer))
                    store.save(conv)
                } else {
                    wait.text = "Jawab nahi mila. " + problem
                    if (conv.messages.isNotEmpty()) conv.messages.removeAt(conv.messages.size - 1)
                }
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }.start()
    }

    private fun showSetup() {
        val items = arrayOf(
            "Mic ki ijazat dein",
            "Default assistant chunein",
            "Popup kholo",
            "Hey Jarvis chalu karo",
            "Hey Jarvis band karo"
        )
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
                    2 -> openPopup()
                    3 -> startWake()
                    else -> stopWake()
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

    private fun startWake() {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(activity, "Pehle mic ki ijazat dein", Toast.LENGTH_LONG).show()
            activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        if (JarvisService.instance == null) {
            Toast.makeText(activity, "Pehle JARVIS ko default assistant chunein", Toast.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        try {
            activity.startForegroundService(Intent(activity, WakeService::class.java))
            Toast.makeText(
                activity,
                "Hey Jarvis chalu ho raha hai. Pehli baar 10 se 20 second lag sakte hain.",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Toast.makeText(activity, "Hey Jarvis chalu nahi ho saka", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopWake() {
        activity.stopService(Intent(activity, WakeService::class.java))
        Toast.makeText(activity, "Hey Jarvis band ho gaya", Toast.LENGTH_SHORT).show()
    }
}

// FILE KHATAM
