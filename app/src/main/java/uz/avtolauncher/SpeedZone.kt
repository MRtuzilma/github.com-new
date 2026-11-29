package uz.avtolauncher

import android.content.Context
import android.location.Location
import android.os.Handler
import android.os.Looper
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Hudud bo'yicha tezlik chegarasi — OFLAYN (internetsiz) ishlaydi.
 *   🏙 shahar — 60, 🏘 aholi punkti — 70, 🌾 aholisiz hudud — 90, 🛣 trassa — 100.
 *
 * O'zbekiston xaritasi (barcha shahar, tuman markazi, qishloq va trassalar — OpenStreetMap)
 * ilova ichida saqlanadi. Internet bo'lganda haftada bir marta yangi xaritani o'zi yuklab oladi.
 */
object SpeedZone {

    enum class Zone(val limit: Int, val label: String) {
        CITY(60, "🏙 Shahar"),
        SETTLEMENT(70, "🏘 Aholi punkti"),
        OPEN(90, "🌾 Aholisiz hudud"),
        HIGHWAY(100, "🛣 Trassa")
    }

    @Volatile var zone: Zone? = null
        private set

    var onChange: ((Zone) -> Unit)? = null

    private const val UPDATE_URL =
        "https://raw.githubusercontent.com/MRtuzilma/github.com-new/main/app/src/main/assets/uz_map2.bin"
    private const val FILE = "uz_map2.bin"

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    // --- Indeks: 0.02° (~2 km) katakchalar ---
    private const val CELL = 0.02
    private class Place(val lat: Double, val lon: Double, val kind: Int, val r: Float)
    @Volatile private var places: HashMap<Long, MutableList<Place>>? = null
    @Volatile private var roads: HashMap<Long, MutableList<DoubleArray>>? = null

    // Turar-joy hududlari (ko'pburchaklar): mikrogradusda tekis massivlar
    private class Polys(
        val start: IntArray, val lat: IntArray, val lon: IntArray,
        val grid: HashMap<Long, IntArray>
    )
    @Volatile private var polys: Polys? = null
    @Volatile var info: String = "xarita yuklanmagan"
        private set
    private var loading = false

    private fun key(lat: Double, lon: Double): Long {
        val a = Math.floor(lat / CELL).toLong()
        val b = Math.floor(lon / CELL).toLong()
        return (a shl 32) xor (b and 0xffffffffL)
    }

    /** Xaritani fonda yuklash (avval yangilangan nusxa, bo'lmasa ilova ichidagisi). */
    fun init(ctx: Context) {
        if (places != null || loading) return
        loading = true
        val app = ctx.applicationContext
        io.execute {
            val f = File(app.filesDir, FILE)
            val ok = f.exists() && f.length() > 1000 && try {
                f.inputStream().use { parse(it, "yangilangan") }
                true
            } catch (e: Exception) {
                false
            }
            if (!ok) try {
                app.assets.open(FILE).use { parse(it, "ilova ichidagi") }
            } catch (e: Exception) {
                Diag.log("Oflayn xarita topilmadi: $e")
            }
            loading = false
        }
    }

    private fun parse(input: InputStream, src: String) {
        val d = DataInputStream(input.buffered(64 * 1024))
        val magic = ByteArray(4)
        d.readFully(magic)
        val ver = String(magic)
        require(ver == "UZM1" || ver == "UZM2")
        val np = d.readInt()
        val pl = HashMap<Long, MutableList<Place>>()
        for (i in 0 until np) {
            val lat = d.readInt() / 1e6
            val lon = d.readInt() / 1e6
            val kind = d.readUnsignedByte()
            val r = d.readUnsignedShort().toFloat()
            val p = Place(lat, lon, kind, r)
            // Joy radiusi qamrab olgan barcha katakchalarga qo'shamiz
            // (uzunlik bo'yicha gradus qisqaroq — shuning uchun alohida hisoblanadi)
            val spanLat = Math.ceil(r / 111_000.0 / CELL).toInt() + 1
            val spanLon = Math.ceil(r / (111_000.0 * Math.cos(Math.toRadians(lat))) / CELL).toInt() + 1
            val ca = Math.floor(lat / CELL).toLong()
            val cb = Math.floor(lon / CELL).toLong()
            for (x in -spanLat..spanLat) for (y in -spanLon..spanLon) {
                val k = ((ca + x) shl 32) xor ((cb + y) and 0xffffffffL)
                pl.getOrPut(k) { ArrayList(2) }.add(p)
            }
        }
        val nr = d.readInt()
        val rd = HashMap<Long, MutableList<DoubleArray>>()
        for (i in 0 until nr) {
            val lat = d.readInt() / 1e6
            val lon = d.readInt() / 1e6
            rd.getOrPut(key(lat, lon)) { ArrayList(8) }.add(doubleArrayOf(lat, lon))
        }
        var npoly = 0
        var pg: Polys? = null
        if (ver == "UZM2") {
            npoly = d.readInt()
            val start = IntArray(npoly + 1)
            val la = ArrayList<Int>(npoly * 12)
            val lo = ArrayList<Int>(npoly * 12)
            val cells = HashMap<Long, ArrayList<Int>>()
            for (i in 0 until npoly) {
                val n = d.readUnsignedShort()
                start[i] = la.size
                var minA = Int.MAX_VALUE; var maxA = Int.MIN_VALUE; var minO = Int.MAX_VALUE; var maxO = Int.MIN_VALUE
                for (j in 0 until n) {
                    val a = d.readInt(); val o = d.readInt()
                    la.add(a); lo.add(o)
                    if (a < minA) minA = a; if (a > maxA) maxA = a
                    if (o < minO) minO = o; if (o > maxO) maxO = o
                }
                val a0 = Math.floor(minA / 1e6 / CELL).toLong(); val a1 = Math.floor(maxA / 1e6 / CELL).toLong()
                val o0 = Math.floor(minO / 1e6 / CELL).toLong(); val o1 = Math.floor(maxO / 1e6 / CELL).toLong()
                for (x in a0..a1) for (y in o0..o1) cells.getOrPut((x shl 32) xor (y and 0xffffffffL)) { ArrayList(4) }.add(i)
            }
            start[npoly] = la.size
            val grid = HashMap<Long, IntArray>(cells.size * 2)
            for ((k, v) in cells) grid[k] = v.toIntArray()
            pg = Polys(start, la.toIntArray(), lo.toIntArray(), grid)
        }
        places = pl
        roads = rd
        polys = pg
        info = "$np aholi punkti, $nr trassa nuqtasi, $npoly turar-joy hududi ($src)"
        Diag.log("Oflayn xarita: $info")
    }

    private val tmp = FloatArray(1)

    private fun dist(la1: Double, lo1: Double, la2: Double, lo2: Double): Float {
        Location.distanceBetween(la1, lo1, la2, lo2, tmp)
        return tmp[0]
    }

    /** Nima sababdan shu hudud tanlangani (Diagnostika uchun). */
    @Volatile var reason: String = "—"
        private set

    private var pending: Zone? = null
    private var pendingCount = 0

    /** Shaharcha / tuman markazida "shahar" faqat markazga yaqin qismda (chekkalari — aholi punkti). */
    private const val TOWN_CORE_M = 1300f

    /** Har GPS nuqtasida (asosiy oqimda, juda tez — faqat yaqin katakchalar tekshiriladi). */
    fun onLocation(loc: Location) {
        val pl = places ?: return
        val rd = roads ?: return
        val lat = loc.latitude
        val lon = loc.longitude
        var city = false
        var settle = false
        var why = ""
        val pg = polys
        // Aniq usul: biz turar-joy hududi (uylar) ichidamizmi — xaritadagi haqiqiy chegara bo'yicha
        val inHomes = pg != null && insideResidential(pg, lat, lon)
        val homesNearby = pg != null && pg.grid.containsKey(key(lat, lon))
        pl[key(lat, lon)]?.forEach { p ->
            val d = dist(lat, lon, p.lat, p.lon)
            if (d > p.r) return@forEach
            val isTown = p.kind == 3 || (p.kind == 1 && p.r < 3500f)
            val isCity = p.kind == 1 && !isTown
            if (pg == null) {
                // Eski xarita (chegarasiz) — markazdan masofa bo'yicha taxminiy
                when {
                    isCity -> { city = true; why = "shahar markazidan ${d.toInt()} m" }
                    isTown && d <= TOWN_CORE_M -> { city = true; why = "shaharcha markazidan ${d.toInt()} m" }
                    else -> { settle = true; if (!city) why = "aholi punkti markazidan ${d.toInt()} m" }
                }
                return@forEach
            }
            when {
                // Shahar ichida: uylar orasida yoki markaziy qismida (do'konlar, bog'lar ham shahar)
                isCity && (inHomes || d <= p.r * 0.6f) -> { city = true; why = "shahar ichida (markazdan ${d.toInt()} m)" }
                isTown && (inHomes || d <= 800f) -> { city = true; why = "shahar / tuman markazi ichida (markazdan ${d.toInt()} m)" }
                inHomes -> { settle = true; if (!city) why = "aholi punkti uylari orasida" }
                // Xaritada uylari chizilmagan qishloq — markazga yaqin bo'lsa aholi punkti
                !homesNearby && !isCity && !isTown && d <= 500f -> { settle = true; if (!city) why = "qishloq markazidan ${d.toInt()} m" }
            }
        }
        if (!city && !settle && inHomes) {
            settle = true
            why = "turar-joy hududi ichida"
        }
        var highway = false
        if (!city && !settle) {
            val ca = Math.floor(lat / CELL).toLong()
            val cb = Math.floor(lon / CELL).toLong()
            loop@ for (x in -1..1) for (y in -1..1) {
                val list = rd[((ca + x) shl 32) xor ((cb + y) and 0xffffffffL)] ?: continue
                for (pt in list) {
                    if (dist(lat, lon, pt[0], pt[1]) <= 70f) {
                        highway = true
                        break@loop
                    }
                }
            }
        }
        val z = when {
            city -> Zone.CITY
            settle -> Zone.SETTLEMENT
            highway -> Zone.HIGHWAY
            else -> Zone.OPEN
        }
        if (z == zone) {
            pendingCount = 0
            return
        }
        // GPS sakrashlaridan himoya: yangi hudud 3 marta ketma-ket (~1.5 s) tasdiqlansa o'zgaradi
        if (z == pending) pendingCount++ else {
            pending = z
            pendingCount = 1
        }
        if (zone != null && pendingCount < 3) return
        zone = z
        pendingCount = 0
        reason = when (z) {
            Zone.HIGHWAY -> "trassadan 70 m ichida"
            Zone.OPEN -> "yaqinda aholi punkti yo'q"
            else -> why
        }
        Diag.log("Hudud: ${z.label} (${z.limit}) — $reason · ${"%.5f".format(lat)},${"%.5f".format(lon)}")
        onChange?.invoke(z)
    }

    /** Nuqta biror turar-joy ko'pburchagi ichidami (nur kesish usuli). */
    private fun insideResidential(pg: Polys, lat: Double, lon: Double): Boolean {
        val ids = pg.grid[key(lat, lon)] ?: return false
        val y = (lat * 1e6).toLong()
        val x = (lon * 1e6).toLong()
        for (id in ids) {
            val s0 = pg.start[id]
            val s1 = pg.start[id + 1]
            var inside = false
            var j = s1 - 1
            for (i in s0 until s1) {
                val yi = pg.lat[i].toLong(); val xi = pg.lon[i].toLong()
                val yj = pg.lat[j].toLong(); val xj = pg.lon[j].toLong()
                if ((yi > y) != (yj > y)) {
                    val xCross = xi + (xj - xi).toDouble() * (y - yi) / (yj - yi).toDouble()
                    if (x < xCross) inside = !inside
                }
                j = i
            }
            if (inside) return true
        }
        return false
    }

    /** Internet bo'lsa — haftada bir marta yangi xaritani yuklab olish (o'zgarmagan bo'lsa yuklanmaydi). */
    fun updateIfDue(ctx: Context) {
        val app = ctx.applicationContext
        val p = app.getSharedPreferences("uz_map", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - p.getLong("checked", 0L) < 7 * 86_400_000L) return
        p.edit().putLong("checked", System.currentTimeMillis()).apply()
        io.execute {
            try {
                val c = URL(UPDATE_URL).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000
                c.readTimeout = 60_000
                p.getString("etag", null)?.let { c.setRequestProperty("If-None-Match", it) }
                when (c.responseCode) {
                    304 -> Diag.log("Oflayn xarita: yangilanish yo'q")
                    200 -> {
                        val tmpFile = File(app.filesDir, "$FILE.new")
                        c.inputStream.use { inp -> tmpFile.outputStream().use { inp.copyTo(it) } }
                        // Tekshirib olamiz: buzilgan fayl ishlatilmaydi
                        tmpFile.inputStream().use { parse(it, "yangilangan") }
                        tmpFile.renameTo(File(app.filesDir, FILE))
                        p.edit().putString("etag", c.getHeaderField("ETag")).apply()
                        Diag.log("Oflayn xarita yangilandi")
                    }
                    else -> p.edit().putLong("checked", 0L).apply()
                }
            } catch (e: Exception) {
                // Internet yo'q yoki uzildi — keyingi safar yana urinamiz
                p.edit().putLong("checked", 0L).apply()
            }
        }
    }
}
