package uz.avtolauncher

import android.Manifest
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Oddiy sozlash ustasi: barcha ruxsatlar bitta ekranda — har birining holati va bitta tugma.
 * Birinchi navbatda — launcherni asosiy ekran (домашний экран) qilish.
 * "Hammasini sozlash" — yetishmayotganlarini ketma-ket so'raydi.
 */
class SetupActivity : Activity() {

    private class Step(val title: String, val why: String, val done: (Context) -> Boolean, val ask: (Activity) -> Unit)

    companion object {
        fun isHome(c: Context): Boolean {
            // Android 10+: tizimdan aniq so'raymiz. resolveActivity bu yerda yaramaydi — Android 11+ boshqa
            // launcherlarni ilovadan yashiradi va u doim "asosiy ekran — biz" deb javob beradi
            if (Build.VERSION.SDK_INT >= 29) try {
                val rm = c.getSystemService(android.app.role.RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME))
                    return rm.isRoleHeld(android.app.role.RoleManager.ROLE_HOME)
            } catch (e: Exception) { }
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val r = c.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
            return r?.activityInfo?.packageName == c.packageName
        }

        const val EXTRA_HOME_ONLY = "home_only"
        private const val REQ_HOME = 7
        private var homeAskedAt = 0L

        /** Tizimning «Avto Launcher asosiy ekran bo'lsinmi?» oynasini chiqaradi — sozlamalarga kirish shart emas. */
        fun askHome(a: Activity) {
            if (Build.VERSION.SDK_INT >= 29) {
                val rm = a.getSystemService(android.app.role.RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_HOME)) try {
                    homeAskedAt = android.os.SystemClock.elapsedRealtime()
                    a.startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME), REQ_HOME)
                    return
                } catch (e: Exception) { }
            } else try {
                // Android 9 va eski: vaqtincha ikkinchi "bosh ekran" yoqiladi — shunda tizim qaysi biri doimiy bo'lishini o'zi so'raydi
                val alias = ComponentName(a.packageName, "uz.avtolauncher.HomeAskAlias")
                val pm = a.packageManager
                pm.setComponentEnabledSetting(alias, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
                a.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                pm.setComponentEnabledSetting(alias, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
                return
            } catch (e: Exception) { }
            openHomeSettings(a)
        }

        private fun openHomeSettings(a: Activity) {
            try { a.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) } catch (e: Exception) {
                try { a.startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (x: Exception) { }
            }
        }

        private fun perm(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

        fun mediaPerms(): Array<String> = if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        else if (Build.VERSION.SDK_INT >= 30) arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        // Android 10 va eski: AvtoVideo papkasini ochish uchun yozish ruxsati ham
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)

        fun mediaOk(c: Context) = mediaPerms().all { perm(c, it) }

        /** Hamma muhim sozlamalar bajarilganmi. */
        fun allDone(c: Context) = steps().all { it.done(c) }

        private fun steps(): List<Step> {
            val l = ArrayList<Step>()
            l.add(Step("🏠 Asosiy ekran", "Launcher planshet yoqilganda doim birinchi ochiladi", { isHome(it) }) { a ->
                askHome(a)
            })
            l.add(Step("📍 Joylashuv (GPS)", "Tezlik, xarita, tezlik cheklovi", {
                perm(it, Manifest.permission.ACCESS_FINE_LOCATION)
            }) { a -> a.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1) })
            if (Build.VERSION.SDK_INT >= 31) l.add(Step("🔵 Bluetooth", "Mashinaga ulanganini bilish (Madina, musiqa)", {
                perm(it, Manifest.permission.BLUETOOTH_CONNECT)
            }) { a -> a.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 2) })
            l.add(Step("🎙 Mikrofon", "Madina ovozli yordamchisi uchun", {
                perm(it, Manifest.permission.RECORD_AUDIO)
            }) { a -> a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 3) })
            if (Build.VERSION.SDK_INT >= 33) l.add(Step("🔔 Bildirishnomalar", "Fonda musiqa va Madina ishlashi uchun", {
                perm(it, Manifest.permission.POST_NOTIFICATIONS)
            }) { a -> a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4) })
            l.add(Step("🎞 Videolar va qo'shiqlar", "Internet yo'q paytda AvtoVideo papkasidan qo'yish", { mediaOk(it) }) { a ->
                a.requestPermissions(mediaPerms(), 5)
            })
            l.add(Step("🪟 Boshqa ilovalar ustida", "Katta soat va YouTube Navigator ustida", {
                Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(it)
            }) { a ->
                try { a.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${a.packageName}"))) }
                catch (e: Exception) { try { a.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) } catch (x: Exception) { } }
            })
            l.add(Step("☀️ Yorqinlik", "Ekran yorqinligini surib o'zgartirish", {
                Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(it)
            }) { a ->
                try { a.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${a.packageName}"))) } catch (e: Exception) { }
            })
            l.add(Step("🔒 Ekranni qulflash", "«Madina, ekranni o'chir» buyrug'i uchun", {
                (it.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
                    .isAdminActive(ComponentName(it, AdminReceiver::class.java))
            }) { a ->
                try {
                    a.startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(a, AdminReceiver::class.java))
                        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Ovoz bilan ekranni o'chirish uchun"))
                } catch (e: Exception) { }
            })
            l.add(Step("🔋 Batareya cheklovisiz", "Launcher fonda o'chib qolmasligi uchun", {
                Build.VERSION.SDK_INT < 23 || (it.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(it.packageName)
            }) { a ->
                try { a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${a.packageName}"))) }
                catch (e: Exception) { try { a.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (x: Exception) { } }
            })
            return l
        }
    }

    private lateinit var list: LinearLayout
    private var auto = false
    private val asked = HashSet<Int>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this).apply { setBackgroundColor(0xFF12161F.toInt()) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        scroll.addView(root)
        root.addView(TextView(this).apply {
            text = "Avto Launcher — sozlash"
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "Quyidagi ruxsatlarni bering. Eng osoni — «Hammasini sozlash» tugmasi: har birida «Ruxsat berish» / «Разрешить» ni bosing."
            textSize = 16f
            setTextColor(0xFFB0BEC5.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(16))
        })
        root.addView(button("▶  Hammasini sozlash", 0xFF1E88E5.toInt(), Color.WHITE) {
            auto = true
            asked.clear()
            next()
        }, LinearLayout.LayoutParams(dp(420), dp(60)))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(16), 0, dp(8)) }
        root.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(button("Tayyor", 0x00000000, 0xFF4FC3F7.toInt()) { finishSetup() },
            LinearLayout.LayoutParams(dp(420), dp(56)).apply { topMargin = dp(8) })
        setContentView(scroll)
        // Eng birinchi so'rov — launcherni asosiy ekran qilish: tugma bosilishini kutmaydi
        if (savedInstanceState == null && !isHome(this)) list.postDelayed({ if (!isFinishing && !auto) askHome(this) }, 700)
    }

    private fun button(t: String, bg: Int, fg: Int, click: () -> Unit) = Button(this).apply {
        text = t
        textSize = 18f
        isAllCaps = false
        setTextColor(fg)
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(bg)
            if (bg == 0) setStroke(dp(2), fg)
        }
        setOnClickListener { click() }
    }

    private fun render() {
        list.removeAllViews()
        steps().forEachIndexed { i, s ->
            val ok = s.done(this)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(10), dp(10))
                background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(0xFF1B2230.toInt()) }
            }
            val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            txt.addView(TextView(this).apply { text = s.title; textSize = 18f; setTextColor(Color.WHITE) })
            txt.addView(TextView(this).apply { text = s.why; textSize = 14f; setTextColor(0xFF90A4AE.toInt()) })
            row.addView(txt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (ok) row.addView(TextView(this).apply { text = "✅"; textSize = 24f; setPadding(dp(8), 0, dp(8), 0) })
            else row.addView(button("Ruxsat berish", 0xFF263238.toInt(), 0xFF4FC3F7.toInt()) { s.ask(this) },
                LinearLayout.LayoutParams(dp(170), dp(48)))
            list.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
    }

    /** Navbatdagi bajarilmagan qadam (har biri bir marta so'raladi). */
    private fun next() {
        val st = steps()
        for (i in st.indices) {
            if (st[i].done(this) || i in asked) continue
            asked.add(i)
            st[i].ask(this)
            return
        }
        auto = false
        render()
        if (allDone(this)) finishSetup()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        render()
        if (requestCode != REQ_HOME) return
        val home = isHome(this)
        Diag.log("Asosiy ekran so'rovi: natija=$resultCode, asosiy=$home")
        // Ba'zi planshetlar so'rovni ko'rsatmasdan rad etadi — o'shanda sozlamalardagi tanlash oynasi ochiladi
        if (!home && android.os.SystemClock.elapsedRealtime() - homeAskedAt < 900) openHomeSettings(this)
        else if (home && intent.getBooleanExtra(EXTRA_HOME_ONLY, false)) finish()
    }

    override fun onResume() {
        super.onResume()
        render()
        // Tizim sozlamalaridan qaytganda — keyingisiga o'tamiz
        if (auto) list.postDelayed({ if (auto) next() }, 600)
    }

    private fun finishSetup() {
        getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putBoolean("setup_done", true).apply()
        finish()
    }
}
