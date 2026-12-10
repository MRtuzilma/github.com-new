package uz.avtolauncher

import android.location.Location
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * Mashinani yo'lga "yopishtirish" (map matching): GPS nuqtasi eng yaqin mos yo'lga tortiladi,
 * yo'nalish esa yo'l chizig'i bo'yicha olinadi — mashina yo'lga parallel yuradi, titramaydi.
 */
object RoadSnap {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private const val Z = 14

    class Snap(val lat: Double, val lon: Double, val bearing: Float, val onRoad: Boolean)

    /** Oxirgi yo'l yo'nalishi — chorrahalarda boshqa yo'lga sakrab o'tmaslik uchun. */
    @Volatile private var lastRoadBearing = -1f

    fun snap(l: Location, gpsBearing: Float, cb: (Snap) -> Unit) {
        if (UzTiles.path == null) { cb(Snap(l.latitude, l.longitude, gpsBearing, false)); return }
        val lat = l.latitude; val lon = l.longitude
        val kmh = if (l.hasSpeed()) l.speed * 3.6f else 0f
        val acc = if (l.hasAccuracy()) l.accuracy else 15f
        io.execute {
            val r = try { find(lat, lon, gpsBearing, kmh, acc) } catch (e: Exception) { null }
            val res = r ?: Snap(lat, lon, gpsBearing, false)
            if (res.onRoad) lastRoadBearing = res.bearing
            main.post { cb(res) }
        }
    }

    private fun angDiff(a: Double, b: Double): Double {
        var d = Math.abs(a - b) % 360.0
        if (d > 180) d = 360 - d
        return d
    }

    private fun find(lat: Double, lon: Double, brg: Float, kmh: Float, acc: Float): Snap? {
        val n = (1 shl Z).toDouble()
        val fx = (lon + 180.0) / 360.0 * n
        val latR = Math.toRadians(lat)
        val fy = (1.0 - Math.log(Math.tan(latR) + 1.0 / Math.cos(latR)) / Math.PI) / 2.0 * n
        val tx = Math.floor(fx).toInt(); val ty = Math.floor(fy).toInt()
        val t = UzTiles.tile(Z, tx, ty) ?: return null
        val ext = t.extent.toDouble()
        val x = (fx - tx) * ext; val y = (fy - ty) * ext
        val mPerUnit = 40075016.686 * Math.cos(latR) / n / ext
        val maxDist = (20.0 + acc.coerceAtMost(30f)).coerceAtMost(40.0)
        val ref = if (brg >= 0f) brg.toDouble() else lastRoadBearing.toDouble()

        var bestScore = Double.MAX_VALUE
        var bx = 0.0; var by = 0.0; var bBear = 0.0
        for (f in t.layers["roads"] ?: return null) {
            val k = f.str("kind") ?: continue
            if (k == "rail") continue
            // Tez yurganda hovli/xizmat yo'llariga yopishmaymiz
            if (kmh > 40f && (k == "service" || k == "living_street")) continue
            for (line in f.geom) {
                var i = 0
                while (i + 3 < line.size) {
                    val ax = line[i].toDouble(); val ay = line[i + 1].toDouble()
                    val dx = line[i + 2] - ax; val dy = line[i + 3] - ay
                    i += 2
                    val l2 = dx * dx + dy * dy
                    if (l2 <= 0.0) continue
                    val u = (((x - ax) * dx + (y - ay) * dy) / l2).coerceIn(0.0, 1.0)
                    val px = ax + u * dx; val py = ay + u * dy
                    val d = Math.hypot(px - x, py - y) * mPerUnit
                    if (d > maxDist) continue
                    // Yo'l chizig'ining yo'nalishi (ikki tomondan harakatga mosini olamiz)
                    var segB = (Math.toDegrees(Math.atan2(dx, -dy)) + 360.0) % 360.0
                    var score = d
                    if (ref >= 0) {
                        if (angDiff(segB, ref) > 90) segB = (segB + 180) % 360
                        val diff = angDiff(segB, ref)
                        if (diff > 45) continue                 // ko'ndalang yo'l — chorraha
                        score += diff * 0.5                      // yo'nalishi yaqinrog'i afzal
                    }
                    if (score < bestScore) {
                        bestScore = score; bx = px; by = py; bBear = segB
                    }
                }
            }
        }
        if (bestScore == Double.MAX_VALUE) return null
        val gx = (tx + bx / ext) / n
        val gy = (ty + by / ext) / n
        val sLon = gx * 360.0 - 180.0
        val sLat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * gy))))
        return Snap(sLat, sLon, bBear.toFloat(), true)
    }
}
