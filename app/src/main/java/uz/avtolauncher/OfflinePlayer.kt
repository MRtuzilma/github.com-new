package uz.avtolauncher

import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.TextUtils
import android.util.LruCache
import android.util.Size
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.VideoView
import java.io.File
import java.util.concurrent.Executors

/**
 * Internetsiz pleyer: planshetdagi "AvtoVideo" papkasidagi video va qo'shiqlarni qo'yadi.
 * YouTube ko'rinishida: tepada video, pastda rasmli keyingi videolar ro'yxati (bosilsa — o'sha qo'yiladi).
 * Videoga tegilganda: ⏮ ⏯ ⏭, vaqt chizig'i, ⛶ to'liq ekran. Ikki marta tegish — 10 s oldinga/orqaga,
 * yuqoriga surish — to'liq ekran, to'liq ekranda pastga surish — kichraytirish, ikki barmoq bilan — ekranni to'ldirish.
 */
class OfflinePlayer(ctx: Context, private val full: Boolean = false) : FrameLayout(ctx) {

    class Item(val uri: Uri, val title: String, val video: Boolean, val id: Long, val durMs: Long)

    private val screen = FrameLayout(ctx)
    private val video = VideoView(ctx)
    private val art = ImageView(ctx)
    private val touch = View(ctx)
    private val ctl = FrameLayout(ctx)
    private val title = TextView(ctx)
    private val btnPlay = ImageButton(ctx)
    private val btnFull = ImageButton(ctx)
    private val timeText = TextView(ctx)
    private val seek = SeekBar(ctx)
    private val seekHint = TextView(ctx)
    private val listBox = LinearLayout(ctx)
    private val listHead = TextView(ctx)
    private val listView = ListView(ctx)
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE)
    private var list: List<Item> = emptyList()
    var idx = 0
        private set
    var active = false
        private set
    /** Kichik pleyer: to'liq ekran oynasi ochiqmi (buyruqlar o'sha oynaga uzatiladi). */
    private var fullOpen = false
    private var filled = false
    private var vw = 0
    private var vh = 0
    val playing: Boolean get() = bgMp?.let { try { it.isPlaying } catch (e: Exception) { false } } ?: fwd()?.playing ?: (active && video.isPlaying)
    /** Hozirgi fayl nomi (fon bildirishnomasi uchun). */
    val currentTitle: String get() = list.getOrNull(idx)?.title ?: "AvtoVideo"

    // ---- Fon rejimi: boshqa ilova ochilganda video ko'rinmaydi, lekin ovoz davom etadi ----
    private var bgMp: android.media.MediaPlayer? = null
    val inBackground: Boolean get() = bgMp != null

    private var bgReady = false
    private var bgFrom = 0
    private var lastPos = 0
    /** Launcher oynasi ko'rinmayapti (boshqa ilova ochiq) — video o'rniga faqat ovoz qo'yiladi. */
    var hidden = false
        private set
    /**
     * Foydalanuvchi pauza bosmaganmi. Fonga o'tishda aynan shunga qaraladi: boshqa ilova ochilganda
     * Android video oynasini launcherga xabar bermasdan oldin yopadi va "o'ynayaptimi" degan savolga "yo'q" deydi.
     */
    var wantPlay = false
        private set

    /** Launcher yopildi (boshqa ilova ochildi): o'sha joydan faqat ovoz bilan davom etadi. */
    fun goBackground() {
        if (full || !active || hidden) return
        hidden = true
        if (fullOpen || !wantPlay) return
        val pos = if (try { video.isPlaying } catch (e: Exception) { false }) position else lastPos
        try { video.pause() } catch (e: Exception) { }
        startBg(pos)
    }

    /** Launcher ko'rinmayotganda boshlanadigan bo'lsa — darrov fon rejimida. */
    fun hideNow() { hidden = true }

    private fun startBg(pos: Int) {
        val item = list.getOrNull(idx) ?: return
        releaseBg()
        val mp = android.media.MediaPlayer()
        try {
            mp.setAudioAttributes(bgAttrs)
            mp.setWakeMode(context, android.os.PowerManager.PARTIAL_WAKE_LOCK)
            mp.setDataSource(context, item.uri)
            mp.setOnPreparedListener { p ->
                if (bgMp !== p) return@setOnPreparedListener
                bgReady = true
                if (pos > 0) p.seekTo(pos)
                if (wantPlay) { takeFocus(); p.start() }
                onState?.invoke()
            }
            mp.setOnCompletionListener { p -> if (bgMp === p) bgStep(1) }
            mp.setOnErrorListener { p, _, _ ->
                if (bgMp === p) handler.postDelayed({ if (bgMp === p) bgStep(1) }, 500)
                true
            }
            bgFrom = pos
            bgReady = false
            bgMp = mp
            mp.prepareAsync()
        } catch (e: Exception) {
            Diag.log("AvtoVideo fon: fayl ochilmadi ($e)")
            bgMp = null
            try { mp.release() } catch (x: Exception) { }
        }
    }

    private val bgAttrs = android.media.AudioAttributes.Builder()
        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()

    // Navigator gapirganda ovoz pasayadi; qo'ng'iroqda pauza bo'lib, keyin davom etadi;
    // boshqa musiqa ilovasi qo'yilsa — to'xtaydi (ikkalasi birga chalinmasin)
    private var focusPaused = false
    private val focusL = android.media.AudioManager.OnAudioFocusChangeListener { c ->
        handler.post {
            val mp = bgMp
            if (mp != null && bgReady) try {
                when (c) {
                    android.media.AudioManager.AUDIOFOCUS_LOSS -> { if (mp.isPlaying) { mp.pause(); wantPlay = false; Diag.log("AvtoVideo fon: boshqa ilova ovoz qo'ydi — pauza"); onState?.invoke() } }
                    android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (mp.isPlaying) { mp.pause(); focusPaused = true; onState?.invoke() }
                    android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> mp.setVolume(0.3f, 0.3f)
                    android.media.AudioManager.AUDIOFOCUS_GAIN -> {
                        mp.setVolume(1f, 1f)
                        if (focusPaused && wantPlay) { mp.start(); onState?.invoke() }
                        focusPaused = false
                    }
                }
            } catch (e: Exception) { }
        }
    }
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
    private var focusReq: Any? = null

    private fun takeFocus() {
        focusPaused = false
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                val r = (focusReq as? android.media.AudioFocusRequest) ?: android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(bgAttrs).setOnAudioFocusChangeListener(focusL).build().also { focusReq = it }
                am.requestAudioFocus(r)
            } else @Suppress("DEPRECATION")
                am.requestAudioFocus(focusL, android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.AUDIOFOCUS_GAIN)
        } catch (e: Exception) { }
    }

    private fun dropFocus() {
        focusPaused = false
        try {
            if (Build.VERSION.SDK_INT >= 26) (focusReq as? android.media.AudioFocusRequest)?.let { am.abandonAudioFocusRequest(it) }
            else @Suppress("DEPRECATION") am.abandonAudioFocus(focusL)
        } catch (e: Exception) { }
    }

    private fun bgStep(d: Int) {
        if (list.isEmpty()) return
        idx = (idx + d + list.size) % list.size
        play()
    }

    private fun releaseBg() {
        val mp = bgMp ?: return
        bgMp = null
        bgReady = false
        try { mp.stop() } catch (e: Exception) { }
        try { mp.release() } catch (e: Exception) { }
    }

    /** Launcherga qaytildi: video o'sha joydan, o'sha holatda davom etadi. */
    fun goForeground() {
        if (!hidden) return
        hidden = false
        val mp = bgMp
        val pos = if (mp == null) lastPos else if (!bgReady) bgFrom else try { mp.currentPosition } catch (e: Exception) { bgFrom }
        releaseBg()
        dropFocus()
        if (active && !fullOpen) play(pos, wantPlay)
    }
    /** Oxirgi ma'lum joy (video oynasi yopilgan bo'lsa ham). */
    val resumePos: Int get() = position.let { if (it > 0) it else lastPos }
    val position: Int get() = try { video.currentPosition } catch (e: Exception) { 0 }
    /** O'ynash holati o'zgarganda (launcher tugmasi belgisi uchun). */
    var onState: (() -> Unit)? = null
    /** To'liq ekran oynasida: kichraytirish so'raldi. */
    var onExitFull: (() -> Unit)? = null
    /** Ikki barmoq bilan bir marta tegish — ekvalayzer. */
    var onTwoFingerTap: (() -> Unit)? = null
    private var twoDownAt = 0L
    private var twoMoved = false
    private var twoX = 0f
    private var twoY = 0f

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val hideCtl = Runnable { ctl.visibility = View.GONE }
    private val tick = object : Runnable {
        override fun run() {
            if (ctl.visibility == View.VISIBLE && active) updateTime()
            if (active && bgMp == null) try {
                if (video.isPlaying) lastPos = video.currentPosition
            } catch (e: Exception) { }
            handler.postDelayed(this, 500)
        }
    }

    // ---- Ro'yxat qatorlari (rasm + nom + davomiylik) ----
    private val thumbs = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 16).toInt().coerceAtLeast(4 * 1024 * 1024)) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val noThumb = HashSet<String>()
    private val pool = Executors.newSingleThreadExecutor()

    private val rows = object : BaseAdapter() {
        override fun getCount() = list.size
        override fun getItem(p: Int): Any = list[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val r = (convert as? Row) ?: Row(context)
            r.bind(p)
            return r
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        isClickable = true

        // ---- Video ekrani ----
        screen.setBackgroundColor(Color.BLACK)
        screen.addView(video, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        art.scaleType = ImageView.ScaleType.FIT_CENTER
        art.visibility = View.GONE
        screen.addView(art, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        screen.addView(touch, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // ---- Boshqaruv qatlami (YouTube kabi) ----
        ctl.setBackgroundColor(0x77000000)
        ctl.visibility = View.GONE
        title.apply {
            setTextColor(Color.WHITE)
            textSize = if (full) 17f else 14f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(6f, 0f, 1f, Color.BLACK)
            setPadding(dp(14), dp(10), dp(if (full) 70 else 14), dp(10))
        }
        ctl.addView(title, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val mid = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val sBtn = if (full) dp(58) else dp(44)
        val bBtn = if (full) dp(74) else dp(56)
        val gap = if (full) dp(44) else dp(22)
        mid.addView(round(R.drawable.ic_prev, sBtn) { prev() }, LinearLayout.LayoutParams(sBtn, sBtn).apply { marginEnd = gap })
        btnPlay.apply {
            setImageResource(R.drawable.ic_pause)
            style(this, bBtn)
            setOnClickListener { toggle(); bump() }
        }
        mid.addView(btnPlay, LinearLayout.LayoutParams(bBtn, bBtn))
        mid.addView(round(R.drawable.ic_next, sBtn) { next() }, LinearLayout.LayoutParams(sBtn, sBtn).apply { marginStart = gap })
        ctl.addView(mid, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val bottom = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(6), dp(if (full) 10 else 4))
        }
        timeText.apply {
            setTextColor(Color.WHITE)
            textSize = if (full) 13f else 11f
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            text = "0:00 / 0:00"
        }
        bottom.addView(timeText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        seek.apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(YT_RED)
            thumbTintList = android.content.res.ColorStateList.valueOf(YT_RED)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x66FFFFFF)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                    if (!user) return
                    val dur = video.duration
                    if (dur > 0) { video.seekTo((dur.toLong() * p / 1000).toInt()); updateTime() }
                }
                override fun onStartTrackingTouch(s: SeekBar) { handler.removeCallbacks(hideCtl) }
                override fun onStopTrackingTouch(s: SeekBar) { bump() }
            })
        }
        bottom.addView(seek, LinearLayout.LayoutParams(0, dp(if (full) 40 else 32), 1f))
        btnFull.apply {
            setImageResource(if (full) R.drawable.ic_fs_exit else R.drawable.ic_fullscreen)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val p = dp(8)
            setPadding(p, p, p, p)
            background = null
            imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            contentDescription = if (full) "Kichraytirish" else "To'liq ekran"
            setOnClickListener { if (full) onExitFull?.invoke() else goFull() }
        }
        val fb = if (full) dp(46) else dp(38)
        bottom.addView(btnFull, LinearLayout.LayoutParams(fb, fb))
        ctl.addView(bottom, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        screen.addView(ctl, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        seekHint.apply {
            setTextColor(Color.WHITE)
            textSize = if (full) 18f else 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(0x99000000.toInt()) }
            visibility = View.GONE
        }
        screen.addView(seekHint, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START))
        addView(screen, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // ---- Keyingi videolar ro'yxati (faqat kichik pleyerda) ----
        listBox.orientation = LinearLayout.VERTICAL
        listBox.setBackgroundColor(LIST_BG)
        listHead.apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), dp(8), dp(12), dp(6))
        }
        listBox.addView(listHead, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        listView.apply {
            divider = null
            dividerHeight = 0
            selector = android.graphics.drawable.ColorDrawable(0x22FFFFFF)
            isVerticalScrollBarEnabled = false
            adapter = rows
            setOnItemClickListener { _, _, pos, _ -> playAt(pos) }
        }
        listBox.addView(listView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        listBox.visibility = View.GONE
        if (!full) addView(listBox, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // ---- Imo-ishoralar ----
        val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (ctl.visibility == View.VISIBLE) { ctl.visibility = View.GONE; handler.removeCallbacks(hideCtl) } else bump()
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val w = screen.width
                when {
                    e.x < w / 3f -> { seekBy(-10_000); hint("⏪ 10 s", Gravity.START) }
                    e.x > w * 2 / 3f -> { seekBy(10_000); hint("10 s ⏩", Gravity.END) }
                    else -> { toggle(); bump() }
                }
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null || Math.abs(vy) < Math.abs(vx) * 1.3f || Math.abs(e2.y - e1.y) < dp(50)) return false
                if (!full && vy < 0) { goFull(); return true }
                if (full && vy > 0) { onExitFull?.invoke(); return true }
                return false
            }
        })
        val sg = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleEnd(det: ScaleGestureDetector) {
                if (!full) return
                if (det.scaleFactor > 1.02f && !filled) setFill(true)
                else if (det.scaleFactor < 0.98f && filled) setFill(false)
            }
        })
        val tl = View.OnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                    twoDownAt = android.os.SystemClock.uptimeMillis(); twoMoved = false
                    twoX = e.getX(1); twoY = e.getY(1)
                }
                MotionEvent.ACTION_MOVE -> if (twoDownAt > 0 && e.pointerCount >= 2 &&
                    Math.hypot((e.getX(1) - twoX).toDouble(), (e.getY(1) - twoY).toDouble()) > dp(30)) twoMoved = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val t = twoDownAt; twoDownAt = 0
                    if (t > 0 && !twoMoved && e.actionMasked == MotionEvent.ACTION_UP &&
                        android.os.SystemClock.uptimeMillis() - t < 600 && onTwoFingerTap != null) {
                        onTwoFingerTap?.invoke()
                        return@OnTouchListener true
                    }
                }
            }
            if (full) sg.onTouchEvent(e)
            if (e.pointerCount < 2) gd.onTouchEvent(e)
            true
        }
        touch.setOnTouchListener(tl)
        ctl.setOnTouchListener(tl)

        video.setOnCompletionListener { next() }
        video.setOnErrorListener { _, _, _ ->
            Diag.log("Internetsiz pleyer: fayl ochilmadi — ${list.getOrNull(idx)?.title}")
            handler.postDelayed({ if (active) next() }, 500)
            true
        }
        video.setOnPreparedListener { mp ->
            mp.isLooping = false
            vw = mp.videoWidth; vh = mp.videoHeight
            applyFill()
            updateTime()
            onState?.invoke()
        }
        visibility = View.GONE
    }

    private fun style(b: ImageButton, size: Int) {
        b.scaleType = ImageView.ScaleType.FIT_CENTER
        val p = (size * 0.24f).toInt()
        b.setPadding(p, p, p, p)
        b.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x66000000) }
    }

    private fun round(res: Int, size: Int, click: () -> Unit) = ImageButton(context).apply {
        setImageResource(res)
        style(this, size)
        setOnClickListener { click(); bump() }
    }

    private fun bump() {
        ctl.visibility = View.VISIBLE
        updateTime()
        handler.removeCallbacks(hideCtl)
        handler.postDelayed(hideCtl, 3500)
    }

    private fun hint(text: String, side: Int) {
        seekHint.text = text
        (seekHint.layoutParams as LayoutParams).apply {
            gravity = Gravity.CENTER_VERTICAL or side
            setMargins(dp(24), 0, dp(24), 0)
        }
        seekHint.requestLayout()
        seekHint.visibility = View.VISIBLE
        seekHint.alpha = 1f
        seekHint.animate().cancel()
        seekHint.animate().alpha(0f).setStartDelay(600).setDuration(300).withEndAction { seekHint.visibility = View.GONE }.start()
    }

    private fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        return if (h > 0) String.format("%d:%02d:%02d", h, (s % 3600) / 60, s % 60)
        else String.format("%d:%02d", s / 60, s % 60)
    }

    private fun updateTime() {
        val dur = try { video.duration } catch (e: Exception) { -1 }
        val pos = position
        if (dur > 0) {
            timeText.text = "${fmt(pos.toLong())} / ${fmt(dur.toLong())}"
            if (!seek.isPressed) seek.progress = (pos.toLong() * 1000 / dur).toInt()
        } else {
            timeText.text = "${fmt(pos.toLong())} / —"
        }
        btnPlay.setImageResource(if (video.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
    }

    // ---- To'liq ekranni to'ldirish (ikki barmoq bilan) ----
    private fun setFill(on: Boolean) {
        filled = on
        applyFill()
        hint(if (on) "Ekranni to'ldirish" else "Asl o'lcham", Gravity.CENTER_HORIZONTAL)
    }

    private fun applyFill() {
        if (!full || !filled || vw <= 0 || vh <= 0 || screen.width == 0) {
            video.scaleX = 1f; video.scaleY = 1f
            return
        }
        val sw = screen.width.toFloat(); val sh = screen.height.toFloat()
        val fit = minOf(sw / vw, sh / vh)
        val cover = maxOf(sw / vw, sh / vh)
        val k = cover / fit
        video.scaleX = k; video.scaleY = k
    }

    // ---- Joylashuv: tepada video, pastda ro'yxat ----
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        post { arrange(w, h) }
    }

    private fun arrange(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val sLp = screen.layoutParams as LayoutParams
        val lLp = listBox.layoutParams as? LayoutParams
        val showList = !full && list.size > 1
        val videoH = w * 9 / 16
        when {
            showList && h - videoH >= dp(120) -> {
                sLp.width = LayoutParams.MATCH_PARENT; sLp.height = videoH; sLp.gravity = Gravity.TOP
                lLp?.apply { width = LayoutParams.MATCH_PARENT; height = LayoutParams.MATCH_PARENT; setMargins(0, videoH, 0, 0); gravity = Gravity.TOP }
                listBox.visibility = View.VISIBLE
            }
            showList && w >= dp(460) -> {
                val vW = (w * 0.62f).toInt()
                sLp.width = vW; sLp.height = LayoutParams.MATCH_PARENT; sLp.gravity = Gravity.START
                lLp?.apply { width = LayoutParams.MATCH_PARENT; height = LayoutParams.MATCH_PARENT; setMargins(vW, 0, 0, 0); gravity = Gravity.TOP }
                listBox.visibility = View.VISIBLE
            }
            else -> {
                sLp.width = LayoutParams.MATCH_PARENT; sLp.height = LayoutParams.MATCH_PARENT
                listBox.visibility = View.GONE
            }
        }
        screen.layoutParams = sLp
        lLp?.let { listBox.layoutParams = it }
        screen.post { applyFill() }
    }

    private fun loadThumb(it: Item): Bitmap? {
        val cr = context.contentResolver
        try {
            if (Build.VERSION.SDK_INT >= 29) return cr.loadThumbnail(it.uri, Size(320, 180), null)
            if (it.video) {
                @Suppress("DEPRECATION")
                MediaStore.Video.Thumbnails.getThumbnail(cr, it.id, MediaStore.Video.Thumbnails.MINI_KIND, null)?.let { b -> return b }
            }
        } catch (e: Throwable) { }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, it.uri)
            if (it.video) return r.getFrameAtTime(2_000_000)
            r.embeddedPicture?.let { p ->
                val o = BitmapFactory.Options().apply { inSampleSize = 2 }
                return BitmapFactory.decodeByteArray(p, 0, p.size, o)
            }
        } catch (e: Throwable) {
        } finally { try { r.release() } catch (e: Throwable) { } }
        return null
    }

    private fun bindThumb(iv: ImageView, it: Item) {
        val key = it.uri.toString()
        iv.tag = key
        val b = thumbs.get(key)
        if (b != null) { iv.setImageBitmap(b); iv.scaleType = ImageView.ScaleType.CENTER_CROP; return }
        iv.scaleType = ImageView.ScaleType.CENTER_INSIDE
        iv.setImageResource(if (it.video) R.drawable.ic_play else R.drawable.ic_music)
        if (key in noThumb) return
        pool.execute {
            val bmp = loadThumb(it)
            handler.post {
                if (bmp == null) noThumb.add(key) else thumbs.put(key, bmp)
                if (iv.tag == key && bmp != null) { iv.setImageBitmap(bmp); iv.scaleType = ImageView.ScaleType.CENTER_CROP }
            }
        }
    }

    private inner class Row(ctx: Context) : LinearLayout(ctx) {
        val thumb = ImageView(ctx)
        val dur = TextView(ctx)
        val now = TextView(ctx)
        val name = TextView(ctx)
        val sub = TextView(ctx)
        init {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            val box = FrameLayout(ctx).apply {
                background = GradientDrawable().apply { cornerRadius = dp(8).toFloat(); setColor(0xFF2A2A2A.toInt()) }
                clipToOutline = true
            }
            thumb.imageTintList = null
            box.addView(thumb, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            dur.apply {
                setTextColor(Color.WHITE)
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(4), dp(1), dp(4), dp(1))
                background = GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setColor(0xCC000000.toInt()) }
            }
            box.addView(dur, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(4), dp(4)) })
            now.apply {
                text = "▶ Hozir"
                setTextColor(Color.WHITE)
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setBackgroundColor(0x99000000.toInt())
            }
            box.addView(now, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            val tw = dp(124)
            addView(box, LinearLayout.LayoutParams(tw, tw * 9 / 16))
            val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            name.apply {
                setTextColor(Color.WHITE)
                textSize = 13f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            sub.apply {
                setTextColor(0xFFAAAAAA.toInt())
                textSize = 11f
                maxLines = 1
            }
            texts.addView(name)
            texts.addView(sub, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
            addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        }
        fun bind(pos: Int) {
            val it = list[pos]
            val cur = pos == idx
            name.text = it.title
            name.typeface = if (cur) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            sub.text = (if (it.video) "Video" else "Qo'shiq") + (if (cur) " · hozir o'ynamoqda" else "")
            sub.setTextColor(if (cur) YT_RED else 0xFFAAAAAA.toInt())
            dur.text = if (it.durMs > 0) fmt(it.durMs) else ""
            dur.visibility = if (it.durMs > 0 && !cur) View.VISIBLE else View.GONE
            now.visibility = if (cur) View.VISIBLE else View.GONE
            setBackgroundColor(if (cur) 0xFF272727.toInt() else Color.TRANSPARENT)
            bindThumb(thumb, it)
        }
    }

    private fun refreshList() {
        listHead.text = "📴 AvtoVideo · keyingi videolar (${list.size} ta)"
        rows.notifyDataSetChanged()
        if (listBox.visibility == View.VISIBLE) listView.post { listView.setSelectionFromTop(idx, 0) }
    }

    // ---- Fayllar ----

    /** "AvtoVideo" papkasidagi video va qo'shiqlar (asosiy xotira, Download, Movies, Music — qayerda bo'lmasin). */
    fun scan(ctx: Context): List<Item> {
        val out = ArrayList<Item>()
        fun q(base: Uri, isVideo: Boolean) {
            val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, "duration")
            val (sel, args) = if (Build.VERSION.SDK_INT >= 29)
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("%AvtoVideo%")
            else
                "${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("%/AvtoVideo/%")
            try {
                ctx.contentResolver.query(base, cols, sel, args, "${MediaStore.MediaColumns.DISPLAY_NAME} ASC")?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val name = c.getString(1) ?: "?"
                        val dur = try { c.getLong(2) } catch (e: Exception) { 0L }
                        out.add(Item(ContentUris.withAppendedId(base, id), name.substringBeforeLast('.'), isVideo, id, dur))
                    }
                }
            } catch (e: Exception) {
                Diag.log("Internetsiz pleyer: fayllar o'qilmadi ($e)")
            }
        }
        q(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
        q(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false)
        // Telefon hali "ro'yxatga olmagan" (yangi tashlangan) fayllar — papkaning o'zidan o'qiladi
        try {
            val have = out.map { it.title.lowercase() }.toHashSet()
            val vExt = setOf("mp4", "mkv", "webm", "3gp", "avi", "mov", "m4v", "ts", "flv")
            val aExt = setOf("mp3", "m4a", "aac", "ogg", "wav", "flac", "opus", "amr")
            rootFolder().listFiles()?.forEach { f ->
                val ext = f.extension.lowercase()
                if (f.isFile && (ext in vExt || ext in aExt) && f.nameWithoutExtension.lowercase() !in have)
                    out.add(Item(Uri.fromFile(f), f.nameWithoutExtension, ext in vExt, -1L, 0L))
            }
        } catch (e: Exception) { }
        if (out.isEmpty()) Diag.log("Internetsiz pleyer: AvtoVideo'da fayl yo'q (papka: ${rootFolder().absolutePath}, bor=${rootFolder().isDirectory})")
        return out.sortedBy { it.title.lowercase() }
    }

    /** Boshlash; fayl bo'lmasa — false. */
    fun start(): Boolean {
        list = scan(context)
        if (list.isEmpty()) return false
        active = true
        visibility = View.VISIBLE
        idx = prefs.getInt("offline_idx", 0).coerceIn(0, list.size - 1)
        handler.removeCallbacks(tick); handler.post(tick)
        post { arrange(width, height) }
        play()
        bump()
        return true
    }

    /** To'liq ekran oynasi uchun: tayyor ro'yxatdan, kerakli joydan boshlash. */
    fun startWith(items: List<Item>, at: Int, posMs: Int, autoPlay: Boolean) {
        list = items
        if (list.isEmpty()) return
        active = true
        visibility = View.VISIBLE
        idx = at.coerceIn(0, list.size - 1)
        handler.removeCallbacks(tick); handler.post(tick)
        play(posMs, autoPlay)
        bump()
    }

    fun stop() {
        if (fullOpen) FullOfflineActivity.Link.current?.closeFull()
        releaseBg()
        dropFocus()
        wantPlay = false
        if (!active) return
        active = false
        try { video.stopPlayback() } catch (e: Exception) { }
        visibility = View.GONE
        handler.removeCallbacks(hideCtl)
        handler.removeCallbacks(tick)
        onState?.invoke()
    }

    private fun play(seekMs: Int = 0, autoPlay: Boolean = true) {
        val it = list.getOrNull(idx) ?: return
        if (!full) prefs.edit().putInt("offline_idx", idx).apply()
        title.text = (if (it.video) "🎬 " else "🎵 ") + it.title
        wantPlay = autoPlay
        lastPos = seekMs
        vw = 0; vh = 0
        art.visibility = if (it.video) View.GONE else View.VISIBLE
        if (!it.video) {
            art.setImageResource(R.drawable.ic_music)
            art.imageTintList = android.content.res.ColorStateList.valueOf(0x88FFFFFF.toInt())
            val key = it.uri.toString()
            thumbs.get(key)?.let { b -> art.imageTintList = null; art.setImageBitmap(b) } ?: pool.execute {
                val b = loadThumb(it)
                if (b != null) handler.post { if (list.getOrNull(idx) === it) { thumbs.put(key, b); art.imageTintList = null; art.setImageBitmap(b) } }
            }
        }
        if (hidden && !full) {
            // Launcher ko'rinmayapti — faqat ovoz
            releaseBg()
            if (autoPlay) startBg(seekMs)
        } else try {
            video.setVideoURI(it.uri)
            if (seekMs > 0) video.seekTo(seekMs)
            if (autoPlay) video.start()
        } catch (e: Exception) { }
        btnPlay.setImageResource(if (autoPlay) R.drawable.ic_pause else R.drawable.ic_play)
        refreshList()
        onState?.invoke()
    }

    private fun playAt(pos: Int) {
        if (pos !in list.indices) return
        idx = pos
        play()
        bump()
    }

    // ---- To'liq ekran (alohida oyna: holat qatori va pastki panel yashiriladi) ----
    private fun goFull() {
        if (full || !active || fullOpen) return
        val act = context as? Activity ?: return
        val pos = position
        val wasPlaying = wantPlay
        try { video.pause() } catch (e: Exception) { }
        FullOfflineActivity.Link.list = list
        FullOfflineActivity.Link.idx = idx
        FullOfflineActivity.Link.pos = pos
        FullOfflineActivity.Link.playing = wasPlaying
        FullOfflineActivity.Link.onExit = { i, p, pl, away ->
            fullOpen = false
            hidden = away // boshqa ilova ochilgan bo'lsa — ovoz fonda davom etadi
            if (active) {
                idx = i.coerceIn(0, (list.size - 1).coerceAtLeast(0))
                play(p, pl)
            }
        }
        fullOpen = true
        act.startActivity(Intent(act, FullOfflineActivity::class.java))
        @Suppress("DEPRECATION")
        act.overridePendingTransition(0, 0)
    }

    /** To'liq ekran ochiq bo'lsa — buyruqlar o'sha pleyerga. */
    private fun fwd(): OfflinePlayer? = if (!full && fullOpen) FullOfflineActivity.Link.current?.player else null

    fun next() {
        if (bgMp != null) { bgStep(1); return }
        fwd()?.let { it.next(); return }
        if (list.isEmpty()) return
        idx = (idx + 1) % list.size
        play()
    }

    fun prev() {
        bgMp?.let { mp ->
            if (try { mp.currentPosition } catch (e: Exception) { 0 } > 3000) { try { mp.seekTo(0) } catch (e: Exception) { }; return }
            bgStep(-1); return
        }
        fwd()?.let { it.prev(); return }
        if (list.isEmpty()) return
        // 3 soniyadan ko'p o'ynagan bo'lsa — shu faylning boshiga, aks holda oldingisiga
        if (video.currentPosition > 3000) { video.seekTo(0); return }
        idx = (idx - 1 + list.size) % list.size
        play()
    }

    fun toggle() {
        bgMp?.let { mp ->
            focusPaused = false
            if (!bgReady) wantPlay = !wantPlay
            else try {
                if (mp.isPlaying) { mp.pause(); wantPlay = false } else { takeFocus(); mp.start(); wantPlay = true }
            } catch (e: Exception) { }
            onState?.invoke(); return
        }
        fwd()?.let { it.toggle(); return }
        if (!active) return
        if (hidden && !full) { wantPlay = true; startBg(lastPos); return }
        wantPlay = !video.isPlaying
        if (video.isPlaying) { lastPos = position; video.pause(); btnPlay.setImageResource(R.drawable.ic_play) }
        else { video.start(); btnPlay.setImageResource(R.drawable.ic_pause) }
        onState?.invoke()
    }

    fun pause() { if (bgMp != null) { if (wantPlay) toggle(); return }; fwd()?.let { it.pause(); return }; if (active && !hidden && video.isPlaying) toggle() }
    fun resume() { if (bgMp != null) { if (!playing) toggle(); return }; fwd()?.let { it.resume(); return }; if (active && !video.isPlaying) toggle() }
    fun seekBy(ms: Int) {
        fwd()?.let { it.seekBy(ms); return }
        if (active) { video.seekTo((video.currentPosition + ms).coerceAtLeast(0)); updateTime() }
    }

    companion object {
        private const val YT_RED = 0xFFFF0033.toInt()
        private const val LIST_BG = 0xFF0F0F0F.toInt()

        /** Asosiy xotiradagi "AvtoVideo" papkasi (fayl menejerida eng boshidagi qatorlarda turadi). */
        @Suppress("DEPRECATION")
        fun rootFolder(): File = File(Environment.getExternalStorageDirectory(), "AvtoVideo")

        /** Papka yaratish uchun ruxsat bormi (Android 11+ da — «Barcha fayllarga ruxsat»). */
        fun canMakeFolder(ctx: Context): Boolean =
            if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
            else ctx.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

        /** "AvtoVideo" papkasini asosiy xotirada ochadi (bor bo'lsa — tegmaydi). Natija: papka bormi. */
        fun ensureFolder(ctx: Context): Boolean {
            val dir = rootFolder()
            if (dir.isDirectory) return true
            if (!canMakeFolder(ctx)) return false
            return try {
                val ok = dir.mkdirs()
                if (ok) {
                    try {
                        File(dir, "Videolarni shu papkaga tashlang.txt").writeText(
                            "Bu papkaga MP4 videolar va MP3 qo'shiqlarni tashlang.\n" +
                                "Internet uzilganda Avto Launcher ularni YouTube o'rniga qo'yadi.\n")
                    } catch (e: Exception) { }
                    Diag.log("AvtoVideo papkasi ochildi: ${dir.absolutePath}")
                }
                ok || dir.isDirectory
            } catch (e: Exception) {
                Diag.log("AvtoVideo papkasi ochilmadi ($e)")
                false
            }
        }
    }
}
