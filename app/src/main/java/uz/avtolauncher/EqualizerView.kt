package uz.avtolauncher

import android.content.Context
import android.graphics.*
import android.media.audiofx.Visualizer
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.*

/**
 * YouTube oynasi o'rnidagi doira ekvalayzer (video yashiriladi, ovoz davom etadi).
 * Ikki ko'rinish: 0 — "Neon gul" (aylanuvchi doira), 1 — "Spidometr uslubida" (yoy).
 * Imkon bo'lsa haqiqiy ovozga qarab (Visualizer), bo'lmasa silliq animatsiya bilan.
 *
 * Bir tegish — pauza/davom · chapga/o'ngga — keyingi/oldingi qo'shiq ·
 * tepaga/pastga — ko'rinishni almashtirish · ikki barmoq yoki ikki marta tegish — videoga qaytish.
 */
class EqualizerView(ctx: Context) : View(ctx) {

    var onExit: (() -> Unit)? = null
    var onToggle: (() -> Unit)? = null
    var onNext: (() -> Unit)? = null
    var onPrev: (() -> Unit)? = null
    var playing: () -> Boolean = { true }
    var accent: Int = 0xFF8B7BFF.toInt()

    private val prefs = ctx.getSharedPreferences("dash", Context.MODE_PRIVATE)
    private var style = prefs.getInt("eq_style", 0)

    private val n = 36                       // chastota bo'linmalari
    private val level = FloatArray(n)
    private val target = FloatArray(n)
    private var bass = 0f
    private var phase = 0f
    private var spin = 0f
    private var viz: Visualizer? = null
    @Volatile private var fft: ByteArray? = null
    private var realAudio = false
    private val dp = ctx.resources.displayMetrics.density

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val bg = Paint()
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()
    private var hintAlpha = 1f
    private var started = 0L
    private var styleFlash = 0f
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            // Spidometr ko'rinishida pastdagi ⏮ ⏯ ⏭ belgilari ham ishlaydi
            if (style == 1 && e.y > height * 0.82f) {
                when {
                    e.x < width * 0.42f -> onPrev?.invoke()
                    e.x > width * 0.58f -> onNext?.invoke()
                    else -> onToggle?.invoke()
                }
            } else onToggle?.invoke()
            hintAlpha = 1f
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean { onExit?.invoke(); return true }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (abs(vx) > abs(vy) && abs(vx) > 600) {
                if (vx < 0) onNext?.invoke() else onPrev?.invoke()
                hintAlpha = 1f
                return true
            }
            if (abs(vy) > abs(vx) && abs(vy) > 600) {
                style = 1 - style
                prefs.edit().putInt("eq_style", style).apply()
                styleFlash = 1f
                return true
            }
            return false
        }
    })

    init {
        isClickable = true
        isFocusable = true
        for (i in 0 until n) level[i] = 0.05f
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN && ev.pointerCount == 2) {
            onExit?.invoke(); return true
        }
        gd.onTouchEvent(ev)
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        started = System.currentTimeMillis()
        startViz()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopViz()
    }

    /** Umumiy ovoz chiqishining spektri (sessiya 0). Ruxsat yoki qurilma bermasa — animatsiya. */
    private fun startViz() {
        try {
            val v = Visualizer(0)
            v.enabled = false
            v.captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(1024)
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(vis: Visualizer?, w: ByteArray?, rate: Int) {}
                override fun onFftDataCapture(vis: Visualizer?, f: ByteArray?, rate: Int) {
                    if (f != null) fft = f.copyOf()
                }
            }, Visualizer.getMaxCaptureRate() / 2, false, true)
            v.enabled = true
            viz = v
            Diag.log("Ekvalayzer: ovozga ulandi")
        } catch (e: Throwable) {
            viz = null
            Diag.log("Ekvalayzer: ovozga ulanib bo'lmadi (${e.javaClass.simpleName}: ${e.message}) — animatsiya")
        }
    }

    private fun stopViz() {
        try { viz?.enabled = false } catch (_: Throwable) {}
        try { viz?.release() } catch (_: Throwable) {}
        viz = null
        fft = null
    }

    private var silentFrames = 0
    private var rnd = 12345
    private fun rand(): Float { rnd = rnd * 1103515245 + 12345; return ((rnd ushr 8) and 0xFFFF) / 65535f }

    private fun computeTargets() {
        val f = fft
        val play = playing()
        var real = false
        if (f != null && f.size > 8) {
            val bins = f.size / 2
            var sum = 0f
            for (i in 0 until n) {
                val a = (2.0 * (bins / 2.0).pow(i.toDouble() / n)).toInt().coerceIn(1, bins - 1)
                val b = (2.0 * (bins / 2.0).pow((i + 1).toDouble() / n)).toInt().coerceIn(a + 1, bins)
                var m = 0f
                for (k in a until b) m = max(m, hypot(f[2 * k].toFloat(), f[2 * k + 1].toFloat()))
                target[i] = ((20 * log10(m + 1f)) / 40f).coerceIn(0.03f, 1f)
                sum += target[i]
            }
            // Ba'zi qurilmalar faqat nol qaytaradi — unda animatsiyaga o'tamiz
            if (sum > n * 0.06f) { real = true; silentFrames = 0 } else silentFrames++
        }
        realAudio = real
        if (!real && (f == null || silentFrames > 40)) {
            phase += 0.045f
            val beat = (0.5f + 0.5f * sin(phase * 5.2f)).pow(4)
            for (i in 0 until n) {
                val x = i.toFloat() / n
                val v = 0.32f + 0.2f * sin(phase * 2.1f + x * 9f) + 0.15f * sin(phase * 3.7f - x * 15f) +
                        0.25f * beat * (1f - x) + 0.08f * rand()
                target[i] = if (play) v.coerceIn(0.05f, 0.98f) else 0.03f
            }
        } else if (!play) {
            for (i in 0 until n) target[i] = 0.03f
        }
        for (i in 0 until n) {
            level[i] += if (target[i] > level[i]) (target[i] - level[i]) * 0.5f else (target[i] - level[i]) * 0.12f
        }
        val b = (level[0] + level[1] + level[2] + level[3]) / 4f
        bass += (b - bass) * 0.3f
    }

    /** Doira bo'ylab: chap va o'ng yarmi oyna kabi (pastki chastotalar tepada). */
    private fun ringLevel(t: Float): Float {
        val u = abs(((t + 0.5f) % 1f) * 2f - 1f)      // 0 — tepa, 1 — past
        val x = u * (n - 1)
        val i = x.toInt().coerceIn(0, n - 2)
        val fr = x - i
        return level[i] * (1 - fr) + level[i + 1] * fr
    }

    private fun hsv(h: Float, s: Float, v: Float, a: Int = 255): Int =
        Color.HSVToColor(a, floatArrayOf(((h % 360f) + 360f) % 360f, s, v))

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        computeTargets()
        if (style == 0) drawFlower(c, w, h) else drawGauge(c, w, h)

        if (styleFlash > 0.01f) {
            txt.textSize = max(14 * dp, h * 0.06f)
            txt.color = Color.argb((styleFlash * 220).toInt(), 255, 255, 255)
            txt.typeface = Typeface.DEFAULT_BOLD
            c.drawText(if (style == 0) "Neon gul" else "Spidometr", w / 2, h * 0.12f, txt)
            styleFlash *= 0.95f
        }
        if (hintAlpha > 0.01f) {
            hint.textSize = max(10 * dp, h * 0.04f)
            hint.color = Color.argb((hintAlpha * 150).toInt(), 255, 255, 255)
            val s = if (playing()) "Tegish — pauza · ← → qo'shiq · ↑ ↓ ko'rinish · 2 barmoq — video" else "⏸  Tegish — davom ettirish"
            c.drawText(s, w / 2, h - hint.textSize * 0.8f, hint)
            if (System.currentTimeMillis() - started > 5000) hintAlpha *= 0.97f
        }
        if (!playing()) hintAlpha = 1f
        postInvalidateOnAnimation()
    }

    // ---------- 1. Neon gul ----------
    private fun drawFlower(c: Canvas, w: Float, h: Float) {
        val cx = w / 2; val cy = h / 2
        val m = min(w, h)
        bg.shader = RadialGradient(cx, cy, max(w, h) * 0.62f, 0xFF2A1D5C.toInt(), 0xFF0A0815.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, bg)
        if (playing()) spin += 0.12f

        val R = m * 0.25f                // tashqi nurlar boshlanadigan radius
        val maxLen = m * 0.21f
        val spokes = 72
        val sw = (2 * PI * R / spokes * 0.55).toFloat()

        // Ichki ko'k halqa (teskari aylanadi)
        p.strokeWidth = sw * 0.55f
        for (k in 0 until spokes) {
            val t = k / spokes.toFloat()
            val a = Math.toRadians((t * 360f - spin * 1.4f).toDouble())
            val lv = ringLevel((t + 0.13f) % 1f)
            val r0 = R * 0.68f; val r1 = r0 + R * 0.04f + lv * R * 0.26f
            p.color = 0x992EC5FF.toInt()
            c.drawLine(cx + (r0 * sin(a)).toFloat(), cy - (r0 * cos(a)).toFloat(),
                cx + (r1 * sin(a)).toFloat(), cy - (r1 * cos(a)).toFloat(), p)
        }
        // Tashqi neon nurlar (sekin aylanadi) — avval yorug'lik, so'ng o'zi
        for (pass in 0..1) {
            p.strokeWidth = if (pass == 0) sw * 2.4f else sw
            for (k in 0 until spokes) {
                val t = k / spokes.toFloat()
                val a = Math.toRadians((t * 360f + spin).toDouble())
                val lv = ringLevel(t)
                val r0 = R; val r1 = R + 5 * dp + lv * maxLen
                val hue = 255f + 85f * abs(sin(PI * t).toFloat())
                p.color = if (pass == 0) hsv(hue, 0.85f, 1f, 45) else hsv(hue, 0.62f, 1f)
                c.drawLine(cx + (r0 * sin(a)).toFloat(), cy - (r0 * cos(a)).toFloat(),
                    cx + (r1 * sin(a)).toFloat(), cy - (r1 * cos(a)).toFloat(), p)
            }
        }
        // Markaz: zarbga qarab biroz "nafas oladi"
        val cr = R * (0.58f + bass * 0.06f)
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(cx, cy, cr * 1.9f, LauncherTheme.withAlpha(accent, 0x66), 0x00000000, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, cr * 1.9f, p)
        p.shader = RadialGradient(cx, cy, cr, 0xFF3A2B80.toInt(), 0xFF17122F.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, cr, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2 * dp
        p.color = accent
        c.drawCircle(cx, cy, cr, p)
        p.style = Paint.Style.FILL
        drawPlayIcon(c, cx, cy - cr * 0.12f, cr * 0.36f, Color.WHITE)
        txt.typeface = Typeface.DEFAULT
        txt.textSize = cr * 0.24f
        txt.color = 0xFFD4CCFF.toInt()
        c.drawText(clockFmt.format(Date()), cx, cy + cr * 0.55f, txt)
        p.style = Paint.Style.STROKE
    }

    // ---------- 2. Spidometr uslubida ----------
    private fun drawGauge(c: Canvas, w: Float, h: Float) {
        val cx = w / 2; val cy = h * 0.58f
        bg.shader = RadialGradient(cx, cy, max(w, h) * 0.65f, 0xFF1B2147.toInt(), 0xFF080A16.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, bg)
        val R = min(w * 0.3f, h * 0.36f)
        val maxLen = R * 0.5f
        val count = 49
        val sw = (2 * PI * R * (240.0 / 360.0) / count * 0.55).toFloat()
        // Shkala belgilari
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.6f * dp
        p.color = 0xFF6D7499.toInt()
        for (k in 0..12) {
            val a = Math.toRadians((-120.0 + k * 20.0))
            val r0 = R * 0.84f; val r1 = R * 0.92f
            c.drawLine(cx + (r0 * sin(a)).toFloat(), cy - (r0 * cos(a)).toFloat(),
                cx + (r1 * sin(a)).toFloat(), cy - (r1 * cos(a)).toFloat(), p)
        }
        // Rangli ustunlar: chapda past chastota, o'ngda yuqori
        for (pass in 0..1) {
            p.strokeWidth = if (pass == 0) sw * 2.3f else sw
            for (k in 0 until count) {
                val t = k / (count - 1f)
                val a = Math.toRadians((-120.0 + t * 240.0))
                val x = t * (n - 1); val i = x.toInt().coerceIn(0, n - 2); val fr = x - i
                val lv = level[i] * (1 - fr) + level[i + 1] * fr
                val r0 = R; val r1 = R + 4 * dp + lv * maxLen
                val hue = 200f + t * 130f
                p.color = if (pass == 0) hsv(hue, 0.85f, 1f, 40) else hsv(hue, 0.6f, 1f)
                c.drawLine(cx + (r0 * sin(a)).toFloat(), cy - (r0 * cos(a)).toFloat(),
                    cx + (r1 * sin(a)).toFloat(), cy - (r1 * cos(a)).toFloat(), p)
            }
        }
        // Markazda soat va holat
        txt.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        txt.textSize = R * 0.5f
        txt.color = Color.WHITE
        c.drawText(clockFmt.format(Date()), cx, cy + R * 0.12f, txt)
        txt.typeface = Typeface.DEFAULT_BOLD
        txt.textSize = R * 0.12f
        txt.letterSpacing = 0.2f
        txt.color = accent
        c.drawText(if (playing()) "MUSIQA" else "PAUZA", cx, cy + R * 0.34f, txt)
        txt.letterSpacing = 0f
        // Pastda ⏮ ⏯ ⏭
        val iy = h * 0.88f
        val s = max(9 * dp, h * 0.035f)
        p.style = Paint.Style.FILL
        drawPrevIcon(c, w * 0.38f, iy, s, 0xFFC3C9E0.toInt())
        drawPlayIcon(c, w * 0.5f, iy, s * 1.1f, Color.WHITE)
        drawNextIcon(c, w * 0.62f, iy, s, 0xFFC3C9E0.toInt())
        p.style = Paint.Style.STROKE
    }

    /** O'ynayotgan bo'lsa — pauza belgisi, to'xtagan bo'lsa — play. */
    private fun drawPlayIcon(c: Canvas, x: Float, y: Float, s: Float, col: Int) {
        p.style = Paint.Style.FILL
        p.color = col
        if (playing()) {
            c.drawRoundRect(x - s * 0.7f, y - s, x - s * 0.18f, y + s, s * 0.12f, s * 0.12f, p)
            c.drawRoundRect(x + s * 0.18f, y - s, x + s * 0.7f, y + s, s * 0.12f, s * 0.12f, p)
        } else {
            path.reset()
            path.moveTo(x - s * 0.6f, y - s); path.lineTo(x + s * 0.9f, y); path.lineTo(x - s * 0.6f, y + s); path.close()
            c.drawPath(path, p)
        }
    }

    private fun drawNextIcon(c: Canvas, x: Float, y: Float, s: Float, col: Int) {
        p.color = col
        path.reset()
        path.moveTo(x - s * 0.8f, y - s); path.lineTo(x + s * 0.5f, y); path.lineTo(x - s * 0.8f, y + s); path.close()
        c.drawPath(path, p)
        c.drawRect(x + s * 0.55f, y - s, x + s * 0.85f, y + s, p)
    }

    private fun drawPrevIcon(c: Canvas, x: Float, y: Float, s: Float, col: Int) {
        p.color = col
        path.reset()
        path.moveTo(x + s * 0.8f, y - s); path.lineTo(x - s * 0.5f, y); path.lineTo(x + s * 0.8f, y + s); path.close()
        c.drawPath(path, p)
        c.drawRect(x - s * 0.85f, y - s, x - s * 0.55f, y + s, p)
    }
}
