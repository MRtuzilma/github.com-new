package uz.avtolauncher

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale

/**
 * Ob-havoni o'zbekcha ovoz chiqarib aytish:
 *  "Bugun birinchi dekabr, soat to'qqiz o'n besh. Hozir havo sakkiz daraja, bulutli. ...
 *   Havo sovuq. Issiq kiyinishni unutmang. Oq yo'l!"
 *
 * Planshetlarda odatda o'zbek ovozi yo'q — o'zbek ovozi bo'lsa lotincha matn o'qitiladi,
 * bo'lmasa matn rus ovozi to'g'ri o'qiy oladigan kirillcha harflar bilan yoziladi.
 */
object WeatherVoice {

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    @Volatile private var busy = false
    private var lastAuto = 0L

    /** Internet ulanganda avtomatik (20 daqiqada ko'pi bilan bir marta). */
    fun auto(ctx: Context, lat: Double, lon: Double) {
        val now = System.currentTimeMillis()
        if (now - lastAuto < 20 * 60_000L) return
        lastAuto = now
        say(ctx, lat, lon)
    }

    /** Ob-havo yozuviga bosilganda. Gapirayotgan bo'lsa — to'xtatadi. */
    fun say(ctx: Context, lat: Double, lon: Double) {
        if (busy) {
            stop()
            return
        }
        busy = true
        val app = ctx.applicationContext
        Thread {
            val f = try {
                fetch(lat, lon)
            } catch (e: Exception) {
                null
            }
            main.post {
                if (f == null) {
                    busy = false
                    Diag.log("Ob-havo ovozi: ma'lumot olinmadi")
                    return@post
                }
                speak(app, f)
            }
        }.start()
    }

    fun stop() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Exception) {
        }
        tts = null
        busy = false
    }

    // =================== Ma'lumot ===================

    private class F(
        val temp: Double, val code: Int, val wind: Double,
        val max: Double, val min: Double, val precip: Int, val snow: Double, val dayCode: Int
    )

    private fun fetch(lat: Double, lon: Double): F {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f" +
                    "&current=temperature_2m,weather_code,wind_speed_10m" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,snowfall_sum" +
                    "&timezone=auto&forecast_days=1",
            lat, lon
        )
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 10000
        val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val cur = j.getJSONObject("current")
        val d = j.getJSONObject("daily")
        fun first(k: String) = d.optJSONArray(k)?.optDouble(0, Double.NaN) ?: Double.NaN
        return F(
            temp = cur.getDouble("temperature_2m"),
            code = cur.optInt("weather_code", 0),
            wind = cur.optDouble("wind_speed_10m", 0.0),
            max = first("temperature_2m_max"),
            min = first("temperature_2m_min"),
            precip = first("precipitation_probability_max").let { if (it.isNaN()) 0 else it.toInt() },
            snow = first("snowfall_sum").let { if (it.isNaN()) 0.0 else it },
            dayCode = d.optJSONArray("weather_code")?.optInt(0, 0) ?: 0
        )
    }

    // =================== Matn ===================

    /** Ikki xil yozuv: lotin (o'zbek ovozi uchun) va rus ovozi o'qiy oladigan kirill. */
    private class W(val lat: String, val cyr: String)

    private val ONES = arrayOf(
        W("nol", "нол"), W("bir", "бир"), W("ikki", "икки"), W("uch", "уч"), W("to'rt", "турт"),
        W("besh", "беш"), W("olti", "олти"), W("yetti", "етти"), W("sakkiz", "саккиз"), W("to'qqiz", "туккиз")
    )
    private val TENS = arrayOf(
        W("", ""), W("o'n", "ун"), W("yigirma", "йигирма"), W("o'ttiz", "уттиз"), W("qirq", "кирк"),
        W("ellik", "эллик"), W("oltmish", "олтмиш"), W("yetmish", "етмиш"), W("sakson", "саксон"), W("to'qson", "туксон")
    )
    private val MONTHS = arrayOf(
        W("yanvar", "январ"), W("fevral", "феврал"), W("mart", "март"), W("aprel", "апрел"),
        W("may", "май"), W("iyun", "июн"), W("iyul", "июл"), W("avgust", "август"),
        W("sentabr", "сентябр"), W("oktabr", "октябр"), W("noyabr", "ноябр"), W("dekabr", "декабр")
    )

    private fun num(n0: Int, cyr: Boolean): String {
        val n = Math.abs(n0)
        val parts = ArrayList<String>()
        if (n >= 100) {
            if (n / 100 > 1) parts.add(pick(ONES[n / 100], cyr))
            parts.add(if (cyr) "юз" else "yuz")
        }
        val r = n % 100
        if (r >= 10) parts.add(pick(TENS[r / 10], cyr))
        if (r % 10 != 0 || n == 0) parts.add(pick(ONES[r % 10], cyr))
        val s = parts.joinToString(" ")
        return if (n0 < 0) (if (cyr) "минус " else "minus ") + s else s
    }

    private fun ordinal(n: Int, cyr: Boolean): String {
        val w = num(n, cyr)
        val vowel = w.last().lowercaseChar() in (if (cyr) "аеиоуэюя" else "aeiou")
        return w + if (cyr) (if (vowel) "нчи" else "инчи") else (if (vowel) "nchi" else "inchi")
    }

    private fun pick(w: W, cyr: Boolean) = if (cyr) w.cyr else w.lat

    private fun condition(code: Int): W = when (code) {
        0 -> W("ochiq, quyoshli", "очик, куёшли")
        1, 2 -> W("qisman bulutli", "кисман булутли")
        3 -> W("bulutli", "булутли")
        45, 48 -> W("tumanli", "туманли")
        51, 53, 55, 56, 57 -> W("mayda yomg'ir yog'yapti", "майда ёмгир ёгяпти")
        61, 63, 65, 66, 67, 80, 81, 82 -> W("yomg'ir yog'yapti", "ёмгир ёгяпти")
        71, 73, 75, 77, 85, 86 -> W("qor yog'yapti", "кор ёгяпти")
        95, 96, 99 -> W("momaqaldiroq", "момакалдирок")
        else -> W("bulutli", "булутли")
    }

    private fun isSnow(c: Int) = c in 71..77 || c == 85 || c == 86
    private fun isRain(c: Int) = c in 51..67 || c in 80..82
    private fun isStorm(c: Int) = c >= 95
    private fun isFog(c: Int) = c == 45 || c == 48

    private fun text(f: F, cyr: Boolean): String {
        val cal = Calendar.getInstance()
        val sb = StringBuilder()
        fun add(lat: String, c: String) {
            sb.append(if (cyr) c else lat).append(' ')
        }
        val day = ordinal(cal.get(Calendar.DAY_OF_MONTH), cyr)
        val month = pick(MONTHS[cal.get(Calendar.MONTH)], cyr)
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        val time = num(h, cyr) + if (m > 0) " " + num(m, cyr) else ""
        add("Bugun $day $month, soat $time.", "Бугун $day $month, соат $time.")

        val t = Math.round(f.temp).toInt()
        val cond = condition(f.code)
        add("Hozir havo ${num(t, false)} daraja, ${cond.lat}.", "Хозир хаво ${num(t, true)} даража, ${cond.cyr}.")
        if (!f.max.isNaN() && !f.min.isNaN()) {
            val mx = Math.round(f.max).toInt()
            val mn = Math.round(f.min).toInt()
            add(
                "Kun davomida harorat ${num(mn, false)} dan ${num(mx, false)} darajagacha.",
                "Кун давомида харорат ${num(mn, true)} дан ${num(mx, true)} даражагача."
            )
        }

        // --- Ogohlantirish va maslahatlar ---
        val snowToday = f.snow > 0.05 || isSnow(f.dayCode) || isSnow(f.code)
        val rainToday = !snowToday && (f.precip >= 50 || isRain(f.dayCode) || isRain(f.code))
        when {
            snowToday -> add(
                "Bugun qor yog'ishi kutilyapti. Yo'llar sirpanchiq bo'ladi, tezlikni kamaytiring va masofani saqlang.",
                "Бугун кор ёгиши кутиляпти. Йуллар сирпанчик булади, тезликни камайтиринг ва масофани сакланг."
            )
            rainToday -> add(
                "Bugun yomg'ir yog'ishi kutilyapti. Yo'l ho'l bo'ladi, ehtiyot bo'lib haydang.",
                "Бугун ёмгир ёгиши кутиляпти. Йул хул булади, эхтиёт булиб хайданг."
            )
        }
        if (isStorm(f.code) || isStorm(f.dayCode)) add(
            "Momaqaldiroq kutilyapti, ehtiyot bo'ling.", "Момакалдирок кутиляпти, эхтиёт булинг."
        )
        if (isFog(f.code)) add(
            "Tuman tushgan, ko'rinish kam. Faralarni yoqing va sekin haydang.",
            "Туман тушган, куриниш кам. Фараларни ёкинг ва секин хайданг."
        )
        if (!snowToday && (!f.min.isNaN() && f.min <= 0 || f.temp <= 1)) add(
            "Yo'llarda muzlash bo'lishi mumkin, ehtiyot bo'ling.",
            "Йулларда музлаш булиши мумкин, эхтиёт булинг."
        )
        if (f.wind >= 40) add("Kuchli shamol esyapti, ehtiyot bo'ling.", "Кучли шамол эсяпти, эхтиёт булинг.")
        when {
            f.temp <= 10 -> add("Havo sovuq. Issiq kiyinishni unutmang.", "Хаво совук. Иссик кийинишни унутманг.")
            f.temp >= 35 -> add(
                "Havo juda issiq. Suv ichishni unutmang.", "Хаво жуда иссик. Сув ичишни унутманг."
            )
            f.temp in 18.0..28.0 && !rainToday && !snowToday -> add("Havo yoqimli.", "Хаво ёкимли.")
        }
        add("Oq yo'l!", "Ок йул!")
        return sb.toString().trim()
    }

    // =================== Ovoz ===================

    private var focusReq: AudioFocusRequest? = null

    private fun speak(app: Context, f: F) {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        tts = TextToSpeech(app) { status ->
            val t = tts
            if (status != TextToSpeech.SUCCESS || t == null) {
                busy = false
                Diag.log("Ob-havo ovozi: planshetda nutq dasturi ishlamadi")
                return@TextToSpeech
            }
            val uz = Locale("uz", "UZ")
            val cyr = t.isLanguageAvailable(uz) < TextToSpeech.LANG_AVAILABLE
            t.language = if (cyr) Locale("ru", "RU") else uz
            t.setSpeechRate(0.92f)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) = main.post { finish(am) }.let { }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) = main.post { finish(am) }.let { }
            })
            requestFocus(am)
            val msg = text(f, cyr)
            Diag.log("Ob-havo aytilmoqda (${if (cyr) "rus ovozi" else "o'zbek ovozi"})")
            t.speak(msg, TextToSpeech.QUEUE_FLUSH, android.os.Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            }, "obhavo")
        }
    }

    /** Gapirayotganda YouTube ovozi pasayadi (to'xtamaydi). */
    private fun requestFocus(am: AudioManager) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                    ).build()
                focusReq = r
                am.requestAudioFocus(r)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        } catch (e: Exception) {
        }
    }

    private fun finish(am: AudioManager) {
        try {
            if (Build.VERSION.SDK_INT >= 26) focusReq?.let { am.abandonAudioFocusRequest(it) }
            else @Suppress("DEPRECATION") am.abandonAudioFocus(null)
        } catch (e: Exception) {
        }
        stop()
    }
}
