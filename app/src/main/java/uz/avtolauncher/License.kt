package uz.avtolauncher

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.util.Calendar
import java.util.TimeZone

/**
 * Litsenziya (faollashtirish) tizimi.
 *
 *  • Planshetda ikki harf ko'rsatiladi — planshetning o'z raqamidan (ANDROID_ID) hisoblanadi,
 *    shuning uchun ilova o'chirib qayta o'rnatilsa ham o'sha harflar chiqadi.
 *  • Sotuvchi harflar bo'yicha kod beradi:
 *      85-32     — cheksiz (har doim ishlaydi, qayta o'rnatilganda ham)
 *      1.85-32   — 1 yil, 2.85-32 — 2 yil va h.k. Muddat kod berilgan oydan hisoblanadi,
 *                  shuning uchun qayta o'rnatib muddatni uzaytirib bo'lmaydi.
 *  • Muddat tugasa — kod boshqa ishlamaydi, planshetga yangi ikki harf beriladi.
 *
 * Kod generatori (sotuvchi uchun) — tools/kod_generator.html, xuddi shu hisob bilan ishlaydi.
 */
object License {
    private const val SECRET = "AvtoLauncher|MRT|2026|kod"
    private const val ABC = "ABCDEFGHJKLMNPQRSTUVWXYZ" // I va O yo'q — 1 va 0 bilan adashmasin
    /** Kodsiz bepul sinov (bir marta). Ekran Tarjimon bilan bir xil. */
    const val TRIAL_DAYS = 3

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("lic", Context.MODE_PRIVATE)

    fun fnv(s: String): Long {
        var h = 0x811c9dc5.toInt()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toInt() and 0xff)
            h *= 16777619
        }
        return h.toLong() and 0xffffffffL
    }

    @SuppressLint("HardwareIds")
    private fun deviceKey(ctx: Context): String {
        val id = try { Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID) } catch (e: Exception) { null }
        if (!id.isNullOrBlank() && id != "9774d56d682e549c") return id
        val p = prefs(ctx)
        return p.getString("dev", null) ?: java.util.UUID.randomUUID().toString().also { p.edit().putString("dev", it).apply() }
    }

    fun lettersFor(key: String, gen: Int): String {
        val h = fnv("$key#$gen#harf")
        return "${ABC[(h % 24).toInt()]}${ABC[((h / 24) % 24).toInt()]}"
    }

    fun gen(ctx: Context) = prefs(ctx).getInt("gen", 0)

    /** Hozir ekranda ko'rsatiladigan ikki harf. */
    fun letters(ctx: Context) = lettersFor(deviceKey(ctx), gen(ctx))

    /** Kod: 4 raqam, "85-32" ko'rinishida. years=0 — cheksiz (month e'tiborga olinmaydi). */
    fun code(letters: String, years: Int, month: Int): String {
        val v = fnv("$SECRET|${letters.uppercase()}|$years|${if (years == 0) 0 else month}") % 10000
        val s = "%04d".format(v)
        return s.substring(0, 2) + "-" + s.substring(2)
    }

    /** 2026-yil yanvardan beri o'tgan oylar (UTC). */
    fun monthIndex(ms: Long): Int {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        c.timeInMillis = ms
        return (c.get(Calendar.YEAR) - 2026) * 12 + c.get(Calendar.MONTH)
    }

    private fun monthStart(index: Int): Long {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        c.clear()
        c.set(2026 + Math.floorDiv(index, 12), Math.floorMod(index, 12), 1, 0, 0, 0)
        return c.timeInMillis
    }

    /** Vaqtni orqaga surib aldashdan himoya: ko'rilgan eng so'nggi vaqt eslab qolinadi. */
    fun now(ctx: Context): Long {
        val p = prefs(ctx)
        val seen = p.getLong("seen", 0)
        val t = System.currentTimeMillis()
        if (t > seen) { p.edit().putLong("seen", t).apply(); return t }
        return seen
    }

    /** GPS vaqti (sun'iy yo'ldoshdan — planshet soatiga bog'liq emas). */
    fun seeTime(ctx: Context, gpsMs: Long) {
        if (gpsMs < 1_700_000_000_000L) return
        val p = prefs(ctx)
        if (gpsMs > p.getLong("seen", 0) + 60_000) p.edit().putLong("seen", gpsMs).apply()
    }

    /** Litsenziya amalda (cheksiz yoki muddati tugamagan). Muddat tugagan bo'lsa — yangi harflar beriladi. */
    fun valid(ctx: Context): Boolean {
        val p = prefs(ctx)
        when (p.getString("type", null)) {
            "forever" -> return true
            "trial" -> {
                if (now(ctx) < p.getLong("until", 0)) return true
                p.edit().remove("type").remove("until").putBoolean("trial_over", true).apply()
                Diag.log("Sinov muddati tugadi")
                return false
            }
            "timed" -> {
                if (now(ctx) < p.getLong("until", 0)) return true
                // Muddat tugadi: kod endi ishlamaydi, planshetga yangi ikki harf
                p.edit().remove("type").remove("until").putInt("gen", gen(ctx) + 1).putBoolean("expired", true).apply()
                Diag.log("Litsenziya muddati tugadi")
                return false
            }
        }
        return false
    }

    fun expiredBefore(ctx: Context) = prefs(ctx).getBoolean("expired", false)
    fun trialOver(ctx: Context) = prefs(ctx).getBoolean("trial_over", false)
    fun isTrial(ctx: Context) = prefs(ctx).getString("type", null) == "trial"

    /** Sinov hali ishlatilmaganmi (bir marta beriladi). */
    fun trialAvailable(ctx: Context) = !prefs(ctx).getBoolean("trial_used", false)

    /** 3 kunlik bepul sinovni boshlash. */
    fun startTrial(ctx: Context): Boolean {
        if (!trialAvailable(ctx)) return false
        val until = now(ctx) + TRIAL_DAYS * 86_400_000L
        prefs(ctx).edit().putString("type", "trial").putLong("until", until).putBoolean("trial_used", true).apply()
        Diag.log("Litsenziya: $TRIAL_DAYS kunlik sinov boshlandi")
        return true
    }

    /** Cheksiz bo'lsa — null, muddatli bo'lsa — tugash vaqti (ms). */
    fun until(ctx: Context): Long? = when (prefs(ctx).getString("type", null)) {
        "timed", "trial" -> prefs(ctx).getLong("until", 0)
        else -> null
    }

    fun lockedFor(ctx: Context): Long = (prefs(ctx).getLong("lock", 0) - System.currentTimeMillis()).coerceAtLeast(0)

    sealed class Result {
        class Ok(val forever: Boolean, val until: Long) : Result()
        object Wrong : Result()
        object Expired : Result()
        class Locked(val ms: Long) : Result()
    }

    /** Kiritilgan kodni tekshirish: "85-32", "8532", "1.85-32", "2 85 32" … */
    fun activate(ctx: Context, input: String): Result {
        val p = prefs(ctx)
        lockedFor(ctx).let { if (it > 0) return Result.Locked(it) }
        val digits = input.filter { it.isDigit() }
        if (digits.length < 4 || digits.length > 6) return wrong(ctx)
        val years = if (digits.length > 4) digits.dropLast(4).toInt() else 0
        val c4 = digits.takeLast(4)
        val want = c4.substring(0, 2) + "-" + c4.substring(2)
        val key = deviceKey(ctx)
        val now = now(ctx)
        val nowM = monthIndex(now)
        val g = gen(ctx)
        var expired = false
        for (gg in 0..g + 1) {
            val L = lettersFor(key, gg)
            if (years == 0) {
                if (code(L, 0, 0) == want) {
                    p.edit().putString("type", "forever").remove("until").putInt("fails", 0).putBoolean("expired", false).apply()
                    Diag.log("Litsenziya: cheksiz kod qabul qilindi")
                    return Result.Ok(true, 0)
                }
            } else {
                // Kod berilgan oy: hozirgidan (soat farqi uchun +1) to muddat boshigacha
                for (m in nowM + 1 downTo nowM - 12 * years) {
                    if (code(L, years, m) != want) continue
                    val until = monthStart(m + 12 * years + 1)
                    if (until <= now) { expired = true; continue }
                    p.edit().putString("type", "timed").putLong("until", until).putInt("fails", 0)
                        .putBoolean("expired", false).apply()
                    Diag.log("Litsenziya: $years yillik kod qabul qilindi")
                    return Result.Ok(false, until)
                }
            }
        }
        if (expired) return Result.Expired
        return wrong(ctx)
    }

    private fun wrong(ctx: Context): Result {
        val p = prefs(ctx)
        val f = p.getInt("fails", 0) + 1
        val e = p.edit().putInt("fails", f)
        // 5 marta noto'g'ri — 15 daqiqa kutish (kodni tanlab topishning oldini olish)
        if (f >= 5) e.putInt("fails", 0).putLong("lock", System.currentTimeMillis() + 15 * 60_000L)
        e.apply()
        return if (f >= 5) Result.Locked(15 * 60_000L) else Result.Wrong
    }
}
