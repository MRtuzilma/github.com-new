package uz.avtolauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * "Madina eshityapti" animatsiyasi:
 *  • o'rtada aylanib turuvchi rang-barang nur halqa (Siri / Alisa uslubida);
 *  • ichida ovozingizga qarab to'lqinlanadigan uch qatlamli silliq to'lqin;
 *  • tepada "MADINA" yozuvi.
 * Hammasi ovoz kuchiga bog'liq: gapirsangiz jonlanadi, jim tursangiz sokin "nafas oladi".
 */
class VoiceWaveView(ctx: Context, private val accent: Int) : View(ctx) {

    private val d = resources.displayMetrics.density
    private var level = 0f
    private var shown = 0f
    private var t = 0f
    private var rot = 0f

    private val ringColors = intArrayOf(accent, 0xFF4FC3F7.toInt(), 0xFF9575CD.toInt(), 0xFFF06292.toInt(), 0xFFFFB74D.toInt(), accent)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ringGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaints = List(3) { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND } }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xDDFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.35f
    }
    private val m = Matrix()
    private val path = Path()

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            t += 0.06f + shown * 0.12f
            rot = (rot + 1.2f + shown * 4f) % 360f
            shown += (level - shown) * 0.22f
            level *= 0.9f
            invalidate()
        }
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // nur (blur) uchun
    }

    fun setLevel(v: Float) {
        if (v > level) level = v.coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) * 0.14f
        val breathe = 1f + 0.03f * Math.sin(t * 0.8).toFloat()
        val rr = r * (breathe + shown * 0.18f)

        // 1) Yumshoq tashqi nur
        val hr = rr * (2.6f + shown * 0.8f)
        halo.shader = RadialGradient(cx, cy, hr, intArrayOf(withA(accent, 0x55), withA(0xFF9575CD.toInt(), 0x22), Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, hr, halo)

        // 2) Shisha ichki doira
        glass.shader = RadialGradient(cx, cy - rr * 0.3f, rr * 1.3f, intArrayOf(0x55FFFFFF, 0x22000000, 0x66000000), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, rr, glass)

        // 3) Aylanuvchi rang-barang halqa (+ nur)
        val sweep = SweepGradient(cx, cy, ringColors, null)
        m.setRotate(rot, cx, cy)
        sweep.setLocalMatrix(m)
        ringGlow.shader = sweep
        ringGlow.strokeWidth = r * 0.22f
        ringGlow.maskFilter = BlurMaskFilter(r * 0.25f, BlurMaskFilter.Blur.NORMAL)
        ringGlow.alpha = (140 + 115 * shown).toInt().coerceAtMost(255)
        c.drawCircle(cx, cy, rr, ringGlow)
        ring.shader = sweep
        ring.strokeWidth = r * 0.07f
        c.drawCircle(cx, cy, rr, ring)

        // 4) Ichki to'lqinlar (ovoz kuchiga qarab)
        val ww = rr * 1.5f
        val colors = intArrayOf(0xFFFFFFFF.toInt(), 0xFF4FC3F7.toInt(), 0xFFF06292.toInt())
        for (k in 0 until 3) {
            val p = wavePaints[k]
            p.strokeWidth = r * (0.06f - k * 0.012f)
            p.shader = LinearGradient(cx - ww / 2, cy, cx + ww / 2, cy,
                intArrayOf(Color.TRANSPARENT, withA(colors[k], if (k == 0) 0xFF else 0xAA), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            path.reset()
            val amp = rr * (0.06f + shown * (0.42f - k * 0.1f))
            val freq = 2.2f + k * 0.7f
            val steps = 48
            for (s in 0..steps) {
                val u = s / steps.toFloat()
                val x = cx - ww / 2 + ww * u
                val env = Math.sin(Math.PI * u).toFloat() // chetlarda so'nadi
                val y = cy + amp * env * Math.sin((u * freq * Math.PI * 2 + t * (1.4f + k * 0.5f) + k)).toFloat()
                if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            c.drawPath(path, p)
        }

        // 5) Yozuv
        title.textSize = r * 0.24f
        c.drawText("MADINA", cx, cy - rr - r * 0.75f, title)
    }

    private fun withA(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)
}
