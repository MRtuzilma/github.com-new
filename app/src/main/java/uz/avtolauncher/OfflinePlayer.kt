package uz.avtolauncher

import android.content.ContentUris
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.VideoView

/**
 * Internetsiz pleyer: planshetdagi "AvtoVideo" papkasidagi video va qo'shiqlarni
 * YouTube oynasi o'rnida ketma-ket qo'yadi. Internet uzilganda avtomatik yoqiladi.
 */
class OfflinePlayer(ctx: Context) : FrameLayout(ctx) {

    class Item(val uri: Uri, val title: String, val video: Boolean)

    private val video = VideoView(ctx)
    private val title = TextView(ctx)
    private val badge = TextView(ctx)
    private val bar = LinearLayout(ctx)
    private val btnPlay = ImageButton(ctx)
    private val handler = Handler(Looper.getMainLooper())
    private val prefs = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE)
    private var list: List<Item> = emptyList()
    private var idx = 0
    var active = false
        private set
    val playing: Boolean get() = active && video.isPlaying
    /** O'ynash holati o'zgarganda (launcher tugmasi belgisi uchun). */
    var onState: (() -> Unit)? = null

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val hideBar = Runnable { bar.visibility = View.GONE }

    init {
        setBackgroundColor(Color.BLACK)
        addView(video, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        title.apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            setShadowLayer(6f, 0f, 1f, Color.BLACK)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        addView(title, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))
        badge.apply {
            text = "📴 Internetsiz — AvtoVideo"
            setTextColor(0xFFFFD54F.toInt())
            textSize = 12f
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(0x99000000.toInt()) }
        }
        addView(badge, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(10), 0, 0, dp(10))
        })
        bar.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        fun btn(res: Int, big: Boolean, click: () -> Unit) = ImageButton(ctx).apply {
            setImageResource(res)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val p = if (big) dp(14) else dp(12)
            setPadding(p, p, p, p)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x88000000.toInt()) }
            setOnClickListener { click(); bump() }
        }
        bar.addView(btn(R.drawable.ic_prev, false) { prev() }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(28) })
        btnPlay.apply {
            setImageResource(R.drawable.ic_pause)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x88000000.toInt()) }
            setOnClickListener { toggle(); bump() }
        }
        bar.addView(btnPlay, LinearLayout.LayoutParams(dp(66), dp(66)))
        bar.addView(btn(R.drawable.ic_next, false) { next() }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginStart = dp(28) })
        addView(bar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        video.setOnCompletionListener { next() }
        video.setOnErrorListener { _, _, _ ->
            Diag.log("Internetsiz pleyer: fayl ochilmadi — ${list.getOrNull(idx)?.title}")
            handler.postDelayed({ if (active) next() }, 500)
            true
        }
        video.setOnPreparedListener { mp -> mp.isLooping = false; onState?.invoke() }
        visibility = View.GONE
    }

    private fun bump() {
        bar.visibility = View.VISIBLE
        handler.removeCallbacks(hideBar)
        handler.postDelayed(hideBar, 3500)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            if (bar.visibility == View.VISIBLE) { bar.visibility = View.GONE; handler.removeCallbacks(hideBar) } else bump()
        }
        return true
    }

    /** "AvtoVideo" papkasidagi video va qo'shiqlar (ichki xotira, Download, Movies, Music — qayerda bo'lmasin). */
    /** Papkadagi fayl nomlari (kichik harfda) — takror qo'shmaslik uchun. */
    fun scanNames(ctx: Context): Set<String> {
        val out = HashSet<String>()
        for (base in listOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)) {
            val (sel, args) = if (Build.VERSION.SDK_INT >= 29)
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("%AvtoVideo%")
            else "${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("%/AvtoVideo/%")
            try {
                ctx.contentResolver.query(base, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), sel, args, null)?.use { c ->
                    while (c.moveToNext()) c.getString(0)?.let { out.add(it.lowercase()) }
                }
            } catch (_: Exception) {}
        }
        return out
    }

    fun scan(ctx: Context): List<Item> {
        val out = ArrayList<Item>()
        fun q(base: Uri, isVideo: Boolean) {
            val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
            val (sel, args) = if (Build.VERSION.SDK_INT >= 29)
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("%AvtoVideo%")
            else
                "${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("%/AvtoVideo/%")
            try {
                ctx.contentResolver.query(base, cols, sel, args, "${MediaStore.MediaColumns.DISPLAY_NAME} ASC")?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val name = c.getString(1) ?: "?"
                        out.add(Item(ContentUris.withAppendedId(base, id), name.substringBeforeLast('.'), isVideo))
                    }
                }
            } catch (e: Exception) {
                Diag.log("Internetsiz pleyer: fayllar o'qilmadi ($e)")
            }
        }
        q(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
        q(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false)
        return out.sortedBy { it.title.lowercase() }
    }

    /** Boshlash; fayl bo'lmasa — false. */
    fun start(): Boolean {
        list = scan(context)
        if (list.isEmpty()) return false
        active = true
        visibility = View.VISIBLE
        idx = prefs.getInt("offline_idx", 0).coerceIn(0, list.size - 1)
        play()
        bump()
        return true
    }

    fun stop() {
        if (!active) return
        active = false
        try { video.stopPlayback() } catch (e: Exception) { }
        visibility = View.GONE
        handler.removeCallbacks(hideBar)
        onState?.invoke()
    }

    private fun play() {
        val it = list.getOrNull(idx) ?: return
        prefs.edit().putInt("offline_idx", idx).apply()
        title.text = (if (it.video) "🎬 " else "🎵 ") + it.title
        try {
            video.setVideoURI(it.uri)
            video.start()
        } catch (e: Exception) { }
        btnPlay.setImageResource(R.drawable.ic_pause)
        onState?.invoke()
    }

    fun next() {
        if (list.isEmpty()) return
        idx = (idx + 1) % list.size
        play()
    }

    fun prev() {
        if (list.isEmpty()) return
        // 3 soniyadan ko'p o'ynagan bo'lsa — shu faylning boshiga, aks holda oldingisiga
        if (video.currentPosition > 3000) { video.seekTo(0); return }
        idx = (idx - 1 + list.size) % list.size
        play()
    }

    fun toggle() {
        if (!active) return
        if (video.isPlaying) { video.pause(); btnPlay.setImageResource(R.drawable.ic_play) }
        else { video.start(); btnPlay.setImageResource(R.drawable.ic_pause) }
        onState?.invoke()
    }

    fun pause() { if (active && video.isPlaying) toggle() }
    fun resume() { if (active && !video.isPlaying) toggle() }
    fun seekBy(ms: Int) { if (active) video.seekTo((video.currentPosition + ms).coerceAtLeast(0)) }
}
