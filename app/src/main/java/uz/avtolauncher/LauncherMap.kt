package uz.avtolauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import java.io.File

/**
 * Launcher ichidagi yengil xarita (Navigator o'rniga ekranning 1/3 qismida).
 * Ko'rilgan joylar xotirada saqlanadi — internet bo'lmasa ham o'sha joylar ko'rinadi.
 */
class LauncherMap(ctx: Context) : FrameLayout(ctx) {

    private val map: MapView
    private val mask = CornerMaskView(ctx)
    private val centerBtn: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val me = MeOverlay()
    private var following = true
    private var dark: Boolean? = null
    private var lastZoom = 0.0
    private var started = false

    private val backToFollow = Runnable { follow(true) }

    init {
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = ctx.packageName
        val base = File(ctx.filesDir, "osmdroid")
        cfg.osmdroidBasePath = base
        cfg.osmdroidTileCache = File(base, "tiles")
        cfg.tileFileSystemCacheMaxBytes = 400L * 1024 * 1024
        cfg.tileFileSystemCacheTrimBytes = 320L * 1024 * 1024
        cfg.expirationOverrideDuration = 30L * 24 * 3600 * 1000 // bir oy yangidan yuklamaydi

        map = MapView(ctx).apply {
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            minZoomLevel = 5.0
            maxZoomLevel = 19.0
            controller.setZoom(15.0)
            controller.setCenter(GeoPoint(41.311, 69.279)) // Toshkent — birinchi GPS kelguncha
            overlays.add(me)
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_MOVE || e.pointerCount > 1) follow(false)
                false
            }
        }
        addView(map, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        mask.isClickable = false
        mask.isFocusable = false
        addView(mask, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val d = resources.displayMetrics.density
        centerBtn = TextView(ctx).apply {
            text = "◎"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xCC1F2937.toInt())
            }
            visibility = View.GONE
            setOnClickListener { follow(true) }
        }
        addView(centerBtn, LayoutParams((52 * d).toInt(), (52 * d).toInt(), Gravity.END or Gravity.BOTTOM).apply {
            val m = (14 * d).toInt(); setMargins(m, m, m, m)
        })
        setDark(false)
    }

    fun setColors(surface: Int, isDay: Boolean) {
        mask.setColor(surface)
        setDark(!isDay)
    }

    private fun setDark(on: Boolean) {
        if (dark == on) return
        dark = on
        val src = if (on)
            XYTileSource("CartoDark", 0, 19, 256, ".png", arrayOf(
                "https://a.basemaps.cartocdn.com/dark_all/",
                "https://b.basemaps.cartocdn.com/dark_all/",
                "https://c.basemaps.cartocdn.com/dark_all/"))
        else
            XYTileSource("CartoVoyager", 0, 19, 256, ".png", arrayOf(
                "https://a.basemaps.cartocdn.com/rastertiles/voyager/",
                "https://b.basemaps.cartocdn.com/rastertiles/voyager/",
                "https://c.basemaps.cartocdn.com/rastertiles/voyager/"))
        map.setTileSource(src)
    }

    private fun follow(on: Boolean) {
        handler.removeCallbacks(backToFollow)
        if (following == on) {
            if (!on) handler.postDelayed(backToFollow, 15_000)
            return
        }
        following = on
        centerBtn.visibility = if (on) View.GONE else View.VISIBLE
        if (on) me.loc?.let { center(it, animate = true) }
        else handler.postDelayed(backToFollow, 15_000) // 15 soniyadan keyin o'zi qaytadi
    }

    fun onLocation(l: Location) {
        me.loc = l
        if (!started || visibility != View.VISIBLE) return
        if (following) center(l, animate = true) else map.invalidate()
    }

    private fun center(l: Location, animate: Boolean) {
        val kmh = if (l.hasSpeed()) l.speed * 3.6f else 0f
        val z = when {
            kmh < 25f -> 16.5
            kmh < 60f -> 16.0
            kmh < 90f -> 15.0
            else -> 14.5
        }
        val p = GeoPoint(l.latitude, l.longitude)
        if (Math.abs(z - lastZoom) > 0.1) {
            lastZoom = z
            map.controller.setZoom(z)
        }
        if (animate) map.controller.animateTo(p) else map.controller.setCenter(p)
    }

    fun resume() {
        if (started) return
        started = true
        map.onResume()
        me.loc?.let { if (following) center(it, animate = false) }
    }

    fun pause() {
        if (!started) return
        started = false
        handler.removeCallbacks(backToFollow)
        map.onPause()
    }

    fun destroy() {
        pause()
        map.onDetach()
    }

    /** O'z joylashuvimiz — yo'nalish ko'rsatuvchi o'q. */
    private inner class MeOverlay : Overlay() {
        var loc: Location? = null
        private var bearing = 0f
        private val pt = Point()
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2563EB.toInt() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; style = Paint.Style.STROKE
        }
        private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x332563EB }
        private val path = Path()

        override fun draw(c: Canvas, mv: MapView, shadow: Boolean) {
            if (shadow) return
            val l = loc ?: return
            mv.projection.toPixels(GeoPoint(l.latitude, l.longitude), pt)
            val d = mv.resources.displayMetrics.density
            if (l.hasBearing() && l.hasSpeed() && l.speed * 3.6f >= 5f) bearing = l.bearing
            c.drawCircle(pt.x.toFloat(), pt.y.toFloat(), 26 * d, halo)
            val s = 14 * d
            path.reset()
            path.moveTo(0f, -s)
            path.lineTo(s * 0.75f, s * 0.8f)
            path.lineTo(0f, s * 0.4f)
            path.lineTo(-s * 0.75f, s * 0.8f)
            path.close()
            c.save()
            c.translate(pt.x.toFloat(), pt.y.toFloat())
            c.rotate(bearing - mv.mapOrientation)
            ring.strokeWidth = 3 * d
            c.drawPath(path, ring)
            c.drawPath(path, fill)
            c.restore()
        }
    }
}
