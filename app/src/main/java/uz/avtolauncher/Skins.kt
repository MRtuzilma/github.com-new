package uz.avtolauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator

/**
 * Launcher ko'rinishlari (dizayn sahifasidagi raqamlar bilan).
 * 1 va 6 — asosiy (klassik) joylashuv; qolganlari SkinLayout orqali quriladi.
 */
object Skins {
    val ORDER = intArrayOf(1, 2, 5, 6, 10, 11, 22, 25, 28)
    val NAMES = mapOf(
        1 to "1 · Klassik",
        2 to "2 · Katta xarita",
        5 to "5 · Yon menyu",
        6 to "6 · Kunduzgi",
        10 to "10 · Klaster",
        11 to "11 · Tesla uslubi",
        22 to "22 · 3D shisha",
        25 to "25 · Shisha — xarita fonda (tezlikka qarab)",
        28 to "28 · Quyosh botishi"
    )
    /** SkinLayout bilan quriladiganlari. */
    val CUSTOM = setOf(2, 5, 10, 11, 22, 25, 28)
    val GLASS = setOf(22, 25, 28)

    fun next(cur: Int): Int {
        val i = ORDER.indexOf(cur)
        return ORDER[(if (i < 0) 0 else i + 1) % ORDER.size]
    }
}

/**
 * Bolalarini dizayn o'lchamlarida (1280×800) berilgan joylarga qo'yadi va ekranga cho'zadi.
 */
class SkinLayout(ctx: Context) : ViewGroup(ctx) {

    class Slot(val v: View, val r: RectF, val external: Boolean = false)

    private val slots = ArrayList<Slot>()
    /** Bola bo'lmagan (masalan, xarita) ko'rinish uchun joy: (view, chap, tepa, eni, bo'yi) px. */
    var onExternal: ((View, Int, Int, Int, Int) -> Unit)? = null

    /** Ko'rinishni o'ziga olmasdan, faqat joyini hisoblab beradi. */
    fun ext(v: View, x: Float, y: Float, w: Float, h: Float) {
        slots.add(Slot(v, RectF(x, y, x + w, y + h), external = true))
        requestLayout()
    }

    fun add(v: View, x: Float, y: Float, w: Float, h: Float): View {
        (v.parent as? ViewGroup)?.removeView(v)
        addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        slots.add(Slot(v, RectF(x, y, x + w, y + h)))
        return v
    }

    fun rectOf(v: View): RectF? = slots.firstOrNull { it.v === v }?.r?.let { RectF(it) }

    fun setRect(v: View, r: RectF) {
        slots.firstOrNull { it.v === v }?.r?.set(r)
        requestLayout()
    }

    /** Joyni silliq o'zgartirish (masalan, videoni to'liq ekranga). */
    fun animateRect(v: View, to: RectF, ms: Long, end: (() -> Unit)? = null) {
        val s = slots.firstOrNull { it.v === v } ?: return
        val from = RectF(s.r)
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                s.r.set(
                    from.left + (to.left - from.left) * t, from.top + (to.top - from.top) * t,
                    from.right + (to.right - from.right) * t, from.bottom + (to.bottom - from.bottom) * t
                )
                requestLayout()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { end?.invoke() }
            })
            start()
        }
    }

    fun sx() = (width.takeIf { it > 0 } ?: 1280) / 1280f
    fun sy() = (height.takeIf { it > 0 } ?: 800) / 800f

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val h = MeasureSpec.getSize(hs)
        setMeasuredDimension(w, h)
        val sx = w / 1280f
        val sy = h / 800f
        for (s in slots) {
            if (s.external) continue
            val cw = (s.r.width() * sx).toInt().coerceAtLeast(1)
            val ch = (s.r.height() * sy).toInt().coerceAtLeast(1)
            s.v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val sx = (r - l) / 1280f
        val sy = (b - t) / 800f
        for (s in slots) {
            val x = (s.r.left * sx).toInt()
            val y = (s.r.top * sy).toInt()
            if (s.external) {
                onExternal?.invoke(s.v, l + x, t + y, (s.r.width() * sx).toInt(), (s.r.height() * sy).toInt())
                continue
            }
            s.v.layout(x, y, x + s.v.measuredWidth, y + s.v.measuredHeight)
        }
    }
}

/** Shisha karta: yarim shaffof oq, ingichka yorug' chegara. */
class GlassDrawable(
    private val radius: Float,
    private val fill: Int = 0x1FFFFFFF,
    private val stroke: Int = 0x38FFFFFF,
    private val strokeW: Float = 2f
) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun draw(c: Canvas) {
        r.set(bounds)
        if (r.width() < 2f || r.height() < 2f) return
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, fill, Color.argb(Color.alpha(fill) / 2, 255, 255, 255), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, radius, radius, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = strokeW
        p.color = stroke
        r.inset(strokeW / 2, strokeW / 2)
        c.drawRoundRect(r, radius, radius, p)
    }
    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Oddiy to'q, yarim shaffof panel (xarita ustidagi tugmalar uchun). */
class PanelDrawable(private val radius: Float, private val color: Int, private val stroke: Int = 0x22FFFFFF) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    override fun draw(c: Canvas) {
        r.set(bounds)
        p.style = Paint.Style.FILL; p.color = color
        c.drawRoundRect(r, radius, radius, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2f; p.color = stroke
        r.inset(1f, 1f)
        c.drawRoundRect(r, radius, radius, p)
    }
    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Rangli yorug' dog'lar bilan fon (dizayn o'lchamida: x, y, diametr, rang). */
class BlobDrawable(private val base: Int, private val blobs: List<FloatArray>, private val colors: IntArray) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val b = bounds
        c.drawColor(base)
        val sx = b.width() / 1280f
        val sy = b.height() / 800f
        blobs.forEachIndexed { i, f ->
            val cx = (f[0] + f[2] / 2) * sx
            val cy = (f[1] + f[2] / 2) * sy
            val rad = f[2] / 2 * maxOf(sx, sy)
            if (rad < 1f) return@forEachIndexed
            p.shader = RadialGradient(cx, cy, rad, intArrayOf(colors[i], colors[i] and 0x00FFFFFF), floatArrayOf(0f, 0.65f / 0.65f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, rad, p)
        }
        p.shader = null
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
