package uz.avtolauncher

import android.graphics.*
import android.graphics.drawable.Drawable

/**
 * Soat kartasidagi tugma va holat tugmachalari foni.
 * style 0 — "Shisha": yarim shaffof, ingichka chegara.
 * style 1 — "Gradient": to'qroq plitka, pastida rangli chiziq; frac >= 0 bo'lsa — to'lish chizig'i (batareya, ovoz).
 */
class CellBg(
    private val pal: LauncherTheme.Palette,
    private val radius: Float,
    private val dp: Float
) : Drawable() {

    var style = 0
        set(v) { field = v; invalidateSelf() }
    var stripe = Color.WHITE
        set(v) { field = v; invalidateSelf() }
    var frac = -1f
        set(v) { field = v; invalidateSelf() }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val path = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        r.set(b)
        if (style == 0) {
            p.style = Paint.Style.FILL
            p.color = LauncherTheme.withAlpha(pal.text, if (pal.isDay) 0x10 else 0x14)
            c.drawRoundRect(r, radius, radius, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = dp
            p.color = LauncherTheme.withAlpha(pal.text, if (pal.isDay) 0x30 else 0x2A)
            r.inset(dp / 2, dp / 2)
            c.drawRoundRect(r, radius, radius, p)
            return
        }
        p.style = Paint.Style.FILL
        p.color = LauncherTheme.withAlpha(pal.text, if (pal.isDay) 0x0E else 0x10)
        c.drawRoundRect(r, radius, radius, p)
        if (frac >= 0f) {
            // To'lish chizig'i: pastda, ichkarida
            val pad = 9 * dp
            val h = 3.5f * dp
            val y = b.bottom - 6 * dp - h
            r.set(b.left + pad, y, b.right - pad, y + h)
            p.color = LauncherTheme.withAlpha(pal.text, 0x22)
            c.drawRoundRect(r, h, h, p)
            r.right = r.left + (r.width() * frac.coerceIn(0f, 1f)).coerceAtLeast(h)
            p.color = stripe
            c.drawRoundRect(r, h, h, p)
        } else {
            // Pastki rangli chiziq (kartochka burchaklari ichida)
            c.save()
            path.reset()
            r.set(b)
            path.addRoundRect(r, radius, radius, Path.Direction.CW)
            c.clipPath(path)
            p.color = stripe
            c.drawRect(b.left.toFloat(), b.bottom - 3 * dp, b.right.toFloat(), b.bottom.toFloat(), p)
            c.restore()
        }
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
