package uz.avtolauncher

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream

/**
 * Ilova ichidagi O'zbekiston xaritasi (uz.pmtiles) — fayl tayyorlash va
 * xarita kataklarini (vektor tile) o'qish. Tezlik hududini aniqlash uchun ham ishlatiladi.
 */
object UzTiles {
    @Volatile var path: String? = null
        private set
    private var copying = false
    private val waiters = ArrayList<(String) -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    /** Yuklab olish holati (0..100), -1 — yuklanmayapti. Xarita oynasida ko'rsatiladi. */
    private const val MAP_SCHEMA = 2

    @Volatile var progress = -1
        private set
    var onProgress: ((Int) -> Unit)? = null

    private fun valid(f: File): Boolean = try {
        f.length() > 1000 && RandomAccessFile(f, "r").use { r ->
            val h = ByteArray(8); r.readFully(h); String(h, 0, 7) == "PMTiles"
        }
    } catch (e: Exception) { false }

    /**
     * O'zbekiston xaritasi ilova bilan birga kelmaydi (APK kichik bo'lishi uchun):
     * birinchi marta internetdan bir marta yuklanadi va keyingi yangilanishlarda saqlanib qoladi.
     */
    fun ensure(ctx: Context, cb: ((String) -> Unit)? = null) {
        path?.let { p -> cb?.invoke(p); return }
        if (cb != null) synchronized(waiters) { waiters.add(cb) }
        if (copying) return
        copying = true
        val app = ctx.applicationContext
        Thread({
            val out = File(app.filesDir, "uz.pmtiles")
            val fresh = File(app.filesDir, "uz.pmtiles.new")
            // Oldingi safar yuklangan yangi versiya — endi almashtiriladi
            if (fresh.exists() && valid(fresh)) { out.delete(); fresh.renameTo(out) }
            var tries = 0
            while (!valid(out)) {
                tries++
                Diag.log("Xarita: O'zbekiston xaritasi yuklanmoqda (${tries}-urinish)…")
                setProgress(0)
                val ok = try { Dl.fetch(Dl.MAP_URL, out) { setProgress(it) } } catch (e: Exception) {
                    Diag.log("Xarita yuklanmadi: $e"); false
                }
                if (ok && valid(out)) {
                    Diag.log("Xarita: yuklandi (${out.length() / 1048576} MB)")
                    break
                }
                setProgress(-2) // internet yo'q — kutilmoqda
                Thread.sleep(if (tries < 5) 20_000L else 60_000L)
            }
            setProgress(-1)
            val p = out.absolutePath
            synchronized(this) { reader = null }
            main.post {
                path = p
                copying = false
                val list = synchronized(waiters) { ArrayList(waiters).also { waiters.clear() } }
                list.forEach { it(p) }
            }
            checkUpdate(app, out, fresh)
        }, "map-load").start()
    }

    private fun setProgress(v: Int) {
        progress = v
        main.post { onProgress?.invoke(v) }
    }

    /** Haftada bir marta: serverda yangi xarita bo'lsa — fonda yuklab qo'yiladi (keyingi ochilishda ishlatiladi). */
    private fun checkUpdate(app: Context, out: File, fresh: File) {
        val prefs = app.getSharedPreferences("map", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        // Xaritaga yangi qatlam qo'shilgan (maktab/bog'cha) — kutmasdan tekshiriladi
        val newSchema = prefs.getInt("schema", 1) < MAP_SCHEMA
        if (!newSchema && now - prefs.getLong("checked", 0) < 7L * 86400_000) return
        try {
            val remote = Dl.remoteSize(Dl.MAP_URL)
            if (remote <= 0) return
            prefs.edit().putLong("checked", now).apply()
            if (remote != out.length()) {
                if (Dl.fetch(Dl.MAP_URL, fresh) { }) {
                    prefs.edit().putInt("schema", MAP_SCHEMA).apply()
                    Diag.log("Xarita: yangi versiya yuklandi — keyingi ochilishda ishlatiladi")
                }
            } else prefs.edit().putInt("schema", MAP_SCHEMA).apply()
        } catch (e: Exception) { }
    }

    // =================== PMTiles o'quvchi ===================

    private class Entry(val id: Long, val offset: Long, val length: Int, val run: Int)

    private class Reader(file: File) {
        val raf = RandomAccessFile(file, "r")
        val rootOff: Long; val rootLen: Int
        val leafOff: Long; val dataOff: Long
        val internalGz: Boolean; val tileGz: Boolean
        val root: List<Entry>
        val leafCache = object : LinkedHashMap<Long, List<Entry>>(16, 0.75f, true) {
            override fun removeEldestEntry(e: MutableMap.MutableEntry<Long, List<Entry>>?) = size > 24
        }

        init {
            val h = ByteArray(127)
            raf.seek(0); raf.readFully(h)
            require(String(h, 0, 7) == "PMTiles" && h[7].toInt() == 3)
            rootOff = le(h, 8); rootLen = le(h, 16).toInt()
            leafOff = le(h, 40); dataOff = le(h, 56)
            internalGz = h[97].toInt() == 2
            tileGz = h[98].toInt() == 2
            root = dir(read(rootOff, rootLen, internalGz))
        }

        fun read(off: Long, len: Int, gz: Boolean): ByteArray {
            val b = ByteArray(len)
            synchronized(raf) { raf.seek(off); raf.readFully(b) }
            return if (gz) GZIPInputStream(ByteArrayInputStream(b)).readBytes() else b
        }

        fun dir(b: ByteArray): List<Entry> {
            val r = Buf(b)
            val n = r.varint().toInt()
            val ids = LongArray(n); val runs = IntArray(n); val lens = IntArray(n); val offs = LongArray(n)
            var last = 0L
            for (i in 0 until n) { last += r.varint(); ids[i] = last }
            for (i in 0 until n) runs[i] = r.varint().toInt()
            for (i in 0 until n) lens[i] = r.varint().toInt()
            for (i in 0 until n) {
                val v = r.varint()
                offs[i] = if (v == 0L && i > 0) offs[i - 1] + lens[i - 1] else v - 1
            }
            return List(n) { Entry(ids[it], offs[it], lens[it], runs[it]) }
        }

        fun find(list: List<Entry>, id: Long): Entry? {
            var lo = 0; var hi = list.size - 1; var best = -1
            while (lo <= hi) {
                val m = (lo + hi) ushr 1
                if (list[m].id <= id) { best = m; lo = m + 1 } else hi = m - 1
            }
            return if (best < 0) null else list[best]
        }

        fun tile(z: Int, x: Int, y: Int): ByteArray? {
            val id = tileId(z, x, y)
            var d = root
            for (depth in 0..3) {
                val e = find(d, id) ?: return null
                if (e.run == 0) {
                    d = leafCache[e.offset] ?: dir(read(leafOff + e.offset, e.length, internalGz)).also { leafCache[e.offset] = it }
                    continue
                }
                if (id >= e.id + e.run) return null
                return read(dataOff + e.offset, e.length, tileGz)
            }
            return null
        }

        private fun le(b: ByteArray, o: Int): Long {
            var v = 0L
            for (i in 7 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xff)
            return v
        }
    }

    fun tileId(z: Int, x0: Int, y0: Int): Long {
        var acc = 0L
        for (a in 0 until z) acc += (1L shl a) * (1L shl a)
        var x = x0.toLong(); var y = y0.toLong()
        var d = 0L
        var s = (1L shl z) / 2
        while (s > 0) {
            val rx = if (x and s > 0) 1L else 0L
            val ry = if (y and s > 0) 1L else 0L
            d += s * s * ((3 * rx) xor ry)
            if (ry == 0L) {
                if (rx == 1L) { x = s - 1 - x; y = s - 1 - y }
                val t = x; x = y; y = t
            }
            s /= 2
        }
        return acc + d
    }

    @Volatile private var reader: Reader? = null

    private fun reader(): Reader? {
        reader?.let { return it }
        val p = path ?: return null
        return synchronized(this) {
            reader ?: try { Reader(File(p)).also { reader = it } } catch (e: Exception) {
                Diag.log("Xarita o'qilmadi: $e"); null
            }
        }
    }

    // =================== Vektor katak (MVT) ===================

    class Feature(val type: Int, val tags: Map<String, Any>, val geom: List<IntArray>) {
        fun str(k: String) = tags[k]?.toString()
        fun int(k: String): Int? = when (val v = tags[k]) {
            is Number -> v.toInt()
            is String -> v.trim().takeWhile { it.isDigit() }.toIntOrNull()
            else -> null
        }
    }

    class Tile(val z: Int, val x: Int, val y: Int, val extent: Int, val layers: Map<String, List<Feature>>)

    private val tileCache = object : LinkedHashMap<Long, Tile>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Long, Tile>?) = size > 12
    }

    /** Katakni o'qish (fon oqimida chaqiriladi). Yo'q bo'lsa — null. */
    fun tile(z: Int, x: Int, y: Int): Tile? {
        val key = tileId(z, x, y)
        synchronized(tileCache) { tileCache[key]?.let { return it } }
        val r = reader() ?: return null
        val raw = try { r.tile(z, x, y) } catch (e: Exception) { null } ?: return null
        val t = try { decode(z, x, y, raw) } catch (e: Exception) { return null }
        synchronized(tileCache) { tileCache[key] = t }
        return t
    }

    private class Buf(val b: ByteArray, var p: Int = 0, val end: Int = b.size) {
        fun more() = p < end
        fun varint(): Long {
            var r = 0L; var s = 0
            while (true) {
                val c = b[p++].toInt() and 0xff
                r = r or ((c and 0x7f).toLong() shl s)
                if (c < 0x80) return r
                s += 7
            }
        }
        fun sub(): Buf { val n = varint().toInt(); val o = Buf(b, p, p + n); p += n; return o }
        fun str(): String { val n = varint().toInt(); val s = String(b, p, n, Charsets.UTF_8); p += n; return s }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> p += 8
                2 -> { val n = varint().toInt(); p += n }
                5 -> p += 4
                else -> throw IllegalStateException("wire $wire")
            }
        }
        fun packed(): IntArray {
            val s = sub(); val out = ArrayList<Int>()
            while (s.more()) out.add(s.varint().toInt())
            return out.toIntArray()
        }
        fun f64(): Double { var v = 0L; for (i in 0 until 8) v = v or ((b[p + i].toLong() and 0xff) shl (8 * i)); p += 8; return Double.fromBits(v) }
        fun f32(): Float { var v = 0; for (i in 0 until 4) v = v or ((b[p + i].toInt() and 0xff) shl (8 * i)); p += 4; return Float.fromBits(v) }
    }

    private fun decode(z: Int, x: Int, y: Int, data: ByteArray): Tile {
        val t = Buf(data)
        val layers = HashMap<String, List<Feature>>()
        var extent = 4096
        while (t.more()) {
            val k = t.varint().toInt()
            if (k ushr 3 != 3) { t.skip(k and 7); continue }
            val l = t.sub()
            var name = ""
            val keys = ArrayList<String>(); val vals = ArrayList<Any>()
            val feats = ArrayList<Buf>()
            while (l.more()) {
                val lk = l.varint().toInt()
                when (lk ushr 3) {
                    1 -> name = l.str()
                    2 -> feats.add(l.sub())
                    3 -> keys.add(l.str())
                    4 -> {
                        val v = l.sub(); var value: Any = ""
                        while (v.more()) {
                            val vk = v.varint().toInt()
                            value = when (vk ushr 3) {
                                1 -> v.str()
                                2 -> v.f32().toDouble()
                                3 -> v.f64()
                                4, 5 -> v.varint()
                                6 -> { val u = v.varint(); (u ushr 1) xor -(u and 1) }
                                7 -> v.varint() != 0L
                                else -> { v.skip(vk and 7); value }
                            }
                        }
                        vals.add(value)
                    }
                    5 -> extent = l.varint().toInt()
                    else -> l.skip(lk and 7)
                }
            }
            val list = ArrayList<Feature>(feats.size)
            for (f in feats) {
                var type = 0; var tags = IntArray(0); var geom = IntArray(0)
                while (f.more()) {
                    val fk = f.varint().toInt()
                    when (fk ushr 3) {
                        2 -> tags = f.packed()
                        3 -> type = f.varint().toInt()
                        4 -> geom = f.packed()
                        else -> f.skip(fk and 7)
                    }
                }
                val m = HashMap<String, Any>()
                var i = 0
                while (i + 1 < tags.size) { m[keys[tags[i]]] = vals[tags[i + 1]]; i += 2 }
                list.add(Feature(type, m, geometry(geom)))
            }
            layers[name] = list
        }
        return Tile(z, x, y, extent, layers)
    }

    /** Geometriya: chiziqlar / halqalar ro'yxati (x0,y0,x1,y1,...) katak koordinatalarida. */
    private fun geometry(g: IntArray): List<IntArray> {
        val out = ArrayList<IntArray>()
        var cur = ArrayList<Int>()
        var x = 0; var y = 0; var i = 0
        while (i < g.size) {
            val cmd = g[i] and 7; val cnt = g[i] ushr 3; i++
            when (cmd) {
                1 -> {
                    if (cur.isNotEmpty()) out.add(cur.toIntArray())
                    cur = ArrayList()
                    repeat(cnt) {
                        x += zz(g[i]); y += zz(g[i + 1]); i += 2
                        cur.add(x); cur.add(y)
                    }
                }
                2 -> repeat(cnt) {
                    x += zz(g[i]); y += zz(g[i + 1]); i += 2
                    cur.add(x); cur.add(y)
                }
                7 -> if (cur.size >= 2) { cur.add(cur[0]); cur.add(cur[1]) }
            }
        }
        if (cur.isNotEmpty()) out.add(cur.toIntArray())
        return out
    }

    private fun zz(n: Int) = (n ushr 1) xor -(n and 1)
}
