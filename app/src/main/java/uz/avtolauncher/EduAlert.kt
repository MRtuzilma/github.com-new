package uz.avtolauncher

import android.location.Location
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * Maktab va bog'cha oldidan ogohlantirish: xaritadagi maktab/bog'chagacha yo'nalish bo'yicha
 * ~200 m qolganda bir marta "Oldinda maktab bor. Ehtiyot bo'ling!" deyiladi.
 */
object EduAlert {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var busy = false
    private var lastCheck = 0L
    /** Aytilganlar (bir joy 15 daqiqada bir martadan ko'p aytilmaydi). */
    private val said = HashMap<String, Long>()
    private const val Z = 14

    /** kind: "school" yoki "kindergarten". */
    fun check(loc: Location, onAlert: (String) -> Unit) {
        if (UzTiles.path == null || busy) return
        val kmh = if (loc.hasSpeed()) loc.speed * 3.6f else 0f
        if (kmh < 10f || !loc.hasBearing()) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastCheck < 1500) return
        lastCheck = now
        busy = true
        val lat = loc.latitude; val lon = loc.longitude; val brg = loc.bearing.toDouble()
        io.execute {
            val hit = try { find(lat, lon, brg) } catch (e: Exception) { null }
            busy = false
            if (hit != null) main.post { onAlert(hit) }
        }
    }

    private fun find(lat: Double, lon: Double, brg: Double): String? {
        val n = (1 shl Z).toDouble()
        val fx = (lon + 180.0) / 360.0 * n
        val latR = Math.toRadians(lat)
        val fy = (1.0 - Math.log(Math.tan(latR) + 1.0 / Math.cos(latR)) / Math.PI) / 2.0 * n
        val tx = Math.floor(fx).toInt(); val ty = Math.floor(fy).toInt()
        val now = android.os.SystemClock.elapsedRealtime()
        synchronized(said) { said.entries.removeAll { now - it.value > 15 * 60_000L } }
        var best: Pair<Double, String>? = null
        for (ddx in -1..1) for (ddy in -1..1) {
            val t = UzTiles.tile(Z, tx + ddx, ty + ddy) ?: continue
            val ext = t.extent.toDouble()
            val x = (fx - tx) * ext; val y = (fy - ty) * ext
            val mPerUnit = 40075016.686 * Math.cos(latR) / n / ext
            for (f in t.layers["edu"] ?: continue) {
                val g = f.geom.firstOrNull() ?: continue
                if (g.size < 2) continue
                val dxm = (g[0] + ddx * ext - x) * mPerUnit       // sharqqa
                val dym = (g[1] + ddy * ext - y) * mPerUnit       // janubga
                val dist = Math.hypot(dxm, dym)
                if (dist < 25 || dist > 220) continue
                val b = (Math.toDegrees(Math.atan2(dxm, -dym)) + 360) % 360
                var diff = Math.abs(b - brg) % 360
                if (diff > 180) diff = 360 - diff
                if (diff > 30) continue                              // faqat oldinda
                if (dist * Math.sin(Math.toRadians(diff)) > 90) continue // yo'ldan uzoq emas
                val kind = f.str("kind") ?: continue
                val key = "$kind:${(tx + ddx)}:${(ty + ddy)}:${g[0] / 64}:${g[1] / 64}"
                if (synchronized(said) { said.containsKey(key) }) continue
                if (best == null || dist < best!!.first) best = dist to key
            }
        }
        val k = best?.second ?: return null
        synchronized(said) { said[k] = now }
        return k.substringBefore(':')
    }
}
