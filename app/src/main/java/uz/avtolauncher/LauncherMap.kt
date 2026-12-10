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
import org.maplibre.android.style.expressions.Expression as E
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point

/**
 * Launcher ichidagi O'zbekiston xaritasi (oflayn, ilova ichida).
 * Yo'llar, viloyat/tuman chegaralari, shahar va qishloqlar, radarlar.
 * Mashina yo'nalishi bo'yicha aylanadi va yotiq (3D) ko'rinishda — Yandex'dagidek.
 */
class LauncherMap(ctx: Context) : FrameLayout(ctx) {

    private companion object {
        val TILTS = intArrayOf(0, 20, 40, 58).toList()
    }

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
    private var gotFix = false
    private var btOn = false
    private val fullBtn: TextView
    var onFullToggle: (() -> Unit)? = null
    private val status: TextView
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
        status = TextView(ctx).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding((14 * density).toInt(), (8 * density).toInt(), (14 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 40 * density
                setColor(0xCC1F2937.toInt())
            }
            text = "Xarita tayyorlanmoqda…"
        }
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

        addView(status, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply {
            bottomMargin = (18 * density).toInt()
        })
        fullBtn = TextView(ctx).apply {
            text = "⛶"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC1F2937.toInt())
            }
            setOnClickListener { onFullToggle?.invoke() }
        }
        addView(fullBtn, LayoutParams((54 * density).toInt(), (54 * density).toInt(), Gravity.START or Gravity.BOTTOM).apply {
            val m = (16 * density).toInt(); setMargins(m, m, m, m)
        })
        mapView.addOnDidFailLoadingMapListener { msg ->
            Diag.log("Xarita yuklanmadi: $msg")
            status.text = "Xarita yuklanmadi"
            status.visibility = View.VISIBLE
        }
        UzTiles.onProgress = { updateStatus() }
        mapView.onCreate(null)
        created = true
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.apply {
                isCompassEnabled = false
                isLogoEnabled = false
                isAttributionEnabled = false
                isTiltGesturesEnabled = true
                isRotateGesturesEnabled = true
            }
            m.setMinZoomPreference(5.0)
            m.setMaxZoomPreference(18.5)
            m.addOnCameraMoveListener { updateCarImage() }
            m.addOnCameraIdleListener { updateCarImage() }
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
        updateCar()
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

    private fun ensureTiles(): Boolean {
        UzTiles.path?.let { tilesPath = it; return true }
        if (copying) return false
        copying = true
        UzTiles.ensure(context) { p ->
            tilesPath = p
            copying = false
            styleDark = null
            loadStyle()
        }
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
                curKey = null
                carImage("beam")?.let { s.addImage("beam", it) }
                s.addImage("radar", radarBitmap())
                s.addSource(GeoJsonSource("beamsrc"))
                // Faralar nuri — yer ustida yotadi va xarita bilan birga aylanadi
                s.addLayer(
                    SymbolLayer("beam", "beamsrc").withProperties(
                        PropertyFactory.iconImage("beam"),
                        PropertyFactory.iconAllowOverlap(true),
                        PropertyFactory.iconIgnorePlacement(true),
                        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
                        PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                        PropertyFactory.iconOffset(arrayOf(0f, 45f)),
                        PropertyFactory.iconRotate(E.get("b")),
                        PropertyFactory.iconSize(
                            E.interpolate(E.linear(), E.zoom(),
                                E.stop(8, 0.30f), E.stop(13, 0.58f), E.stop(16, 0.8f), E.stop(18, 0.95f))
                        )
                    )
                )
                val src = GeoJsonSource("me")
                s.addSource(src)
                s.addLayer(
                    SymbolLayer("car", "me").withProperties(
                        PropertyFactory.iconImage("car_cur"),
                        PropertyFactory.iconAllowOverlap(true),
                        PropertyFactory.iconIgnorePlacement(true),
                        // 3D mashina: xarita qanday burilmasin, mos tomondan olingan rasm ko'rsatiladi —
                        // mashina doim g'ildiraklari bilan yerda "turadi"
                        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
                        PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                        PropertyFactory.iconRotate(0f),
                        PropertyFactory.iconSize(
                            E.interpolate(E.linear(), E.zoom(),
                                E.stop(8, 0.26f), E.stop(13, 0.5f), E.stop(16, 0.66f), E.stop(18, 0.8f))
                        )
                    )
                )
                Diag.log("Xarita: uslub yuklandi" + (if (dark) " (tungi)" else ""))
                updateStatus()
                loc?.let { moveCar(it, 0); if (following) moveCamera(0) }
            } catch (e: Exception) {
                Diag.log("Xarita: mashina belgisi qo'shilmadi: $e")
            }
        }
    }

    // Ko'rsatilayotgan holat (silliq harakat uchun)
    private var carLat = Double.NaN
    private var carLon = Double.NaN
    private var carB = 0f
    private var anim: android.animation.ValueAnimator? = null
    private var prevKmh = -1f
    private var lastFixAt = 0L
    private var lastFrame = 0L
    private var prevTime = 0L
    private var brakeUntil = 0L
    private val brakeOff = Runnable { updateCar() }

    /** Quyosh botganmi (joylashuv bo'yicha; joy noma'lum bo'lsa — tungi rejimga qarab). */
    private fun lightsOn(): Boolean {
        val l = loc ?: return dark
        return Sun.isNight(l.latitude, l.longitude, System.currentTimeMillis())
    }

    /** Xarita butun ekranda bo'lsa — tugma "kichraytirish" ko'rinishida. */
    fun setFull(on: Boolean) {
        fullBtn.text = if (on) "✕" else "⛶"
    }

    /** Mashina Bluetooth'i ulangan (dvigatel ishlayapti) — to'xtab turganda stop chiroqlari yonadi. */
    fun setBt(on: Boolean) {
        if (btOn == on) return
        btOn = on
        curKey = null
        updateCar()
    }

    private fun carImageName(): String {
        val standing = btOn && gotFix && prevKmh in 0f..2f
        val br = standing || android.os.SystemClock.uptimeMillis() < brakeUntil
        val night = lightsOn()
        return when {
            night && br -> "nb"
            night -> "nn"
            br -> "b"
            else -> "n"
        }
    }


    private var curKey: String? = null
    private val bmpCache = object : LinkedHashMap<String, Bitmap>(48, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap>?) = size > 48
    }

    /** Kamera burchagiga mos 3D rasmni tanlaydi (har 10° va 4 xil qiyalik). */
    private fun updateCarImage() {
        val s = style ?: return
        val m = map ?: return
        if (carLat.isNaN()) return
        val cp = m.cameraPosition
        var rel = (carB - cp.bearing.toFloat()) % 360f
        if (rel < 0) rel += 360f
        val ang = (Math.round(rel / 10f) * 10) % 360
        val t = cp.tilt
        val tilt = TILTS.minByOrNull { Math.abs(it - t) } ?: 58
        val key = "${carImageName()}_${tilt}_$ang"
        if (key == curKey) return
        val bmp = bmpCache[key] ?: carImage(key)?.also { bmpCache[key] = it } ?: return
        try {
            s.addImage("car_cur", bmp)
            // GPS nuqtasi mashinaning oldida bo'lsin: rasm yarim uzunlikka orqaga suriladi
            val a = Math.toRadians(ang.toDouble())
            val half = 46.0
            val k = Math.cos(Math.toRadians(tilt.toDouble()))
            (s.getLayer("car") as? SymbolLayer)?.setProperties(
                PropertyFactory.iconOffset(arrayOf((-Math.sin(a) * half).toFloat(), (Math.cos(a) * half * k).toFloat()))
            )
            curKey = key
        } catch (e: Exception) { }
    }

    private fun updateCar() {
        if (carLat.isNaN()) return
        val s = style ?: return
        val src = s.getSourceAs<GeoJsonSource>("me") ?: return
        val f = Feature.fromGeometry(Point.fromLngLat(carLon, carLat))
        src.setGeoJson(f)
        updateCarImage()
        s.getSourceAs<GeoJsonSource>("beamsrc")?.let { b ->
            if (lightsOn()) {
                val bf = Feature.fromGeometry(Point.fromLngLat(carLon, carLat))
                bf.addNumberProperty("b", carB)
                b.setGeoJson(bf)
            } else b.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList()))
        }
    }

    /** Mashinani yangi joyga silliq olib boradi (GPS soniyada bir marta keladi). */
    private fun moveCar(l: Location, ms: Long) {
        anim?.cancel()
        if (carLat.isNaN() || ms <= 0) {
            carLat = l.latitude; carLon = l.longitude; carB = bearing
            updateCar(); return
        }
        val la0 = carLat; val lo0 = carLon; val b0 = carB
        var db = bearing - b0
        while (db > 180) db -= 360
        while (db < -180) db += 360
        anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ms
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { va ->
                // Sekin planshetda ortiqcha yuk bo'lmasin: soniyasiga ~30 kadr
                val fn = android.os.SystemClock.uptimeMillis()
                if (fn - lastFrame < 30 && va.animatedFraction < 1f) return@addUpdateListener
                lastFrame = fn
                val t = va.animatedValue as Float
                carLat = la0 + (l.latitude - la0) * t
                carLon = lo0 + (l.longitude - lo0) * t
                carB = b0 + db * t
                updateCar()
            }
            start()
        }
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
        // Tormoz (soniyasiga 2,5 km/soat dan ko'p sekinlashish) — stop chiroqlari yonadi
        val now = android.os.SystemClock.uptimeMillis()
        if (prevKmh >= 0f && now > prevTime) {
            val dt = (now - prevTime) / 1000f
            if (dt in 0.3f..3f && (prevKmh - kmh) / dt >= 2.5f && prevKmh >= 5f) {
                brakeUntil = now + 1800
                handler.removeCallbacks(brakeOff)
                handler.postDelayed(brakeOff, 1850)
            }
        }
        prevKmh = kmh
        prevTime = now
        if (!gotFix) {
            gotFix = true
            Diag.log("Xarita: GPS joylashuv keldi ${"%.4f".format(l.latitude)}, ${"%.4f".format(l.longitude)}")
            updateStatus()
            loc = l
            if (started && following) { moveCar(l, 0); moveCamera(0); return }
        }
        // GPS yo'nalishi faqat yurganda ishonchli (sekin yurganda/turganda "titraydi")
        val gpsB = if (l.hasBearing() && kmh >= 8f) l.bearing else -1f
        RoadSnap.snap(l, gpsB) { sn -> place(l, sn, kmh) }
    }

    /** Yo'lga yopishtirilgan joy va yo'nalish bilan mashinani siljitish. */
    private fun place(l: Location, sn: RoadSnap.Snap, kmh: Float) {
        // Yo'nalish: yo'lda — yo'l chizig'i bo'yicha; yo'l topilmasa — GPS, silliqlab
        val target = when {
            sn.onRoad && kmh >= 3f -> sn.bearing
            sn.bearing >= 0f && kmh >= 8f -> sn.bearing
            else -> -1f
        }
        if (target >= 0f) {
            var d = target - bearing
            while (d > 180) d -= 360
            while (d < -180) d += 360
            // Keskin sakrashni yumshatamiz (yo'lda — tezroq, yo'lsiz — sekinroq ergashadi)
            val k = if (sn.onRoad) 0.7f else 0.35f
            bearing = ((bearing + d * k) % 360f + 360f) % 360f
        }
        val p = Location(l).apply { latitude = sn.lat; longitude = sn.lon }
        // Turganda GPS "suzishi" — mashina joyida qoladi
        if (kmh < 3f && !carLat.isNaN()) {
            val r = FloatArray(1)
            Location.distanceBetween(carLat, carLon, p.latitude, p.longitude, r)
            if (r[0] < 12f) { if (loc == null) loc = p; updateCar(); return }
        }
        loc = p
        val now = android.os.SystemClock.uptimeMillis()
        if (!started || visibility != View.VISIBLE) {
            carLat = p.latitude; carLon = p.longitude; carB = bearing
            return
        }
        // Animatsiya keyingi nuqta kelguncha davom etadi — harakat uzluksiz va bir tekis
        val gap = if (lastFixAt > 0) (now - lastFixAt).coerceIn(300L, 1500L) else 900L
        lastFixAt = now
        moveCar(p, gap)
        if (following) moveCamera(gap.toInt())
    }

    private fun updateStatus() {
        val pr = UzTiles.progress
        val txt = when {
            style == null && pr >= 0 -> "O'zbekiston xaritasi yuklanmoqda… $pr%"
            style == null && pr == -2 -> "Xarita uchun internet kerak (bir marta, ~70 MB)"
            style == null -> "Xarita tayyorlanmoqda…"
            !gotFix -> "GPS signali kutilmoqda…"
            else -> null
        }
        status.text = txt ?: ""
        status.visibility = if (txt == null) View.GONE else View.VISIBLE
    }

    private fun moveCamera(ms: Int) {
        val m = map ?: return
        val l = loc ?: return
        val kmh = if (l.hasSpeed()) l.speed * 3.6f else 0f
        val z = when {
            kmh < 20f -> 17.6
            kmh < 50f -> 17.2
            kmh < 80f -> 16.6
            else -> 16.0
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
            val far = m.cameraPosition.target?.let { it.distanceTo(LatLng(l.latitude, l.longitude)) > 3000 } ?: true
            if (ms <= 0 || far) m.moveCamera(CameraUpdateFactory.newCameraPosition(pos))
            else m.easeCamera(CameraUpdateFactory.newCameraPosition(pos), ms, false) // tekis (sekinlashmasdan)
        } catch (e: Exception) {
        }
    }

    // =================== Hayot sikli ===================

    fun resume() {
        if (started || !created) return
        started = true
        mapView.onStart()
        mapView.onResume()
        loc?.let { moveCar(it, 0) }
        if (following) moveCamera(0)
    }

    fun pause() {
        if (!started) return
        started = false
        handler.removeCallbacks(backToFollow)
        anim?.cancel()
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

    /** 3D oq sedan rasmlari (tools/render_car.py bilan tayyorlangan, @2x). */
    private fun carImage(name: String): Bitmap? = try {
        context.assets.open("car/$name.webp").use { i ->
            android.graphics.BitmapFactory.decodeStream(i, null,
                android.graphics.BitmapFactory.Options().apply { inScaled = false })
        }?.also { it.density = android.util.DisplayMetrics.DENSITY_DEFAULT * 2 }
    } catch (e: Exception) {
        Diag.log("Xarita: mashina rasmi yo'q: $e"); null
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

/** Quyosh holati (NOAA soddalashtirilgan formulasi). */
object Sun {
    /** Quyosh ufqdan pastda (fuqarolik shom boshlangan) bo'lsa — true. */
    fun isNight(lat: Double, lon: Double, ms: Long): Boolean = altitude(lat, lon, ms) < -0.833

    fun altitude(lat: Double, lon: Double, ms: Long): Double {
        val d = ms / 86400000.0 + 2440587.5 - 2451545.0 // J2000 dan beri kunlar
        val g = Math.toRadians((357.529 + 0.98560028 * d) % 360)
        val q = (280.459 + 0.98564736 * d) % 360
        val l = Math.toRadians((q + 1.915 * Math.sin(g) + 0.020 * Math.sin(2 * g)) % 360)
        val e = Math.toRadians(23.439 - 0.00000036 * d)
        val ra = Math.atan2(Math.cos(e) * Math.sin(l), Math.cos(l))
        val dec = Math.asin(Math.sin(e) * Math.sin(l))
        val gmst = (18.697374558 + 24.06570982441908 * d) % 24
        val ha = Math.toRadians(((gmst * 15 + lon) % 360)) - ra
        val la = Math.toRadians(lat)
        val alt = Math.asin(Math.sin(la) * Math.sin(dec) + Math.cos(la) * Math.cos(dec) * Math.cos(ha))
        return Math.toDegrees(alt)
    }
}
