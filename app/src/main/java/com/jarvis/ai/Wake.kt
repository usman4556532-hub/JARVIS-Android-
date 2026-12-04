package com.jarvis.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

// Listens all the time for "Hey Jarvis" (offline, with Vosk) and then opens the JARVIS popup.
class WakeService : Service(), RecognitionListener {

    private var model: Model? = null
    private var speech: SpeechService? = null
    private var paused = false
    private var started = false
    private var lastTrigger = 0L
    private val ui = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val n = buildNotification("JARVIS tayyar ho raha hai…")
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTE_ID, n)
            }
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            tryUnpack(listOf("model-en-us", "model", "vosk-model-en"))
        } else {
            resumeFromSession()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        instance = null
        stopSpeech()
        try {
            model?.close()
        } catch (e: Exception) {
        }
        model = null
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL, "JARVIS sun raha hai", NotificationManager.IMPORTANCE_LOW)
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS sun raha hai")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun setStatus(text: String) {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTE_ID, buildNotification(text))
        } catch (e: Exception) {
        }
    }

    // The model is inside the app. The first start copies it to the phone's storage, which takes a few seconds.
    private fun tryUnpack(names: List<String>) {
        if (names.isEmpty()) {
            setStatus("Awaaz ka model nahi mila")
            return
        }
        StorageService.unpack(
            this, names[0], "jarvis_model",
            { m ->
                ui.post {
                    model = m
                    startListening()
                }
            },
            { _ ->
                ui.post { tryUnpack(names.drop(1)) }
            }
        )
    }

    private fun startListening() {
        val m = model ?: return
        if (paused) return
        stopSpeech()
        try {
            val rec = Recognizer(m, 16000.0f, "[\"hey jarvis\", \"jarvis\", \"[unk]\"]")
            val s = SpeechService(rec, 16000.0f)
            s.startListening(this)
            speech = s
            setStatus("Bolein: Hey Jarvis")
        } catch (e: Exception) {
            setStatus("Mic nahi chal saka")
        }
    }

    private fun stopSpeech() {
        try {
            speech?.stop()
            speech?.shutdown()
        } catch (e: Exception) {
        }
        speech = null
    }

    // The popup uses the microphone, so listening for the wake word stops while it is open.
    fun pauseForSession() {
        paused = true
        stopSpeech()
    }

    fun resumeFromSession() {
        paused = false
        startListening()
    }

    private fun heard(hypothesis: String?) {
        if (hypothesis == null || paused) return
        val text = try {
            val j = JSONObject(hypothesis)
            j.optString("partial", j.optString("text", ""))
        } catch (e: Exception) {
            ""
        }
        val now = System.currentTimeMillis()
        if (text.contains("jarvis") && now - lastTrigger > 4000) {
            lastTrigger = now
            paused = true
            ui.post {
                stopSpeech()
                val svc = JarvisService.instance
                if (svc == null) {
                    setStatus("Pehle JARVIS ko default assistant chunein")
                    resumeFromSession()
                } else {
                    try {
                        svc.showSession(Bundle(), 0)
                    } catch (e: Exception) {
                        resumeFromSession()
                    }
                }
            }
        }
    }

    override fun onPartialResult(hypothesis: String?) {
        heard(hypothesis)
    }

    override fun onResult(hypothesis: String?) {
        heard(hypothesis)
    }

    override fun onFinalResult(hypothesis: String?) {
    }

    override fun onError(exception: Exception?) {
        setStatus("Sunne mein masla")
    }

    override fun onTimeout() {
    }

    companion object {
        var instance: WakeService? = null
        private const val NOTE_ID = 7
        private const val CHANNEL = "wake"
    }
}

// FILE KHATAM
