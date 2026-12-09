package com.jarvis.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.AssetManager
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
import java.io.File
import java.io.FileNotFoundException
import java.util.zip.ZipInputStream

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
            loadModel()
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
            .setStyle(Notification.BigTextStyle().bigText(text))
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

    // Copies a folder (and everything inside it) out of the app to the phone's storage.
    private fun copyAssets(am: AssetManager, from: String, to: File) {
        val items = am.list(from) ?: return
        to.mkdirs()
        for (name in items) {
            val src = if (from.isEmpty()) name else from + "/" + name
            val sub = am.list(src)
            if (sub != null && sub.isNotEmpty()) {
                copyAssets(am, src, File(to, name))
            } else {
                try {
                    am.open(src).use { input ->
                        File(to, name).outputStream().use { out -> input.copyTo(out) }
                    }
                } catch (e: FileNotFoundException) {
                    File(to, name).mkdirs()
                }
            }
        }
    }

    private fun unzipAll(dir: File) {
        val zips = dir.walkTopDown().filter { it.isFile && it.name.endsWith(".zip") }.toList()
        for (z in zips) {
            val target = z.parentFile ?: dir
            ZipInputStream(z.inputStream().buffered()).use { zin ->
                var e = zin.nextEntry
                while (e != null) {
                    val out = File(target, e.name)
                    if (out.canonicalPath.startsWith(target.canonicalPath)) {
                        if (e.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { o -> zin.copyTo(o) }
                        }
                    }
                    e = zin.nextEntry
                }
            }
        }
    }

    // The model's main folder is the one that has "am/final.mdl" inside.
    private fun findModelRoot(dir: File): File? {
        if (File(File(dir, "am"), "final.mdl").exists()) return dir
        val kids = dir.listFiles() ?: return null
        for (k in kids) {
            if (k.isDirectory) {
                val r = findModelRoot(k)
                if (r != null) return r
            }
        }
        return null
    }

    // The first start copies the model to the phone's storage. This takes a few seconds.
    private fun loadModel() {
        setStatus("Awaaz ka model copy ho raha hai…")
        Thread {
            var loaded: Model? = null
            var problem = ""
            try {
                val dest = File(filesDir, "jarvis_model_v3")
                var root = findModelRoot(dest)
                if (root == null) {
                    dest.deleteRecursively()
                    dest.mkdirs()
                    val folders = assets.list("")?.filter { it.contains("model", true) } ?: emptyList()
                    for (f in folders) copyAssets(assets, f, File(dest, f))
                    root = findModelRoot(dest)
                    if (root == null) {
                        unzipAll(dest)
                        root = findModelRoot(dest)
                    }
                }
                if (root == null) {
                    val seen = dest.walkTopDown().filter { it != dest }.take(40)
                        .joinToString(", ") { it.relativeTo(dest).path }
                    throw Exception("Model nahi mila. Andar: " + seen.take(300))
                }
                loaded = Model(root.absolutePath)
            } catch (t: Throwable) {
                problem = "Model: " + (t.message ?: t.javaClass.simpleName).take(320)
            }
            val m = loaded
            val p = problem
            ui.post {
                if (m != null) {
                    model = m
                    startListening()
                } else {
                    setStatus(p)
                }
            }
        }.start()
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
        } catch (t: Throwable) {
            setStatus("Mic nahi chal saka: " + (t.message ?: t.javaClass.simpleName).take(80))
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
        setStatus("Sunne mein masla: " + (exception?.message ?: "").take(80))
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
