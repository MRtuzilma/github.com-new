package uz.avtolauncher

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Faollashtirish oynasi: planshetning ikki harfi va sotuvchidan olingan kodni kiritish. */
class LicenseActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var input: EditText

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF12161F.toInt())
            setPadding(dp(32), dp(24), dp(32), dp(24))
        }
        fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
        val title = text("🔑  Avto Launcher — faollashtirish", 24f, Color.WHITE, true)
        root.addView(title)

        val expired = License.expiredBefore(this)
        val trialOver = License.trialOver(this)
        root.addView(text(
            when {
                expired -> "Litsenziya muddati tugadi. Sotuvchiga yangi harflarni ayting."
                trialOver -> "Sinov muddati tugadi. Ikki harfni sotuvchiga ayting, kod beriladi."
                else -> "Shu ikki harfni dastur sotuvchisiga ayting va kodni oling."
            },
            17f, if (expired || trialOver) 0xFFFFB74D.toInt() else 0xFFB0BEC5.toInt()
        ).apply { setPadding(0, dp(12), 0, dp(18)) })

        val letters = License.letters(this)
        root.addView(text("Planshet harflari", 15f, 0xFF90A4AE.toInt()))
        root.addView(text(letters.toCharArray().joinToString("  "), 64f, 0xFF4FC3F7.toInt(), true).apply {
            letterSpacing = 0.15f
            setPadding(0, dp(4), 0, dp(18))
        })

        input = EditText(this).apply {
            hint = "Kod: 85-32 yoki 1.85-32"
            setHintTextColor(0xFF607D8B.toInt())
            setTextColor(Color.WHITE)
            textSize = 26f
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_PHONE
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(0xFF1E2532.toInt())
                setStroke(dp(2), 0xFF37474F.toInt())
            }
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { check(); true } else false }
        }
        root.addView(input, LinearLayout.LayoutParams(dp(360), LinearLayout.LayoutParams.WRAP_CONTENT))

        val btn = Button(this).apply {
            text = "Faollashtirish"
            textSize = 20f
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(0xFF1E88E5.toInt())
            }
            setOnClickListener { check() }
        }
        root.addView(btn, LinearLayout.LayoutParams(dp(360), dp(60)).apply { topMargin = dp(14) })

        // 3 kunlik bepul sinov (bir marta)
        if (License.trialAvailable(this)) {
            val tb = Button(this).apply {
                text = "${License.TRIAL_DAYS} kun bepul sinab ko'rish"
                textSize = 17f
                setTextColor(0xFF4FC3F7.toInt())
                isAllCaps = false
                background = GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(0x00000000)
                    setStroke(dp(2), 0xFF4FC3F7.toInt())
                }
                setOnClickListener {
                    if (License.startTrial(this@LicenseActivity)) {
                        status.setTextColor(0xFF66BB6A.toInt())
                        status.text = "✅ ${License.TRIAL_DAYS} kunlik sinov boshlandi"
                        status.postDelayed({ finish() }, 1200)
                    }
                }
            }
            root.addView(tb, LinearLayout.LayoutParams(dp(360), dp(54)).apply { topMargin = dp(12) })
            root.addView(text("Kodsiz, bir marta beriladi. ${License.TRIAL_DAYS} kundan keyin kod so'raladi.", 14f, 0xFF78909C.toInt())
                .apply { setPadding(0, dp(6), 0, 0) })
        }

        status = text("", 17f, 0xFFEF5350.toInt()).apply { setPadding(0, dp(14), 0, 0) }
        root.addView(status)
        root.addView(text("Obuna sotib olish: +998 93 325 77 88", 17f, 0xFFFFFFFF.toInt(), true)
            .apply { setPadding(0, dp(16), 0, 0) })
        setContentView(root)
    }

    private fun check() {
        val r = License.activate(this, input.text.toString())
        when (r) {
            is License.Result.Ok -> {
                status.setTextColor(0xFF66BB6A.toInt())
                status.text = if (r.forever) "✅ Faollashtirildi (muddatsiz)"
                else "✅ Faollashtirildi: " + SimpleDateFormat("dd.MM.yyyy", Locale.US).format(Date(r.until)) + " gacha"
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
                status.postDelayed({ finish() }, 1500)
            }
            License.Result.Wrong -> {
                status.setTextColor(0xFFEF5350.toInt())
                status.text = "❌ Kod noto'g'ri. Harflarni va kodni tekshiring."
            }
            License.Result.Expired -> {
                status.setTextColor(0xFFFFB74D.toInt())
                status.text = "⌛ Bu kodning muddati tugagan. Sotuvchidan yangi kod oling."
            }
            is License.Result.Locked -> {
                status.setTextColor(0xFFEF5350.toInt())
                status.text = "⏳ Ko'p marta noto'g'ri kiritildi. ${(r.ms / 60_000) + 1} daqiqadan keyin urinib ko'ring."
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Faollashtirmasdan chiqib bo'lmaydi (sozlamalardan ochilgan bo'lsa — chiqiladi)
        if (manual && License.valid(this)) finish()
    }

    private val manual get() = intent.getBooleanExtra("manual", false)

    override fun onResume() {
        super.onResume()
        if (!manual && License.valid(this)) finish()
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }
}
