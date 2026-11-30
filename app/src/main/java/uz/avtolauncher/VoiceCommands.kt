package uz.avtolauncher

/**
 * O'zbekcha gapni buyruq(lar)ga aylantirish.
 *  • Bir gapda bir nechta buyruq bo'lishi mumkin: "Telegramni och, ovozni balandlat, Bluetoothga ulan".
 *  • Har bir buyruqni turlicha aytish mumkin ("qo'shiqni o'chir" = "qo'shiqni to'xtat").
 *  • Nutq tanish so'zni biroz boshqacha yozsa ham ("yutubni kattalashtirib", "kattalashdi") — so'z boshlari bo'yicha topiladi.
 * O'zbek tilida fe'l gap oxirida keladi — shuning uchun har bir fe'l (och, kattalashtir, o'chir...) o'zidan oldingi
 * so'zlarga qarab qaysi buyruq ekanini aniqlaydi.
 */
object VoiceCommands {

    enum class Cmd(val label: String) {
        YT_BIG("YouTube'ni kattalashtirish"), YT_SMALL("YouTube'ni kichraytirish"),
        NAV_BIG("Yandex ekranini kattalashtirish"), NAV_SMALL("Yandex ekranini kichraytirish"),
        NEXT("Keyingi qo'shiq"), PREV("Oldingi qo'shiq"), PAUSE("To'xtatish"), PLAY("Davom ettirish"),
        VOL_UP("Ovozni balandlatish"), VOL_DOWN("Ovozni pasaytirish"),
        SHOW_BATTERY("Batareya foizini ko'rsatish"), SHOW_VOLUME("Ovoz balandligini ko'rsatish"),
        ROUTE_HOME("Uyga yo'l"), ROUTE_WORK("Ishga yo'l"),
        WEATHER("Ob-havoni aytish"), CLOCK("Katta soat"), APPS("Ilovalar menyusi"),
        TELEGRAM("Telegram'ni ochish"), MUSIC("Yandex Musiqa'ni ochish"), RADAR("Antiradar (ContraCam)"),
        BTEKRAN_ON("BT Ekran'ni yoqish"), BTEKRAN_OFF("BT Ekran'ni o'chirish"),
        YT_SEARCH("YouTube'dan qidirish"),
        BLUETOOTH("Bluetooth sozlamalari"), WIFI("Wi-Fi'ga ulanish")
    }

    /** Buyruq va (qidiruv uchun) matn. arg = "" — qidiruv so'zini keyingi gapda kutish. */
    data class Action(val cmd: Cmd, val arg: String? = null)

    fun norm(s: String): String = s.lowercase()
        .replace('ʻ', '\'').replace('’', '\'').replace('‘', '\'').replace('`', '\'')
        .replace("'", "").replace("-", " ").replace(",", " ").replace(".", " ")
        .replace(Regex("\\s+"), " ").trim()

    /** "Madina" chaqirig'i bormi — bo'lsa, undan keyingi qism. */
    fun wake(text: String): String? {
        val words = norm(text).split(' ')
        val i = words.indexOfFirst { it.startsWith("madin") || it == "medina" }
        if (i < 0) return null
        return words.drop(i + 1).joinToString(" ")
    }

    // --- So'z turlari ---
    private fun p(w: String, vararg pre: String) = pre.any { w.startsWith(it) }
    private fun isYt(w: String) = p(w, "yout", "yutub", "yotub", "yutib", "yotib", "utub", "yuotub", "video", "klip")
    private fun isNav(w: String) = p(w, "yandeks", "yandex", "navigat", "xarita", "karta")
    private fun isBt(w: String) = p(w, "blu", "bluetooth", "blutuz", "blyutuz", "bulut", "bilet", "blet", "bt", "biti", "bitе")
    private fun isEkran(w: String) = p(w, "ekran", "ikran")
    private fun isSound(w: String) = p(w, "ovoz", "zvuk", "tovush", "ovuz")
    private fun isSong(w: String) = p(w, "qoshiq", "qoshig", "koshiq", "musiqa", "muzik", "musik", "video")
    private fun isMusicApp(w: String) = p(w, "musiqa", "muzika", "muzik", "musik")

    fun parse(text: String): List<Action> {
        val t = norm(text)
        if (t.isBlank()) return emptyList()
        val w = t.split(' ')
        val out = ArrayList<Action>()
        var start = 0 // joriy gap bo'lagining boshi
        fun ctx(i: Int) = w.subList(start, i)
        fun ctxHas(i: Int, f: (String) -> Boolean) = ctx(i).any(f)
        fun add(c: Cmd, arg: String? = null) {
            if (out.lastOrNull()?.cmd != c) out.add(Action(c, arg))
        }

        for (i in w.indices) {
            val x = w[i]
            val btEkran = ctxHas(i) { isEkran(it) } && (ctxHas(i) { isBt(it) } || ctxHas(i) { it.startsWith("bitekran") })
            var fired = true
            when {
                // YouTube'dan qidirish: "YouTube'dan xorazmcha qo'shiqlar qidir" yoki "YouTube'dan qidir" (keyin aytiladi)
                p(x, "qidir", "izla", "top") && !p(x, "topshir") -> {
                    val q = (ctx(i) + w.drop(i + 1)).filterNot { isYt(it) || it == "dan" || p(it, "qidir", "izla") || p(it, "madin") }
                    add(Cmd.YT_SEARCH, q.joinToString(" "))
                    return out // qidiruvdan keyingi so'zlar — qidiruv matni
                }
                p(x, "katta", "kengay", "toliq") -> when {
                    ctxHas(i) { isNav(it) } -> add(Cmd.NAV_BIG)
                    ctxHas(i) { p(it, "soat", "vaqt") } -> add(Cmd.CLOCK)
                    else -> add(Cmd.YT_BIG) // "ekranni kattalashtir" — YouTube
                }
                p(x, "kichra", "kichik", "kichray", "joyiga") -> if (ctxHas(i) { isNav(it) }) add(Cmd.NAV_SMALL) else add(Cmd.YT_SMALL)
                p(x, "korsat", "kursat", "korsa") -> when {
                    ctxHas(i) { p(it, "batare", "zaryad", "quvvat", "akkum") } -> add(Cmd.SHOW_BATTERY)
                    ctxHas(i) { isSound(it) } -> add(Cmd.SHOW_VOLUME)
                    ctxHas(i) { p(it, "soat", "vaqt") } -> add(Cmd.CLOCK)
                    ctxHas(i) { p(it, "havo", "obhavo") } -> add(Cmd.WEATHER)
                    ctxHas(i) { p(it, "menyu", "ilova") } -> add(Cmd.APPS)
                    else -> fired = false
                }
                // "ovoz balandligini ko'rsat" — ko'rsatish, balandlatish emas
                p(x, "baland", "oshir", "kotar", "kuchay", "qattiq") && w.drop(i + 1).take(2).any { p(it, "korsat", "kursat") } -> fired = false
                p(x, "baland", "oshir", "kotar", "kuchay", "qattiq") -> add(Cmd.VOL_UP)
                p(x, "pasay", "kamay", "sekinla", "pastla") -> add(Cmd.VOL_DOWN)
                p(x, "ochir", "uchir") -> if (btEkran) add(Cmd.BTEKRAN_OFF) else add(Cmd.PAUSE)
                p(x, "toxtat", "toxta", "pauza", "stop") -> add(Cmd.PAUSE)
                p(x, "davom") -> add(Cmd.PLAY)
                p(x, "keyingi", "otkaz", "otkiz", "utkaz") -> add(Cmd.NEXT)
                p(x, "oldingi", "avvalgi") -> add(Cmd.PREV)
                p(x, "qaytar", "orqaga") -> {
                    val last = out.lastOrNull()?.cmd
                    if (last == Cmd.YT_SMALL || last == Cmd.NAV_SMALL || last == Cmd.PREV) fired = true else add(Cmd.PREV)
                }
                // "qo'shiqni qo'y" — davom; "keyingi qo'shiqni qo'y" — faqat keyingisi (qo'shimcha "davom" emas)
                (x == "qoy" || p(x, "qoyib", "qoying", "qoygin")) -> {
                    val last = out.lastOrNull()?.cmd
                    if (last == Cmd.NEXT || last == Cmd.PREV) fired = true
                    else if (ctxHas(i) { isSong(it) } || ctx(i).isEmpty()) add(Cmd.PLAY) else fired = false
                }
                p(x, "uyga", "uyimga") -> add(Cmd.ROUTE_HOME)
                p(x, "ishga", "ishxona", "ishimga") -> add(Cmd.ROUTE_WORK)
                p(x, "och", "ochib", "oching", "ochgin") || x == "yoq" || p(x, "yoqib", "yoqing", "yoqgin", "yoqsang") -> {
                    val open = p(x, "och")
                    when {
                        btEkran -> add(Cmd.BTEKRAN_ON)
                        ctxHas(i) { p(it, "telegram", "telegrm", "tilegram") } -> add(Cmd.TELEGRAM)
                        ctxHas(i) { isMusicApp(it) } && ctxHas(i) { isNav(it) || p(it, "yandeks") } -> add(Cmd.MUSIC)
                        ctxHas(i) { it.contains("radar") || p(it, "kontra", "contra") } -> add(Cmd.RADAR)
                        ctxHas(i) { p(it, "menyu", "ilova") } -> add(Cmd.APPS)
                        open && ctxHas(i) { isMusicApp(it) } -> add(Cmd.MUSIC)
                        !open && (ctxHas(i) { isSong(it) } || ctx(i).isEmpty()) -> add(Cmd.PLAY)
                        else -> fuzzy(ctx(i).joinToString(" ") + " och")?.let { add(it) } ?: run { fired = false }
                    }
                }
                p(x, "ulan", "ula", "ulag") -> when {
                    ctxHas(i) { p(it, "vayfay", "vay", "wifi", "internet", "vifi") } -> add(Cmd.WIFI)
                    ctxHas(i) { isBt(it) } -> add(Cmd.BLUETOOTH)
                    else -> fuzzy(ctx(i).joinToString(" ") + " ulan")?.let { add(it) } ?: run { fired = false }
                }
                p(x, "ayt") && ctxHas(i) { p(it, "havo", "obhavo") } -> add(Cmd.WEATHER)
                else -> fired = false
            }
            if (fired) start = i + 1
        }

        // Fe'lsiz qisqa buyruqlar: "ob-havo", "soat", "telegram", "menyu"...
        if (out.isEmpty()) {
            val rest = w
            when {
                rest.any { p(it, "havo", "obhavo") } -> add(Cmd.WEATHER)
                rest.any { p(it, "soat", "vaqt") } -> add(Cmd.CLOCK)
                rest.any { p(it, "telegram") } -> add(Cmd.TELEGRAM)
                rest.any { p(it, "menyu", "ilovalar") } -> add(Cmd.APPS)
                rest.any { p(it, "batare", "zaryad") } -> add(Cmd.SHOW_BATTERY)
                rest.any { isYt(it) } && rest.any { p(it, "katta") } -> add(Cmd.YT_BIG)
                else -> fuzzy(t)?.let { add(it) }
            }
        }
        return out
    }

    /** Eski chaqiruvlar uchun: birinchi buyruq. */
    fun match(text: String): Cmd? = parse(text).firstOrNull()?.cmd

    // Tanib bo'lmagan so'zlar uchun — o'xshashlik bo'yicha (masalan "pantera dardni och" ≈ "antiradarni och")
    private val SAMPLES = listOf(
        "antiradarni och" to Cmd.RADAR, "kontrakamni och" to Cmd.RADAR,
        "bluetoothga ulan" to Cmd.BLUETOOTH, "blutuzga ulan" to Cmd.BLUETOOTH,
        "vayfayga ulan" to Cmd.WIFI, "telegramni och" to Cmd.TELEGRAM,
        "yandeks musiqani och" to Cmd.MUSIC, "ilovalar menyusini och" to Cmd.APPS
    )

    private fun fuzzy(t0: String): Cmd? {
        val a = norm(t0).replace(" ", "")
        if (a.length < 5) return null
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
