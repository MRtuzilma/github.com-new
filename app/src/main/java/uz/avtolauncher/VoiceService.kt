package uz.avtolauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

/**
 * "Madina" — ovozli yordamchi. Faqat mashina Bluetooth'i ulanganda ishlaydi (launcher yoqadi/o'chiradi).
 * Hammasi oflayn: o'zbekcha nutq modeli ilova ichida.
 *
 *  "Madina" → "Labbay." / "Eshityapman." / "Sizni eshityapman." (navbat bilan) → buyruqni 7 soniya kutadi.
 *  "Madina, YouTube'ni kattalashtir" — bir gapda ham bo'ladi.
 */
class VoiceService : Service(), RecognitionListener {

    companion object {
        private const val CHANNEL = "voice"
        private const val NOTIF_ID = 78
        @Volatile var running = false
            private set
        /** Buyruqlarni launcher bajaradi. */
        var onCommand: ((VoiceCommands.Cmd) -> Unit)? = null
        @Volatile var lastHeard: String = ""
            private set

        fun start(ctx: Context) {
            if (running) return
            if (ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            try {
                val i = Intent(ctx, VoiceService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) {
                Diag.log("Madina: xizmat ishga tushmadi: $e")
            }
        }

        fun stop(ctx: Context) {
            if (!running) return
            try {
                ctx.stopService(Intent(ctx, VoiceService::class.java))
            } catch (e: Exception) {
            }
        }

        // Model bir marta yuklanadi (ilova yopilguncha xotirada qoladi)
        @Volatile private var model: Model? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var speech: SpeechService? = null
    private var awakeUntil = 0L
    private var replyIdx = 0
    private var focusReq: AudioFocusRequest? = null
    private val am by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    private val REPLIES = listOf("Labbay.", "Eshityapman.", "Sizni eshityapman.")

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Madina — ovozli yordamchi", NotificationManager.IMPORTANCE_MIN))
            }
        }
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        val open = PendingIntent.getActivity(
            this, 11, Intent(this, DashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        )
        val n = b.setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Madina tinglayapti")
            .setContentText("\"Madina\" deb chaqiring")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(NOTIF_ID, n)
        } catch (e: Exception) {
            Diag.log("Madina: mikrofon xizmati ochilmadi: $e")
            stopSelf()
            return
        }
        loadAndListen()
    }

    private fun loadAndListen() {
        val m = model
        if (m != null) {
            listen(m)
            return
        }
        Diag.log("Madina: nutq modeli tayyorlanmoqda…")
        StorageService.unpack(this, "model-uz", "model-uz", { mm ->
            model = mm
            Diag.log("Madina: model tayyor")
            if (running) listen(mm)
        }, { e ->
            Diag.log("Madina: model yuklanmadi: $e")
            stopSelf()
        })
    }

    private fun listen(m: Model) {
        try {
            val rec = Recognizer(m, 16000f)
            speech = SpeechService(rec, 16000f).also { it.startListening(this) }
            Diag.log("Madina: tinglash boshlandi")
        } catch (e: Exception) {
            Diag.log("Madina: mikrofon ochilmadi: $e")
            stopSelf()
        }
    }

    // =================== Natijalar ===================

    override fun onPartialResult(hypothesis: String?) {}

    override fun onResult(hypothesis: String?) = handle(hypothesis)

    override fun onFinalResult(hypothesis: String?) = handle(hypothesis)

    private fun handle(json: String?) {
        val text = try { JSONObject(json ?: "{}").optString("text") } catch (e: Exception) { "" }
        if (text.isBlank()) return
        lastHeard = text
        val now = System.currentTimeMillis()
        val afterWake = VoiceCommands.wake(text)
        when {
            afterWake != null -> {
                val cmd = VoiceCommands.match(afterWake)
                Diag.log("Madina eshitdi: \"$text\" → ${cmd?.label ?: "chaqiriq"}")
                if (cmd != null) run(cmd)
                else {
                    // Faqat chaqiriq — javob beramiz va buyruqni kutamiz
                    awakeUntil = now + 8000
                    duck(true)
                    say(listOf(REPLIES[replyIdx++ % REPLIES.size]), ding = false)
                    main.postDelayed({ if (System.currentTimeMillis() >= awakeUntil) duck(false) }, 8200)
                }
            }
            now < awakeUntil -> {
                val cmd = VoiceCommands.match(text)
                Diag.log("Madina eshitdi: \"$text\" → ${cmd?.label ?: "tushunmadi"}")
                awakeUntil = 0
                if (cmd != null) run(cmd) else {
                    say(listOf("Tushunmadim."), ding = false)
                    duck(false)
                }
            }
        }
    }

    private fun run(cmd: VoiceCommands.Cmd) {
        awakeUntil = 0
        duck(false)
        if (cmd == VoiceCommands.Cmd.SLEEP) {
            say(listOf("Xo'p."), ding = false)
            return
        }
        // Ob-havo o'zi gapiradi — "Xo'p" kerak emas
        if (cmd != VoiceCommands.Cmd.WEATHER) say(listOf("Xo'p."), ding = false)
        main.post {
            val cb = onCommand
            if (cb != null) cb(cmd)
            else startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Javob paytida o'z ovozimizni eshitib qolmaslik uchun tinglash to'xtab turadi. */
    private fun say(list: List<String>, ding: Boolean) {
        speech?.setPause(true)
        ObHavoOvoz.Ovoz.ayt(this, list, ding = ding, pauza = 150L)
        main.postDelayed({ speech?.setPause(false) }, 1400)
    }

    /** Chaqirilganda musiqa ovozi pasayadi — buyruq yaxshi eshitilsin. */
    private fun duck(on: Boolean) {
        try {
            if (on) {
                if (Build.VERSION.SDK_INT >= 26) {
                    val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).build())
                        .build()
                    focusReq = r
                    am.requestAudioFocus(r)
                }
            } else {
                if (Build.VERSION.SDK_INT >= 26) focusReq?.let { am.abandonAudioFocusRequest(it) }
                focusReq = null
            }
        } catch (e: Exception) {
        }
    }

    override fun onError(exception: Exception?) {
        Diag.log("Madina: xato: $exception")
    }

    override fun onTimeout() {}

    override fun onDestroy() {
        running = false
        duck(false)
        try {
            speech?.stop()
            speech?.shutdown()
        } catch (e: Exception) {
        }
        speech = null
        @Suppress("DEPRECATION")
        stopForeground(true)
        Diag.log("Madina: tinglash to'xtadi")
        super.onDestroy()
    }
}
