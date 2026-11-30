package uz.avtolauncher

/**
 * O'zbekcha gapni buyruqqa aylantirish.
 * Nutq tanish ba'zan so'zni biroz boshqacha yozadi ("youtube ni kattalashtirib", "yandeks ekranni kattalashdi"),
 * shuning uchun so'z boshlari bo'yicha, eng oxirida esa o'xshashlik bo'yicha qidiriladi.
 */
object VoiceCommands {

    enum class Cmd(val label: String) {
        YT_BIG("YouTube'ni kattalashtirish"), YT_SMALL("YouTube'ni kichraytirish"),
        NAV_BIG("Yandex ekranini kattalashtirish"), NAV_SMALL("Yandex ekranini kichraytirish"),
        NEXT("Keyingi qo'shiq"), PREV("Oldingi qo'shiq"), PAUSE("To'xtatish"), PLAY("Davom ettirish"),
        VOL_UP("Ovozni balandlatish"), VOL_DOWN("Ovozni pasaytirish"),
        ROUTE_HOME("Uyga yo'l"), ROUTE_WORK("Ishga yo'l"),
        WEATHER("Ob-havoni aytish"), CLOCK("Katta soat"),
        TELEGRAM("Telegram'ni ochish"), MUSIC("Yandex Musiqa'ni ochish"), RADAR("Antiradar (ContraCam)"),
        BLUETOOTH("Bluetooth sozlamalari"), WIFI("Wi-Fi'ga ulanish"),
        SLEEP("Tinglashni to'xtatish")
    }

    fun norm(s: String): String = s.lowercase()
        .replace('ʻ', '\'').replace('’', '\'').replace('‘', '\'').replace('`', '\'')
        .replace("'", "").replace("-", " ")
        .replace(Regex("\\s+"), " ").trim()

    /** "Madina" chaqirig'i bormi (va undan keyingi qism). */
    fun wake(text: String): String? {
        val t = norm(text)
        val words = t.split(' ')
        val i = words.indexOfFirst { it == "madina" || it == "madinа" || it.startsWith("madin") }
        if (i < 0) return null
        return words.drop(i + 1).joinToString(" ")
    }

    fun match(text: String): Cmd? {
        val t = norm(text)
        if (t.isBlank()) return null
        val w = t.split(' ')
        fun has(vararg p: String) = w.any { x -> p.any { x.startsWith(it) } }
        val yt = has("yout", "yutub", "yotub", "yotib", "video", "klip")
        val nav = has("yandeks", "yandex", "navigat", "xarita", "karta")
        val big = has("katta", "kengay", "toliq")
        val small = has("kichra", "kichik", "kichray", "joyiga")
        val music = has("musiqa", "muzika", "muzik", "musik")
        return when {
            yt && big -> Cmd.YT_BIG
            yt && small -> Cmd.YT_SMALL
            nav && big && !music -> Cmd.NAV_BIG
            nav && small && !music -> Cmd.NAV_SMALL
            has("telegram", "telegrm") -> Cmd.TELEGRAM
            music -> Cmd.MUSIC
            t.contains("radar") || has("kontra", "kontrakam", "contra") -> Cmd.RADAR
            has("keyingi", "otkaz", "keyingisi") -> Cmd.NEXT
            has("oldingi", "oldingisi") -> Cmd.PREV
            has("toxtat", "toxta", "pauza", "stop") -> Cmd.PAUSE
            has("davom", "qoy", "oyna", "yoq") && !has("ovoz") -> Cmd.PLAY
            has("ovoz") && has("baland", "oshir", "kotar", "kuchay") -> Cmd.VOL_UP
            has("ovoz") && has("pas", "kamay", "sekin") -> Cmd.VOL_DOWN
            has("uyga", "uyimga", "uyda") -> Cmd.ROUTE_HOME
            has("ishga", "ishxona", "ishimga") -> Cmd.ROUTE_WORK
            t.contains("havo") -> Cmd.WEATHER
            has("soat", "vaqt") -> Cmd.CLOCK
            has("vayfay", "vay", "wifi", "internet") -> Cmd.WIFI
            has("blu", "bluetooth", "blutuz", "blyutuz", "bulut", "bilet", "blet") -> Cmd.BLUETOOTH
            has("tinglama", "uxla", "jim") -> Cmd.SLEEP
            else -> fuzzy(t)
        }
    }

    // Tanib bo'lmagan so'zlar uchun — o'xshashlik bo'yicha (masalan "pantera dardni och" ≈ "antiradarni och")
    private val SAMPLES = listOf(
        "antiradarni och" to Cmd.RADAR, "kontrakamni och" to Cmd.RADAR,
        "bluetoothga ulan" to Cmd.BLUETOOTH, "blutuzga ulan" to Cmd.BLUETOOTH,
        "vayfayga ulan" to Cmd.WIFI, "telegramni och" to Cmd.TELEGRAM,
        "yandeks musiqani och" to Cmd.MUSIC
    )

    private fun fuzzy(t: String): Cmd? {
        val a = t.replace(" ", "")
        var best: Cmd? = null
        var bestR = 0.0
        for ((s, c) in SAMPLES) {
            val b = s.replace(" ", "")
            val r = 1.0 - lev(a, b).toDouble() / maxOf(a.length, b.length)
            if (r > bestR) {
                bestR = r
                best = c
            }
        }
        return if (bestR >= 0.62) best else null
    }

    private fun lev(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]
            d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }
}
