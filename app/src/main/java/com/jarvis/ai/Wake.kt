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
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

// Listens all the time for "Hey Jarvis" (offline, with Vosk) and then opens the JARVIS popup.
// The voice model (about 40 MB) is downloaded once, the first time, and kept on the phone.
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

    private fun download(url: String, out: File) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = true
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw Exception("HTTP " + code)
        }
        val total = conn.contentLength
        var done = 0L
        var shown = 0
        conn.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(65536)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt()
                        if (pct >= shown + 10) {
                            shown = pct
                            ui.post { setStatus("Awaaz ka model download ho raha hai: " + pct + "%") }
                        }
                    }
                }
            }
        }
        conn.disconnect()
    }

    private fun unzip(zip: File, target: File) {
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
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

    private fun loadModel() {
        setStatus("Awaaz ka model dekh raha hoon…")
        Thread {
            var loaded: Model? = null
            var problem = ""
            try {
                val dest = File(filesDir, "jarvis_model_v4")
                var root = findModelRoot(dest)
                if (root == null) {
                    dest.deleteRecursively()
                    dest.mkdirs()
                    val zip = File(cacheDir, "vosk_model.zip")
                    var ok = false
                    var err = ""
                    for (u in MODEL_URLS) {
                        try {
                            download(u, zip)
                            ok = true
                            break
                        } catch (e: Exception) {
                            err = (e.message ?: "masla").take(60)
                        }
                    }
                    if (!ok) throw Exception("Download nahi hua (" + err + "). Wi-Fi check karein.")
                    ui.post { setStatus("Awaaz ka model khola ja raha hai…") }
                    unzip(zip, dest)
                    zip.delete()
                    root = findModelRoot(dest)
                    if (root == null) throw Exception("Model ki files nahi milin")
                }
                loaded = Model(root.absolutePath)
            } catch (t: Throwable) {
                problem = "Model: " + (t.message ?: t.javaClass.simpleName).take(200)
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
            // Only the full phrase "hey jarvis" is allowed (no single "jarvis"), the rest is "[unk]".
            val rec = Recognizer(m, 16000.0f, "[\"hey jarvis\", \"[unk]\"]")
            rec.setWords(true)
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

    // True only when the finished sentence is exactly "hey jarvis", both words are clear
    // (confidence) and the whole phrase is short like a real spoken "hey jarvis".
    private fun isRealWake(hypothesis: String): Boolean {
        try {
            val j = JSONObject(hypothesis)
            val text = j.optString("text", "").trim()
            if (text != "hey jarvis") return false
            val words = j.optJSONArray("result") ?: return false
            if (words.length() != 2) return false
            for (i in 0 until words.length()) {
                val w = words.getJSONObject(i)
                if (w.optDouble("conf", 0.0) < MIN_CONF) return false
            }
            val start = words.getJSONObject(0).optDouble("start", 0.0)
            val end = words.getJSONObject(1).optDouble("end", 0.0)
            val span = end - start
            return span >= MIN_SPAN && span <= MAX_SPAN
        } catch (e: Exception) {
            return false
        }
    }

    private fun heard(hypothesis: String?) {
        if (hypothesis == null || paused) return
        if (!isRealWake(hypothesis)) return
        val now = System.currentTimeMillis()
        if (now - lastTrigger > 5000) {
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

    // Half-heard (partial) words are ignored on purpose, they caused the false popups.
    override fun onPartialResult(hypothesis: String?) {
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
        // Raise MIN_CONF (up to 0.9) if the popup still opens by mistake,
        // lower it (down to 0.4) if "Hey Jarvis" is not being caught.
        private const val MIN_CONF = 0.6
        private const val MIN_SPAN = 0.4
        private const val MAX_SPAN = 2.0
        private val MODEL_URLS = listOf(
            "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip",
            "https://huggingface.co/grimso/vosk-models/resolve/main/vosk-model-small-en-us-0.15.zip"
        )
    }
}

// FILE KHATAM
