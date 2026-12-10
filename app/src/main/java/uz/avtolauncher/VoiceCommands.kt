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
        BLUETOOTH("Bluetooth sozlamalari"), WIFI("Wi-Fi'ga ulanish"),
        SPEED_SAY("Tezlikni aytish"), TRIP_SAY("Yurilgan yo'lni aytish"), OIL_SAY("Moy almashtirishgacha"),
        TIME_SAY("Soat necha"), DATE_SAY("Bugungi sana"), THANKS("Rahmat"), SLEEP("10 daqiqa jim turish"),
        SAVE_HOME("Uy manzilini saqlash"), SAVE_WORK("Ish manzilini saqlash"),
        MUTE("Ovozni o'chirish"), UNMUTE("Ovozni qaytarish"), VOL_SET("Ovozni foizga qo'yish"),
        SEEK_FWD("Oldinga surish"), SEEK_BACK("Orqaga surish"), RESTART("Qo'shiqni boshidan"),
        YT_HOME("YouTube bosh sahifasi"), BG_TOGGLE("Fon rejimi"), NAV_BACK("Navigator'ni qaytarish"),
        BRIGHT_UP("Yorqinlikni oshirish"), BRIGHT_DOWN("Yorqinlikni pasaytirish"), BRIGHT_MAX("Yorqinlik maksimal"),
        THEME_DAY("Kunduzgi rejim"), THEME_NIGHT("Tungi rejim"), SCREEN_OFF("Ekranni o'chirish / bloklash"),
        OPEN_APP("Ilovani nomi bilan ochish"), REPEAT("Yana (oxirgi buyruq)")
    }

    /** Buyruq va (qidiruv uchun) matn. arg = "" — qidiruv so'zini keyingi gapda kutish. */
    data class Action(val cmd: Cmd, val arg: String? = null)

    fun norm(s: String): String = s.lowercase()
        .replace('ʻ', '\'').replace('’', '\'').replace('‘', '\'').replace('`', '\'')
        .replace("'", "").replace("-", " ").replace(",", " ").replace(".", " ")
        .replace(Regex("\\s+"), " ").trim()

    /** "Madina" chaqirig'i bormi — bo'lsa, undan keyingi qism. "Medina", "Modina", "ma dina" ham qabul qilinadi. */
    fun wake(text: String): String? {
        val words = tokens(text)
        val i = words.indexOfFirst { isWake(it) }
        if (i < 0) return null
        return words.drop(i + 1).joinToString(" ")
    }

    private fun isWake(w: String) = w.startsWith("madin") ||
            (w.length in 5..8 && lev(w.take(6), "madina") <= 1) || w == "madinajon" || isChevy(w)

    /** "Chevrolet", "ayim Chevrolet", "shevrolet", "shevrole", "shivrolet"… ham chaqiradi. */
    private fun isChevy(w: String): Boolean {
        if (w.length < 6) return false
        val x = w.replace("ch", "sh").replace("ç", "sh").replace("w", "v")
        if (Regex("^sh[aeiy]v[i]?r[ao]l").containsMatchIn(x)) return true
        return x.length in 6..11 && lev(x.take(9), "shevrolet") <= 2
    }

    /**
     * So'zlarga ajratish + nutq tanish bo'lib yuborgan so'zlarni birlashtirish:
     * "you tube" → "youtube", "ma dina" → "madina", "tele gram" → "telegram".
     */
    private val JOIN_STEMS = listOf("youtub", "yutub", "yotub", "utub", "telegram", "bluetooth", "blutuz", "navigator", "vayfay", "yandeks", "madina", "shevrolet", "chevrolet")

    fun tokens(text: String): List<String> {
        val w = norm(text).split(' ').filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        var i = 0
        while (i < w.size) {
            if (i + 1 < w.size) {
                val j = w[i] + w[i + 1]
                if (JOIN_STEMS.any { st -> similarStart(j, st) } && JOIN_STEMS.none { st -> similarStart(w[i], st) }) {
                    out.add(j)
                    i += 2
                    continue
                }
            }
            out.add(w[i])
            i++
        }
        return out
    }

    /** So'z boshi shu o'zakka o'xshashmi (1–2 harf xato bo'lsa ham): "yootube" ≈ "youtub", "telegiram" ≈ "telegram". */
    private fun similarStart(w: String, stem: String): Boolean {
        if (w.startsWith(stem)) return true
        if (stem.length < 5 || w.length < stem.length - 1) return false
        val tol = if (stem.length >= 7) 2 else 1
        for (len in (stem.length - 1)..(stem.length + 1)) {
            if (len > w.length) continue
            if (lev(w.take(len), stem) <= tol) return true
        }
        return false
    }

    /** Qisqa o'zaklar — aniq boshlanish; uzun o'zaklar — o'xshashlik bilan. */
    private fun f(w: String, vararg stems: String) = stems.any { if (it.length >= 5) similarStart(w, it) else w.startsWith(it) }

    // --- So'z turlari ---
    private fun p(w: String, vararg pre: String) = pre.any { w.startsWith(it) }
    private fun isYt(w: String) = p(w, "yout", "yutub", "yotub", "yutib", "yotib", "utub", "yuotub", "yootub", "yutyub", "yutup", "yotup", "video", "klip") ||
            f(w, "youtube", "yutubni", "yotubni")
    private fun isNav(w: String) = p(w, "yandeks", "yandex", "navigat", "xarita", "karta") || f(w, "yandeks", "navigator")
    private fun isBt(w: String) = p(w, "blu", "bluetooth", "blutuz", "blyutuz", "bulut", "bilet", "blet", "bt", "biti", "tortish", "blyu") || f(w, "bluetooth", "blutuz")
    private fun isEkran(w: String) = p(w, "ekran", "ikran")
    private fun isSound(w: String) = p(w, "ovoz", "zvuk", "tovush", "ovuz", "zuk", "ruk", "yuk")
    private fun isSong(w: String) = p(w, "qoshiq", "qoshig", "koshiq", "musiqa", "muzik", "musik", "video")
    private fun isMusicApp(w: String) = p(w, "musiqa", "muzika", "muzik", "musik")
    private fun isBright(w: String) = p(w, "yorqin", "yoruq", "yorug", "yarqin", "yarkost", "svet")

    private val ONES = listOf("nol", "bir", "ikki", "uch", "tort", "besh", "olti", "yetti", "sakkiz", "toqqiz")
    private val TENS = listOf("", "on", "yigirma", "ottiz", "qirq", "ellik", "oltmish", "yetmish", "sakson", "toqson")

    /** "ellik", "yetmish besh", "yuz", "50" → son. Topilmasa null. */
    fun parseNum(ws: List<String>): Int? {
        var total = 0
        var any = false
        for (x0 in ws) {
            val x = x0.removeSuffix("ga").removeSuffix("ta")
            val d = x.toIntOrNull()
            if (d != null) {
                total += d
                any = true
                continue
            }
            val t = TENS.indexOf(x)
            val o = ONES.indexOf(x)
            when {
                x.startsWith("yuz") -> { total = (if (total == 0) 1 else total) * 100; any = true }
                t > 0 -> { total += t * 10; any = true }
                o >= 0 -> { total += o; any = true }
            }
        }
        return if (any) total else null
    }

    fun parse(text: String): List<Action> {
        val t = norm(text)
        if (t.isBlank()) return emptyList()
        val w = tokens(t)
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
            val sentence = w
            when {
                p(x, "jim") -> add(Cmd.SLEEP)
                x == "yana" && w.size <= 3 && out.isEmpty() -> add(Cmd.REPEAT)
                p(x, "almash", "yoqmadi", "yoqmayapti") && !sentence.any { p(it, "moy") } && !ctxHas(i) { isBright(it) } -> add(Cmd.NEXT)
                (x == "ot" || x == "oting") && (ctxHas(i) { isSong(it) || p(it, "keyingi") }) -> add(Cmd.NEXT)
                p(x, "kopay") -> add(if (ctxHas(i) { isBright(it) }) Cmd.BRIGHT_UP else Cmd.VOL_UP)
                p(x, "pastroq", "sekinroq", "pastlat") -> add(if (ctxHas(i) { isBright(it) }) Cmd.BRIGHT_DOWN else Cmd.VOL_DOWN)
                p(x, "blokla", "bloka", "qulfla", "blok", "zablok", "bulok") -> add(Cmd.SCREEN_OFF)
                p(x, "rahmat", "raxmat", "tashakkur") -> add(Cmd.THANKS)
                p(x, "saqla") -> when {
                    ctxHas(i) { it == "uy" || p(it, "uyni", "uyim", "uyning") } -> add(Cmd.SAVE_HOME)
                    ctxHas(i) { it == "ish" || p(it, "ishxona", "ishni") } -> add(Cmd.SAVE_WORK)
                    else -> fired = false
                }
                p(x, "kunduz") -> add(Cmd.THEME_DAY)
                p(x, "tungi") && !ctxHas(i) { p(it, "xayrli") } -> add(Cmd.THEME_NIGHT)
                p(x, "fonda", "fonga", "fon") -> add(Cmd.BG_TOGGLE)
                p(x, "qaytadan", "boshidan") -> add(Cmd.RESTART)
                p(x, "sahifa") && ctxHas(i) { isYt(it) || p(it, "bosh") } -> add(Cmd.YT_HOME)
                p(x, "maksimal", "eng") && sentence.any { isBright(it) } -> add(Cmd.BRIGHT_MAX)
                p(x, "foiz", "protsent") && sentence.any { isSound(it) } -> {
                    val n = parseNum(ctx(i).filterNot { isSound(it) })
                    if (n != null) add(Cmd.VOL_SET, n.coerceIn(0, 100).toString()) else fired = false
                }
                p(x, "necha", "qancha", "nechchi", "nechi") && !p(x, "nechanchi") -> when {
                    ctxHas(i) { p(it, "soat", "vaqt") } -> add(Cmd.TIME_SAY)
                    ctxHas(i) { p(it, "tezlik") } -> add(Cmd.SPEED_SAY)
                    ctxHas(i) { p(it, "moy") } || sentence.any { p(it, "moy") } -> add(Cmd.OIL_SAY)
                    sentence.any { p(it, "yurd", "probeg", "kilometr", "yol") } -> add(Cmd.TRIP_SAY)
                    else -> fired = false
                }
                p(x, "nechanchi", "sana") -> add(Cmd.DATE_SAY)
                p(x, "yurd", "probeg") -> add(Cmd.TRIP_SAY)
                p(x, "qoldi") && sentence.any { p(it, "moy") } -> add(Cmd.OIL_SAY)
                p(x, "ayt", "gapir") && ctxHas(i) { p(it, "tezlik") } -> add(Cmd.SPEED_SAY)
                p(x, "ayt", "gapir") && ctxHas(i) { p(it, "soat", "vaqt") } -> add(Cmd.TIME_SAY)
                p(x, "ayt", "gapir") && ctxHas(i) { p(it, "sana", "kun") } -> add(Cmd.DATE_SAY)
                p(x, "ayt", "gapir") && ctxHas(i) { p(it, "moy") } -> add(Cmd.OIL_SAY)
                p(x, "soniya", "sekund") -> {
                    val back = sentence.any { p(it, "orqaga", "ortga") }
                    add(if (back) Cmd.SEEK_BACK else Cmd.SEEK_FWD, (parseNum(ctx(i)) ?: 10).toString())
                }
                // "oldinga" (oldingi emas!) — videoni oldinga surish
                p(x, "oldinga") && !sentence.any { p(it, "soniya", "sekund") } && !sentence.any { isNav(it) } ->
                    add(Cmd.SEEK_FWD, (parseNum(ctx(i)) ?: 10).toString())
                // YouTube'dan qidirish: "YouTube'dan xorazmcha qo'shiqlar qidir" yoki "YouTube'dan qidir" (keyin aytiladi)
                p(x, "qidir", "izla", "kidir", "kidar", "qidar", "qedir", "qidiruv") || x == "top" || x == "toping" || x == "topgin" -> {
                    val q = (ctx(i) + w.drop(i + 1)).filterNot {
                        isYt(it) || it == "dan" || p(it, "qidir", "izla", "kidir", "kidar", "top", "madin", "menga", "iltimos", "ber")
                    }
                    // "qo'shiq qidir" — nimani qidirishni keyin so'raymiz (umumiy so'zning o'zi qidirilmaydi)
                    val generic = q.all { p(it, "qoshiq", "musiqa", "muzika", "video", "klip", "narsa", "biror", "bitta") }
                    add(Cmd.YT_SEARCH, if (generic) "" else q.joinToString(" "))
                    return out // qidiruvdan keyingi so'zlar — qidiruv matni
                }
                p(x, "katta", "kengay", "toliq") || f(x, "kattalashtir", "kattalash") -> when {
                    ctxHas(i) { isNav(it) } -> add(Cmd.NAV_BIG)
                    ctxHas(i) { p(it, "soat", "vaqt") } -> add(Cmd.CLOCK)
                    else -> add(Cmd.YT_BIG) // "ekranni kattalashtir" — YouTube
                }
                p(x, "kichra", "kichik", "kichray", "joyiga") || f(x, "kichraytir") -> if (ctxHas(i) { isNav(it) }) add(Cmd.NAV_SMALL) else add(Cmd.YT_SMALL)
                p(x, "korsat", "kursat", "korsa") || f(x, "korsatib") -> when {
                    ctxHas(i) { p(it, "batare", "zaryad", "quvvat", "akkum") } -> add(Cmd.SHOW_BATTERY)
                    ctxHas(i) { isSound(it) } -> add(Cmd.SHOW_VOLUME)
                    ctxHas(i) { p(it, "soat", "vaqt") } -> add(Cmd.CLOCK)
                    ctxHas(i) { p(it, "havo", "obhavo") } -> add(Cmd.WEATHER)
                    ctxHas(i) { p(it, "menyu", "ilova") } -> add(Cmd.APPS)
                    else -> fired = false
                }
                // "ovoz balandligini ko'rsat" — ko'rsatish, balandlatish emas
                p(x, "baland", "oshir", "kotar", "kota", "katar", "kuchay", "qattiq") && w.drop(i + 1).take(2).any { p(it, "korsat", "kursat") } -> fired = false
                p(x, "baland", "oshir", "kotar", "kota", "katar", "kuchay", "qattiq") -> add(if (ctxHas(i) { isBright(it) }) Cmd.BRIGHT_UP else Cmd.VOL_UP)
                p(x, "pasay", "kamay", "sekinla", "pastla") -> add(if (ctxHas(i) { isBright(it) }) Cmd.BRIGHT_DOWN else Cmd.VOL_DOWN)
                // "o'chir" ko'pincha "ochar", "ochiq" bo'lib eshitiladi
                p(x, "ochir", "uchir", "ochar", "ochiq", "uchar") -> when {
                    btEkran -> add(Cmd.BTEKRAN_OFF)
                    ctxHas(i) { isSound(it) } -> add(Cmd.MUTE)
                    ctxHas(i) { isEkran(it) } -> add(Cmd.SCREEN_OFF)
                    else -> add(Cmd.PAUSE)
                }
                p(x, "toxtat", "toxta", "pauza", "stop", "tuxtat") || f(x, "toxtat") -> add(Cmd.PAUSE)
                p(x, "davom") -> add(Cmd.PLAY)
                p(x, "keyingi", "otkaz", "otkiz", "utkaz", "kiyingi", "otgach", "otkazib", "utqaz", "otqaz") || f(x, "keyingi") ||
                        ((x == "otga" || x == "otka") && ctxHas(i) { isSong(it) }) -> add(Cmd.NEXT)
                p(x, "oldingi", "avvalgi") -> if (sentence.any { p(it, "soniya", "sekund") }) fired = false else add(Cmd.PREV)
                p(x, "qaytar", "orqaga") -> {
                    val last = out.lastOrNull()?.cmd
                    when {
                        sentence.any { p(it, "soniya", "sekund") } -> fired = false
                        ctxHas(i) { isSound(it) } -> add(Cmd.UNMUTE)
                        ctxHas(i) { isNav(it) } -> add(Cmd.NAV_BACK)
                        last == Cmd.YT_SMALL || last == Cmd.NAV_SMALL || last == Cmd.PREV -> fired = true
                        else -> add(Cmd.PREV)
                    }
                }
                // "qo'shiqni qo'y" — davom; "keyingi qo'shiqni qo'y" — faqat keyingisi (qo'shimcha "davom" emas)
                (x == "qoy" || p(x, "qoyib", "qoying", "qoygin") || ((x == "oy" || x == "qol") && (ctxHas(i) { isSong(it) || p(it, "boshidan", "qaytadan") }))) -> {
                    val last = out.lastOrNull()?.cmd
                    val extra = ctx(i).filterNot { isSong(it) || p(it, "boshqa", "bitta", "biror", "menga", "iltimos", "shu", "yana") || isYt(it) }
                    when {
                        last == Cmd.NEXT || last == Cmd.PREV || last == Cmd.RESTART -> fired = true
                        // "o'zbekcha qo'shiq qo'y", "Sherali Jo'rayev qo'shiqlarini qo'y" — YouTube'dan qidirib qo'yadi
                        ctxHas(i) { isSong(it) } && extra.isNotEmpty() ->
                            add(Cmd.YT_SEARCH, (extra + ctx(i).filter { isSong(it) }.take(1)).joinToString(" "))
                        ctxHas(i) { p(it, "boshqa") } -> add(Cmd.NEXT)
                        ctxHas(i) { isSong(it) } || ctx(i).isEmpty() -> add(Cmd.PLAY)
                        else -> fired = false
                    }
                }
                p(x, "uyga", "uyimga") -> add(Cmd.ROUTE_HOME)
                p(x, "ishga", "ishxona", "ishimga") -> add(Cmd.ROUTE_WORK)
                (p(x, "och", "ochib", "oching", "ochgin") && !p(x, "ochga")) || x == "yoq" || p(x, "yoqib", "yoqing", "yoqgin", "yoqsang") -> {
                    val open = p(x, "och")
                    when {
                        btEkran -> add(Cmd.BTEKRAN_ON)
                        !open && ctxHas(i) { isSound(it) } -> add(Cmd.UNMUTE)
                        open && ctxHas(i) { isNav(it) } && !ctxHas(i) { isMusicApp(it) } -> add(Cmd.NAV_BACK)
                        ctxHas(i) { p(it, "telegram", "telegrm", "tilegram") || f(it, "telegram") } -> add(Cmd.TELEGRAM)
                        ctxHas(i) { isMusicApp(it) } && ctxHas(i) { isNav(it) || p(it, "yandeks") } -> add(Cmd.MUSIC)
                        ctxHas(i) { it.contains("radar") || it.contains("rada") || p(it, "kontra", "contra", "anti", "antal", "andh", "davr") } -> add(Cmd.RADAR)
                        ctxHas(i) { p(it, "menyu", "ilova") } -> add(Cmd.APPS)
                        open && ctxHas(i) { isMusicApp(it) } -> add(Cmd.MUSIC)
                        !open && (ctxHas(i) { isSong(it) } || ctx(i).isEmpty()) -> add(Cmd.PLAY)
                        else -> fuzzy(ctx(i).joinToString(" ") + " och")?.let { add(it) } ?: run {
                            // Istalgan ilova nomi bilan: "Instagramni och", "kamerani och"
                            val name = ctx(i).joinToString(" ") { it.removeSuffix("ning").removeSuffix("ni") }.trim()
                            if (open && name.isNotEmpty()) add(Cmd.OPEN_APP, name) else fired = false
                        }
                    }
                }
                p(x, "ulan", "ula", "ulag", "olan", "olar") -> when {
                    ctxHas(i) { p(it, "vayfay", "vay", "wifi", "internet", "vifi", "vazifa") } -> add(Cmd.WIFI)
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

    /** Bir nechta taxmindan eng yaxshisini tanlash: aniq buyruqli taxmin "ilovani nomi bilan ochish" dan ustun. */
    fun best(texts: List<String>): List<Action> {
        val parsed = texts.map { parse(it) }.filter { it.isNotEmpty() }
        return parsed.firstOrNull { acts -> acts.none { it.cmd == Cmd.OPEN_APP } } ?: parsed.firstOrNull() ?: emptyList()
    }

    /** Eski chaqiruvlar uchun: birinchi buyruq. */
    fun match(text: String): Cmd? = parse(text).firstOrNull()?.cmd

    // Tanib bo'lmagan so'zlar uchun — o'xshashlik bo'yicha (masalan "pantera dardni och" ≈ "antiradarni och")
    private val SAMPLES = listOf(
        "antiradarni och" to Cmd.RADAR, "kontrakamni och" to Cmd.RADAR,
        "bluetoothga ulan" to Cmd.BLUETOOTH, "blutuzga ulan" to Cmd.BLUETOOTH,
        "vayfayga ulan" to Cmd.WIFI,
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
