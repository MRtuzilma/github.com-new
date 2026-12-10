// Nur Soat ilovasidan olingan mustaqil modul: ob-havoni o'zbekcha ovozda aytish.
// Paket nomini o'z loyihangiznikiga o'zgartiring (masalan: package uz.avtolauncher).
package uz.avtolauncher

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

/**
 * ObHavoOvoz — ob-havoni olib, o'zbekcha ovozda aytadi.
 *
 * Ishlatish (masalan Activity yoki Service ichida):
 *     ObHavoOvoz.aytish(context, lat = 41.5506, lon = 60.6317, soatBilan = true)
 *
 * Aytadi: «Soat o'n ikki bo'ldi. Havo olti daraja. Sovuq, issiq kiyinishni unutmang.
 *          Qor yog'ish ehtimoli bor. Yo'lda ehtiyot bo'ling.»
 *
 * Kerak: AndroidManifest'da <uses-permission android:name="android.permission.INTERNET" />
 * Ovoz yozuvlari: app/src/main/assets/voice/ (index.json + v001.ogg/mp3 ...)
 */
object ObHavoOvoz {

    /** Hozirgi ob-havo */
    class HavoMalumot(
        val harorat: Int,
        val seziladi: Int,
        val kod: Int,
        val shamol: Double,
        val keyingiKodlar: List<Int>
    )

    private val main = Handler(Looper.getMainLooper())

    // ---------------- Asosiy funksiya ----------------

    /**
     * Ob-havoni yuklab, ovozda aytadi. Tarmoq ishi alohida oqimda bajariladi.
     * @param soatBilan true bo'lsa, avval «Soat ... bo'ldi» deydi
     * @param natija ixtiyoriy: ob-havo ma'lumoti (ekranda ko'rsatish uchun), xato bo'lsa null
     */
    fun aytish(
        ctx: Context, lat: Double, lon: Double, soatBilan: Boolean = false,
        natija: ((HavoMalumot?) -> Unit)? = null
    ) {
        val app = ctx.applicationContext
        Thread {
            val w = try { yuklash(lat, lon) } catch (e: Exception) { null }
            main.post {
                natija?.invoke(w)
                if (w != null) {
                    val list = ArrayList<String>()
                    if (soatBilan) list.add(soatGapi(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)))
                    list.addAll(gaplar(w))
                    Ovoz.ayt(app, list)
                }
            }
        }.start()
    }

    /** Aytiladigan gaplar ro'yxati (ovoz yozuvlariga aynan mos) */
    fun gaplar(w: HavoMalumot): List<String> {
        val list = ArrayList<String>()
        list.add("Havo " + son(w.harorat) + " daraja.")
        list.addAll(tavsiya(w))
        return list
    }

    // ---------------- Ob-havo (Open-Meteo, bepul, kalitsiz) ----------------

    fun yuklash(lat: Double, lon: Double): HavoMalumot {
        val path = "api.open-meteo.com/v1/forecast?latitude=" + String.format(Locale.US, "%.4f", lat) +
            "&longitude=" + String.format(Locale.US, "%.4f", lon) +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
            "&hourly=weather_code&wind_speed_unit=ms&timezone=auto&forecast_days=2"
        val js = try { get("https://$path") } catch (e: Exception) { get("http://$path") }
        val o = JSONObject(js)
        val c = o.getJSONObject("current")
        val hr = o.getJSONObject("hourly")
        val times = hr.getJSONArray("time")
        val codes = hr.getJSONArray("weather_code")
        val nowKey = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US).format(java.util.Date())
        var idx = -1
        for (k in 0 until times.length()) {
            if (times.getString(k).startsWith(nowKey)) {
                idx = k
                break
            }
        }
        val next = ArrayList<Int>()
        if (idx >= 0) {
            val last = minOf(idx + 6, codes.length() - 1)
            var k = idx + 1
            while (k <= last) {
                next.add(codes.optInt(k, 3))
                k++
            }
        }
        return HavoMalumot(
            harorat = c.getDouble("temperature_2m").roundToInt(),
            seziladi = c.optDouble("apparent_temperature", c.getDouble("temperature_2m")).roundToInt(),
            kod = c.optInt("weather_code", 3),
            shamol = c.optDouble("wind_speed_10m", 0.0),
            keyingiKodlar = next
        )
    }

    private fun get(u: String): String {
        val conn = URL(u).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        try {
            if (conn.responseCode != 200) throw java.io.IOException("HTTP " + conn.responseCode)
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    // Ob-havo turi
    private const val QOR = 1
    private const val YOMGIR = 2
    private const val MOMAQALDIROQ = 3
    private const val TUMAN = 4
    private const val BOSHQA = 0

    private fun tur(code: Int): Int = when (code) {
        45, 48 -> TUMAN
        in 51..67, in 80..82 -> YOMGIR
        in 71..77, 85, 86 -> QOR
        in 95..99 -> MOMAQALDIROQ
        else -> BOSHQA
    }

    /** Ob-havo holati matni (ekranda ko'rsatish uchun) */
    fun tavsif(code: Int): String = when (code) {
        0 -> "Ochiq osmon"
        1 -> "Asosan ochiq"
        2 -> "Qisman bulutli"
        3 -> "Bulutli"
        45, 48 -> "Tuman"
        51, 53, 55 -> "Mayda yomg'ir"
        56, 57, 66, 67 -> "Muzli yomg'ir"
        61 -> "Yengil yomg'ir"
        63 -> "Yomg'ir"
        65 -> "Kuchli yomg'ir"
        71 -> "Yengil qor"
        73 -> "Qor yog'moqda"
        75 -> "Kuchli qor"
        77 -> "Mayda qor"
        80, 81 -> "Jala"
        82 -> "Kuchli jala"
        85, 86 -> "Qorli jala"
        95 -> "Momaqaldiroq"
        96, 99 -> "Do'l va momaqaldiroq"
        else -> "Ob-havo"
    }

    /** Tavsiya gaplari — Nur Soat bilan aynan bir xil (ovoz yozuvlari shularga mos) */
    fun tavsiya(w: HavoMalumot): List<String> {
        val t = w.seziladi
        val parts = ArrayList<String>()
        when {
            t <= 0 -> parts.add("Juda sovuq, qalin kiyinishni unutmang.")
            t <= 10 -> parts.add("Sovuq, issiq kiyinishni unutmang.")
            t <= 17 -> parts.add("Salqin, ustingizga kurtka oling.")
            t >= 33 -> parts.add("Issiq, ko'proq suv iching.")
            else -> { }
        }
        val now = tur(w.kod)
        val soon = w.keyingiKodlar.take(6).map { tur(it) }
        when {
            now == QOR || soon.contains(QOR) -> parts.add("Qor yog'ish ehtimoli bor. Yo'lda ehtiyot bo'ling.")
            now == MOMAQALDIROQ || soon.contains(MOMAQALDIROQ) -> parts.add("Momaqaldiroq bo'lish ehtimoli bor. Ehtiyot bo'ling.")
            now == YOMGIR || soon.contains(YOMGIR) -> parts.add("Yomg'ir yog'ish ehtimoli bor. Soyabon olishni unutmang.")
            now == TUMAN -> parts.add("Tuman tushgan. Yo'lda ehtiyot bo'ling.")
            else -> { }
        }
        if (w.shamol >= 10.0) parts.add("Kuchli shamol esmoqda.")
        return parts
    }

    // ---------------- O'zbekcha sonlar ----------------

    private val ones = arrayOf("nol", "bir", "ikki", "uch", "to'rt", "besh", "olti", "yetti", "sakkiz", "to'qqiz")
    private val tens = arrayOf("", "o'n", "yigirma", "o'ttiz", "qirq", "ellik", "oltmish", "yetmish", "sakson", "to'qson")

    fun son(n: Int): String {
        if (n < 0) return "minus " + son(-n)
        if (n < 10) return ones[n]
        if (n < 100) {
            val t = tens[n / 10]
            val o = n % 10
            return if (o == 0) t else t + " " + ones[o]
        }
        return n.toString()
    }

    fun soatGapi(h: Int): String = when (h) {
        0 -> "Yarim tun. Soat o'n ikki bo'ldi."
        12 -> "Soat o'n ikki bo'ldi. Tush vaqti."
        else -> "Soat " + son(h) + " bo'ldi."
    }

    // ---------------- Ovoz ijrochisi ----------------

    /**
     * assets/voice/index.json dagi yozuvlarni ketma-ket ijro etadi.
     * Faqat bitta ovoz: yozuvi yo'q gap tashlab ketiladi (telefon ovoziga o'tmaydi).
     */
    object Ovoz {
        private val h = Handler(Looper.getMainLooper())
        private var index: Map<String, String>? = null
        private var player: MediaPlayer? = null
        private var gen = 0

        private fun loadIndex(ctx: Context): Map<String, String> {
            index?.let { return it }
            val m = HashMap<String, String>()
            try {
                val js = ctx.assets.open("voice/index.json").bufferedReader().use { it.readText() }
                val o = JSONObject(js)
                val keys = o.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    m[k] = o.getString(k)
                }
            } catch (e: Exception) { }
            index = m
            return m
        }

        /** Gapni yozuv nomiga moslash (Nur Soat bilan bir xil qoida) */
        fun key(s0: String): String {
            val s = s0.lowercase(Locale.ROOT)
                .replace('‘', '\'').replace('’', '\'').replace('ʻ', '\'')
                .replace('ʼ', '\'').replace('`', '\'')
            val sb = StringBuilder()
            var space = false
            for (c in s) {
                if (c.isLetterOrDigit() || c == '\'' || c == '-') {
                    if (space && sb.isNotEmpty()) sb.append(' ')
                    sb.append(c)
                    space = false
                } else {
                    space = true
                }
            }
            return sb.toString()
        }

        fun toxtat() {
            gen++
            try { player?.release() } catch (e: Exception) { }
            player = null
            finish()
        }

        /** Gap boshlanishida / tugaganda (musiqani pasaytirish va qaytarish uchun). */
        var onStart: (() -> Unit)? = null
        var onEnd: (() -> Unit)? = null
        private var speaking = false
        private var focusReq: Any? = null

        private fun begin(app: Context) {
            if (speaking) return
            speaking = true
            try { onStart?.invoke() } catch (e: Exception) { }
            // Boshqa ilovalar (Yandex Musiqa va h.k.) ovozini pasaytiradi
            try {
                val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    val r = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .build()
                    am.requestAudioFocus(r)
                    focusReq = r
                }
            } catch (e: Exception) { }
            focusApp = app
        }

        private var focusApp: Context? = null

        private fun finish() {
            if (!speaking) return
            speaking = false
            try {
                val am = focusApp?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val r = focusReq
                if (am != null && r != null && android.os.Build.VERSION.SDK_INT >= 26)
                    am.abandonAudioFocusRequest(r as android.media.AudioFocusRequest)
            } catch (e: Exception) { }
            focusReq = null
            try { onEnd?.invoke() } catch (e: Exception) { }
        }

        /** Gaplarni aytish: avval yoqimli «ding», keyin gaplar */
        fun ayt(ctx: Context, gaplar: List<String>, ding: Boolean = true, pauza: Long = 400L) {
            val app = ctx.applicationContext
            val idx = loadIndex(app)
            toxtat()
            val my = ++gen
            begin(app)
            val delay = if (ding) Qongiroq.chal() else 0L
            h.postDelayed({ playAt(app, idx, gaplar, 0, pauza, my) }, delay)
        }

        private fun playAt(app: Context, idx: Map<String, String>, list: List<String>, i: Int, pauza: Long, my: Int) {
            if (my != gen) return
            if (i >= list.size) { finish(); return }
            val next = Runnable { h.postDelayed({ playAt(app, idx, list, i + 1, pauza, my) }, pauza) }
            val file = idx[key(list[i])]
            if (file == null) {
                next.run()
                return
            }
            try {
                val mp = MediaPlayer()
                val afd = app.assets.openFd("voice/$file")
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                @Suppress("DEPRECATION")
                mp.setAudioStreamType(AudioManager.STREAM_MUSIC)
                mp.setOnCompletionListener { m ->
                    m.release()
                    if (player === m) player = null
                    if (my == gen) next.run()
                }
                mp.setOnErrorListener { m, _, _ ->
                    m.release()
                    if (player === m) player = null
                    if (my == gen) next.run()
                    true
                }
                mp.prepare()
                player = mp
                mp.start()
            } catch (e: Exception) {
                next.run()
            }
        }
    }

    /** Yoqimli «ding-dong» (fayl kerak emas) */
    object Qongiroq {
        fun chal(): Long {
            return try {
                val sr = 22050
                val dur = 1.9
                val n = (sr * dur).toInt()
                val buf = ShortArray(n)
                val freqs = doubleArrayOf(1318.51, 1046.50)
                val starts = doubleArrayOf(0.0, 0.45)
                for (i in 0 until n) {
                    val t = i.toDouble() / sr
                    var v = 0.0
                    for (k in freqs.indices) {
                        val tt = t - starts[k]
                        if (tt < 0) continue
                        val env = Math.exp(-tt * 3.0) * Math.min(1.0, tt * 200.0)
                        val f = freqs[k]
                        v += env * (Math.sin(2 * Math.PI * f * tt) +
                            0.35 * Math.sin(2 * Math.PI * f * 2.01 * tt) +
                            0.12 * Math.sin(2 * Math.PI * f * 3.0 * tt))
                    }
                    buf[i] = (v * 0.27 * 32767.0).coerceIn(-32767.0, 32767.0).toInt().toShort()
                }
                @Suppress("DEPRECATION")
                val track = AudioTrack(
                    AudioManager.STREAM_MUSIC, sr, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, n * 2, AudioTrack.MODE_STATIC
                )
                track.write(buf, 0, n)
                track.play()
                Handler(Looper.getMainLooper()).postDelayed({
                    try { track.release() } catch (e: Exception) { }
                }, (dur * 1000).toLong() + 500L)
                (dur * 1000).toLong() - 200L
            } catch (e: Exception) {
                0L
            }
        }
    }
}
