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
import org.vosk.android.StorageService

/**
 * "Madina" — ovozli yordamchi. Faqat mashina Bluetooth'i ulanganda ishlaydi (launcher yoqadi/o'chiradi).
 * Hammasi oflayn: o'zbekcha nutq modeli ilova ichida.
 *
 *  "Madina" → "Labbay." / "Eshityapman." / "Sizni eshityapman." (navbat bilan) → buyruqni 7 soniya kutadi.
 *  "Madina, YouTube'ni kattalashtir" — bir gapda ham bo'ladi.
 */
class VoiceService : Service() {

    companion object {
        private const val CHANNEL = "voice"
        private const val NOTIF_ID = 78
        @Volatile var running = false
            private set
        /** Buyruqlarni launcher bajaradi. */
        var onCommand: ((VoiceCommands.Action) -> Unit)? = null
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
    // Mikrofon o'zimizda o'qiladi — ovoz kuchini animatsiyada ko'rsatish uchun
    @Volatile private var listening = false
    @Volatile private var paused = false
    private var audioThread: Thread? = null
    private var retries = 0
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
        val rec = try {
            Recognizer(m, 16000f).also {
                // Bir nechta taxmin — birinchisi tushunarsiz bo'lsa, keyingisi tekshiriladi
                try { it.setMaxAlternatives(4) } catch (e: Exception) { }
                try { it.setWords(false) } catch (e: Exception) { }
            }
        } catch (e: Exception) {
            Diag.log("Madina: tanish ishga tushmadi: $e")
            stopSelf()
            return
        }
        listening = true
        audioThread = Thread({
            val minBuf = android.media.AudioRecord.getMinBufferSize(
                16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT
            )
            val ar = try {
                android.media.AudioRecord(
                    android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                    android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf * 2, 6400)
                )
            } catch (e: Exception) {
                null
            }
            if (ar == null || ar.state != android.media.AudioRecord.STATE_INITIALIZED) {
                Diag.log("Madina: mikrofon ochilmadi")
                main.post { stopSelf() }
                return@Thread
            }
            // Shovqinni kamaytirish va ovozni tenglashtirish (planshet qo'llasa)
            try {
                if (android.media.audiofx.NoiseSuppressor.isAvailable()) android.media.audiofx.NoiseSuppressor.create(ar.audioSessionId)?.enabled = true
                if (android.media.audiofx.AutomaticGainControl.isAvailable()) android.media.audiofx.AutomaticGainControl.create(ar.audioSessionId)?.enabled = true
                if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) android.media.audiofx.AcousticEchoCanceler.create(ar.audioSessionId)?.enabled = true
            } catch (e: Exception) {
            }
            ar.startRecording()
            Diag.log("Madina: tinglash boshlandi")
            val buf = ShortArray(1600) // 0,1 soniya
            var lastPartial = ""
            while (listening) {
                val n = ar.read(buf, 0, buf.size)
                if (n <= 0) continue
                if (paused) continue
                // Ovoz kuchi (animatsiya uchun)
                var sum = 0.0
                for (k in 0 until n) sum += buf[k].toDouble() * buf[k]
                val rms = Math.sqrt(sum / n)
                val lvl = ((rms - 300) / 4000).toFloat().coerceIn(0f, 1f)
                main.post { wave?.setLevel(lvl) }
                try {
                    if (rec.acceptWaveForm(buf, n)) {
                        val r = rec.result
                        lastPartial = ""
                        main.post { handle(r) }
                    } else {
                        val p = try { JSONObject(rec.partialResult).optString("partial") } catch (e: Exception) { "" }
                        if (p != lastPartial) {
                            lastPartial = p
                            main.post { onPartial(p) }
                        }
                    }
                } catch (e: Exception) {
                }
            }
            try {
                ar.stop()
                ar.release()
            } catch (e: Exception) {
            }
            try { rec.close() } catch (e: Exception) { }
        }, "madina-mic").apply { start() }
    }

    // =================== "Eshityapman" animatsiyasi (shaffof oyna) ===================

    private var overlay: android.widget.FrameLayout? = null
    private var wave: VoiceWaveView? = null
    private var heardText: android.widget.TextView? = null
    private val hideOverlayRun = Runnable { hideOverlay() }

    private fun showOverlay(seconds: Long) {
        main.removeCallbacks(hideOverlayRun)
        main.postDelayed(hideOverlayRun, seconds)
        if (overlay != null) return
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
        val accent = try { LauncherTheme.palette(this).accent } catch (e: Exception) { 0xFF35D0BA.toInt() }
        val root = android.widget.FrameLayout(this)
        root.setBackgroundColor(0x99000000.toInt())
        val wv = VoiceWaveView(this, accent)
        root.addView(wv, android.widget.FrameLayout.LayoutParams(-1, -1))
        val d = resources.displayMetrics.density
        val tv = android.widget.TextView(this).apply {
            text = "Eshityapman…"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 22f
            gravity = android.view.Gravity.CENTER
            setShadowLayer(8 * d, 0f, 0f, 0xFF000000.toInt())
            setPadding((24 * d).toInt(), 0, (24 * d).toInt(), (48 * d).toInt())
        }
        root.addView(tv, android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
        val type = if (Build.VERSION.SDK_INT >= 26) android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") android.view.WindowManager.LayoutParams.TYPE_PHONE
        val lp = android.view.WindowManager.LayoutParams(
            -1, -1, type,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        )
        try {
            root.alpha = 0f
            wm.addView(root, lp)
            root.animate().alpha(1f).setDuration(200).start()
            overlay = root
            wave = wv
            heardText = tv
        } catch (e: Exception) {
            Diag.log("Madina: animatsiya oynasi ochilmadi: $e")
        }
    }

    /** "Madina" deyilishi bilan (gap tugashini kutmasdan) animatsiya chiqadi va musiqa pasayadi. */
    private fun onPartial(p: String) {
        if (System.currentTimeMillis() < sleepUntil) return
        if (overlay == null && VoiceCommands.wake(p) != null) {
            showOverlay(9000)
            duck(true)
        }
        showHeard(p)
    }

    private fun showHeard(p: String) {
        if (p.isNotBlank()) heardText?.text = "«$p»"
    }

    private fun hideOverlay() {
        main.removeCallbacks(hideOverlayRun)
        val o = overlay ?: return
        overlay = null
        wave = null
        heardText = null
        o.animate().alpha(0f).setDuration(220).withEndAction {
            try {
                (getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).removeView(o)
            } catch (e: Exception) {
            }
        }.start()
    }

    // =================== Natijalar ===================

    /** "YouTube'dan qidir" dan keyin qidiruv so'zini kutish (shu vaqtgacha). */
    private var awaitSearchUntil = 0L
    private var sleepUntil = 0L

    /** Bu buyruqlarda Madina o'zi javob beradi — "Xo'p" aytilmaydi. */
    private val TALKING = setOf(
        VoiceCommands.Cmd.WEATHER, VoiceCommands.Cmd.SPEED_SAY, VoiceCommands.Cmd.TRIP_SAY, VoiceCommands.Cmd.OIL_SAY,
        VoiceCommands.Cmd.TIME_SAY, VoiceCommands.Cmd.DATE_SAY, VoiceCommands.Cmd.THANKS, VoiceCommands.Cmd.SLEEP
    )

    /** Natijadagi barcha taxminlar (eng ishonchlisi birinchi). */
    private fun texts(json: String?): List<String> = try {
        val o = JSONObject(json ?: "{}")
        val alts = o.optJSONArray("alternatives")
        if (alts != null) (0 until alts.length()).map { alts.getJSONObject(it).optString("text") }.filter { it.isNotBlank() }
        else listOf(o.optString("text")).filter { it.isNotBlank() }
    } catch (e: Exception) {
        emptyList()
    }

    private fun handle(json: String?) {
        val all = texts(json)
        if (all.isEmpty()) return
        // Qaysi taxminda buyruq yoki chaqiriq bo'lsa — o'shani olamiz
        val text = all.firstOrNull { t -> VoiceCommands.wake(t)?.let { VoiceCommands.parse(it).isNotEmpty() } == true }
            ?: (if (System.currentTimeMillis() < awakeUntil) all.firstOrNull { VoiceCommands.parse(it).isNotEmpty() } else null)
            ?: all.firstOrNull { VoiceCommands.wake(it) != null }
            ?: all[0]
        lastHeard = text
        val now = System.currentTimeMillis()
        if (now < sleepUntil) return // "Madina, jim bo'l" — 10 daqiqa hech narsaga javob bermaydi
        // Qidiruv so'zi kutilayotgan bo'lsa — butun gap qidiruv matni
        if (now < awaitSearchUntil && VoiceCommands.wake(text) == null) {
            awaitSearchUntil = 0
            Diag.log("Madina qidiradi: \"$text\"")
            run(listOf(VoiceCommands.Action(VoiceCommands.Cmd.YT_SEARCH, VoiceCommands.norm(text))))
            return
        }
        val afterWake = VoiceCommands.wake(text)
        when {
            afterWake != null -> {
                val acts = VoiceCommands.parse(afterWake)
                Diag.log("Madina eshitdi: \"$text\" → ${if (acts.isEmpty()) "chaqiriq" else acts.joinToString { it.cmd.label }}")
                if (acts.isNotEmpty()) run(acts)
                else {
                    // Faqat chaqiriq — javob beramiz va buyruqni kutamiz
                    awakeUntil = now + 8000
                    retries = 0
                    showOverlay(8500)
                    duck(true)
                    say(listOf(REPLIES[replyIdx++ % REPLIES.size]), ding = false)
                    main.postDelayed({ if (System.currentTimeMillis() >= awakeUntil) duck(false) }, 8200)
                }
            }
            now < awakeUntil -> {
                val acts = VoiceCommands.parse(text)
                Diag.log("Madina eshitdi: \"$text\" → ${if (acts.isEmpty()) "tushunmadi" else acts.joinToString { it.cmd.label }}")
                if (acts.isNotEmpty()) run(acts)
                else if (retries < 2) {
                    // Tushunmadi — takrorlashni so'raydi va yana tinglaydi
                    retries++
                    awakeUntil = System.currentTimeMillis() + 9000
                    heardText?.text = "Iltimos, takrorlang"
                    showOverlay(9500)
                    say(listOf("Iltimos, takrorlang."), ding = false)
                } else {
                    awakeUntil = 0
                    retries = 0
                    say(listOf("Tushunmadim."), ding = false)
                    duck(false)
                    hideOverlay()
                }
            }
        }
    }

    private fun run(acts: List<VoiceCommands.Action>) {
        awakeUntil = 0
        retries = 0
        duck(false)
        // Bajarilgan buyruqni qisqa ko'rsatib, animatsiyani yopamiz
        heardText?.text = "✓ " + acts.joinToString(" · ") { it.cmd.label }
        main.removeCallbacks(hideOverlayRun)
        main.postDelayed(hideOverlayRun, 1200)
        // Qidiruv so'zi aytilmagan bo'lsa — so'raymiz va keyingi gapni kutamiz
        val search = acts.firstOrNull { it.cmd == VoiceCommands.Cmd.YT_SEARCH }
        if (search != null && search.arg.isNullOrBlank()) {
            awaitSearchUntil = System.currentTimeMillis() + 10_000
            showOverlay(10_500)
            heardText?.text = "Nimani qidiray?"
            duck(true)
            say(listOf("Nimani qidiray?"), ding = false)
            main.postDelayed({ duck(false) }, 10_000)
            return
        }
        if (acts.any { it.cmd == VoiceCommands.Cmd.SLEEP }) {
            sleepUntil = System.currentTimeMillis() + 10 * 60_000L
            say(listOf("Xo'p, o'n daqiqa jim turaman."), ding = false)
            main.postDelayed({ Diag.log("Madina: yana tinglayapti") }, 10 * 60_000L)
            return
        }
        if (acts.none { it.cmd in TALKING }) say(listOf("Xo'p."), ding = false)
        else if (acts.any { it.cmd == VoiceCommands.Cmd.THANKS }) say(listOf("Arzimaydi!"), ding = false)
        main.post {
            val cb = onCommand
            if (cb == null) {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return@post
            }
            // Bir nechta buyruq — ketma-ket, orasida kichik tanaffus (ilovalar ochilishga ulgursin)
            acts.forEachIndexed { k, a -> main.postDelayed({ cb(a) }, k * 900L) }
        }
    }

    /** Javob paytida o'z ovozimizni eshitib qolmaslik uchun tinglash to'xtab turadi. */
    private fun say(list: List<String>, ding: Boolean) {
        paused = true
        ObHavoOvoz.Ovoz.ayt(this, list, ding = ding, pauza = 150L)
        main.postDelayed({ paused = false }, 1300L + 500L * list.size)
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

    override fun onDestroy() {
        running = false
        duck(false)
        listening = false
        hideOverlay()
        @Suppress("DEPRECATION")
        stopForeground(true)
        Diag.log("Madina: tinglash to'xtadi")
        super.onDestroy()
    }
}
