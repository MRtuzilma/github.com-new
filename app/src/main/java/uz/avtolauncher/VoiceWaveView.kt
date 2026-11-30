package uz.avtolauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * "Madina eshityapti" animatsiyasi: o'rtada yorug' doira va ovozingizga qarab
 * tebranadigan to'lqin ustunlari (balandligi mikrofondagi ovoz kuchiga bog'liq).
 */
class VoiceWaveView(ctx: Context, private val accent: Int) : View(ctx) {

    private val d = resources.displayMetrics.density
    private var level = 0f        // 0..1 — hozirgi ovoz kuchi
    private var shown = 0f        // silliq qiymat
    private var phase = 0f
    private val bars = 9
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase += 0.18f
            shown += (level - shown) * 0.25f
            level *= 0.92f // ovoz to'xtasa — sekin pasayadi
            invalidate()
        }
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
        val base = minOf(width, height) * 0.16f
        // Tashqi nur
        val gr = base * (1.9f + shown * 0.9f + 0.08f * Math.sin(phase * 0.6).toFloat())
        glow.shader = RadialGradient(
            cx, cy, gr,
            intArrayOf(withA(accent, 0x88), withA(accent, 0x30), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, gr, glow)
        // Ichki doira
        val cr = base * (1f + shown * 0.25f)
        core.shader = RadialGradient(
            cx - cr * 0.3f, cy - cr * 0.3f, cr * 1.4f,
            intArrayOf(withA(Color.WHITE, 0x55), withA(accent, 0xEE), withA(accent, 0xAA)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, cr, core)
        // To'lqin ustunlari (doira ichida)
        val bw = cr * 0.12f
        val gap = bw * 0.75f
        val total = bars * bw + (bars - 1) * gap
        var x = cx - total / 2f
        barPaint.color = Color.WHITE
        for (i in 0 until bars) {
            val mid = 1f - Math.abs(i - (bars - 1) / 2f) / (bars / 2f) * 0.55f
            val wob = (0.55f + 0.45f * Math.sin((phase + i * 0.9f).toDouble()).toFloat())
            val h = cr * (0.12f + (0.18f + shown * 1.05f) * mid * wob)
            r.set(x, cy - h / 2f, x + bw, cy + h / 2f)
            c.drawRoundRect(r, bw / 2f, bw / 2f, barPaint)
            x += bw + gap
        }
    }

    private fun withA(c: Int, a: Int) = (c and 0x00FFFFFF) or (a shl 24)
}
