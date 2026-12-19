package uz.avtolauncher

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Ichidagi tugmalar ishlayveradi, lekin chapga/o'ngga surilsa — onSwipe(+1 / -1) chaqiriladi.
 * (+1 — chapga surildi, keyingi sahifa; -1 — o'ngga surildi, oldingi sahifa.)
 */
class SwipeFrame @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : FrameLayout(ctx, attrs) {

    var onSwipe: ((Int) -> Unit)? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(ev.x - downX); val dy = abs(ev.y - downY)
                if (!dragging && dx > slop * 2 && dx > dy * 1.6f) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return dragging
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; dragging = false; return isClickable || onSwipe != null }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(ev.x - downX); val dy = abs(ev.y - downY)
                if (!dragging && dx > slop * 2 && dx > dy * 1.6f) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_UP -> {
                val dx = ev.x - downX
                if (dragging && abs(dx) > width * 0.12f) onSwipe?.invoke(if (dx < 0) 1 else -1)
                else if (!dragging && abs(dx) < slop && abs(ev.y - downY) < slop) performClick()
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
