package uz.avtolauncher

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * Katta fayllarni (xarita, nutq modeli) internetdan bir marta yuklab olish.
 * Uzilib qolsa — keyingi safar qolgan joyidan davom etadi.
 */
object Dl {
    private const val BASE = "https://github.com/MRtuzilma/github.com-new/releases/download"
    const val MAP_URL = "$BASE/uzmap/uz.pmtiles"
    const val MODEL_URL = "$BASE/uzmodel/model-uz.zip"

    /** Fon oqimida chaqiriladi. progress: 0..100. Muvaffaqiyatli bo'lsa — true. */
    fun fetch(url: String, dest: File, progress: (Int) -> Unit): Boolean {
        val part = File(dest.path + ".part")
        var have = if (part.exists()) part.length() else 0L
        var u = URL(url)
        repeat(6) {
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "AvtoLauncher")
            if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: return false
                c.disconnect()
                u = URL(u, loc)
                return@repeat
            }
            if (code == 416) { // allaqachon to'liq
                c.disconnect()
                return part.renameTo(dest) || part.length() > 0 && dest.exists()
            }
            if (code != 200 && code != 206) {
                Diag.log("Yuklab olish xatosi $code: $url")
                c.disconnect()
                return false
            }
            if (code == 200) have = 0L
            val total = have + c.contentLengthLong.coerceAtLeast(0)
            RandomAccessFile(part, "rw").use { out ->
                out.setLength(have)
                out.seek(have)
                c.inputStream.use { inp ->
                    val buf = ByteArray(128 * 1024)
                    var last = -1
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        have += n
                        if (total > 0) {
                            val pct = (have * 100 / total).toInt()
                            if (pct != last) { last = pct; progress(pct) }
                        }
                    }
                }
            }
            c.disconnect()
            if (total > 0 && have < total) return false
            dest.delete()
            return part.renameTo(dest)
        }
        return false
    }

    /** Serverdagi fayl hajmi (yangilanishni tekshirish uchun), noma'lum bo'lsa -1. */
    fun remoteSize(url: String): Long {
        var u = URL(url)
        repeat(6) {
            val c = u.openConnection() as HttpURLConnection
            c.requestMethod = "HEAD"
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "AvtoLauncher")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: return -1
                c.disconnect()
                u = URL(u, loc)
                return@repeat
            }
            val len = if (code == 200) c.contentLengthLong else -1L
            c.disconnect()
            return len
        }
        return -1
    }
}
