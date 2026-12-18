package uz.avtolauncher

import android.content.Context
import android.graphics.*
import android.media.audiofx.Visualizer
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.*

/**
 * YouTube oynasi ustidagi chiroyli ekvalayzer: video yashiriladi, ovoz davom etadi.
 * Imkon bo'lsa haqiqiy ovozga qarab (Visualizer), bo'lmasa silliq animatsiya bilan.
 * Bir tegish — pauza/davom, chapga/o'ngga surish — oldingi/keyingi,
 * ikki barmoq yoki ikki marta tegish — videoga qaytish.
 */
class EqualizerView(ctx: Context) : View(ctx) {

    var onExit: (() -> Unit)? = null
    var onToggle: (() -> Unit)? = null
    var onNext: (() -> Unit)? = null
    var onPrev: (() -> Unit)? = null
    /** Musiqa chalinyaptimi (to'xtaganda ustunlar pastga tushadi). */
    var playing: () -> Boolean = { true }

    private val n = 28
    private val level = FloatArray(n)      // hozirgi balandlik 0..1
    private val target = FloatArray(n)
    private val peak = FloatArray(n)
    private val peakHold = IntArray(n)
    private var phase = 0f
    private var viz: Visualizer? = null
    @Volatile private var fft: ByteArray? = null
    private val dp = ctx.resources.displayMetrics.density

    private val bg = Paint()
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val refl = Paint(Paint.ANTI_ALIAS_FLAG)
    private val peakP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF; textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private var hintAlpha = 1f
    private var started = 0L

    private val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onToggle?.invoke(); hintAlpha = 1f; return true }
        override fun onDoubleTap(e: MotionEvent): Boolean { onExit?.invoke(); return true }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (abs(vx) > abs(vy) && abs(vx) > 600) {
                if (vx < 0) onNext?.invoke() else onPrev?.invoke()
                hintAlpha = 1f
                return true
            }
            return false
        }
    })

    init {
        isClickable = true
        isFocusable = true
        for (i in 0 until n) { level[i] = 0.05f; peak[i] = 0.05f }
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

    /** Haqiqiy ovoz spektri (umumiy chiqish, sessiya 0). Ruxsat yoki qurilma bermasa — animatsiya. */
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
        } catch (e: Throwable) {
            viz = null
            Diag.log("Ekvalayzer: Visualizer yo'q (${e.javaClass.simpleName}) — animatsiya")
        }
    }

    private fun stopViz() {
        try { viz?.enabled = false } catch (_: Throwable) {}
        try { viz?.release() } catch (_: Throwable) {}
        viz = null
        fft = null
    }

    private var silentFrames = 0

    private fun computeTargets() {
        val f = fft
        val play = playing()
        var real = false
        if (f != null && f.size > 8) {
            // Logarifmik chastota bo'linmalari
            val bins = f.size / 2
            var sum = 0f
            for (i in 0 until n) {
                val a = (2.0 * (bins / 2.0).pow(i.toDouble() / n)).toInt().coerceIn(1, bins - 1)
                val b = (2.0 * (bins / 2.0).pow((i + 1).toDouble() / n)).toInt().coerceIn(a + 1, bins)
                var m = 0f
                for (k in a until b) {
                    val re = f[2 * k].toFloat(); val im = f[2 * k + 1].toFloat()
                    m = max(m, hypot(re, im))
                }
                val db = (20 * log10(m + 1f)) / 42f   // ~0..1
                target[i] = db.coerceIn(0.03f, 1f)
                sum += target[i]
            }
            // Ba'zi qurilmalar faqat nol beradi — unda animatsiyaga o'tamiz
            if (sum > n * 0.06f) { real = true; silentFrames = 0 } else silentFrames++
        }
        if (!real && (f == null || silentFrames > 40)) {
            phase += 0.045f
            for (i in 0 until n) {
                val x = i.toFloat() / n
                val beat = (0.5f + 0.5f * sin(phase * 5.2f)).pow(3)
                val v = 0.30f + 0.22f * sin(phase * 2.1f + x * 9f) +
                        0.16f * sin(phase * 3.7f - x * 15f) +
                        0.18f * beat * (1f - x) + 0.10f * Random.next()
                target[i] = if (play) v.coerceIn(0.05f, 0.98f) else 0.03f
            }
        } else if (!play) {
            for (i in 0 until n) target[i] = 0.03f
        }
    }

    private object Random { private var s = 12345; fun next(): Float { s = s * 1103515245 + 12345; return ((s ushr 8) and 0xFFFF) / 65535f } }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        computeTargets()

        // Fon: to'q ko'k-binafsha gradient
        bg.shader = LinearGradient(0f, 0f, 0f, h, 0xFF0B0F1E.toInt(), 0xFF05060C.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, bg)

        val base = h * 0.70f
        val maxH = h * 0.58f
        val gap = w * 0.012f
        val side = w * 0.05f
        val bw = (w - 2 * side - gap * (n - 1)) / n
        val r = min(bw * 0.35f, 6 * dp)

        bar.shader = LinearGradient(0f, base - maxH, 0f, base,
            intArrayOf(0xFFFF3D7F.toInt(), 0xFFB04DFF.toInt(), 0xFF2EC5FF.toInt(), 0xFF26E8A6.toInt()),
            floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
        refl.shader = LinearGradient(0f, base, 0f, base + maxH * 0.35f,
            0x5526E8A6, 0x0026E8A6, Shader.TileMode.CLAMP)
        glow.color = 0x2226C5FF

        // Pastki yorug'lik
        glow.shader = RadialGradient(w / 2, base, w * 0.55f, 0x332EC5FF, 0x002EC5FF, Shader.TileMode.CLAMP)
        c.drawRect(0f, base - maxH, w, base + maxH * 0.4f, glow)

        for (i in 0 until n) {
            // Ko'tarilish tez, tushish sekin
            level[i] += if (target[i] > level[i]) (target[i] - level[i]) * 0.55f else (target[i] - level[i]) * 0.14f
            if (level[i] >= peak[i]) { peak[i] = level[i]; peakHold[i] = 18 }
            else if (peakHold[i] > 0) peakHold[i]-- else peak[i] = max(level[i], peak[i] - 0.012f)

            val x = side + i * (bw + gap)
            val bh = max(level[i] * maxH, 3 * dp)
            rect.set(x, base - bh, x + bw, base)
            c.drawRoundRect(rect, r, r, bar)
            rect.set(x, base + 2 * dp, x + bw, base + 2 * dp + bh * 0.35f)
            c.drawRoundRect(rect, r, r, refl)
            val py = base - peak[i] * maxH - 6 * dp
            rect.set(x, py, x + bw, py + 3 * dp)
            c.drawRoundRect(rect, 2 * dp, 2 * dp, peakP)
        }

        // Yo'riqnoma birinchi soniyalarda, so'ng xira bo'ladi
        if (hintAlpha > 0.01f) {
            hint.textSize = max(11 * dp, h * 0.045f)
            hint.alpha = (hintAlpha * 140).toInt()
            c.drawText(if (playing()) "Tegish — pauza · surish — keyingi · 2 barmoq — video" else "⏸  Tegish — davom ettirish",
                w / 2, h - hint.textSize * 0.9f, hint)
            if (System.currentTimeMillis() - started > 4000) hintAlpha *= 0.97f
        }
        if (!playing()) hintAlpha = 1f
        postInvalidateOnAnimation()
    }
}
