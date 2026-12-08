package uz.avtolauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point

/**
 * Launcher ichidagi O'zbekiston xaritasi (oflayn, ilova ichida).
 * Yo'llar, viloyat/tuman chegaralari, shahar va qishloqlar, radarlar.
 * Mashina yo'nalishi bo'yicha aylanadi va yotiq (3D) ko'rinishda — Yandex'dagidek.
 */
class LauncherMap(ctx: Context) : FrameLayout(ctx) {

    private val mapView: MapView
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private val mask = CornerMaskView(ctx)
    private val centerBtn: TextView
    private val limitSign: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var following = true
    private var dark = false
    private var styleDark: Boolean? = null
    private var loc: Location? = null
    private var bearing = 0f
    private var lastZoom = 16.0
    private var started = false
    private var created = false
    private val density = resources.displayMetrics.density

    private val backToFollow = Runnable { follow(true) }

    init {
        MapLibre.getInstance(ctx.applicationContext)
        val opts = MapLibreMapOptions.createFromAttributes(ctx)
            .camera(CameraPosition.Builder().target(LatLng(41.311, 69.279)).zoom(12.0).tilt(55.0).build())
            .compassEnabled(false)
            .logoEnabled(false)
            .attributionEnabled(false)
            .textureMode(false)
        mapView = MapView(ctx, opts)
        addView(mapView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        mask.isClickable = false
        mask.isFocusable = false
        addView(mask, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val d = density
        limitSign = TextView(ctx).apply {
            textSize = 20f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.BLACK)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                setStroke((6 * d).toInt(), 0xFFE53935.toInt())
            }
            visibility = View.GONE
        }
        addView(limitSign, LayoutParams((56 * d).toInt(), (56 * d).toInt(), Gravity.START or Gravity.TOP).apply {
            val m = (16 * d).toInt(); setMargins(m, m, m, m)
        })
        centerBtn = TextView(ctx).apply {
            text = "◎"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC1F2937.toInt())
            }
            visibility = View.GONE
            setOnClickListener { follow(true) }
        }
        addView(centerBtn, LayoutParams((54 * d).toInt(), (54 * d).toInt(), Gravity.END or Gravity.BOTTOM).apply {
            val m = (16 * d).toInt(); setMargins(m, m, m, m)
        })

        mapView.onCreate(null)
        created = true
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.apply {
                isCompassEnabled = false
                isLogoEnabled = false
                isAttributionEnabled = false
                isTiltGesturesEnabled = true
            }
            m.setMinZoomPreference(5.0)
            m.setMaxZoomPreference(18.5)
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) follow(false)
            }
            loadStyle()
        }
    }

    // =================== Ko'rinish ===================

    fun setColors(surface: Int, isDay: Boolean) {
        mask.setColor(surface)
        dark = !isDay
        loadStyle()
    }

    /** Joriy tezlik cheklovi (0 — ko'rsatilmaydi). */
    fun setLimit(kmh: Int) {
        if (kmh <= 0) {
            limitSign.visibility = View.GONE
        } else {
            limitSign.text = kmh.toString()
            limitSign.visibility = View.VISIBLE
        }
    }

    private var tilesPath: String? = null
    private var copying = false

    /** Xarita fayli ilova ichidan (assets) ichki xotiraga bir marta ko'chiriladi. */
    private fun ensureTiles(): Boolean {
        if (tilesPath != null) return true
        if (copying) return false
        copying = true
        val app = context.applicationContext
        Thread({
            val out = java.io.File(app.filesDir, "uz.pmtiles")
            try {
                val want = try { app.assets.openFd("uz.pmtiles").use { it.length } } catch (e: Exception) { -1L }
                val ver = try { app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime } catch (e: Exception) { 0L }
                val prefs = app.getSharedPreferences("map", Context.MODE_PRIVATE)
                if (!out.exists() || out.length() != want || prefs.getLong("ver", -1) != ver) {
                    val tmp = java.io.File(app.filesDir, "uz.pmtiles.tmp")
                    app.assets.open("uz.pmtiles").use { i -> tmp.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
                    out.delete()
                    tmp.renameTo(out)
                    prefs.edit().putLong("ver", ver).apply()
                    Diag.log("Xarita: O'zbekiston xaritasi tayyorlandi (${out.length() / 1048576} MB)")
                }
                handler.post {
                    tilesPath = out.absolutePath
                    copying = false
                    styleDark = null
                    loadStyle()
                }
            } catch (e: Exception) {
                Diag.log("Xarita fayli topilmadi: $e")
                handler.post { copying = false }
            }
        }, "map-copy").start()
        return false
    }

    private fun loadStyle() {
        val m = map ?: return
        if (!ensureTiles()) return
        if (styleDark == dark) return
        styleDark = dark
        val json = try { MapStyle.build(dark, tilesPath!!) } catch (e: Exception) {
            Diag.log("Xarita uslubi xatosi: $e"); return
        }
        m.setStyle(Style.Builder().fromJson(json)) { s ->
            style = s
            try {
                s.addImage("car", carBitmap())
                s.addImage("radar", radarBitmap())
                val src = GeoJsonSource("me")
                s.addSource(src)
                s.addLayer(
                    SymbolLayer("car", "me").withProperties(
                        PropertyFactory.iconImage("car"),
                        PropertyFactory.iconAllowOverlap(true),
                        PropertyFactory.iconIgnorePlacement(true),
                        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
                        PropertyFactory.iconRotate(org.maplibre.android.style.expressions.Expression.get("b")),
                        PropertyFactory.iconSize(
                            org.maplibre.android.style.expressions.Expression.interpolate(
                                org.maplibre.android.style.expressions.Expression.linear(),
                                org.maplibre.android.style.expressions.Expression.zoom(),
                                org.maplibre.android.style.expressions.Expression.stop(10, 0.35f),
                                org.maplibre.android.style.expressions.Expression.stop(15, 0.55f),
                                org.maplibre.android.style.expressions.Expression.stop(18, 0.9f)
                            )
                        )
                    )
                )
                updateCar()
            } catch (e: Exception) {
                Diag.log("Xarita: mashina belgisi qo'shilmadi: $e")
            }
        }
    }

    private fun updateCar() {
        val l = loc ?: return
        val src = style?.getSourceAs<GeoJsonSource>("me") ?: return
        val f = Feature.fromGeometry(Point.fromLngLat(l.longitude, l.latitude))
        f.addNumberProperty("b", bearing)
        src.setGeoJson(f)
    }

    // =================== Kuzatish ===================

    private fun follow(on: Boolean) {
        handler.removeCallbacks(backToFollow)
        if (!on) handler.postDelayed(backToFollow, 15_000) // 15 soniyadan keyin o'zi qaytadi
        if (following == on) return
        following = on
        centerBtn.visibility = if (on) View.GONE else View.VISIBLE
        if (on) moveCamera(900)
    }

    fun onLocation(l: Location) {
        val kmh = if (l.hasSpeed()) l.speed * 3.6f else 0f
        if (l.hasBearing() && kmh >= 5f) bearing = l.bearing
        loc = l
        if (!started || visibility != View.VISIBLE) return
        updateCar()
        if (following) moveCamera(950)
    }

    private fun moveCamera(ms: Int) {
        val m = map ?: return
        val l = loc ?: return
        val kmh = if (l.hasSpeed()) l.speed * 3.6f else 0f
        val z = when {
            kmh < 20f -> 16.6
            kmh < 50f -> 16.2
            kmh < 80f -> 15.6
            else -> 15.0
        }
        lastZoom = z
        val h = mapView.height.toDouble()
        val pos = CameraPosition.Builder()
            .target(LatLng(l.latitude, l.longitude))
            .bearing(bearing.toDouble())
            .tilt(58.0)
            .zoom(z)
            .padding(0.0, h * 0.42, 0.0, 0.0) // mashina pastroqda — oldindagi yo'l ko'proq ko'rinadi
            .build()
        try {
            m.easeCamera(CameraUpdateFactory.newCameraPosition(pos), ms)
        } catch (e: Exception) {
        }
    }

    // =================== Hayot sikli ===================

    fun resume() {
        if (started || !created) return
        started = true
        mapView.onStart()
        mapView.onResume()
        updateCar()
        if (following) moveCamera(0)
    }

    fun pause() {
        if (!started) return
        started = false
        handler.removeCallbacks(backToFollow)
        mapView.onPause()
        mapView.onStop()
    }

    fun destroy() {
        pause()
        if (created) {
            created = false
            mapView.onDestroy()
        }
    }

    fun lowMemory() {
        if (created) mapView.onLowMemory()
    }

    // =================== Belgilar ===================

    /** Oq yengil avtomobil (tepadan ko'rinish, old tomoni yuqorida). */
    private fun carBitmap(): Bitmap {
        val w = 120
        val h = 240
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // Soya
        p.color = 0x66000000
        p.maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL)
        c.drawRoundRect(RectF(16f, 18f, w - 16f, h - 10f), 38f, 38f, p)
        p.maskFilter = null
        // Kuzov
        val body = RectF(20f, 12f, w - 20f, h - 16f)
        p.shader = LinearGradient(body.left, 0f, body.right, 0f,
            intArrayOf(0xFFD9DDE2.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFD9DDE2.toInt()),
            floatArrayOf(0f, 0.3f, 0.7f, 1f), Shader.TileMode.CLAMP)
        val bodyPath = Path().apply {
            moveTo(w / 2f, body.top)
            cubicTo(body.right - 4f, body.top, body.right, body.top + 20f, body.right, body.top + 46f)
            lineTo(body.right, body.bottom - 30f)
            cubicTo(body.right, body.bottom - 6f, body.right - 10f, body.bottom, w / 2f, body.bottom)
            cubicTo(body.left + 10f, body.bottom, body.left, body.bottom - 6f, body.left, body.bottom - 30f)
            lineTo(body.left, body.top + 46f)
            cubicTo(body.left, body.top + 20f, body.left + 4f, body.top, w / 2f, body.top)
            close()
        }
        c.drawPath(bodyPath, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2.5f
        p.color = 0xFF9AA3AD.toInt()
        c.drawPath(bodyPath, p)
        p.style = Paint.Style.FILL
        // Oynalar (to'q)
        p.color = 0xFF263238.toInt()
        val wind = Path().apply {
            moveTo(body.left + 10f, 78f); lineTo(body.right - 10f, 78f)
            lineTo(body.right - 16f, 108f); lineTo(body.left + 16f, 108f); close()
        }
        c.drawPath(wind, p)
        val rear = Path().apply {
            moveTo(body.left + 16f, 178f); lineTo(body.right - 16f, 178f)
            lineTo(body.right - 11f, 196f); lineTo(body.left + 11f, 196f); close()
        }
        c.drawPath(rear, p)
        c.drawRect(body.left + 3f, 110f, body.left + 9f, 172f, p)
        c.drawRect(body.right - 9f, 110f, body.right - 3f, 172f, p)
        // Tom
        p.color = 0xFFF1F3F5.toInt()
        c.drawRoundRect(RectF(body.left + 14f, 108f, body.right - 14f, 178f), 10f, 10f, p)
        // Ko'zgular
        p.color = 0xFFE3E6EA.toInt()
        c.drawRoundRect(RectF(body.left - 9f, 86f, body.left + 2f, 98f), 4f, 4f, p)
        c.drawRoundRect(RectF(body.right - 2f, 86f, body.right + 9f, 98f), 4f, 4f, p)
        // Faralar va stop chiroqlar
        p.color = 0xFFFFF4C2.toInt()
        c.drawRoundRect(RectF(body.left + 6f, body.top + 10f, body.left + 26f, body.top + 18f), 4f, 4f, p)
        c.drawRoundRect(RectF(body.right - 26f, body.top + 10f, body.right - 6f, body.top + 18f), 4f, 4f, p)
        p.color = 0xFFE53935.toInt()
        c.drawRoundRect(RectF(body.left + 6f, body.bottom - 14f, body.left + 24f, body.bottom - 7f), 3f, 3f, p)
        c.drawRoundRect(RectF(body.right - 24f, body.bottom - 14f, body.right - 6f, body.bottom - 7f), 3f, 3f, p)
        return b
    }

    private fun radarBitmap(): Bitmap {
        val s = 64
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE
        c.drawCircle(s / 2f, s / 2f, s / 2f - 1f, p)
        p.color = 0xFFE53935.toInt()
        c.drawCircle(s / 2f, s / 2f, s / 2f - 6f, p)
        p.color = Color.WHITE
        c.drawRoundRect(RectF(16f, 22f, 44f, 42f), 4f, 4f, p)
        c.drawCircle(32f, 32f, 7f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE53935.toInt() })
        c.drawRect(44f, 27f, 50f, 37f, p)
        return b
    }
}

/** Xarita uslubi (kunduzgi / tungi) — Yandex'ga o'xshash ranglar. */
object MapStyle {
    private class Pal(
        val bg: String, val resid: String, val indus: String, val park: String, val water: String,
        val motor: String, val motorCase: String, val major: String, val majorCase: String,
        val minor: String, val minorCase: String, val rail: String,
        val b2: String, val b4: String, val b6: String,
        val text: String, val halo: String, val cityText: String
    )

    private val DAY = Pal(
        "#F3F1ED", "#ECE7DF", "#E6E1E8", "#D5EBC9", "#A9D3F5",
        "#FFB74D", "#E08E1B", "#FFE29A", "#D9B45E",
        "#FFFFFF", "#D4CFC6", "#B8B2AA",
        "#8E5AB5", "#A27BC2", "#B9A3CC",
        "#4A4A4A", "#FFFFFF", "#222222"
    )
    private val NIGHT = Pal(
        "#1A2130", "#212A3A", "#252638", "#1D3027", "#0F2B47",
        "#C98A35", "#7A5520", "#8C7A4F", "#4F4632",
        "#3A4558", "#262F3E", "#4A5263",
        "#B48AD8", "#9A7CB8", "#6E5E86",
        "#C9D1DC", "#1A2130", "#EEF2F6"
    )

    private fun o(vararg kv: Pair<String, Any>) = JSONObject().apply { kv.forEach { put(it.first, it.second) } }
    private fun a(vararg v: Any) = JSONArray().apply { v.forEach { put(it) } }
    private fun kind(vararg k: String) = a("match", a("get", "kind"), a(*k), true, false)
    private fun width(vararg stops: Number) = JSONArray().apply {
        put("interpolate"); put(a("exponential", 1.6)); put(a("zoom")); stops.forEach { put(it) }
    }

    fun build(dark: Boolean, tiles: String): String {
        val p = if (dark) NIGHT else DAY
        val layers = JSONArray()
        fun add(l: JSONObject) { layers.put(l) }
        add(o("id" to "bg", "type" to "background", "paint" to o("background-color" to p.bg)))
        add(o("id" to "landuse", "type" to "fill", "source" to "uz", "source-layer" to "landuse",
            "paint" to o("fill-color" to a("match", a("get", "kind"),
                a("residential"), p.resid, a("park", "wood", "forest", "cemetery"), p.park, p.indus),
                "fill-antialias" to false)))
        add(o("id" to "water", "type" to "fill", "source" to "uz", "source-layer" to "water",
            "paint" to o("fill-color" to p.water)))
        add(o("id" to "waterway", "type" to "line", "source" to "uz", "source-layer" to "waterway",
            "paint" to o("line-color" to p.water, "line-width" to width(8, 0.6, 12, 1.5, 16, 5))))
        // Chegaralar: tuman — ingichka, viloyat — qalinroq, davlat — eng qalin
        add(o("id" to "b6", "type" to "line", "source" to "uz", "source-layer" to "boundary",
            "filter" to a(">=", a("get", "admin_level"), 5), "minzoom" to 8,
            "paint" to o("line-color" to p.b6, "line-width" to 1.1, "line-dasharray" to a(3, 2))))
        add(o("id" to "b4", "type" to "line", "source" to "uz", "source-layer" to "boundary",
            "filter" to a("==", a("get", "admin_level"), 4),
            "paint" to o("line-color" to p.b4, "line-width" to width(4, 0.8, 10, 2, 14, 3), "line-dasharray" to a(4, 2))))
        add(o("id" to "b2", "type" to "line", "source" to "uz", "source-layer" to "boundary",
            "filter" to a("==", a("get", "admin_level"), 2),
            "paint" to o("line-color" to p.b2, "line-width" to width(3, 1.2, 10, 3, 14, 4.5))))
        // Temir yo'l
        add(o("id" to "rail", "type" to "line", "source" to "uz", "source-layer" to "roads",
            "filter" to kind("rail"),
            "paint" to o("line-color" to p.rail, "line-width" to 1.4, "line-dasharray" to a(3, 3))))
        // Yo'llar: avval chet chiziq, keyin asosiy rang
        val minor = kind("residential", "unclassified", "living_street", "service")
        val mid = kind("secondary", "tertiary")
        val major = kind("primary")
        val motor = kind("motorway", "trunk")
        val minorS = doubleArrayOf(12.0, 0.8, 14.0, 3.0, 16.0, 8.0, 18.0, 20.0)
        val midS = doubleArrayOf(9.0, 0.9, 12.0, 2.5, 14.0, 6.0, 16.0, 12.0, 18.0, 28.0)
        val majorS = doubleArrayOf(7.0, 1.0, 10.0, 2.5, 14.0, 8.0, 16.0, 15.0, 18.0, 34.0)
        val motorS = doubleArrayOf(5.0, 1.2, 9.0, 3.0, 14.0, 10.0, 16.0, 18.0, 18.0, 40.0)
        fun w(st: DoubleArray, extra: Double) = JSONArray().apply {
            put("interpolate"); put(a("exponential", 1.6)); put(a("zoom"))
            for (i in st.indices) put(if (i % 2 == 0) st[i] else st[i] + extra)
        }
        val minorW = w(minorS, 0.0)
        val midW = w(midS, 0.0)
        val majorW = w(majorS, 0.0)
        val motorW = w(motorS, 0.0)
        fun road(id: String, f: JSONArray, color: String, w: JSONArray) =
            o("id" to id, "type" to "line", "source" to "uz", "source-layer" to "roads", "filter" to f,
                "layout" to o("line-cap" to "round", "line-join" to "round"),
                "paint" to o("line-color" to color, "line-width" to w))
        add(road("minor-case", minor, p.minorCase, w(minorS, 2.0)))
        add(road("mid-case", mid, p.majorCase, w(midS, 2.0)))
        add(road("major-case", major, p.majorCase, w(majorS, 2.0)))
        add(road("motor-case", motor, p.motorCase, w(motorS, 2.0)))
        add(road("minor", minor, p.minor, minorW))
        add(road("mid", mid, if (dark) p.major else "#FFF3C8", midW))
        add(road("major", major, p.major, majorW))
        add(road("motor", motor, p.motor, motorW))
        // Yo'l nomlari
        add(o("id" to "road-name", "type" to "symbol", "source" to "uz", "source-layer" to "roads",
            "minzoom" to 13,
            "layout" to o("symbol-placement" to "line", "text-field" to a("get", "name"),
                "text-font" to a("NotoRegular"), "text-size" to 13, "text-max-angle" to 30),
            "paint" to o("text-color" to p.text, "text-halo-color" to p.halo, "text-halo-width" to 1.6)))
        // Trassa raqami (M39, A373 ...)
        add(o("id" to "road-ref", "type" to "symbol", "source" to "uz", "source-layer" to "roads",
            "minzoom" to 8, "maxzoom" to 14, "filter" to a("has", "ref"),
            "layout" to o("symbol-placement" to "line", "symbol-spacing" to 400, "text-field" to a("get", "ref"),
                "text-font" to a("NotoBold"), "text-size" to 11, "text-rotation-alignment" to "viewport"),
            "paint" to o("text-color" to "#FFFFFF", "text-halo-color" to "#3F7F3F", "text-halo-width" to 3)))
        // Yo'l bo'yicha tezlik cheklovi (OSM'da belgilangan bo'lsa)
        add(o("id" to "maxspeed", "type" to "symbol", "source" to "uz", "source-layer" to "roads",
            "minzoom" to 14, "filter" to a("has", "maxspeed"),
            "layout" to o("symbol-placement" to "line", "symbol-spacing" to 500, "text-field" to a("to-string", a("get", "maxspeed")),
                "text-font" to a("NotoBold"), "text-size" to 12, "text-rotation-alignment" to "viewport"),
            "paint" to o("text-color" to "#000000", "text-halo-color" to "#FFFFFF", "text-halo-width" to 3)))
        // Viloyat va tuman nomlari
        add(o("id" to "region-name", "type" to "symbol", "source" to "uz", "source-layer" to "boundary_label",
            "maxzoom" to 11,
            "layout" to o("text-field" to a("get", "name"), "text-font" to a("NotoBold"),
                "text-size" to a("match", a("get", "admin_level"), 4, 15, 12),
                "text-transform" to "uppercase", "text-letter-spacing" to 0.1, "text-max-width" to 8),
            "paint" to o("text-color" to p.b4, "text-halo-color" to p.halo, "text-halo-width" to 1.5)))
        // Shahar va qishloqlar
        add(o("id" to "place", "type" to "symbol", "source" to "uz", "source-layer" to "place",
            "layout" to o("text-field" to a("get", "name"), "text-font" to a("NotoBold"),
                "text-size" to a("match", a("get", "kind"), "city", 18, "town", 15, "village", 13, 12),
                "text-max-width" to 8),
            "paint" to o("text-color" to p.cityText, "text-halo-color" to p.halo, "text-halo-width" to 2)))
        // Radarlar
        add(o("id" to "radar", "type" to "symbol", "source" to "uz", "source-layer" to "radar",
            "layout" to o("icon-image" to "radar", "icon-size" to a("interpolate", a("linear"), a("zoom"), 10, 0.35, 16, 0.6),
                "icon-allow-overlap" to true,
                "text-field" to a("to-string", a("coalesce", a("get", "maxspeed"), "")),
                "text-font" to a("NotoBold"), "text-size" to 12, "text-offset" to a(0, 1.6), "text-optional" to true),
            "paint" to o("text-color" to "#E53935", "text-halo-color" to "#FFFFFF", "text-halo-width" to 2)))
        val style = o(
            "version" to 8,
            "name" to "AvtoUz",
            "glyphs" to "asset://glyphs/{fontstack}/{range}.pbf",
            "sources" to o("uz" to o("type" to "vector", "url" to "pmtiles://file://$tiles")),
            "layers" to layers
        )
        return style.toString()
    }
}
