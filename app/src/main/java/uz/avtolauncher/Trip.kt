package uz.avtolauncher

import android.content.Context
import android.location.Location

/**
 * Yo'l statistikasi: umumiy probeg (ilova o'rnatilgandan beri), joriy safar
 * (mashina 30 daqiqadan ko'p turgandan keyin yangi safar boshlanadi), o'rtacha va eng yuqori tezlik, yo'ldagi vaqt.
 * Masofa GPS nuqtalari orasidagi masofa yig'indisi sifatida hisoblanadi.
 */
object Trip {

    data class Stats(
        val totalKm: Double,
        val tripKm: Double,
        val todayKm: Double,
        val movingMs: Long,
        val maxKmh: Float,
        val tripStart: Long
    ) {
        val avgKmh: Double get() = if (movingMs > 60_000) tripKm / (movingMs / 3_600_000.0) else 0.0
    }

    private const val MIN_SPEED_KMH = 3f      // to'xtab turganda GPS "sakrashini" hisoblamaymiz
    private const val MAX_ACCURACY_M = 35f
    private const val MAX_GAP_MS = 30_000L    // uzoq uzilishdan keyingi nuqtani bog'lamaymiz

    private var last: Location? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("trip", Context.MODE_PRIVATE)

    /** Mahalliy (O'zbekiston vaqti bo'yicha) kun raqami — "Bugun" yarim tunda yangilanadi. */
    private fun today(): Long {
        val now = System.currentTimeMillis()
        return (now + java.util.TimeZone.getDefault().getOffset(now)) / 86_400_000L
    }

    // Har GPS nuqtasida diskka yozish planshetni sekinlashtirardi — endi xotirada yig'ib,
    // har 10 soniyada (yoki launcher yopilganda) bir marta yoziladi.
    private var pendKm = 0.0
    private var pendMs = 0L
    private var pendMax = 0f
    private var lastFlush = 0L
    private var lastFixMem = 0L

    @Synchronized
    fun flush(ctx: Context) {
        lastFlush = System.currentTimeMillis()
        if (pendKm <= 0.0 && pendMs == 0L && pendMax == 0f) return
        val km = pendKm
        val p = prefs(ctx)
        val day = today()
        val todayKm = if (p.getLong("today_day", -1) == day) p.getFloat("today_km", 0f) else 0f
        p.edit()
            .putFloat("total_km", (p.getFloat("total_km", 0f) + km).toFloat())
            .putFloat("trip_km", (p.getFloat("trip_km", 0f) + km).toFloat())
            .putLong("today_day", day)
            .putFloat("today_km", (todayKm + km).toFloat())
            .putLong("moving_ms", p.getLong("moving_ms", 0L) + pendMs)
            .putFloat("max_kmh", maxOf(p.getFloat("max_kmh", 0f), pendMax))
            .putLong("last_fix", lastFixMem)
            .apply()
        if (km > 0) addDaily(ctx, km)
        pendKm = 0.0
        pendMs = 0L
        pendMax = 0f
    }

    fun stats(ctx: Context): Stats {
        val p = prefs(ctx)
        if (!p.contains("trip_start")) p.edit().putLong("trip_start", System.currentTimeMillis()).apply()
        // Diskdagi qiymatlar + hali yozilmagan (xotiradagi) qism — diskka yozmasdan, tez
        val pk: Double
        val pm: Long
        val px: Float
        synchronized(this) {
            pk = pendKm
            pm = pendMs
            px = pendMax
        }
        val todayKm = (if (p.getLong("today_day", -1) == today()) p.getFloat("today_km", 0f).toDouble() else 0.0) + pk
        return Stats(
            totalKm = p.getFloat("total_km", 0f).toDouble() + pk,
            tripKm = p.getFloat("trip_km", 0f).toDouble() + pk,
            todayKm = todayKm,
            movingMs = p.getLong("moving_ms", 0L) + pm,
            maxKmh = maxOf(p.getFloat("max_kmh", 0f), px),
            tripStart = p.getLong("trip_start", System.currentTimeMillis())
        )
    }

    /** Yangi safar (mashina yonib, Bluetooth ulanganda yoki qo'lda). */
    fun reset(ctx: Context) {
        flush(ctx)
        last = null
        prefs(ctx).edit()
            .putFloat("trip_km", 0f)
            .putLong("moving_ms", 0L)
            .putFloat("max_kmh", 0f)
            .putLong("trip_start", System.currentTimeMillis())
            .apply()
    }

    /** Oxirgi safar qachon boshlangan (ms). */
    fun tripStart(ctx: Context) = prefs(ctx).getLong("trip_start", 0L)

    /** Mashina Bluetooth'i uzilganda: oxirgi nuqtani unutamiz (qayta ulanganda "sakrash" bo'lmasin). */
    fun pause() {
        last = null
    }

    fun onLocation(ctx: Context, loc: Location) {
        // Mashina 30 daqiqadan ko'p turgan bo'lsa (o'chirilgan) — yangi safar boshlanadi
        val lastFix = if (lastFixMem > 0) lastFixMem else prefs(ctx).getLong("last_fix", 0L)
        if (lastFix > 0 && System.currentTimeMillis() - lastFix > 30 * 60 * 1000L) reset(ctx)
        lastFixMem = System.currentTimeMillis()
        val prev = last
        val kmh = if (loc.hasSpeed()) loc.speed * 3.6f else 0f
        if (loc.hasAccuracy() && loc.accuracy > MAX_ACCURACY_M) return
        last = loc
        if (prev == null) return
        val dt = loc.time - prev.time
        if (dt <= 0 || dt > MAX_GAP_MS) return
        if (kmh < MIN_SPEED_KMH) return

        val km = prev.distanceTo(loc) / 1000.0
        if (km > dt / 1000.0 * 0.07) return // 250 km/soatdan tez "sakrash" — GPS xatosi

        synchronized(this) {
            pendKm += km
            pendMs += dt
            pendMax = maxOf(pendMax, kmh)
        }
        if (System.currentTimeMillis() - lastFlush > 10_000) flush(ctx)
    }

    // =================== Kunlik tarix (diagramma uchun) ===================

    private fun dayKey(t: Long = System.currentTimeMillis()): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(t))

    private fun history(ctx: Context) = ctx.getSharedPreferences("km_daily", Context.MODE_PRIVATE)

    private fun addDaily(ctx: Context, km: Double) {
        val h = history(ctx)
        val k = dayKey()
        h.edit().putFloat(k, h.getFloat(k, 0f) + km.toFloat()).apply()
    }

    /** Kunlik yurilgan yo'l: "yyyy-MM-dd" → km. */
    fun daily(ctx: Context): Map<String, Float> {
        flush(ctx)
        val h = history(ctx)
        // Birinchi marta: bugungi hisobni tarixga ko'chiramiz
        if (h.all.isEmpty()) {
            val st = stats(ctx)
            if (st.todayKm > 0) h.edit().putFloat(dayKey(), st.todayKm.toFloat()).apply()
        }
        return h.all.mapNotNull { (k, v) -> (v as? Float)?.let { k to it } }.toMap()
    }

    fun dayKeyOf(t: Long) = dayKey(t)
}
