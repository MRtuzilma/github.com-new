package uz.avtolauncher

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Bosh ekran (Home). O'zi hech narsa ko'rsatmaydi: har safar asosiy ekranni (DashActivity)
 * ochadi va Navigator'ni yoniga qo'yishni so'raydi. Shu tufayli ilova doim bir xil ko'rinishda ochiladi.
 *
 * YouTube to'liq ekranga chiqarilganda launcher avval shu bosh ekranga keladi (bo'lingan ekrandan
 * chiqish uchun) va bu yerdan haqiqiy to'liq ekranli video oynasini ochadi.
 */
class MainActivity : Activity() {

    companion object {
        const val EXTRA_FULL_VIDEO = "full_video"
        /** Ovozli buyruq: Yandex Navigator'ni butun ekranga (bo'lingan ekrandan chiqib). */
        const val EXTRA_NAV_FULL = "nav_full"

        /** Mashinadagi "qo'ng'iroqni qabul qilish" tugmasi (qo'ng'iroq yo'q paytda) — DashActivity shu yerda tinglaydi. */
        var carKey: (() -> Unit)? = null

        /** "Bosh ekran" bosildi — launcher Navigator yonida turganini tekshirishi kerak. */
        @Volatile
        var homePending = false
    }

    private var openFullVideo = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(0xFF000000.toInt())
        Diag.init(this)
        openFullVideo = intent?.getBooleanExtra(EXTRA_FULL_VIDEO, false) == true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Diag.log("Bosh ekran: yangi buyruq full=${intent.getBooleanExtra(EXTRA_FULL_VIDEO, false)} video_ochiq=${FullVideoActivity.Link.current != null}")
        // Eslatma: bu yerda videoni yopmaymiz. Ekran bo'linishidan chiqqanda tizim o'zi "Bosh ekran"
        // buyrug'ini yuboradi — oldin shu sabab video ochilishi bilan darhol yopilib qolardi.
        // "Bosh ekran" tugmasi bosilganda video baribir yopiladi (u shu vazifa ichida).
        if (intent.getBooleanExtra(EXTRA_FULL_VIDEO, false)) openFullVideo = true
        if (intent.getBooleanExtra(EXTRA_NAV_FULL, false)) openNavFull = true
    }

    private var openNavFull = false

    override fun onResume() {
        super.onResume()
        if (openNavFull) {
            openNavFull = false
            val pkg = Slots.navigatorPackage(this)
            val i = pkg?.let { packageManager.getLaunchIntentForPackage(it) }
            if (i != null) {
                try {
                    startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return
                } catch (e: Exception) {
                }
            }
        }
        if (openFullVideo) {
            openFullVideo = false
            if (FullVideoActivity.Link.web != null) {
                // Video alohida, butun ekranli vazifada (task) ochiladi — bo'lingan ekrandan tashqarida
                Diag.log("Bosh ekran: to'liq ekranli video oynasi ochilmoqda (multiWindow=${if (android.os.Build.VERSION.SDK_INT >= 24) isInMultiWindowMode else false})")
                try {
                    startActivity(
                        Intent(this, FullVideoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    )
                } catch (e: Exception) {
                    Diag.log("XATO: video oynasi ochilmadi: $e")
                }
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
                return
            } else Diag.log("Bosh ekran: video topilmadi (Link.web=null)")
        }
        val now = android.os.SystemClock.uptimeMillis()
        // Ketma-ket tez bosishlarda Navigator'ni qayta tekshirish bir marta (lekin launcher har doim ochiladi —
        // aks holda qora ekranda qolib ketardi)
        if (now - lastHome >= 1500) homePending = true
        lastHome = now
        // Avval launcherning mavjud oynasini oldinga chiqaramiz: planshet buni qo'llasa, oldingi
        // bo'lingan ekran (siz surib qo'ygan o'lcham bilan) Navigator bilan birga qaytadi.
        // Bo'lmasa — launcher Navigator'ni o'zi yoniga ochadi.
        if (!bringDashToFront()) {
            startActivity(
                Intent(this, DashActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(DashActivity.EXTRA_START_NAV, true)
            )
        }
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private var lastHome = 0L

    private fun bringDashToFront(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 23) return false
        return try {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            val task = am.appTasks.firstOrNull { t ->
                val info = t.taskInfo
                info.baseActivity?.className == DashActivity::class.java.name ||
                        info.topActivity?.className == DashActivity::class.java.name
            } ?: return false
            task.moveToFront()
            Diag.log("Bosh ekran: launcher oynasi oldinga chiqarildi")
            true
        } catch (e: Exception) {
            Diag.log("Bosh ekran: oynani oldinga chiqarib bo'lmadi: $e")
            false
        }
    }

    @Deprecated("Launcher — orqaga tugmasi hech narsa qilmaydi")
    override fun onBackPressed() {
    }
}
