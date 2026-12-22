package uz.avtolauncher

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/**
 * AvtoVideo videolarining to'liq ekrani (YouTube'dagidek): holat qatori va pastki panel yashiriladi.
 * ⤡ tugmasi, «Orqaga» yoki pastga surish — launcherdagi kichik pleyerga o'sha joydan qaytadi.
 */
class FullOfflineActivity : Activity() {

    object Link {
        var list: List<OfflinePlayer.Item> = emptyList()
        var idx = 0
        var pos = 0
        var playing = true
        /** Yopilganda: (qaysi fayl, joyi ms, o'ynayaptimi, boshqa ilova ochilgani uchunmi). */
        var onExit: ((Int, Int, Boolean, Boolean) -> Unit)? = null
        var current: FullOfflineActivity? = null
    }

    private var eqView: View? = null
    lateinit var player: OfflinePlayer
        private set
    private val handler = Handler(Looper.getMainLooper())
    private var closed = false
    private val reHide = Runnable { if (!closed) hideBars() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Link.list.isEmpty()) { finish(); return }
        if (resources.configuration.smallestScreenWidthDp < 600)
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        Link.current = this
        player = OfflinePlayer(this, full = true)
        player.onExitFull = { closeFull() }
        val root = android.widget.FrameLayout(this)
        root.addView(player, android.widget.FrameLayout.LayoutParams(-1, -1))
        // Ikki barmoq: video o'rniga ekvalayzer (ovoz davom etadi)
        player.onTwoFingerTap = {
            if (eqView == null) {
                val eq = EqualizerView(this).apply {
                    playing = { player.playing }
                    accent = 0xFF00E5FF.toInt()
                    onExit = { (parent as? android.view.ViewGroup)?.removeView(this); eqView = null }
                    onToggle = { player.toggle() }
                    onNext = { player.next() }
                    onPrev = { player.prev() }
                }
                root.addView(eq, android.widget.FrameLayout.LayoutParams(-1, -1))
                eqView = eq
            }
        }
        setContentView(root)
        player.startWith(Link.list, Link.idx, Link.pos, Link.playing)
        hideBars()
        @Suppress("DEPRECATION")
        window.decorView.setOnSystemUiVisibilityChangeListener { vis ->
            if (vis and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION == 0 || vis and View.SYSTEM_UI_FLAG_FULLSCREEN == 0) {
                handler.removeCallbacks(reHide)
                handler.postDelayed(reHide, 2000)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideBars()
        handler.postDelayed(reHide, 400)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
    }

    /** Kichik pleyerga o'sha joydan qaytadi. */
    fun closeFull() {
        if (closed) return
        closed = true
        report()
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun report(away: Boolean = false) {
        val i = player.idx
        val p = player.resumePos
        val pl = player.wantPlay
        Link.current = null
        val cb = Link.onExit
        Link.onExit = null
        player.stop()
        cb?.invoke(i, p, pl, away)
    }

    @Deprecated("Activity API")
    override fun onBackPressed() { closeFull() }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) closeFull()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Boshqa ilova ochildi (Home yoki almashtirish): ovoz launcher pleyerida fonda davom etadi. */
    override fun onStop() {
        super.onStop()
        if (!closed && ::player.isInitialized) {
            closed = true
            Diag.log("AvtoVideo to'liq ekran: boshqa ilova ochildi — ovoz fonga o'tadi (davom=${player.wantPlay})")
            report(away = true)
            finish()
        }
    }

    override fun onDestroy() {
        if (!closed && ::player.isInitialized) { closed = true; report(away = true) }
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
