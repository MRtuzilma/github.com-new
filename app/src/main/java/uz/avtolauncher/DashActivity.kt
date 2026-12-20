package uz.avtolauncher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Outline
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.util.TypedValue
import kotlin.math.abs
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.Gravity
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast

/**
 * Asosiy ekran: YouTube + katta spidometr + soat/ob-havo/kompas + musiqa va ilova tugmalari.
 * Bosh ekran (Home) bosilganda shu ekran ochiladi va Yandex Navigator yoniga qo'yiladi.
 */
class DashActivity : Activity() {

    companion object {
        const val EXTRA_START_NAV = "start_nav"
        private const val REQ_LOCATION = 1
        private const val REQ_PICK = 2
        private const val APPEND = 9999
        private const val GPS_TIMEOUT_MS = 5000L
        private const val THEME_CHECK_MS = 5 * 60 * 1000L
        private const val YT_HOME = "https://m.youtube.com"

        /**
         * YouTube sahifa "ko'rinmay qoldi" (fon rejimi) deb o'ylasa, videoni o'zi pauza qiladi va
         * Play bosilsa ham qayta to'xtatadi. Oyna ekranda ko'rinib turgani uchun sahifaga
         * doim "ko'rinib turibdi" deb javob beramiz va fon-hodisalarini to'xtatamiz.
         */
        /** Launcherning ⏯ tugmasi: YouTube videosini to'xtatadi yoki davom ettiradi. */
        private const val YT_TOGGLE_JS = """
            (function(){
              var v = document.querySelector('video');
              if (!v || !v.src && !v.currentSrc) return 'none';
              if (v.paused || v.ended) { window.__avtoWant = true; v.play().catch(function(){}); return 'play'; }
              window.__avtoWant = false; v.pause(); return 'pause';
            })()
        """

        /** Keyingi video: pleyerdagi "keyingi" tugmasi, bo'lmasa tavsiyalar ro'yxatidagi birinchi video. */
        const val YT_NEXT_JS = """
            (function(){
              var sel = ['.player-controls-next-button','button[aria-label*="Next"]','button[aria-label*="next"]',
                         'button[aria-label*="Следующ"]','button[aria-label*="Keyingi"]'];
              for (var i = 0; i < sel.length; i++) { var b = document.querySelector(sel[i]); if (b) { window.__avtoWant = true; b.click(); return 'btn'; } }
              var cur = (location.search.match(/[?&]v=([^&]+)/) || [])[1];
              var links = document.querySelectorAll('a[href*="/watch?v="]');
              for (var j = 0; j < links.length; j++) {
                var id = (links[j].href.match(/[?&]v=([^&]+)/) || [])[1];
                if (id && id !== cur) { window.__avtoWant = true; location.href = links[j].href; return 'link'; }
              }
              return 'none';
            })()
        """

        /** Oldingi: video boshidan 5 soniyadan ko'p o'tgan bo'lsa — boshiga, aks holda oldingi videoga. */
        const val YT_PREV_JS = """
            (function(){
              var v = document.querySelector('video');
              if (v && v.currentTime > 5) { v.currentTime = 0; return 'restart'; }
              var sel = ['.player-controls-prev-button','button[aria-label*="Previous"]','button[aria-label*="Предыдущ"]'];
              for (var i = 0; i < sel.length; i++) { var b = document.querySelector(sel[i]); if (b) { window.__avtoWant = true; b.click(); return 'btn'; } }
              window.__avtoWant = true; history.back(); return 'back';
            })()
        """

        /**
         * YouTube sahifasining yuqori panelidagi tugmalar (qidiruv va boshqalar) launcherning
         * ⤢ tugmalari ostida qolmasligi uchun: biroz kichraytiriladi va chaproqqa (o'rtaga) suriladi.
         */
        private const val YT_CSS_JS = """
            (function(){
              if (document.getElementById('avto-css') || !document.head) return;
              var st = document.createElement('style');
              st.id = 'avto-css';
              st.textContent =
                'ytm-mobile-topbar-renderer header, header.mobile-topbar-header, ytm-mobile-topbar-renderer .mobile-topbar-header {' +
                '  padding-right: 116px !important; box-sizing: border-box !important; }' +
                'ytm-mobile-topbar-renderer button, ytm-mobile-topbar-renderer ytm-topbar-menu-button-renderer,' +
                'header.mobile-topbar-header button { transform: scale(0.82); transform-origin: center; }' +
                /* "Keyingisi" (Up next) oynachasi, video oxiridagi tavsiyalar va kartochkalar — ko'rsatilmaydi */
                'ytm-autonav-endscreen-renderer, .ytm-autonav-endscreen, [class*="autonav-endscreen"],' +
                '[class*="up-next"], [class*="upnext"], [class*="UpNext"], ytm-autonav-bar, .autonav-bar,' +
                '.ytp-autonav-endscreen, .ytp-autonav-endscreen-countdown-overlay, .ytp-autonav-overlay,' +
                '.ytp-upnext, .ytp-upnext-autoplay, .ytp-autonav-toggle-button-container,' +
                '.ytp-endscreen-content, .html5-endscreen, .videowall-endscreen, .ytp-ce-element,' +
                '.ytp-cards-teaser, .ytp-pause-overlay, .ytp-suggestion-set, ytm-endscreen-element-renderer' +
                '{ display: none !important; visibility: hidden !important; pointer-events: none !important; }' +
                /* html.avto-clip — faqat video klip: pleyer butun oynani egallaydi, sahifaning qolgani ko'rinmaydi */
                'html.avto-clip.avto-watch body { overflow: hidden !important; }' +
                'html.avto-clip.avto-watch #player-container-id, html.avto-clip.avto-watch .player-container, html.avto-clip.avto-watch ytm-player,' +
                'html.avto-clip.avto-watch #player-container-outer, html.avto-clip.avto-watch #player' +
                '{ position: fixed !important; top: 0 !important; left: 0 !important; right: 0 !important; bottom: 0 !important;' +
                '  width: 100vw !important; height: 100vh !important; max-height: none !important; margin: 0 !important;' +
                '  padding: 0 !important; z-index: 2147483000 !important; background: #000 !important; transform: none !important; }' +
                'html.avto-clip.avto-watch #movie_player, html.avto-clip.avto-watch .html5-video-player, html.avto-clip.avto-watch .html5-video-container' +
                '{ width: 100% !important; height: 100% !important; }' +
                'html.avto-clip.avto-watch video { width: 100% !important; height: 100% !important; left: 0 !important; top: 0 !important;' +
                '  object-fit: contain !important; }' +
                'html.avto-clip.avto-watch ytm-mobile-topbar-renderer, html.avto-clip.avto-watch header.mobile-topbar-header,' +
                'html.avto-clip.avto-watch ytm-pivot-bar-renderer { display: none !important; }' +
                /* Faqat video: YouTube'ning o'z tugmalari ko'rinmaydi, videoga tegish uni to'xtatmaydi */
                'html.avto-clip.avto-watch .player-controls-content, html.avto-clip.avto-watch .player-controls-background,' +
                'html.avto-clip.avto-watch .player-controls-top, html.avto-clip.avto-watch .player-controls-bottom,' +
                'html.avto-clip.avto-watch .player-controls-middle, html.avto-clip.avto-watch ytm-player-controls,' +
                'html.avto-clip.avto-watch .ytp-chrome-bottom, html.avto-clip.avto-watch .ytp-chrome-top,' +
                'html.avto-clip.avto-watch .ytp-gradient-bottom, html.avto-clip.avto-watch .ytp-gradient-top,' +
                'html.avto-clip.avto-watch .ytp-unmute, html.avto-clip.avto-watch .ytm-muted-autoplay-overlay' +
                '{ display: none !important; }' +
                /* Video ortidagi sahifa (havolalar) hech qachon bosilmasin */
                'html.avto-clip.avto-watch #app > *:not(#player-container-id):not(.player-container),' +
                'html.avto-clip.avto-watch ytm-watch, html.avto-clip.avto-watch ytm-single-column-watch-next-results-renderer' +
                '{ pointer-events: none !important; }' +
                'html.avto-clip.avto-watch #player-container-id, html.avto-clip.avto-watch .player-container,' +
                'html.avto-clip.avto-watch ytm-player { pointer-events: auto !important; }' +
                /* Kichik oynada (html.avto-small): YouTube'ning o'z tugmalari (o'tkazish/qaytarish) va aylanib turuvchi
                   belgi ko'rinmaydi; videoga tegish uni pauza qilmaydi — boshqaruv launcher tugmalarida */
                'html.avto-small .player-controls-content, html.avto-small .player-controls-background,' +
                'html.avto-small .player-controls-top, html.avto-small .player-controls-bottom,' +
                'html.avto-small .player-controls-middle, html.avto-small ytm-player-controls,' +
                'html.avto-small .ytp-chrome-bottom, html.avto-small .ytp-chrome-top,' +
                'html.avto-small .ytp-gradient-bottom, html.avto-small .ytp-gradient-top,' +
                'html.avto-small .ytp-spinner, html.avto-small .ytp-spinner-container, html.avto-small #player ytm-spinner,' +
                'html.avto-small ytm-player .spinner-container, html.avto-small .player-controls-spinner,' +
                'html.avto-small .ytp-bezel, html.avto-small .ytp-doubletap-ui-legacy, html.avto-small .ytp-doubletap-ui,' +
                'html.avto-small .ytm-autonav-bar, html.avto-small .ytp-unmute' +
                '{ display: none !important; }' +
                'html.avto-small.avto-watch #player-container-id, html.avto-small.avto-watch .player-container,' +
                'html.avto-small.avto-watch ytm-player, html.avto-small.avto-watch #player,' +
                'html.avto-small.avto-watch #movie_player, html.avto-small.avto-watch video { pointer-events: none !important; }' +
                /* Yuqori panel yashirilganda (html.avto-hide) — faqat video ko'rinadi */
                'html.avto-hide ytm-mobile-topbar-renderer, html.avto-hide header.mobile-topbar-header' +
                '{ display: none !important; }' +
                'html.avto-hide .page-container, html.avto-hide #page-manager, html.avto-hide ytm-app' +
                '{ margin-top: 0 !important; padding-top: 0 !important; }' +
                'html.avto-hide #player-container-id, html.avto-hide .player-container, html.avto-hide ytm-player' +
                '{ top: 0 !important; }';
              document.head.appendChild(st);
              // Video sahifasidami (watch) — faqat shunda "faqat video" rejimi qo'llanadi
              var mark = function(){
                document.documentElement.classList.toggle('avto-watch', /\/(watch|shorts|live)/.test(location.pathname));
              };
              mark();
              setInterval(mark, 700);
            })()
        """

        /**
         * "Keyingisi" (Up next) oynachasi: YouTube uning nomini tez-tez o'zgartiradi, shuning uchun
         * klass nomi bo'yicha emas, matni bo'yicha topamiz — video ustida suzib turgan, "Keyingisi /
         * Up next / Далее" deb yozilgan har qanday kichik oynacha yashiriladi.
         */
        private const val YT_UPNEXT_JS = """
            (function(){
              if (window.__avtoUN2) return; window.__avtoUN2 = true;
              // Faqat aniq "Keyingisi / Up next" yozuvlari (oddiy "Next" emas — u pleyer tugmalarida ham bor)
              var re = /^(keyingisi|keyingi video|up next|next up|далее|следующее видео|следующее)\s*[:·]?\s*${'$'}/i;
              var isControls = function(el){
                // Pleyer boshqaruv paneli yoki tugmalari bor element hech qachon yashirilmaydi
                return el.querySelector && el.querySelector('video, .player-controls-content, .player-controls-top, .player-control-play-pause-icon, button[aria-label*="ause"], button[aria-label*="lay"], .ytm-progress-bar, .progress-bar');
              };
              var scan = function(){
                var vw = window.innerWidth * window.innerHeight;
                var root = document.querySelector('#player-container-id, .player-container, ytm-player') || document.body;
                var host = root.parentElement || root;
                var w = document.createTreeWalker(host, NodeFilter.SHOW_TEXT, null, false);
                var n, count = 0;
                while ((n = w.nextNode()) && count < 400) {
                  count++;
                  var t = (n.nodeValue || '').trim();
                  if (t.length < 4 || t.length > 24 || !re.test(t)) continue;
                  var cur = n.parentElement, target = null, depth = 0;
                  while (cur && cur !== host && depth < 6) {
                    if (isControls(cur)) break;
                    var pos = getComputedStyle(cur).position;
                    var r = cur.getBoundingClientRect();
                    if ((pos === 'absolute' || pos === 'fixed') && r.width * r.height < vw * 0.2) target = cur;
                    cur = cur.parentElement; depth++;
                  }
                  if (target) target.style.setProperty('display', 'none', 'important');
                }
              };
              // Yengil tekshiruv: har 3 soniyada bir marta (video o'ynashiga xalaqit bermaydi)
              setInterval(function(){ try { scan(); } catch(e) {} }, 3000);
              setTimeout(function(){ try { scan(); } catch(e) {} }, 800);
            })()
        """

        /** YouTube yuqori panelini yashirish (qidiruv maydonida yozilayotgan bo'lsa — yashirmaymiz). */
        private const val YT_HIDE_BAR_JS = """
            (function(){
              var a = document.activeElement;
              if (a && (a.tagName === 'INPUT' || a.tagName === 'TEXTAREA')) return;
              document.documentElement.classList.add('avto-hide');
            })()
        """

        const val YT_PLAY_JS =
            "(function(){var v=document.querySelector('video');if(v){window.__avtoWant=true;v.play().catch(function(){});}})()"
        const val YT_PAUSE_JS =
            "(function(){window.__avtoWant=false;var v=document.querySelector('video');if(v)v.pause();})()"

        private const val YT_SHOW_BAR_JS = "document.documentElement.classList.remove('avto-hide');"

        private const val KEEP_VISIBLE_JS = """
            (function(){
              if (window.__avtoVis) return; window.__avtoVis = true;
              try {
                Object.defineProperty(document, 'hidden', {get: function(){return false;}, configurable: true});
                Object.defineProperty(document, 'webkitHidden', {get: function(){return false;}, configurable: true});
                Object.defineProperty(document, 'visibilityState', {get: function(){return 'visible';}, configurable: true});
                Object.defineProperty(document, 'webkitVisibilityState', {get: function(){return 'visible';}, configurable: true});
                document.hasFocus = function(){ return true; };
              } catch(e) {}
              var stop = function(e){ e.stopImmediatePropagation(); };
              ['visibilitychange','webkitvisibilitychange'].forEach(function(t){ document.addEventListener(t, stop, true); });
              ['blur','pagehide','freeze'].forEach(function(t){ window.addEventListener(t, stop, true); });

              // YouTube'ning "to'liq ekran" tugmasi: haqiqiy fullscreen o'rniga launcher oynasi kattalashadi.
              // YouTube pleyeri to'liq ekranda ekanini "o'ylashi" launcher holati bilan doim bir xil bo'ladi.
              window.__avtoFs = null;
              var defs = function(name, getter){ try { Object.defineProperty(document, name, {get: getter, configurable: true}); } catch(e) {} };
              defs('fullscreenElement', function(){ return window.__avtoFs; });
              defs('webkitFullscreenElement', function(){ return window.__avtoFs; });
              defs('webkitCurrentFullScreenElement', function(){ return window.__avtoFs; });
              defs('fullscreen', function(){ return !!window.__avtoFs; });
              defs('webkitIsFullScreen', function(){ return !!window.__avtoFs; });
              defs('fullscreenEnabled', function(){ return true; });
              defs('webkitFullscreenEnabled', function(){ return true; });
              try {
                Object.defineProperty(HTMLVideoElement.prototype, 'webkitDisplayingFullscreen',
                  {get: function(){ return !!window.__avtoFs; }, configurable: true});
              } catch(e) {}
              window.__avtoSetFs = function(on){
                var prev = window.__avtoFs;
                var el = on ? (window.__avtoFsEl || prev || document.documentElement) : null;
                if (!!el === !!prev) return;
                window.__avtoFs = el;
                var target = el || prev || document;
                ['fullscreenchange','webkitfullscreenchange'].forEach(function(t){
                  try { target.dispatchEvent(new Event(t, {bubbles: true})); } catch(e) {}
                });
              };
              var enterFs = function(){
                if (this && this.nodeType === 1) window.__avtoFsEl = this;
                try { AvtoBridge.enter(); } catch(e) {}
                return Promise.resolve();
              };
              var exitFs = function(){ try { AvtoBridge.exit(); } catch(e) {} return Promise.resolve(); };
              try {
                Element.prototype.requestFullscreen = enterFs;
                Element.prototype.webkitRequestFullscreen = enterFs;
                Element.prototype.webkitRequestFullScreen = enterFs;
                HTMLVideoElement.prototype.webkitEnterFullscreen = enterFs;
                document.exitFullscreen = exitFs;
                document.webkitExitFullscreen = exitFs;
                document.webkitCancelFullScreen = exitFs;
                if (screen.orientation && screen.orientation.lock) screen.orientation.lock = function(){ return Promise.resolve(); };
              } catch(e) {}

              // Video holatini launcherga xabar qilamiz (musiqa tugmalari uchun)
              var report = function(e){
                var v = e.target; if (!v || v.tagName !== 'VIDEO' || v.muted) return;
                try { AvtoBridge.state(!v.paused && !v.ended); } catch(x) {}
                try { AvtoBridge.meta(document.title || ''); } catch(x) {}
              };
              ['play','playing','pause','ended'].forEach(function(t){ document.addEventListener(t, report, true); });

              // Pauza qo'riqchisi: foydalanuvchi o'zi bosmagan "avtomatik" pauzalarni bekor qiladi.
              // (Kattalashtirib-kichraytirgandan keyin Play bosilsa ham pauzaga tushib qolish xatosi.)
              var P = HTMLMediaElement.prototype, origPause = P.pause;
              var lastTap = 0, lastPlay = 0, wantUrl = '', retries = 0;
              window.__avtoWant = false;
              // Pauza foydalanuvchiniki hisoblanadi, agar oxirgi bosish (tap) video boshlangandan KEYIN bo'lgan bo'lsa
              var userPause = function(){ return lastTap > lastPlay && (Date.now() - lastTap) < 1500; };
              var isMain = function(v){ return v && v.tagName === 'VIDEO' && /\/(watch|shorts|live)/.test(location.pathname) && !v.muted; };
              ['touchend','click','keyup'].forEach(function(t){ document.addEventListener(t, function(){ lastTap = Date.now(); retries = 0; }, true); });
              P.pause = function(){
                if (isMain(this) && window.__avtoWant && wantUrl === location.href && !userPause() && !this.ended) return;
                return origPause.apply(this, arguments);
              };
              document.addEventListener('play', function(e){
                if (isMain(e.target)) { window.__avtoWant = true; wantUrl = location.href; lastPlay = Date.now(); }
              }, true);
              // Ovozsiz boshlanishga qarshi: YouTube videoni "ovozsiz avtoijro" qilsa — ovozni yoqamiz
              // (foydalanuvchi o'zi ovozni o'chirgan bo'lsa — tegmaymiz)
              try {
                var k = 'yt-player-volume', raw = localStorage.getItem(k);
                if (raw) {
                  var o = JSON.parse(raw), d = JSON.parse(o.data);
                  if (d.muted) { d.muted = false; if (!d.volume) d.volume = 100; o.data = JSON.stringify(d); localStorage.setItem(k, JSON.stringify(o)); }
                }
              } catch(e) {}
              var unmute = function(e){
                var v = e.target;
                if (!v || v.tagName !== 'VIDEO' || !v.muted) return;
                if (!/\/(watch|shorts|live)/.test(location.pathname)) return;
                if (Date.now() - lastTap < 2000) return; // o'zi bosgan bo'lishi mumkin
                var btn = document.querySelector('.ytp-unmute, button.ytp-unmute, .ytm-muted-autoplay-overlay button, [class*="unmute"] button, button[class*="unmute"]');
                if (btn) { try { btn.click(); } catch(x) {} }
                setTimeout(function(){ if (v.muted) { v.muted = false; if (v.volume < 0.05) v.volume = 1; } }, 150);
              };
              ['play','playing','loadeddata','volumechange'].forEach(function(t){ document.addEventListener(t, unmute, true); });
              document.addEventListener('pause', function(e){
                var v = e.target; if (!isMain(v)) return;
                if (userPause() || v.ended || wantUrl !== location.href) { window.__avtoWant = false; return; }
                if (window.__avtoWant && retries < 4) {
                  retries++;
                  setTimeout(function(){ if (v.paused && window.__avtoWant && wantUrl === location.href) v.play().catch(function(){}); }, 350);
                }
              }, true);

              // ---- Sekin internet uchun qo'riqchi ----
              // 1) YouTube "Davom etasizmi?" deb to'xtatmasin: faollik vaqtini yangilab turamiz
              // 2) O'zidan-o'zi pauza bo'lib qolsa (foydalanuvchi bosmagan) — qayta o'ynatamiz
              // 3) Yuklanishda uzoq qotib qolsa — videoni o'sha joydan qayta yuklatamiz
              // 4) Sifat 480p dan oshmaydi — telefon internetida kam uziladi
              var lastT = -1, stuckSince = 0, lastRetryReset = Date.now();
              setInterval(function(){
                try { window._lact = Date.now(); } catch(e) {}
                try {
                  var dlg = document.querySelector('ytm-popup-container .yt-spec-button-shape-next, yt-confirm-dialog-renderer #confirm-button, .ytm-mealbar-promo-button');
                  if (dlg && /davom|продолж|continue|ha|да|yes/i.test(dlg.textContent || '')) dlg.click();
                } catch(e) {}
                if (Date.now() - lastRetryReset > 60000) { retries = 0; lastRetryReset = Date.now(); }
                var v = document.querySelector('video');
                if (!isMain(v)) { stuckSince = 0; return; }
                try {
                  var mp = document.getElementById('movie_player');
                  if (mp && mp.setPlaybackQualityRange && !v.__avtoQ) { mp.setPlaybackQualityRange('tiny', 'large'); v.__avtoQ = true; }
                } catch(e) {}
                if (!window.__avtoWant || v.ended || wantUrl !== location.href) { stuckSince = 0; lastT = v.currentTime; return; }
                if (v.paused && !userPause()) { v.play().catch(function(){}); }
                if (!v.paused && v.currentTime === lastT && v.readyState < 3) {
                  if (!stuckSince) stuckSince = Date.now();
                  else if (Date.now() - stuckSince > 12000) {
                    stuckSince = Date.now();
                    try { var t = v.currentTime; v.currentTime = Math.max(0, t - 0.5); v.play().catch(function(){}); } catch(e) {}
                  }
                } else stuckSince = 0;
                lastT = v.currentTime;
              }, 3000);
            })();
        """
    }

    private lateinit var root: View
    private lateinit var content: LinearLayout
    private lateinit var videoCard: FrameLayout
    private lateinit var videoClip: FrameLayout
    private lateinit var web: WebView
    private lateinit var fullHolder: FrameLayout
    private lateinit var infoSwipe: VolumeSwipeLayout
    private lateinit var topRow: LinearLayout
    private lateinit var gaugeHolder: View
    private lateinit var clockCard: FrameLayout
    private lateinit var gauge: SpeedGaugeView
    private lateinit var gpsHint: TextView
    private lateinit var weatherIcon: TextView
    private lateinit var weatherTemp: TextView
    private lateinit var weatherDesc: TextView
    private lateinit var compassWell: View
    private lateinit var compassArrow: ImageView
    private lateinit var compassText: TextView
    private lateinit var statusText: TextView
    private lateinit var batteryChip: TextView
    private lateinit var wifiChip: TextView
    private lateinit var btChip: TextView
    private lateinit var statOverlay: View
    private lateinit var bigStat: BigStatView
    private lateinit var statTitle: TextView
    private lateinit var statSub: TextView
    private var statMode = ""
    private var batteryTemp = -1f
    private lateinit var clockInner: View
    private lateinit var btnTheme: ImageButton
    private lateinit var dockCard: LinearLayout
    private lateinit var dockRow: LinearLayout
    private lateinit var btnPrev: ImageButton
    private lateinit var btnPlay: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var volumeOverlay: VolumeOverlayView
    private lateinit var infoColumn: View
    private lateinit var tripPanel: LinearLayout
    private lateinit var tripStats: LinearLayout
    private lateinit var gaugeBig: SpeedGaugeView
    private lateinit var btnBt: TextView
    private lateinit var btnBtTrip: TextView
    private lateinit var videoBtns: View
    private var tripMode = false
    private lateinit var btnNav: ImageButton
    private lateinit var btnTaxi: ImageButton
    private lateinit var btnWb: ImageButton
    private lateinit var btnApp1: ImageButton
    private lateinit var btnApp2: ImageButton
    private lateinit var btnRestore: TextView
    private lateinit var btnRestoreNav: TextView
    private lateinit var restoreBar: View
    private val statViews = HashMap<String, TextView>()

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var pal: LauncherTheme.Palette
    private var appliedDay: Boolean? = null
    private lateinit var audio: AudioManager

    private var locationManager: LocationManager? = null
    private var lastLocation: Location? = null
    private var weatherLoading = false
    private var batteryPct = -1
    private var batteryCharging = false
    private var localPlaying = false

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var expanded = false
    private var waitingForSplit = false

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density
    private var mapCard: FrameLayout? = null
    /** Klassik joylashuvda xarita turadigan joy (xaritaning o'zi hech qachon ko'chirilmaydi). */
    private var mapPlace: View? = null
    private var lmap: LauncherMap? = null
    private var uiStarted = false
    private fun builtinMap() = prefs().getBoolean("builtin_map", true)

    /** Xarita faqat launcher butun ekranda (Navigator ochilmagan) bo'lsa ko'rinadi. */
    private fun mapWanted() = builtinMap() && !inMultiWindow && !expanded

    private fun updateMapRun() {
        val m = lmap ?: return
        if (uiStarted && mapCard?.visibility == View.VISIBLE) {
            m.resume()
            lastLocation?.let { m.onLocation(it) }
        } else m.pause()
    }

    private var mapFull = false

    private fun toggleMapFull() {
        mapFull = !mapFull
        relayout()
    }

    private fun setupMap() {
        val card = FrameLayout(this)
        val m = try { LauncherMap(this) } catch (e: Throwable) {
            Diag.log("Xarita ishga tushmadi: $e"); return
        }
        card.addView(m, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        card.visibility = View.GONE
        // Xarita (MapLibre) ota-ko'rinishdan olib tashlanganda yiqilishi mumkin — shuning uchun u doim
        // root'da turadi, faqat joyi va o'lchami o'zgaradi.
        val place = View(this).apply { visibility = View.GONE }
        content.addView(place)
        mapPlace = place
        (root as FrameLayout).addView(card, 1, FrameLayout.LayoutParams(0, 0).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.START })
        place.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (skinActive == 0) root.post { syncMapToPlace() } }
        mapCard = card
        lmap = m
        m.onFullToggle = { toggleMapFull() }
    }

    private val inMultiWindow: Boolean get() = Build.VERSION.SDK_INT >= 24 && isInMultiWindowMode
    private fun prefs() = getSharedPreferences("dash", Context.MODE_PRIVATE)

    // =================== Hayot sikli ===================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dash)
        dateView = findViewById(R.id.dateClock)
        btnRowV = findViewById(R.id.btnRow)
        clockInnerV = findViewById(R.id.clockInner)
        // Ekran yoniq turishini BT Ekran boshqaradi (Bluetooth ulanganda yoniq, uzilganda bloklanadi)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        root = findViewById(R.id.root)
        content = findViewById(R.id.content)
        videoCard = findViewById(R.id.videoCard)
        videoClip = findViewById(R.id.videoClip)
        Diag.init(this)
        web = findViewById(R.id.web)
        watchSystemBars()
        MainActivity.carKey = { runOnUiThread { carKeyToggle() } }
        VoiceService.onCommand = { cmd -> runOnUiThread { handleVoice(cmd) } }
        Slots.onVoiceToggle = { toggleVoice() }
        root.post { registerCarBt() }
        (web as? BgWebView)?.keepAlive = { bgPlayEnabled() && ytPlaying }
        dashControls = VideoControls(this, { web }, YT_PREV_JS, YT_NEXT_JS, YT_PLAY_JS, YT_PAUSE_JS).also {
            it.visibility = View.GONE
            it.onShown = { shown -> if (shown) { showVideoButtons(); updateSmallControls() } }
            it.onShrink = { backToNormal() }
            it.onSwipeBig = { enterFull() }
            it.onTwoFingerTap = { blackOut() }
            videoClip.addView(it, VideoControls.lp())
        }
        offline = OfflinePlayer(this).also {
            it.onState = { updatePlayIcon() }
            videoClip.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        fullHolder = findViewById(R.id.fullHolder)
        infoSwipe = findViewById(R.id.infoSwipe)
        topRow = findViewById(R.id.topRow)
        gaugeHolder = findViewById(R.id.gaugeHolder)
        clockCard = findViewById(R.id.clockCard)
        gauge = findViewById(R.id.gauge)
        gpsHint = findViewById(R.id.gpsHint)
        weatherIcon = findViewById(R.id.weatherIcon)
        weatherTemp = findViewById(R.id.weatherTemp)
        weatherDesc = findViewById(R.id.weatherDesc)
        // Ob-havoga bosilsa — Nur Soat ovozida o'zbekcha aytadi
        val sayWeather = View.OnClickListener { speakWeather(auto = false) }
        weatherIcon.setOnClickListener(sayWeather)
        weatherTemp.setOnClickListener(sayWeather)
        weatherDesc.setOnClickListener(sayWeather)
        (weatherTemp.parent as? View)?.setOnClickListener(sayWeather)
        compassWell = findViewById(R.id.compassWell)
        compassArrow = findViewById(R.id.compassArrow)
        compassText = findViewById(R.id.compassText)
        statusText = findViewById(R.id.statusText)
        batteryChip = findViewById(R.id.batteryChip)
        wifiChip = findViewById(R.id.wifiChip)
        btChip = findViewById(R.id.btChip)
        statOverlay = findViewById(R.id.statOverlay)
        bigStat = findViewById(R.id.bigStat)
        statTitle = findViewById(R.id.statTitle)
        statSub = findViewById(R.id.statSub)
        // Holat tugmachalari
        wifiChip.compoundDrawablePadding = 0
        btChip.compoundDrawablePadding = 0
        wifiChip.setOnClickListener { openSettings(android.provider.Settings.ACTION_WIFI_SETTINGS) }
        btChip.setOnClickListener { openSettings(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS) }
        batteryChip.setOnClickListener { showStat("bat") }
        statusText.setOnClickListener { showStat("vol") }
        // Ovoz tugmachasini bosib tursangiz — ovozni o'chiradi / qaytaradi
        statusText.setOnLongClickListener {
            toggleMute()
            true
        }
        // Ob-havoga bosilsa — darhol yangilanadi
        val weatherTap = View.OnClickListener {
            getSharedPreferences("weather", Context.MODE_PRIVATE).edit().remove("time").apply()
            Toast.makeText(this, "Ob-havo yangilanmoqda…", Toast.LENGTH_SHORT).show()
            refreshWeatherIfNeeded()
        }
        weatherIcon.setOnClickListener(weatherTap)
        weatherTemp.setOnClickListener(weatherTap)
        weatherDesc.setOnClickListener(weatherTap)
        setupStatOverlay()
        clockInner = findViewById(R.id.clockInner)
        btnTheme = findViewById(R.id.btnTheme)
        dockCard = findViewById(R.id.dockCard)
        dockRow = findViewById(R.id.dockRow)
        btnPrev = findViewById(R.id.btnPrev)
        btnPlay = findViewById(R.id.btnPlay)
        btnNext = findViewById(R.id.btnNext)
        volumeOverlay = findViewById(R.id.volumeOverlay)
        infoColumn = findViewById(R.id.infoColumn)
        tripPanel = findViewById(R.id.tripPanel)
        tripStats = findViewById(R.id.tripStats)
        gaugeBig = findViewById(R.id.gaugeBig)
        btnBt = findViewById(R.id.btnBt)
        btnBtTrip = findViewById(R.id.btnBtTrip)
        videoBtns = findViewById(R.id.videoBtns)
        btnNav = findViewById(R.id.btnNav)
        btnTaxi = findViewById(R.id.btnTaxi)
        btnTaxi.setOnClickListener { openTaxiAdjacent() }
        btnWb = findViewById(R.id.btnWb)
        btnApp1 = findViewById(R.id.btnApp1)
        btnApp2 = findViewById(R.id.btnApp2)
        btnWb.setOnClickListener {
            openAdjacent(listOf("uz.wildberries.taxi.driver", "ru.wildberries.taxi.driver"), "uz.wildberries.taxi.driver", "WB FLOT (Wildberries taksi)")
        }
        btnApp1.setOnClickListener { openSlot("slot_kontrakt") }
        btnApp1.setOnLongClickListener { pickSlotApp("slot_kontrakt"); true }
        btnApp2.setOnClickListener { openSlot("slot_custom") }
        btnApp2.setOnLongClickListener { pickSlotApp("slot_custom"); true }
        refreshSlotIcons()
        setupInfoCells()
        setupSkinButton()
        registerTestHook()
        clockCard.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> clockCard.post { layoutSideButtons() } }
        btnRestore = findViewById(R.id.btnRestore)
        btnRestoreNav = findViewById(R.id.btnRestoreNav)
        restoreBar = findViewById(R.id.restoreBar)
        btnRestore.visibility = View.GONE // faqat "Navigator" tugmasi qoladi

        // Navigator yopilib qolsa — qaytarish
        btnNav.setOnClickListener { bringNavigatorBack() }
        findViewById<ImageButton>(R.id.btnClock).setOnClickListener { showClockOverlay() }
        // Launcherdagi soat yoki sanaga bosilsa ham — katta soat
        // Soat kartasining istalgan joyiga bosilsa (tugmalardan tashqari) — katta soat
        findViewById<View>(R.id.timeClock).setOnClickListener { showClockOverlay() }
        clockCard.setOnClickListener { showClockOverlay() }
        findViewById<View>(R.id.clockInner)?.setOnClickListener { showClockOverlay() }
        findViewById<View>(R.id.dateClock).setOnClickListener { showClockOverlay() }
        btnRestoreNav.setOnClickListener { bringNavigatorBack() }
        // Oddiy ko'rinishga qaytish
        btnRestore.setOnClickListener {
            backToNormal()
            setTripMode(false)
        }
        findViewById<View>(R.id.btnExitFull).setOnClickListener { hideCustomView() }

        // Spidometrga bosilsa — safar rejimi (katta tezlik + statistika); yana bosilsa — qaytadi
        gauge.setOnClickListener { setTripMode(true) }
        gaugeBig.setOnClickListener { setTripMode(false) }
        // BT funksiyasi keyinroq qo'shiladi — hozircha faqat tugma
        btnBt.setOnClickListener { btSoon() }
        btnBtTrip.setOnClickListener { btSoon() }

        // Musiqa tugmalari: YouTube o'ynayotgan bo'lsa — YouTube'ni, aks holda boshqa pleyerni boshqaradi
        btnPrev.setOnClickListener { mediaPrev() }
        btnNext.setOnClickListener { mediaNext() }
        btnPlay.setOnClickListener { mediaPlayPause() }
        btnTheme.setOnClickListener { showThemeMenu() }
        infoSwipe.listener = volumeListener
        // Spidometr ustida surish — yorqinlik (oddiy va safar rejimida ham)
        infoSwipe.brightnessAreas = listOf(gaugeHolder, findViewById(R.id.tripGaugeHolder))

        if (prefs().getBoolean("skin_busy", false)) {
            // Oldingi safar ko'rinish qurilayotganda ilova yopilib qolgan — oddiy ko'rinishga qaytamiz
            prefs().edit().putInt("skin", 1).putBoolean("skin_busy", false).apply()
            Diag.log("Oldingi ko'rinish ilovani yopib qo'ygan — 1-ko'rinishga qaytildi")
            root.postDelayed({ Toast.makeText(this, "Oldingi ko'rinishda xato bo'ldi — oddiy ko'rinish yoqildi", Toast.LENGTH_LONG).show() }, 1500)
        }
        setupMap()
        setupVideo(savedInstanceState)
        setupSession()
        applyTheme()
        Weather.cached(this)?.let { showWeather(it) }

        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) root.post { relayout() }
        }

        if (prefs().getBoolean("setup_done", false)) firstRunSetup()
        setTripMode(prefs().getBoolean("trip_mode", false))
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_START_NAV, false)) {
            root.postDelayed({ autoNavigator() }, 400)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_START_NAV, false)) root.postDelayed({ autoNavigator() }, 300)
    }

    override fun onStart() {
        super.onStart()
        handler.removeCallbacks(smallCtl)
        handler.postDelayed(smallCtl, 1500)
        uiStarted = true
        updateMapRun()
        startGps()
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(batteryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(batteryReceiver, filter)
        handler.post(themeCheck)
        updateVoice()
        if (internetAvailable()) SpeedZone.updateIfDue(this)
        web.onResume()
        web.resumeTimers()
        handler.postDelayed(webWatch, 4000)
        BgPlayService.stop(this) // launcher ko'rinib turibdi — fon xizmati kerak emas
        val tf = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(timeTickReceiver, tf, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(timeTickReceiver, tf)
        val sf = IntentFilter().apply {
            @Suppress("DEPRECATION")
            addAction(android.net.ConnectivityManager.CONNECTIVITY_ACTION)
            addAction(android.net.wifi.WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED")
            addAction("android.media.VOLUME_CHANGED_ACTION")
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(stateReceiver, sf, Context.RECEIVER_EXPORTED)
        else registerReceiver(stateReceiver, sf)
        updateDate()
        handler.post(statsTick)
        val b = prefs().getFloat("brightness", -1f)
        if (b >= 0f && !canWriteSettings()) window.attributes = window.attributes.apply { screenBrightness = toLinear(b) }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        checkLicense()
        refreshSlotIcons()
        if (MainActivity.homePending) {
            MainActivity.homePending = false
            clockOverlay?.visibility = View.GONE
            if (clockWindow != null) hideClockOverlay()
            // Bosh ekrandan qaytdik: planshet oldingi bo'lingan ekranni (siz surgan o'lcham bilan)
            // tiklashi uchun vaqt beramiz. Faqat 3 soniyada ham tiklanmasa — Navigator'ni o'zimiz ochamiz
            // (shoshilib ochsak, planshet tiklayotgan ekranni buzib, o'lchamni 50/50 ga qaytarardi).
            handler.removeCallbacks(homeNavCheck)
            handler.postDelayed(homeNavCheck, 3000)
        }
        buildDock()
        refreshWeatherIfNeeded()
        updateStatus()
        updateTripStats()
        handler.postDelayed({ if (!isFinishing) checkService() }, 1500)
        if (waitingForSplit) {
            // Ekran bo'linishi bir lahza kechikishi mumkin — darhol emas, 2 soniyadan keyin tekshiramiz
            handler.postDelayed({
                if (waitingForSplit && !inMultiWindow && !isFinishing) {
                    // Navigator yoniga emas, butun ekranga ochildi — keyingi safar avtomatik urinmaymiz
                    waitingForSplit = false
                    prefs().edit().putBoolean("split_failed", true).apply()
                    showSplitHelp()
                }
            }, 2000)
        }
    }

    override fun onStop() {
        try { unregisterReceiver(timeTickReceiver) } catch (_: Exception) {}
        handler.removeCallbacks(smallCtl)
        uiStarted = false
        try { updateMapRun() } catch (e: Throwable) { Diag.log("XATO: xarita to'xtatilmadi: $e") }
        Trip.flush(applicationContext)
        // GPS to'xtatilmaydi: video butun ekranda yoki boshqa ilova ochiq bo'lsa ham
        // tezlik va masofa hisoblanib turadi (launcher qaytganda spidometr darhol ishlaydi)
        handler.removeCallbacks(themeCheck)
        handler.removeCallbacks(webWatch)
        try {
            unregisterReceiver(batteryReceiver)
        } catch (e: IllegalArgumentException) {
        }
        try {
            unregisterReceiver(timeTickReceiver)
        } catch (e: IllegalArgumentException) {
        }
        try {
            unregisterReceiver(stateReceiver)
        } catch (e: IllegalArgumentException) {
        }
        handler.removeCallbacks(statsTick)
        // Ekran butunlay ko'rinmay qolganda video to'xtaydi. Navigator yonida tursa — to'xtamaydi.
        web.url?.let { prefs().edit().putString("url", it).apply() }
        if (!webAway) {
            if (bgPlayEnabled() && ytPlaying && !isFinishing) {
                // Fon rejimi: WebView to'xtatilmaydi, musiqa davom etadi
                startBgPlay()
            } else {
                web.onPause()
            }
        }
        super.onStop()
    }

    /** Sinov uchun (faqat debug yig'ilmada): adb orqali ko'rinishni almashtirish. */
    private var testRx: android.content.BroadcastReceiver? = null

    private fun registerTestHook() {
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val id = i.getIntExtra("id", 1)
                Diag.log("SINOV: ko'rinish $id")
                setSkin(id)
            }
        }
        val f = android.content.IntentFilter("uz.avtolauncher.TEST_SKIN")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(rx, f, Context.RECEIVER_EXPORTED) else registerReceiver(rx, f)
        testRx = rx
    }

    override fun onDestroy() {
        try { testRx?.let { unregisterReceiver(it) } } catch (_: Exception) {}
        try { netCb?.let { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(it) } } catch (e: Exception) { }
        if (::offline.isInitialized) offline.stop()
        try { lmap?.destroy() } catch (e: Throwable) { }
        Trip.flush(applicationContext)
        if (webAway) FullVideoActivity.Link.close()
        stopGps()
        handler.removeCallbacks(webWatch)
        VoiceService.onCommand = null
        Slots.onVoiceToggle = null
        VoiceService.stop(this)
        try {
            unregisterReceiver(carBtReceiver)
        } catch (e: Exception) {
        }
        clockWindow?.let {
            try {
                (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it)
            } catch (e: Exception) {
            }
            clockWindow = null
        }
        BgPlayService.control = null
        BgPlayService.stop(this)
        MainActivity.carKey = null
        try {
            session?.release()
        } catch (e: Exception) {
        }
        tone?.release()
        hideCustomView()
        if (overlayHoldsWeb) overlayRoot?.removeView(web)
        removeOverlayWindow()
        web.destroy()
        super.onDestroy()
    }

    private val homeNavCheck = Runnable {
        val mw = if (Build.VERSION.SDK_INT >= 24) isInMultiWindowMode else false
        Diag.log("Bosh ekrandan keyin: bo'lingan ekran tiklandimi = $mw")
        if (!mw && !isFinishing) autoNavigator()
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: android.content.res.Configuration) {
        if (isInMultiWindowMode) handler.removeCallbacks(homeNavCheck)
        Diag.log("Launcher: ekran bo'linishi = $isInMultiWindowMode")
        handler.postDelayed(reHideBars, 500)
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        updateRestoreBar()
        root.post { relayout() }
        if (isInMultiWindowMode) {
            waitingForSplit = false
            prefs().edit().putBoolean("split_failed", false).apply()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private val reHideBars = Runnable { if (!isFinishing) hideSystemBars() }

    /** Panel (holat qatori / pastki tugmalar) chiqib qolsa — 3 soniyadan keyin yana yashiramiz. */
    private fun watchSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.decorView.setOnApplyWindowInsetsListener { v, insets ->
                if (insets.isVisible(WindowInsets.Type.statusBars()) || insets.isVisible(WindowInsets.Type.navigationBars())) {
                    handler.removeCallbacks(reHideBars)
                    handler.postDelayed(reHideBars, 3000)
                }
                v.onApplyWindowInsets(insets)
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.setOnSystemUiVisibilityChangeListener { vis ->
                if (vis and View.SYSTEM_UI_FLAG_FULLSCREEN == 0) {
                    handler.removeCallbacks(reHideBars)
                    handler.postDelayed(reHideBars, 3000)
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_BACK) Diag.log("Tugma: ${KeyEvent.keyCodeToString(keyCode)}")
        if (keyCode == KeyEvent.KEYCODE_CALL) {
            carKeyToggle()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Activity API")
    override fun onBackPressed() {
        if (s25Full) { setFull25(false); return }
        when {
            statOverlay.visibility == View.VISIBLE -> closeStat()
            customView != null -> hideCustomView()
            clockWindow != null || clockOverlay?.visibility == View.VISIBLE -> hideClockOverlay()
            blackView != null -> restoreFromBlack()
            mapFull -> toggleMapFull()
            expanded || expandStage != 0 -> backToNormal()
            // Bosh ekranda "Orqaga" — YouTube sahifasi orqaga ketmaydi, katta soat ko'rsatiladi
            // (YouTube ichida orqaga qaytish uchun video ostidagi ◀ tugmasi bor)
            else -> showClockOverlay()
        }
    }

    // =================== Katta soat (Orqaga tugmasi) ===================

    private var clockOverlay: FrameLayout? = null
    private var dashControls: VideoControls? = null
    private lateinit var offline: OfflinePlayer
    private fun offOn() = ::offline.isInitialized && offline.active

    /**
     * Kichik oynada ham YouTube ilovasidagidek boshqaruv: birinchi tegishda tugmalar chiqadi,
     * pauza faqat pauza tugmasi bilan. Panel faqat video ustida — pastdagi takliflar bosiladi.
     */
    private val smallCtl = object : Runnable {
        override fun run() {
            updateSmallControls()
            // Video sahifasida panel video bilan birga siljisin — tez-tez tekshiriladi
            val fast = expandStage == 0 && !webAway && dashControls?.panelShown == true
            handler.postDelayed(this, if (fast) 350L else 1500L)
        }
    }

    private fun ctlFull() {
        val c = dashControls ?: return
        val lp = c.layoutParams as? FrameLayout.LayoutParams ?: return
        if (lp.topMargin != 0 || lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
            lp.topMargin = 0; lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            c.layoutParams = lp
        }
    }

    private fun updateSmallControls() {
        val c = dashControls ?: return
        if (offOn()) { if (c.visibility == View.VISIBLE) c.setActive(false); return }
        if (!::web.isInitialized) return
        if (expandStage != 0 || webAway) {
            c.allowSheet = true
            c.compact = false
            ctlFull()
            return
        }
        c.compact = true
        val u = web.url ?: ""
        val watch = u.contains("/watch") || u.contains("/shorts/") || u.contains("/live")
        if (!watch) {
            if (c.visibility == View.VISIBLE) c.setActive(false)
            return
        }
        c.allowSheet = false
        if (c.visibility != View.VISIBLE) c.setActive(true, showNow = false)
        if (onlyVideoMode()) { ctlFull(); return }
        web.evaluateJavascript(
            "(function(){var e=document.querySelector('#player-container-id')||document.querySelector('ytm-player')||document.querySelector('video');" +
                "if(!e)return '';var r=e.getBoundingClientRect();return r.top+'|'+r.height;})()"
        ) { r ->
            val p = (r ?: "").trim('"').split("|")
            val top = p.getOrNull(0)?.toFloatOrNull() ?: return@evaluateJavascript
            val h = p.getOrNull(1)?.toFloatOrNull() ?: return@evaluateJavascript
            if (h < 20f || expandStage != 0) return@evaluateJavascript
            val sc = web.scale.takeIf { it > 0f } ?: resources.displayMetrics.density
            val lp = c.layoutParams as? FrameLayout.LayoutParams ?: return@evaluateJavascript
            val t = (top.coerceAtLeast(0f) * sc).toInt()
            val hh = ((h + minOf(top, 0f)) * sc).toInt().coerceAtLeast(dp(60))
            if (lp.topMargin != t || lp.height != hh) {
                lp.topMargin = t; lp.height = hh
                lp.gravity = android.view.Gravity.TOP
                c.layoutParams = lp
            }
        }
    }
    private var clockWindow: FrameLayout? = null

    private fun showClockOverlay(auto: Boolean = false) {
        // Ruxsat bo'lsa — butun planshet ekrani bo'ylab (Navigator, status bar va pastki panel ustida ham)
        if (canOverlay() && showClockWindow()) return
        if (!canOverlay() && !auto) {
            Diag.log("Soat: «Boshqa ilovalar ustida» ruxsati yo'q")
            val n = prefs().getInt("asked_clock_overlay_n", 0)
            if (n < 5) {
                prefs().edit().putInt("asked_clock_overlay_n", n + 1).apply()
                AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("🕒 Soat butun ekranda")
                    .setMessage(
                        "Soat Navigator ustida ham ko'rinishi uchun planshet ruxsati kerak.\n\n" +
                                "«Ruxsat berish» ni bosing → ochilgan ro'yxatda Avto Launcher → " +
                                "«Поверх других приложений / Boshqa ilovalar ustida» ni YOQING → orqaga qayting."
                    )
                    .setPositiveButton("Ruxsat berish") { _, _ -> openOverlaySettings() }
                    .setNegativeButton("Keyinroq", null)
                    .show()
                return
            }
        }
        val ov = clockOverlay ?: buildClockOverlay().also {
            clockOverlay = it
            (root as ViewGroup).addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        ov.alpha = 0f
        ov.visibility = View.VISIBLE
        ov.bringToFront()
        ov.animate().alpha(1f).setDuration(220).start()
    }

    /** Butun ekranli soat oynasi (hamma narsa ustida). */
    @Suppress("DEPRECATION")
    private fun showClockWindow(): Boolean {
        if (clockWindow != null) return true
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val ov = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) hideClockOverlay()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        fillClockView(ov)
        ov.isFocusable = true
        ov.isFocusableInTouchMode = true
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            android.graphics.PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // Butun jismoniy ekran o'lchami — panellar joyini ham qoplash uchun
        val dm = android.util.DisplayMetrics()
        wm.defaultDisplay.getRealMetrics(dm)
        lp.width = dm.widthPixels
        lp.height = dm.heightPixels
        return try {
            wm.addView(ov, lp)
            clockWindow = ov
            // Status bar va pastki panelni ham yashirishga urinamiz (soat ustida turishi uchun)
            ov.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
            if (Build.VERSION.SDK_INT >= 30) {
                ov.post {
                    ov.windowInsetsController?.let {
                        it.hide(WindowInsets.Type.systemBars())
                        it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                }
            }
            ov.requestFocus()
            ov.alpha = 0f
            ov.animate().alpha(1f).setDuration(220).start()
            true
        } catch (e: Exception) {
            Diag.log("Soat oynasini ochib bo'lmadi: $e")
            false
        }
    }

    private fun hideClockOverlay() {
        clockAuto = false
        clockWindow?.let { w ->
            clockWindow = null
            w.animate().alpha(0f).setDuration(180).withEndAction {
                try {
                    (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(w)
                } catch (e: Exception) {
                }
                hideSystemBars()
            }.start()
        }
        val ov = clockOverlay ?: return
        ov.animate().alpha(0f).setDuration(180).withEndAction { ov.visibility = View.GONE }.start()
    }

    private fun buildClockOverlay(): FrameLayout = FrameLayout(this).also { fillClockView(it) }

    private fun fillClockView(ov: FrameLayout) {
        ov.visibility = View.VISIBLE
        // Qora shaffof parda — ortidan launcher xira ko'rinib turadi
        ov.setBackgroundColor(0xE6000000.toInt())
        ov.isClickable = true
        ov.setOnClickListener { hideClockOverlay() }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val time = android.widget.TextClock(this).apply {
            format12Hour = "HH:mm"
            format24Hour = "HH:mm"
            setTextColor(0xFFF7F9FC.toInt())
            typeface = android.graphics.Typeface.create("sans-serif-thin", android.graphics.Typeface.NORMAL)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setShadowLayer(dp(18).toFloat(), 0f, 0f, LauncherTheme.withAlpha(pal.accent, 0x90))
        }
        val date = android.widget.TextClock(this).apply {
            format12Hour = "EEEE, d MMMM"
            format24Hour = "EEEE, d MMMM"
            setTextColor(LauncherTheme.withAlpha(pal.accent, 0xE0))
            textSize = 22f
            gravity = Gravity.CENTER
        }
        val hint = TextView(this).apply {
            text = "Qaytish uchun ekranga bosing"
            setTextColor(0x88FFFFFF.toInt())
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        }
        col.addView(time)
        col.addView(date)
        col.addView(hint)
        ov.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Soat o'lchami oyna kengligiga moslanadi
        ov.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val size = (minOf(v.width / 3.2f, v.height / 2.6f) / resources.displayMetrics.scaledDensity).coerceIn(40f, 220f)
            if (Math.abs(time.textSize / resources.displayMetrics.scaledDensity - size) > 1f) time.post { time.textSize = size }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // WebView holati saqlanmaydi: qayta tiklanganda ba'zan sahifa qora bo'lib qolardi
    }

    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        // Eski usul ham — ba'zi mashina planshetlari faqat shunga quloq soladi
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
    }

    // =================== Joylashuv (keng / tor oyna) ===================

    private fun relayout() {
        val w = content.width
        val h = content.height
        if (w <= 0 || h <= 0) return
        val gap = dp(2)
        val wide = w > h * 1.15f
        if (wide != wideLayout) {
            wideLayout = wide
            applyClip()
        }
        if (applySkinIfNeeded(wide)) return
        content.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (wide) {
            videoCard.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.3f).apply { marginEnd = gap }
            infoSwipe.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            // Launcher xaritasi — Navigator o'rnida, ekranning 1/3 qismi
            mapPlace?.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f).apply { marginStart = gap }
        } else if (mapWanted()) {
            // Telefon (tik): tepada video, o'rtada spidometr va soat, pastda xarita
            videoCard.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 0.85f).apply { bottomMargin = gap }
            infoSwipe.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.05f)
            mapPlace?.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.25f).apply { topMargin = gap }
        } else {
            videoCard.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = gap }
            infoSwipe.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.55f)
        }

        // Spidometr va soat: joy tor bo'lsa ustma-ust, keng bo'lsa yonma-yon
        val showMap = mapWanted()
        mapCard?.let { mc ->
            val v = if (showMap) View.VISIBLE else View.GONE
            mapPlace?.visibility = v
            if (mc.visibility != v) { mc.visibility = v; updateMapRun() }
        }
        // Xarita butun ekranda: video va ma'lumot panellari yashiriladi
        if (!showMap) mapFull = false
        lmap?.setFull(mapFull)
        if (mapFull) {
            videoCard.visibility = View.GONE
            infoSwipe.visibility = View.GONE
            mapPlace?.layoutParams = if (wide) LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        } else {
            videoCard.visibility = View.VISIBLE
            infoSwipe.visibility = if (expanded) View.GONE else View.VISIBLE
        }
        val infoW = if (wide) (if (showMap) w / 3.45f else w / 2.3f) else w.toFloat()
        val portraitInfo = if (showMap) h * 1.05f / 3.15f else h * 1.55f / 2.55f
        val infoH = (if (wide) h.toFloat() else portraitInfo) - dp(96)
        if (infoW < infoH * 1.2f) {
            topRow.orientation = LinearLayout.VERTICAL
            gaugeHolder.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.35f)
            clockCard.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        } else {
            topRow.orientation = LinearLayout.HORIZONTAL
            gaugeHolder.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f)
            clockCard.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        // Safar paneli: keng bo'lsa yonma-yon, tor bo'lsa ustma-ust
        val tripW = infoW
        val tripH = if (wide) h.toFloat() else portraitInfo
        val tripGauge = findViewById<View>(R.id.tripGaugeHolder)
        if (tripW > tripH * 1.25f) {
            tripPanel.orientation = LinearLayout.HORIZONTAL
            tripGauge.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f)
            tripStats.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        } else {
            tripPanel.orientation = LinearLayout.VERTICAL
            tripGauge.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.2f)
            tripStats.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        content.requestLayout()
        root.post { syncMapToPlace() }
    }

    /** Klassik joylashuvda: xaritani o'z joyiga (placeholder ustiga) qo'yish. */
    private fun syncMapToPlace() {
        if (skinActive != 0) return
        val p = mapPlace ?: return
        if (p.visibility != View.VISIBLE || p.width == 0) return
        val a = IntArray(2); val b = IntArray(2)
        p.getLocationInWindow(a); root.getLocationInWindow(b)
        placeMap(a[0] - b[0], a[1] - b[1], p.width, p.height)
    }

    private fun placeMap(l: Int, t: Int, w: Int, h: Int) {
        val mc = mapCard ?: return
        val lp = mc.layoutParams as? FrameLayout.LayoutParams ?: return
        if (lp.leftMargin == l && lp.topMargin == t && lp.width == w && lp.height == h) return
        lp.leftMargin = l; lp.topMargin = t; lp.width = w; lp.height = h
        lp.gravity = android.view.Gravity.TOP or android.view.Gravity.START
        mc.layoutParams = lp
    }

    // =================== Ko'rinishlar (dizayn variantlari) ===================

    private fun skinId(): Int = prefs().getInt("skin", 1).let { if (it in Skins.ORDER) it else 1 }
    private var skinActive = 0
    private var skinHost: SkinLayout? = null
    private var skinBtn: ImageButton? = null
    private val skinWraps = ArrayList<FrameLayout>()
    private var savedDockLp: ViewGroup.LayoutParams? = null
    private var savedRowLp: ViewGroup.LayoutParams? = null
    private var s25Video: FrameLayout? = null
    private var s25Gauge: FrameLayout? = null

    private fun skinWanted(wide: Boolean): Boolean =
        skinId() in Skins.CUSTOM && wide && !inMultiWindow && builtinMap() && !expanded && !mapFull && mapCard != null

    /** relayout() boshida chaqiriladi: maxsus ko'rinish kerak bo'lsa quradi va true qaytaradi. */
    private fun applySkinIfNeeded(wide: Boolean): Boolean {
        if (skinWanted(wide)) {
            if (skinActive != skinId()) {
                try { buildSkin(skinId()) } catch (e: Throwable) {
                    Diag.log("XATO: ko'rinish ${skinId()} qurilmadi: $e\n" + android.util.Log.getStackTraceString(e).take(1500))
                    try { teardownSkin() } catch (_: Throwable) {}
                    prefs().edit().putInt("skin", 1).apply()
                    Toast.makeText(this, "Bu ko'rinishda xato chiqdi — oddiy ko'rinishga qaytildi", Toast.LENGTH_LONG).show()
                    return false
                }
            }
            mapCard?.let { if (it.visibility != View.VISIBLE) { it.visibility = View.VISIBLE; updateMapRun() } }
            return true
        }
        if (skinActive != 0) teardownSkin()
        return false
    }

    private fun setSkin(id: Int) {
        prefs().edit().putInt("skin", id).apply()
        try {
            if (skinActive != 0) teardownSkin()
            applyTheme()
            relayout()
        } catch (e: Throwable) {
            Diag.log("XATO: ko'rinishni almashtirish: $e\n" + android.util.Log.getStackTraceString(e).take(1500))
            prefs().edit().putInt("skin", 1).apply()
        }
        Toast.makeText(this, "Ko'rinish: " + (Skins.NAMES[id] ?: id.toString()), Toast.LENGTH_SHORT).show()
        Diag.log("Ko'rinish tanlandi: $id")
    }

    private fun showSkinPicker() {
        val ids = Skins.ORDER
        val names = ids.map { Skins.NAMES[it] ?: it.toString() }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Launcher ko'rinishi")
            .setSingleChoiceItems(names, ids.indexOf(skinId())) { d, i -> d.dismiss(); setSkin(ids[i]) }
            .show()
    }

    /** Dock'dagi ko'rinish tugmasi: bosish — keyingisi, uzoq bosish — ro'yxat. */
    private fun setupSkinButton() {
        val b = ImageButton(this).apply {
            setImageResource(R.drawable.ic_palette)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
            contentDescription = "Ko'rinishni almashtirish"
            setOnClickListener { setSkin(Skins.next(skinId())) }
            setOnLongClickListener { showSkinPicker(); true }
        }
        val idx = dockCard.indexOfChild(btnNext) + 1
        dockCard.addView(b, idx, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(4) })
        skinBtn = b
        btnRowV.addOnLayoutChangeListener { _, l, t, r, bt, ol, ot, orr, ob ->
            if (r - l != orr - ol || bt - t != ob - ot) btnRowV.post { fitDetachedButtons() }
        }
    }

    private fun styleSkinButton() {
        val b = skinBtn ?: return
        b.background = if (skinActive in Skins.GLASS) GlassDrawable(dpf(24f)) else neu(NeuDrawable.OVAL, 0, 4.5f, NeuDrawable.BUTTON)
        b.imageTintList = LauncherTheme.tint(if (skinActive in Skins.GLASS) Color.WHITE else pal.accent)
    }

    private fun wrap(v: View, bg: android.graphics.drawable.Drawable?, pad: Int): FrameLayout {
        (v.parent as? ViewGroup)?.removeView(v)
        val f = FrameLayout(this)
        f.background = bg
        f.setPadding(pad, pad, pad, pad)
        f.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        skinWraps.add(f)
        return f
    }

    private fun neuCard() = neu(NeuDrawable.RECT, 26, 7f, NeuDrawable.RAISED)
    private fun neuPad() = NeuDrawable.margin(dpf(7f)).toInt() + dp(4)

    /** 6 ta tugmani soat kartasidan chiqarib, alohida panelga qo'yish. */
    private fun detachButtons(vertical: Boolean): LinearLayout {
        val row = btnRowV
        if (savedRowLp == null) savedRowLp = row.layoutParams
        (row.parent as? ViewGroup)?.removeView(row)
        row.orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        for (i in 0 until row.childCount) {
            row.getChildAt(i).layoutParams = LinearLayout.LayoutParams(
                if (vertical) ViewGroup.LayoutParams.MATCH_PARENT else 0,
                if (vertical) 0 else ViewGroup.LayoutParams.MATCH_PARENT, 1f
            ).apply { if (i > 0) { if (vertical) topMargin = dp(8) else marginStart = dp(8) } }
        }
        for (b in listOf(btnNav, btnTaxi, btnWb, btnTheme, btnApp1, btnApp2)) b.setPadding(dp(6), dp(6), dp(6), dp(6))
        row.post { fitDetachedButtons() }
        return row
    }

    /** Alohida paneldagi tugmalar: belgi doim ko'rinsin, joy yetmasa yozuv yashiriladi. */
    private fun fitDetachedButtons() {
        if (!buttonsDetached()) return
        val c = btnRowV.getChildAt(0) ?: return
        if (c.width == 0 || c.height == 0) { btnRowV.post { fitDetachedButtons() }; return }
        val side = minOf(c.width, c.height)
        val showLbl = infoStyle() == 0 && c.height >= dp(58) && c.width >= dp(54)
        val iconSpace = c.height - (if (showLbl) dp(16) else 0)
        val pad = ((minOf(iconSpace, c.width) - minOf(dp(30), (side * 0.62f).toInt())) / 2).coerceIn(dp(2), dp(14))
        for (i in cellLblIds.indices) btnRowV.findViewById<View>(cellLblIds[i])?.visibility = if (showLbl) View.VISIBLE else View.GONE
        for (b in cellButtons()) if (b.paddingTop != pad) b.setPadding(pad, pad, pad, pad)
    }

    private fun restoreButtons() {
        val row = btnRowV
        val inner = clockInnerV
        if (row.parent === inner) return
        (row.parent as? ViewGroup)?.removeView(row)
        row.orientation = LinearLayout.HORIZONTAL
        for (i in 0 until row.childCount) {
            row.getChildAt(i).layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                .apply { if (i > 0) marginStart = dp(6) }
        }
        inner.addView(row, savedRowLp ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(62)).apply { topMargin = dp(8) })
    }

    private fun buttonsDetached() = btnRowV.parent !== clockInnerV

    private fun buildSkin(id: Int) {
        if (skinActive != 0) teardownSkin()
        val map = mapCard ?: return
        val rootF = root as FrameLayout
        if (savedDockLp == null) savedDockLp = dockCard.layoutParams
        prefs().edit().putBoolean("skin_busy", true).commit()
        handler.postDelayed({ prefs().edit().putBoolean("skin_busy", false).apply() }, 6000)
        for (v in listOf(videoCard, gaugeHolder, clockCard, dockCard)) (v.parent as? ViewGroup)?.removeView(v)
        val host = SkinLayout(this)
        host.onExternal = { _, l, t, w, h -> root.post { if (skinHost === host) placeMap(l, t, w, h) } }
        skinHost = host
        skinActive = id
        rootF.addView(host, rootF.indexOfChild(map) + 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        content.visibility = View.INVISIBLE
        val glass = id in Skins.GLASS
        val gp = dp(10)
        fun gl(r: Float = 28f) = GlassDrawable(dpf(r * 0.75f))
        when (id) {
            2 -> {
                host.add(videoCard, 20f, 20f, 430f, 242f)
                host.add(wrap(gaugeHolder, neuCard(), neuPad()), 20f, 274f, 430f, 186f)
                host.add(clockCard, 20f, 472f, 430f, 308f)
                host.ext(map, 466f, 20f, 794f, 760f)
                host.add(wrap(dockCard, PanelDrawable(dpf(22f), 0xE60D1222.toInt()), dp(4)), 494f, 684f, 738f, 84f)
            }
            5 -> {
                host.add(wrap(detachButtons(true), neuCard(), neuPad()), 20f, 20f, 96f, 760f)
                host.add(videoCard, 132f, 20f, 548f, 640f)
                host.add(dockCard, 132f, 672f, 548f, 108f)
                host.add(wrap(gaugeHolder, neuCard(), neuPad()), 696f, 20f, 276f, 300f)
                host.add(clockCard, 984f, 20f, 276f, 300f)
                host.ext(map, 696f, 336f, 564f, 444f)
            }
            10 -> {
                val cluster = View(this).apply { background = neuCard() }
                host.add(cluster, 20f, 20f, 1240f, 372f)
                host.add(clockCard, 40f, 34f, 420f, 344f)
                host.add(gaugeHolder, 476f, 28f, 340f, 356f)
                host.add(dockCard, 832f, 150f, 408f, 108f)
                host.add(videoCard, 20f, 408f, 683f, 372f)
                host.ext(map, 719f, 408f, 541f, 372f)
            }
            11 -> {
                host.ext(map, 20f, 20f, 780f, 760f)
                host.add(wrap(gaugeHolder, PanelDrawable(dpf(22f), 0xE00C1020.toInt()), dp(6)), 40f, 84f, 230f, 230f)
                host.add(wrap(detachButtons(false), PanelDrawable(dpf(22f), 0xE00C1020.toInt()), dp(10)), 40f, 680f, 740f, 84f)
                host.add(clockCard, 816f, 20f, 444f, 216f)
                host.add(videoCard, 816f, 248f, 444f, 412f)
                host.add(dockCard, 816f, 672f, 444f, 108f)
            }
            22 -> {
                host.ext(map, 320f, 20f, 640f, 640f)
                val left = View(this).apply { background = gl() }
                host.add(left, 20f, 50f, 380f, 600f)
                host.add(videoCard, 34f, 64f, 352f, 198f)
                host.add(clockCard, 34f, 270f, 352f, 372f)
                host.add(wrap(gaugeHolder, gl(), gp), 900f, 80f, 360f, 400f)
                host.add(wrap(dockCard, gl(32f), dp(4)), 160f, 684f, 960f, 96f)
            }
            25 -> {
                host.ext(map, 0f, 0f, 1280f, 800f)
                // Xarita ustida o'qilishi uchun — to'qroq shisha
                fun gl(r: Float = 28f) = PanelDrawable(dpf(r * 0.75f), 0xCC0B0F24.toInt(), 0x44FFFFFF)
                val v = wrap(videoCard, gl(), gp)
                s25Video = v
                host.add(v, 20f, 20f, 380f, 224f)
                host.add(wrap(clockCard, gl(), gp), 20f, 256f, 380f, 404f)
                val g = wrap(gaugeHolder, gl(), gp)
                s25Gauge = g
                host.add(g, 920f, 84f, 340f, 390f)
                host.add(wrap(dockCard, gl(32f), dp(4)), 420f, 684f, 840f, 96f)
                s25Moving = false
                host.post { g.translationX = (host.width - g.left).toFloat() + dp(40); g.scaleX = 0.6f; g.scaleY = 0.6f }
            }
            28 -> {
                host.add(wrap(clockCard, gl(), gp), 20f, 20f, 270f, 372f)
                host.add(videoCard, 310f, 20f, 660f, 372f)
                host.add(wrap(gaugeHolder, gl(), gp), 990f, 20f, 270f, 372f)
                host.ext(map, 20f, 412f, 470f, 252f)
                host.add(wrap(dockCard, gl(), dp(8)), 510f, 412f, 750f, 252f)
                host.add(wrap(detachButtons(false), gl(32f), dp(10)), 140f, 684f, 1000f, 96f)
            }
        }
        skinRestyle()
        updateMapRun()
        applyClip()
        clockCard.post { layoutSideButtons(true) }
        wakeVideoSurface()
        if (ytPlaying) handler.postDelayed({ keepPlaying() }, 400)
        Diag.log("Ko'rinish qurildi: $id")
    }

    private fun teardownSkin() {
        val host = skinHost ?: return
        handler.removeCallbacks(s25FullRun)
        s25Full = false
        for (v in listOf<View>(videoCard, gaugeHolder, clockCard, dockCard)) {
            (v.parent as? ViewGroup)?.removeView(v)
            v.translationX = 0f; v.scaleX = 1f; v.scaleY = 1f; v.alpha = 1f
        }
        restoreButtons()
        for (w in skinWraps) w.removeAllViews()
        skinWraps.clear()
        (root as FrameLayout).removeView(host)
        skinHost = null
        skinActive = 0
        s25Video = null; s25Gauge = null; s25Moving = false
        content.addView(videoCard, 0)
        topRow.addView(gaugeHolder, 0)
        topRow.addView(clockCard)
        (infoColumn as LinearLayout).addView(dockCard, savedDockLp ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96)))
        content.visibility = View.VISIBLE
        root.post { syncMapToPlace() }
        applyTheme()
        applyClip()
        wakeVideoSurface()
        if (ytPlaying) handler.postDelayed({ keepPlaying() }, 400)
    }

    /** Ko'rinishga xos fon va ranglar (applyTheme'dan keyin ham chaqiriladi). */
    private fun skinRestyle() {
        styleSkinButton()
        val id = skinActive
        if (id == 0) return
        val glass = id in Skins.GLASS
        if (glass) {
            val base = if (id == 28) 0xFF1A0B1E.toInt() else 0xFF0B0820.toInt()
            root.background = when (id) {
                28 -> BlobDrawable(base, listOf(floatArrayOf(-140f, -140f, 600f), floatArrayOf(840f, -120f, 560f), floatArrayOf(380f, 460f, 640f)),
                    intArrayOf(0xAAF97316.toInt(), 0xAAEC4899.toInt(), 0x887C3AED.toInt()))
                else -> BlobDrawable(base, listOf(floatArrayOf(-100f, -120f, 560f), floatArrayOf(840f, 120f, 520f), floatArrayOf(380f, 420f, 600f)),
                    intArrayOf(0x997C3AED.toInt(), 0x8806B6D4.toInt(), 0x77F97316.toInt()))
            }
            window.statusBarColor = base
            window.navigationBarColor = base
            for (v in listOf<View>(clockCard, dockCard, videoCard)) v.background = null
            videoCard.setPadding(0, 0, 0, 0)
            clockCard.setPadding(dp(6), dp(6), dp(6), dp(6))
            dockCard.setPadding(dp(10), 0, dp(10), 0)
            videoCard.findViewById<CornerMaskView>(R.id.videoMask).setColor(Color.TRANSPARENT)
            lmap?.setColors(base, false)
            mapCard?.background = null
            mapCard?.setPadding(0, 0, 0, 0)
            val accent = when (id) { 28 -> 0xFFFB923C.toInt(); else -> 0xFF22D3EE.toInt() }
            gauge.setPalette(pal.copy(accent = accent))
            // Shisha ustida matnlar oq bo'lsin
            clockCard.findViewById<TextClock>(R.id.timeClock).setTextColor(Color.WHITE)
            weatherTemp.setTextColor(Color.WHITE)
            weatherIcon.setTextColor(Color.WHITE)
            compassText.setTextColor(Color.WHITE)
        } else {
            // Ko'rinishning o'z kartalari ham joriy rangga moslanadi
            skinHost?.let { h -> for (i in 0 until h.childCount) { val c = h.getChildAt(i); if (c.background is NeuDrawable && c !== videoCard && c !== clockCard && c !== dockCard && c !== mapCard) c.background = neuCard() } }
            if (id == 11 || id == 2) { mapCard?.background = null; mapCard?.setPadding(0, 0, 0, 0) }
        }
    }

    // ---- 25-ko'rinish: tezlikka qarab video ↔ spidometr, to'xtaganda video to'liq ekranga ----
    private var s25Moving = false
    private var s25Full = false
    private var s25AboveSince = 0L
    private var s25BelowSince = 0L
    private var s25ShownAt = 0L
    private var s25Peak = 0f
    private var s25SavedRect: android.graphics.RectF? = null

    private val s25FullRun = Runnable { setFull25(true) }

    private fun skinSpeed(kmh: Float) {
        if (skinActive != 25) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!s25Moving) {
            if (kmh >= 20f) { if (s25AboveSince == 0L) s25AboveSince = now } else s25AboveSince = 0L
            val cooled = now - s25ShownAt > 8000 || kmh >= 30f
            if (s25AboveSince > 0 && now - s25AboveSince >= 2000 && cooled) { s25Peak = kmh; setMoving25(true) }
        } else {
            s25Peak = maxOf(s25Peak, kmh)
            val back = kmh < 12f || (kmh <= 30f && kmh <= s25Peak - 6f)
            if (back) { if (s25BelowSince == 0L) s25BelowSince = now } else s25BelowSince = 0L
            if (s25BelowSince > 0 && now - s25BelowSince >= 1500) { s25ShownAt = now; setMoving25(false) }
        }
        // To'xtash: 15 soniyadan keyin video to'liq ekranga
        if (kmh < 3f) {
            if (!s25Full && !s25Wait) { s25Wait = true; handler.postDelayed(s25FullRun, 15_000) }
        } else {
            handler.removeCallbacks(s25FullRun)
            s25Wait = false
            if (s25Full && kmh >= 6f) setFull25(false)
        }
    }

    private var s25Wait = false

    private fun setMoving25(on: Boolean) {
        val host = skinHost ?: return
        val v = s25Video ?: return
        val g = s25Gauge ?: return
        if (s25Moving == on) return
        s25Moving = on
        if (on && s25Full) setFull25(false)
        val dur = 1400L
        val ease = android.view.animation.AccelerateDecelerateInterpolator()
        val outLeft = -(v.right + dp(40)).toFloat()
        val outRight = (host.width - g.left + dp(40)).toFloat()
        if (on) {
            v.animate().translationX(outLeft).scaleX(0.85f).scaleY(0.85f).alpha(0.4f).setDuration(dur).setInterpolator(ease).start()
            g.animate().translationX(0f).scaleX(1f).scaleY(1f).alpha(1f).setDuration(dur).setInterpolator(ease).start()
        } else {
            g.animate().translationX(outRight).scaleX(0.6f).scaleY(0.6f).alpha(0.6f).setDuration(dur).setInterpolator(ease).start()
            v.animate().translationX(0f).scaleX(1f).scaleY(1f).alpha(1f).setDuration(dur).setInterpolator(ease).start()
        }
        Diag.log("25-ko'rinish: " + if (on) "harakat — spidometr" else "sekin — video")
    }

    private fun setFull25(on: Boolean) {
        s25Wait = false
        val host = skinHost ?: return
        val v = s25Video ?: return
        if (skinActive != 25 || s25Full == on) return
        if (on && (s25Moving || webAway || expanded)) return
        s25Full = on
        if (on) {
            s25SavedRect = host.rectOf(v)
            v.bringToFront()
            v.setPadding(0, 0, 0, 0)
            v.background = null
            web.evaluateJavascript("document.documentElement.classList.toggle('avto-clip', true);", null)
            host.animateRect(v, android.graphics.RectF(0f, 0f, 1280f, 800f), 500)
        } else {
            val r = s25SavedRect ?: android.graphics.RectF(20f, 20f, 400f, 244f)
            host.animateRect(v, r, 500) {
                v.background = PanelDrawable(dpf(21f), 0xCC0B0F24.toInt(), 0x44FFFFFF)
                v.setPadding(dp(10), dp(10), dp(10), dp(10))
                // Boshqa kartalar yana ustda bo'lishi uchun
                for (i in 0 until host.childCount) host.getChildAt(i).takeIf { it !== v && it !== mapCard }?.bringToFront()
                applyClip()
            }
        }
        Diag.log("25-ko'rinish: video " + if (on) "to'liq ekranga (to'xtab turibdi)" else "joyiga")
    }

    // =================== Dizayn (neumorfik) ===================

    private val themeCheck = object : Runnable {
        override fun run() {
            if (appliedDay != LauncherTheme.palette(this@DashActivity, forceDay = skinId() == 6, forceNight = skinId() in Skins.GLASS).isDay) applyTheme()
            handler.postDelayed(this, THEME_CHECK_MS)
        }
    }

    private fun neu(shape: Int, radiusDp: Int, depthDp: Float, mode: Int, highlight: Boolean = false) =
        NeuDrawable(pal, shape, dpf(radiusDp.toFloat()), dpf(depthDp), mode, highlight)

    private fun applyTheme() {
        pal = LauncherTheme.palette(this, forceDay = skinId() == 6, forceNight = skinId() in Skins.GLASS)
        appliedDay = pal.isDay
        root.setBackgroundColor(pal.surface)
        window.statusBarColor = pal.surface
        window.navigationBarColor = pal.surface

        // Kartalar — bo'rtib chiqqan
        val cardDepth = 7f
        val cm = NeuDrawable.margin(dpf(cardDepth)).toInt()
        videoCard.background = neu(NeuDrawable.RECT, 26, cardDepth, NeuDrawable.RAISED)
        mapCard?.let {
            it.background = neu(NeuDrawable.RECT, 26, cardDepth, NeuDrawable.RAISED)
            it.setPadding(cm + dp(6), cm + dp(6), cm + dp(6), cm + dp(6))
            lmap?.setColors(pal.surface, pal.isDay)
        }
        videoCard.setPadding(cm + dp(6), cm + dp(6), cm + dp(6), cm + dp(6))
        // Burchaklar niqob bilan yumaloqlanadi (clip qilinmaydi — video silliq ishlaydi)
        findViewById<CornerMaskView>(R.id.videoMask).setColor(pal.surface)
        btnNav.imageTintList = LauncherTheme.tint(pal.accent)
        btnTaxi.imageTintList = LauncherTheme.tint(0xFFFFC107.toInt())
        findViewById<ImageButton>(R.id.btnClock).apply {
            background = neu(NeuDrawable.OVAL, 0, 3.5f, NeuDrawable.BUTTON)
            imageTintList = LauncherTheme.tint(pal.accent)
        }
        val pillDepth = dpf(5f)
        val pm = NeuDrawable.margin(pillDepth).toInt()
        for (b in arrayOf(btnRestore, btnRestoreNav)) {
            b.background = NeuDrawable(pal, NeuDrawable.RECT, dpf(22f), pillDepth, NeuDrawable.BUTTON)
            b.setPadding(pm + dp(14), 0, pm + dp(14), 0)
            b.setTextColor(if (b == btnRestore) pal.accent else pal.text)
        }

        clockCard.background = neu(NeuDrawable.RECT, 26, cardDepth, NeuDrawable.RAISED)
        clockCard.setPadding(cm, cm, cm, cm)
        dockCard.background = neu(NeuDrawable.RECT, 30, cardDepth, NeuDrawable.RAISED)
        dockCard.setPadding(cm + dp(4), cm - dp(4), cm + dp(4), cm - dp(4))

        gauge.setPalette(pal)
        gaugeBig.setPalette(pal)
        gauge.limit = speedLimit()
        gaugeBig.limit = speedLimit()
        SpeedZone.onChange = { applySpeedLimit() }
        SpeedZone.init(this)
        UzTiles.ensure(this)
        setupDucking()
        watchNetwork()
        // Madina modeli bo'lmasa — internet borida oldindan yuklab qo'yiladi
        if (voiceOn() && ModelStore.ready(this) == null) root.postDelayed(modelRetry, 15_000)
        for (b in arrayOf(btnBt, btnBtTrip)) {
            b.background = neu(NeuDrawable.OVAL, 0, 3.5f, NeuDrawable.BUTTON)
            b.setTextColor(pal.accent)
        }
        buildTripStats()
        volumeOverlay.setPalette(pal)

        // Tugmalar — bo'rtgan, bosilganda ichkariga botadi
        for (b in arrayOf(btnPrev, btnNext)) {
            b.background = neu(NeuDrawable.OVAL, 0, 4.5f, NeuDrawable.BUTTON)
            b.imageTintList = LauncherTheme.tint(pal.text)
        }
        btnPlay.background = neu(NeuDrawable.OVAL, 0, 5f, NeuDrawable.BUTTON, highlight = true)
        btnPlay.imageTintList = LauncherTheme.tint(pal.accent)
        btnTheme.imageTintList = LauncherTheme.tint(pal.textDim)
        findViewById<View>(R.id.dockDivider).setBackgroundColor(LauncherTheme.withAlpha(pal.shadowDark, 0x90))

        // Matnlar
        findViewById<TextClock>(R.id.timeClock).setTextColor(pal.text)
        findViewById<TextView>(R.id.dateClock).setTextColor(pal.accent)
        updateDate()
        weatherTemp.setTextColor(pal.text)
        weatherIcon.setTextColor(pal.text)
        weatherDesc.setTextColor(pal.textDim)
        compassText.setTextColor(pal.text)
        compassArrow.imageTintList = LauncherTheme.tint(pal.accent)
        statOverlay.setBackgroundColor(LauncherTheme.withAlpha(pal.surface, 0xF6))
        bigStat.setPalette(pal)
        statTitle.setTextColor(pal.text)
        statSub.setTextColor(pal.textDim)
        styleInfoCard()
        gpsHint.setTextColor(pal.textDim)

        buildDock()
        skinRestyle()
    }

    private fun showThemeMenu() {
        val limit = speedLimitSetting()
        val items = arrayOf(
            "🎨  Rang: " + LauncherTheme.ACCENT_NAMES[LauncherTheme.accentIndex(this)],
            "🌓  Rejim: " + LauncherTheme.MODE_NAMES[LauncherTheme.mode(this)],
            "🚦  Tezlik ogohlantirishi: " + when (limit) { -1 -> "avto (hudud bo'yicha)"; 0 -> "o'chiq"; else -> "$limit km/soat" },
            "🏠  Hozirgi joyni Uy deb saqlash",
            "💼  Hozirgi joyni Ish deb saqlash",
            "🗺  Navigator o'rniga launcher xaritasi: " + (if (builtinMap()) "yoqiq" else "o'chiq"),
            "🔄  Safar hisobini nolga tushirish",
            "🔧  Texnik xizmat daftarchasi",
            "🎵  YouTube fon rejimi: " + (if (bgPlayEnabled()) "yoqiq" else "o'chiq"),
            "🩺  Diagnostika (xatolarni ko'rish)",
            "☀️  Yorqinlik: " + brightnessLabel(),
            "🎙  Madina ovozli yordamchi: " + (if (voiceOn()) "yoqiq" else "o'chiq") + "  (holati, yuklab olish, sinash)",
            "🔑  Litsenziya: " + licenseLabel(),
            "🛠  Ruxsatlar va sozlash" + (if (SetupActivity.allDone(this)) "" else "  ⚠️"),
            "🔊  Tezlik cheklovini ovozda aytish: " + (if (sayLimitOn()) "yoqiq" else "o'chiq"),
            "🏫  Maktab/bog'cha ogohlantirishi: " + (if (eduWarnOn()) "yoqiq" else "o'chiq"),
            "🌍  Hudud tezliklari: shahar ${SpeedZone.Zone.CITY.limit} · qishloq ${SpeedZone.Zone.SETTLEMENT.limit} · tashqari ${SpeedZone.Zone.OPEN.limit} · trassa ${SpeedZone.Zone.HIGHWAY.limit}",
            "🗺  Xaritani fayldan yuklash (uz.pmtiles)",
            "🎞  Internetsiz videolar (AvtoVideo papkasi)",
            "🖼  Launcher ko'rinishi: " + (Skins.NAMES[skinId()] ?: "")
        )
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Sozlamalar")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle("Rang")
                        .setSingleChoiceItems(LauncherTheme.ACCENT_NAMES.toTypedArray(), LauncherTheme.accentIndex(this)) { d, i ->
                            LauncherTheme.setAccent(this, i)
                            applyTheme()
                            d.dismiss()
                        }.show()
                    1 -> AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle("Rejim")
                        .setSingleChoiceItems(LauncherTheme.MODE_NAMES.toTypedArray(), LauncherTheme.mode(this)) { d, i ->
                            LauncherTheme.setMode(this, i)
                            applyTheme()
                            d.dismiss()
                        }.show()
                    2 -> pickSpeedLimit()
                    3 -> savePlaceHere(Slots.HOME)
                    4 -> savePlaceHere(Slots.WORK)
                    5 -> {
                        val on = !builtinMap()
                        prefs().edit().putBoolean("builtin_map", on).apply()
                        relayout()
                        Toast.makeText(this, if (on) "Launcher xaritasi yoqildi. Navigator — tugma bilan ochiladi"
                            else "Navigator yana avtomatik yonida ochiladi", Toast.LENGTH_LONG).show()
                        if (!on) autoNavigator()
                    }
                    6 -> AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                        .setMessage("Safar hisobini yangidan boshlaysizmi?")
                        .setPositiveButton("Ha") { _, _ ->
                            Trip.reset(this)
                            updateTripStats()
                        }
                        .setNegativeButton("Yo'q", null).show()
                    7 -> Slots.open(this, Slots.SERVICE)
                    9 -> showDiag()
                    10 -> pickBrightnessMode()
                    11 -> showMadinaPanel()
                    12 -> showLicenseInfo()
                    13 -> startActivity(Intent(this, SetupActivity::class.java))
                    14 -> prefs().edit().putBoolean("say_limit", !sayLimitOn()).apply()
                    15 -> prefs().edit().putBoolean("edu_warn", !eduWarnOn()).apply()
                    16 -> editZoneLimits()
                    17 -> pickMapFile()
                    18 -> showOfflinePanel()
                    19 -> showSkinPicker()
                    8 -> {
                        val on = !bgPlayEnabled()
                        prefs().edit().putBoolean("bg_play", on).apply()
                        if (on) askNotificationsOnce()
                        Toast.makeText(
                            this,
                            if (on) "🎵 YouTube musiqasi boshqa ilova ochilganda ham, ekran o'chganda ham o'ynayveradi"
                            else "YouTube launcher yopilganda to'xtaydi",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .show()
    }

    private fun brightnessLabel(): String {
        val saved = prefs().getFloat("brightness", -1f)
        return if (saved < 0f) "planshetning o'zi" else "${(saved * 100).toInt()}%"
    }

    /** Yorqinlik: maksimal yoki planshetning o'z sozlamasi (launcher aralashmaydi). */
    private fun pickBrightnessMode() {
        val names = arrayOf("☀️ Maksimal (100%)", "🔆 75%", "🌗 50%", "⚙️ Planshetning o'zi (launcher aralashmaydi)")
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Yorqinlik")
            .setItems(names) { _, i ->
                when (i) {
                    0 -> setBrightness(1f)
                    1 -> setBrightness(0.75f)
                    2 -> setBrightness(0.5f)
                    3 -> {
                        prefs().edit().remove("brightness").apply()
                        window.attributes = window.attributes.apply {
                            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                        }
                    }
                }
                if (i < 3) askWriteSettingsOnce()
            }
            .show()
    }

    private fun showDiag() {
        val mw = if (Build.VERSION.SDK_INT >= 24) isInMultiWindowMode else false
        val head = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                "Oflayn xarita: ${SpeedZone.info}\n" + "Hudud: ${SpeedZone.zone?.label ?: "—"} — ${SpeedZone.reason}\n" + "Ekran bo'lingan: ${if (mw) "ha" else "yo'q"} · Navigator: ${Slots.navigatorPackage(this) ?: "yo'q"}\n" +
                "Ilova versiyasi: " + (try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }) + "\n\n"
        val tv = TextView(this).apply {
            text = head + Diag.text().ifEmpty { "(hali yozuv yo'q)" }
            textSize = 11f
            setTextColor(0xFFE8EDF2.toInt())
            setTextIsSelectable(true)
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val sv = android.widget.ScrollView(this).apply { addView(tv) }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("🩺 Diagnostika")
            .setView(sv)
            .setPositiveButton("Yopish", null)
            .setNeutralButton("Tozalash") { _, _ -> Diag.clear() }
            .show()
        sv.post { sv.fullScroll(View.FOCUS_DOWN) }
    }

    // =================== Tezlik ogohlantirishi ===================

    private val speedLimits = intArrayOf(0, 40, 60, 70, 80, 90, 100, 110, 120)

    /** Sozlama: -1 — avto (hudud bo'yicha), 0 — o'chiq, boshqasi — qo'lda tanlangan chegara. */
    private fun speedLimitSetting(): Int {
        val p = prefs()
        if (!p.getBoolean("speed_auto_migrated", false)) {
            p.edit().putBoolean("speed_auto_migrated", true).putInt("speed_limit", -1).apply()
        }
        return p.getInt("speed_limit", -1)
    }

    /** Hozir amaldagi chegara (avto rejimda — hudud bo'yicha; hudud hali noma'lum bo'lsa — ogohlantirilmaydi). */
    private fun speedLimit(): Int {
        val s = speedLimitSetting()
        return if (s == -1) SpeedZone.limit ?: 0 else s
    }

    private fun applySpeedLimit() {
        gauge.limit = speedLimit()
        gaugeBig.limit = speedLimit()
        lmap?.setLimit(speedLimit())
        showZoneHint()
        announceLimit()
    }

    // ---- Ovozli ogohlantirishlar (Madina ovozi) ----
    private var spokenLimit = -1
    private var spokenAt = 0L
    private fun sayLimitOn() = prefs().getBoolean("say_limit", true)
    private fun eduWarnOn() = prefs().getBoolean("edu_warn", true)

    /** Hudud o'zgarib, cheklov boshqacha bo'lsa: "Tezlik cheklovi oltmish". */
    private fun announceLimit() {
        if (speedLimitSetting() != -1) return
        val l = speedLimit()
        if (l <= 0) return
        if (spokenLimit == -1) { spokenLimit = l; return } // birinchi aniqlanishda aytilmaydi
        if (l == spokenLimit) return
        spokenLimit = l
        val now = android.os.SystemClock.elapsedRealtime()
        if (!sayLimitOn() || now - spokenAt < 15_000) return
        val kmh = lastLocation?.let { if (it.hasSpeed()) it.speed * 3.6f else 0f } ?: 0f
        if (kmh < 5f) return
        spokenAt = now
        madinaSay(listOf("Tezlik cheklovi") + numWords(l))
    }

    private fun onEdu(kind: String) {
        if (!eduWarnOn()) return
        Diag.log("Ogohlantirish: oldinda " + if (kind == "school") "maktab" else "bog'cha")
        madinaSay(listOf(if (kind == "school") "Oldinda maktab bor. Ehtiyot bo'ling!" else "Oldinda bog'cha bor. Ehtiyot bo'ling!"))
    }

    /** Spidometr ostida hudud: "🏙 Shahar · 60" (avto rejimda, GPS ishlayotganda). */
    private fun showZoneHint() {
        if (lastLocation == null) return
        val z = SpeedZone.zone
        if (speedLimitSetting() == -1 && z != null) {
            gpsHint.text = "${z.label} · ${SpeedZone.limit ?: z.limit}"
            gpsHint.setOnClickListener { pickSpeedLimit() }
            gpsHint.visibility = View.VISIBLE
        } else {
            gpsHint.visibility = View.GONE
        }
    }

    private fun pickSpeedLimit() {
        val values = intArrayOf(-1) + speedLimits
        val names = values.map {
            when (it) {
                -1 -> "🗺 Avto (xarita bo'yicha): shahar ${SpeedZone.Zone.CITY.limit} · aholi punkti ${SpeedZone.Zone.SETTLEMENT.limit} · aholisiz joy ${SpeedZone.Zone.OPEN.limit} · trassa ${SpeedZone.Zone.HIGHWAY.limit}"
                0 -> "O'chiq"
                else -> "$it km/soat"
            }
        }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Tezlik oshsa ogohlantirish")
            .setSingleChoiceItems(names, values.indexOf(speedLimitSetting()).coerceAtLeast(0)) { d, i ->
                prefs().edit().putInt("speed_limit", values[i]).apply()
                if (values[i] == -1) lastLocation?.let { SpeedZone.onLocation(it) }
                applySpeedLimit()
                d.dismiss()
            }
            .setNeutralButton("⚙️ Tezliklarni sozlash") { _, _ -> editZoneLimits() }
            .show()
    }

    /** Signal necha km/soat oshganda chalinadi. */
    private fun warnMargin() = prefs().getInt("warn_margin", 2)

    /** Hudud tezliklarini ilova ichida o'zgartirish. */
    private fun editZoneLimits() {
        val zones = SpeedZone.Zone.values()
        val rows = zones.map { "${it.title}:  ${it.limit} km/soat" } + listOf(
            "🚸 Yo'l belgilaridagi tezlik: " + (if (SpeedZone.useSigns) "hisobga olinadi" else "hisobga olinmaydi"),
            "🔔 Signal: cheklovdan ${warnMargin()} km/soat oshganda",
            "↩️ Standart holatga qaytarish (60 · 70 · 90 · 100)"
        )
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Hudud tezliklari")
            .setItems(rows.toTypedArray()) { _, i ->
                when {
                    i < zones.size -> {
                        val z = zones[i]
                        val opts = (20..130 step 10).toList()
                        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle(z.title)
                            .setSingleChoiceItems(opts.map { "$it km/soat" + if (it == z.defLimit) "  (standart)" else "" }.toTypedArray(),
                                opts.indexOf(z.limit)) { d, k ->
                                SpeedZone.setZoneLimit(z, opts[k])
                                applySpeedLimit()
                                d.dismiss()
                                editZoneLimits()
                            }.show()
                    }
                    i == zones.size -> {
                        SpeedZone.useSigns = !SpeedZone.useSigns
                        applySpeedLimit(); editZoneLimits()
                    }
                    i == zones.size + 1 -> {
                        val opts = intArrayOf(0, 2, 5, 10, 15, 20)
                        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle("Signal qachon chalinsin?")
                            .setSingleChoiceItems(opts.map { if (it == 0) "Cheklovdan oshishi bilan" else "Cheklovdan $it km/soat oshganda" }.toTypedArray(),
                                opts.indexOf(warnMargin())) { d, k ->
                                prefs().edit().putInt("warn_margin", opts[k]).apply()
                                d.dismiss(); editZoneLimits()
                            }.show()
                    }
                    else -> {
                        SpeedZone.resetLimits()
                        prefs().edit().remove("warn_margin").apply()
                        applySpeedLimit(); editZoneLimits()
                    }
                }
            }
            .setNegativeButton("Yopish", null)
            .show()
    }

    private var lastWarn = 0L
    private var tone: android.media.ToneGenerator? = null

    /** Chegaradan oshganda: qisqa signal (har 15 soniyada ko'pi bilan bir marta) va spidometr qizaradi. */
    private fun checkSpeed(kmh: Float) {
        val limit = speedLimit()
        if (limit <= 0 || kmh <= limit + warnMargin()) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastWarn < 15_000) return
        lastWarn = now
        try {
            if (tone == null) tone = android.media.ToneGenerator(AudioManager.STREAM_MUSIC, 90)
            tone?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 400)
        } catch (e: Exception) {
        }
    }

    // =================== Texnik xizmat ogohlantirishi ===================

    private var lastServiceLevel = -1

    /** Moy almashtirish vaqti yaqinlashsa yoki kelsa — ogohlantiradi. */
    private var serviceDialog: AlertDialog? = null

    private fun checkService() {
        val level = Service.oilLevel(this)
        if (level != lastServiceLevel) {
            lastServiceLevel = level
            buildDock() // kalit belgisi rangi yangilanadi
        }
        // Oyna allaqachon ochiq bo'lsa yoki ekran ko'rinmasa — ogohlantirmaymiz (keyin ko'rsatiladi)
        if (serviceDialog?.isShowing == true || isFinishing || !hasWindowFocus()) return
        if (!Service.shouldWarn(this, level)) return
        val rem = Service.oilRemaining(this) ?: return
        if (level == 2) {
            try {
                if (tone == null) tone = android.media.ToneGenerator(AudioManager.STREAM_MUSIC, 90)
                tone?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 500)
            } catch (e: Exception) {
            }
            serviceDialog = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("🛢 Moy almashtirish vaqti keldi!")
                .setMessage(
                    if (rem < 0) "Belgilangan probegdan ${-rem} km o'tib ketdi. Iltimos, moyni almashtiring."
                    else "Belgilangan probegga yetildi. Iltimos, moyni almashtiring."
                )
                .setPositiveButton("Daftarchani ochish") { _, _ -> Slots.open(this, Slots.SERVICE) }
                .setNegativeButton("Keyinroq", null)
                .show()
        } else {
            Toast.makeText(this, "🛢 Moy almashtirishga $rem km qoldi", Toast.LENGTH_LONG).show()
        }
    }

    // =================== Uy / Ish manzili ===================

    private fun savePlaceHere(key: String) {
        val loc = bestKnownLocation()
        if (loc == null) {
            Toast.makeText(this, "Joylashuv hali aniqlanmagan. GPS signalini kuting va qayta urinib ko'ring.", Toast.LENGTH_LONG).show()
            return
        }
        Slots.savePlace(this, key, loc.latitude, loc.longitude)
        buildDock()
        Toast.makeText(
            this,
            if (key == Slots.HOME) "🏠 Uy manzili saqlandi. Pastdagi «Uyga» tugmasi marshrut quradi."
            else "💼 Ish manzili saqlandi. Pastdagi «Ishga» tugmasi marshrut quradi.",
            Toast.LENGTH_LONG
        ).show()
    }

    // =================== Ilova tugmalari (dock) ===================

    private var dockKey = ""

    private fun buildDock() {
        if (!::pal.isInitialized) return
        val list = Slots.dock(this)
        val cleaned = list.filter { Slots.isValid(this, it) }
        if (cleaned.size != list.size) Slots.saveDock(this, cleaned)
        // Hech narsa o'zgarmagan bo'lsa — qayta chizmaymiz (surilgan joy saqlanadi)
        val key = cleaned.joinToString("|") + "#" + pal.hashCode() + "#" + Service.oilLevel(this) + "#" + voiceOn() + VoiceService.running
        if (key == dockKey && dockRow.childCount > 0) return
        dockKey = key
        dockRow.removeAllViews()
        val size = dp(62)
        cleaned.forEachIndexed { i, key ->
            val b = ImageView(this).apply {
                background = neu(NeuDrawable.OVAL, 0, 4.5f, NeuDrawable.BUTTON)
                setImageDrawable(Slots.icon(this@DashActivity, key))
                scaleType = ImageView.ScaleType.FIT_CENTER
                val pad = dp(if (Slots.isBuiltin(key)) 19 else 15)
                setPadding(pad, pad, pad, pad)
                imageTintList = when {
                    key == Slots.SERVICE -> LauncherTheme.tint(
                        when (Service.oilLevel(this@DashActivity)) {
                            2 -> 0xFFFF5468.toInt()
                            1 -> 0xFFFFA62B.toInt()
                            else -> pal.accent
                        }
                    )
                    // 🎙 Madina: o'chiq — kulrang, yoqilgan (Bluetooth kutmoqda) — xira, tinglayapti — yorqin yashil
                    key == Slots.VOICE -> LauncherTheme.tint(
                        when {
                            !voiceOn() -> pal.textDim
                            VoiceService.running -> 0xFF34D399.toInt()
                            else -> LauncherTheme.withAlpha(pal.accent, 0x99)
                        }
                    )
                    Slots.isBuiltin(key) -> LauncherTheme.tint(pal.accent)
                    else -> null
                }
                isClickable = true
                isFocusable = true
                contentDescription = Slots.label(this@DashActivity, key)
                setOnClickListener { Slots.open(this@DashActivity, key) }
                setOnLongClickListener {
                    showDockMenu(i, key)
                    true
                }
            }
            dockRow.addView(b, LinearLayout.LayoutParams(size, size))
        }
        // "+" — yangi tugma qo'shish
        val add = ImageView(this).apply {
            background = neu(NeuDrawable.OVAL, 0, 3.5f, NeuDrawable.INSET)
            setImageResource(R.drawable.ic_add)
            imageTintList = LauncherTheme.tint(pal.accent)
            val pad = dp(20)
            setPadding(pad, pad, pad, pad)
            isClickable = true
            contentDescription = getString(R.string.add_app)
            setOnClickListener { pickApp(APPEND) }
        }
        dockRow.addView(add, LinearLayout.LayoutParams(size, size))
    }

    private fun showDockMenu(index: Int, key: String) {
        val items = arrayOf("Boshqa ilovaga almashtirish", "Chapga surish", "O'ngga surish", "Tugmani o'chirish")
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(Slots.label(this, key))
            .setItems(items) { _, which ->
                val list = Slots.dock(this)
                if (index !in list.indices) return@setItems
                when (which) {
                    0 -> {
                        pickApp(index)
                        return@setItems
                    }
                    1 -> if (index > 0) {
                        val t = list[index - 1]; list[index - 1] = list[index]; list[index] = t
                    }
                    2 -> if (index < list.size - 1) {
                        val t = list[index + 1]; list[index + 1] = list[index]; list[index] = t
                    }
                    3 -> list.removeAt(index)
                }
                Slots.saveDock(this, list)
                buildDock()
            }
            .show()
    }

    private fun pickApp(slot: Int) {
        val i = Intent(this, AppDrawerActivity::class.java).putExtra(AppDrawerActivity.EXTRA_SLOT, slot)
        @Suppress("DEPRECATION")
        startActivityForResult(i, REQ_PICK)
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_MAP) {
            if (resultCode == RESULT_OK) data?.data?.let { importMap(it) }
            return
        }
        if (requestCode == REQ_CLIPS) {
            if (resultCode == RESULT_OK && data != null) {
                val uris = ArrayList<android.net.Uri>()
                data.clipData?.let { cd -> for (i in 0 until cd.itemCount) uris.add(cd.getItemAt(i).uri) }
                if (uris.isEmpty()) data.data?.let { uris.add(it) }
                importClips(uris)
            }
            return
        }
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return
        val slot = data.getIntExtra(AppDrawerActivity.EXTRA_SLOT, -1)
        val key = data.getStringExtra(AppDrawerActivity.EXTRA_KEY) ?: return
        if (key.isEmpty() || slot < 0) return
        val list = Slots.dock(this)
        if (slot in list.indices) list[slot] = key else list.add(key)
        Slots.saveDock(this, list)
        buildDock()
    }

    // =================== Ovoz: surib boshqarish ===================

    private val hideVolume = Runnable {
        volumeOverlay.animate().alpha(0f).setDuration(250).withEndAction {
            volumeOverlay.visibility = View.GONE
        }.start()
    }

    private val volumeListener = object : VolumeSwipeLayout.Listener {
        override fun onVolumeSwipeStart() {
            handler.removeCallbacks(hideVolume)
            volumeOverlay.animate().cancel()
            volumeOverlay.label = "OVOZ"
            volumeOverlay.alpha = 1f
            volumeOverlay.visibility = View.VISIBLE
            showVolumeLevel()
        }

        // ---- Spidometr ustida surish: ekran yorqinligi ----
        override fun onBrightnessSwipeStart() {
            brightStart = currentBrightness()
            brightNow = brightStart
            handler.removeCallbacks(hideVolume)
            volumeOverlay.animate().cancel()
            volumeOverlay.label = "YORUG'LIK"
            volumeOverlay.alpha = 1f
            volumeOverlay.visibility = View.VISIBLE
            volumeOverlay.setLevel((currentBrightness() * 100).toInt(), 100)
        }

        override fun onBrightnessStep(delta: Int) {}

        override fun onBrightnessDrag(fraction: Float) {
            val v = (brightStart + fraction).coerceIn(0.03f, 1f)
            brightNow = v
            // Darhol (silliq) — oyna yorqinligi; tizim sozlamasi kamroq yoziladi
            window.attributes = window.attributes.apply { screenBrightness = toLinear(v) }
            volumeOverlay.setLevel((v * 100).toInt(), 100)
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastBrightWrite > 250) {
                lastBrightWrite = now
                writeSystemBrightness(v)
            }
        }

        override fun onBrightnessSwipeEnd() {
            handler.postDelayed(hideVolume, 1200)
            setBrightness(brightNow)
            askWriteSettingsOnce()
        }

        override fun onVolumeStep(delta: Int) {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val next = (cur + delta).coerceIn(0, max)
            if (next != cur) {
                try {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
                } catch (e: SecurityException) {
                }
            }
            showVolumeLevel()
        }

        override fun onVolumeSwipeEnd() {
            handler.postDelayed(hideVolume, 1200)
        }
    }

    // =================== Ekran yorqinligi ===================

    private fun canWriteSettings() = Build.VERSION.SDK_INT < 23 || android.provider.Settings.System.canWrite(this)

    /** Joriy yorqinlik 0..1 (saqlangan qiymat yoki tizimniki). */
    private var brightStart = 0.6f
    private var brightNow = 0.6f
    private var lastBrightWrite = 0L

    /** Ko'z sezishiga mos (perseptual) qiymatdan ekranning chiziqli yorqinligiga. */
    private fun toLinear(v: Float): Float = v.coerceIn(0.03f, 1f)

    private fun writeSystemBrightness(v: Float) {
        if (!canWriteSettings()) return
        try {
            android.provider.Settings.System.putInt(
                contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
                android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            android.provider.Settings.System.putInt(
                contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, (toLinear(v) * 255).toInt().coerceIn(2, 255)
            )
        } catch (e: Exception) {
        }
    }

    private fun currentBrightness(): Float {
        val saved = prefs().getFloat("brightness", -1f)
        if (saved >= 0f) return saved
        return try {
            android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (e: Exception) {
            0.6f
        }
    }

    /**
     * Ruxsat bo'lsa — butun planshet yorqinligi (tizim sozlamasi) o'zgaradi;
     * ruxsat bo'lmasa — launcher oynasi ochiq paytdagi yorqinlik.
     */
    private fun setBrightness(level: Float) {
        val v = level.coerceIn(0.03f, 1f)
        prefs().edit().putFloat("brightness", v).apply()
        if (canWriteSettings()) {
            try {
                android.provider.Settings.System.putInt(
                    contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE,
                    android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
                android.provider.Settings.System.putInt(
                    contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, (toLinear(v) * 255).toInt().coerceIn(2, 255)
                )
                window.attributes = window.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                }
                return
            } catch (e: Exception) {
            }
        }
        window.attributes = window.attributes.apply { screenBrightness = toLinear(v) }
    }

    /** Butun planshet uchun yorqinlikni saqlash ruxsati (bir marta so'raladi). */
    private fun askWriteSettingsOnce() {
        if (canWriteSettings() || prefs().getBoolean("write_settings_asked", false)) return
        prefs().edit().putBoolean("write_settings_asked", true).apply()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Ekran yorqinligi")
            .setMessage(
                "Hozir yorqinlik faqat launcher ochiq turganda o'zgaradi. Butun planshet uchun o'zgarishi " +
                        "(Navigator va boshqa ilovalarda ham) uchun «Tizim sozlamalarini o'zgartirish» ruxsatini bering."
            )
            .setPositiveButton("Ruxsat berish") { _, _ ->
                try {
                    startActivity(
                        Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:$packageName"))
                    )
                } catch (e: Exception) {
                }
            }
            .setNegativeButton("Keyinroq", null)
            .show()
    }

    private fun showVolumeLevel() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        volumeOverlay.setLevel(cur, max)
        updateStatus()
    }

    private fun updateStatus() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val vol = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
        // Batareya
        batteryChip.text = if (batteryPct >= 0) "$batteryPct%" else "—"
        chipFrac(batteryChip, if (batteryPct >= 0) batteryPct / 100f else 0f, batteryColor())
        chipIcon(batteryChip, if (batteryCharging) R.drawable.ic_battery_charging else R.drawable.ic_battery, batteryColor())
        // Ovoz
        statusText.text = "$vol%"
        chipFrac(statusText, vol / 100f, pal.accent)
        chipIcon(statusText, R.drawable.ic_volume, if (vol == 0) pal.textDim else pal.accent)
        // Wi-Fi
        val wifi = wifiConnected()
        wifiChip.text = "Wi-Fi"
        chipFrac(wifiChip, if (wifi) 1f else 0f, pal.accent)
        chipIcon(wifiChip, if (wifi) R.drawable.ic_wifi else R.drawable.ic_wifi_off, if (wifi) pal.accent else pal.textDim)
        // Bluetooth
        val bt = btState()
        btConnectedCache = bt == 2
        btChip.text = "BT"
        chipFrac(btChip, when (bt) { 2 -> 1f; 1 -> 0.5f; else -> 0f }, 0xFF3AA8FF.toInt())
        btChip.contentDescription = when (bt) { 2 -> "Bluetooth ulangan"; 1 -> "Bluetooth yoqiq"; else -> "Bluetooth o'chiq" }
        chipIcon(btChip, if (bt == 2) R.drawable.ic_bt_connected else R.drawable.ic_bt, if (bt == 2) pal.accent else pal.textDim)
        if (statMode.isNotEmpty()) updateStat()
    }

    private fun chipIcon(tv: TextView, res: Int, color: Int) {
        if (chipIconPx == 0 && clockCard.width > 0) { tv.setCompoundDrawablesRelative(null, null, null, null); return }
        val d = getDrawable(res)?.mutate() ?: return
        d.setTint(color)
        val s = if (chipIconPx > 0) chipIconPx else dp(16)
        d.setBounds(0, 0, s, s)
        tv.setCompoundDrawablesRelative(d, null, null, null)
    }

    private fun batteryColor(): Int = when {
        batteryCharging -> 0xFF41E08A.toInt()
        batteryPct in 0..19 -> 0xFFFF5468.toInt()
        batteryPct in 20..49 -> 0xFFFFA62B.toInt()
        else -> pal.accent
    }

    @Suppress("DEPRECATION")
    private fun wifiConnected(): Boolean = try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        if (Build.VERSION.SDK_INT >= 23) {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
        } else {
            cm.activeNetworkInfo?.type == android.net.ConnectivityManager.TYPE_WIFI && cm.activeNetworkInfo?.isConnected == true
        }
    } catch (e: Exception) {
        false
    }

    /** 0 — o'chiq, 1 — yoqiq (ulanmagan), 2 — qurilmaga ulangan. */
    private fun btState(): Int = try {
        @Suppress("DEPRECATION")
        val a = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
        when {
            a == null || !a.isEnabled -> 0
            a.getProfileConnectionState(android.bluetooth.BluetoothProfile.A2DP) == android.bluetooth.BluetoothProfile.STATE_CONNECTED ||
                    a.getProfileConnectionState(android.bluetooth.BluetoothProfile.HEADSET) == android.bluetooth.BluetoothProfile.STATE_CONNECTED -> 2
            else -> 1
        }
    } catch (e: SecurityException) {
        try {
            @Suppress("DEPRECATION")
            if (android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.isEnabled == true) 1 else 0
        } catch (e2: Exception) {
            0
        }
    } catch (e: Exception) {
        0
    }

    /** Ovozni o'chirish / avvalgi darajaga qaytarish. */
    private fun toggleMute() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        try {
            if (cur > 0) {
                prefs().edit().putInt("vol_before_mute", cur).apply()
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                Toast.makeText(this, "🔇 Ovoz o'chirildi", Toast.LENGTH_SHORT).show()
            } else {
                val back = prefs().getInt("vol_before_mute", max / 2).coerceIn(1, max)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, back, 0)
                Toast.makeText(this, "🔊 Ovoz qaytarildi", Toast.LENGTH_SHORT).show()
            }
        } catch (e: SecurityException) {
        }
        updateStatus()
    }

    /**
     * Mashina Bluetooth'iga ulanganmi. Android 12+ da "Yaqin atrofdagi qurilmalar" ruxsati
     * berilmagan bo'lsa, buni bilib bo'lmaydi — u holda hisoblashni to'xtatmaymiz.
     */
    private fun carConnected(): Boolean {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return true
        return btConnectedCache
    }

    private var btConnectedCache = false

    private fun openSettings(action: String) {
        try {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        }
    }

    /** Wi-Fi, Bluetooth va ovoz o'zgarganda tugmachalar yangilanadi. */
    // =================== Mashina Bluetooth'i uzilganda — katta soat ===================

    private var carWasConnected = false
    private var clockAuto = false

    /**
     * Launcher yopiq turganda ham ishlaydi (onCreate → onDestroy).
     * Mashina Bluetooth'i uzilsa — shaffof fonli katta soat o'zi chiqadi va ekran
     * BT Ekran ilovasi tomonidan bloklanguncha (ekran o'chguncha) turadi.
     */
    private val carBtReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    // Ekran bloklandi — avtomatik soat vazifasini bajardi
                    if (clockAuto) {
                        clockAuto = false
                        hideClockOverlay()
                    }
                    // Mashina Bluetooth'i ulanmagan bo'lsa — planshet karnayidan musiqa chalinmasin
                    if (carAudioSurelyOff()) stopYoutubeSound("ekran bloklandi, Bluetooth ulanmagan")
                }
                android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    // Ovoz Bluetooth'dan planshet karnayiga o'tmoqchi — darhol to'xtatamiz
                    stopYoutubeSound("ovoz karnayga o'tmoqda (Bluetooth uzildi)")
                    handler.postDelayed({ checkCarBt() }, 1500)
                }
                else -> {
                    handler.postDelayed({ checkCarBt() }, 1500)
                    handler.postDelayed({ checkCarBt() }, 4500) // ulanish sekin bo'lsa — yana tekshiramiz
                }
            }
        }
    }

    private fun checkCarBt() {
        if (isFinishing) return
        updateVoice()
        val connected = btState() == 2
        if (carWasConnected && !connected) {
            Diag.log("Mashina Bluetooth'i uzildi — YouTube to'xtatiladi")
            stopYoutubeSound("Bluetooth uzildi")
        }
        carWasConnected = connected
    }

    /** YouTube'ni to'xtatish (fon rejimi ham) — Bluetooth uzilganda karnaydan chalinmasligi uchun. */
    private fun stopYoutubeSound(why: String) {
        Diag.log("YouTube to'xtatildi: $why (o'ynayotgan edi: $ytPlaying)")
        hardPause()
        // YouTube o'zi qayta yoqib yubormasligi uchun yana ikki marta (faqat Bluetooth hali ulanmagan bo'lsa)
        handler.postDelayed({ if (carAudioSurelyOff()) hardPause() }, 1000)
        handler.postDelayed({ if (carAudioSurelyOff()) hardPause() }, 3000)
    }

    /** Mashina (Bluetooth audio) aniq ulanmaganmi? Ruxsat yo'q bo'lib bilib bo'lmasa — false (tegmaymiz). */
    private fun carAudioSurelyOff(): Boolean = try {
        @Suppress("DEPRECATION")
        val a = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
        if (a == null || !a.isEnabled) true
        else a.getProfileConnectionState(android.bluetooth.BluetoothProfile.A2DP) != android.bluetooth.BluetoothProfile.STATE_CONNECTED &&
                a.getProfileConnectionState(android.bluetooth.BluetoothProfile.HEADSET) != android.bluetooth.BluetoothProfile.STATE_CONNECTED
    } catch (e: Exception) {
        false
    }

    private fun screenOn(): Boolean = try {
        (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
    } catch (e: Exception) {
        true
    }

    /** Sahifadagi barcha videolarni to'xtatadi (pauza qo'riqchisini ham o'chirib). */
    private fun hardPause() {
        if (!::web.isInitialized) return
        web.evaluateJavascript(
            "(function(){window.__avtoWant=false;var vs=document.querySelectorAll('video');" +
                    "for(var i=0;i<vs.length;i++){try{vs[i].pause();}catch(e){}}})()", null
        )
        ytPlaying = false
        updatePlayIcon()
        updateSession()
        BgPlayService.playing = false
        BgPlayService.refresh(this)
    }

    private fun registerCarBt() {
        val f = IntentFilter().apply {
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED")
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(carBtReceiver, f, Context.RECEIVER_EXPORTED)
            else registerReceiver(carBtReceiver, f)
        } catch (e: Exception) {
        }
        carWasConnected = try { btState() == 2 } catch (e: Exception) { false }
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (isDestroyed) return
            root.postDelayed({
                updateStatus()
                onNetworkMaybeBack()
                checkNetForWeather()
            }, 300)
        }
    }

    /** YouTube sahifasi internet yo'qligida ochilmay qolgan bo'lsa. */
    private var webError = false

    private fun internetAvailable(): Boolean = try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        if (Build.VERSION.SDK_INT >= 23) {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        } else {
            @Suppress("DEPRECATION")
            cm.activeNetworkInfo?.isConnected == true
        }
    } catch (e: Exception) {
        false
    }

    /** Internet qaytganda: YouTube xato sahifasini qayta yuklaymiz, ob-havoni yangilaymiz. */
    private fun onNetworkMaybeBack() {
        if (!internetAvailable()) return
        if (webError) {
            webError = false
            web.reload()
        }
        refreshWeatherIfNeeded()
        SpeedZone.updateIfDue(this)
    }

    // =================== Katta ko'rsatkich: batareya / ovoz ===================

    private val hideStat = Runnable { closeStat() }

    private fun setupStatOverlay() {
        var downY = 0f
        var lastY = 0f
        var dragged = false
        val step = dpf(26f)
        statOverlay.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downY = e.y; lastY = e.y; dragged = false
                    handler.removeCallbacks(hideStat)
                }
                android.view.MotionEvent.ACTION_MOVE -> if (statMode == "vol") {
                    if (!dragged && kotlin.math.abs(e.y - downY) > dpf(10f)) dragged = true
                    if (dragged) {
                        val n = ((lastY - e.y) / step).toInt()
                        if (n != 0) {
                            volumeListener.onVolumeStep(n)
                            lastY -= n * step
                        }
                    }
                }
                android.view.MotionEvent.ACTION_UP -> {
                    if (!dragged) closeStat() else handler.postDelayed(hideStat, 4000)
                }
            }
            true
        }
    }

    /** Batareya yoki ovoz foizini butun panel bo'ylab katta ko'rsatadi. */
    private fun showStat(mode: String) {
        statMode = mode
        val s = (minOf(root.width, root.height) * 0.62f).toInt().coerceAtLeast(dp(160))
        bigStat.layoutParams = bigStat.layoutParams.apply { width = s; height = s }
        updateStat()
        statOverlay.animate().cancel()
        statOverlay.alpha = 0f
        statOverlay.visibility = View.VISIBLE
        statOverlay.animate().alpha(1f).setDuration(200).start()
        handler.removeCallbacks(hideStat)
        handler.postDelayed(hideStat, 6000)
    }

    private fun updateStat() {
        if (statMode == "bat") {
            val pct = batteryPct.coerceAtLeast(0)
            val emoji = when {
                batteryCharging -> "⚡"
                pct < 20 -> "⚠️"
                else -> "🔋"
            }
            bigStat.set(pct, emoji, batteryColor())
            statTitle.text = "BATAREYA"
            val temp = if (batteryTemp > 0) "  ·  ${"%.1f".format(java.util.Locale.US, batteryTemp)} °C" else ""
            statSub.text = (if (batteryCharging) "Zaryadlanmoqda" else "Zaryadlanmayapti") + temp
        } else if (statMode == "vol") {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            val pct = cur * 100 / max
            val emoji = when {
                pct == 0 -> "🔇"
                pct < 34 -> "🔈"
                pct < 67 -> "🔉"
                else -> "🔊"
            }
            bigStat.set(pct, emoji, if (pct == 0) pal.textDim else pal.accent)
            statTitle.text = "OVOZ"
            statSub.text = "Tepaga sursangiz — baland, pastga — past  ·  $cur / $max"
        }
    }

    private fun closeStat() {
        handler.removeCallbacks(hideStat)
        if (statOverlay.visibility != View.VISIBLE) return
        statOverlay.animate().alpha(0f).setDuration(200).withEndAction {
            statOverlay.visibility = View.GONE
            statMode = ""
        }.start()
    }


    // =================== Safar rejimi ===================

    private fun setTripMode(on: Boolean) {
        tripMode = on
        prefs().edit().putBoolean("trip_mode", on).apply()
        infoColumn.visibility = if (on) View.GONE else View.VISIBLE
        tripPanel.visibility = if (on) View.VISIBLE else View.GONE
        if (on) updateTripStats()
        updateRestoreBar()
    }

    /** Kattalashtirilgan yoki safar rejimida — "Panelni qaytarish" tugmasi ko'rinadi. */
    private fun updateRestoreBar() {
        if (!::restoreBar.isInitialized) return
        // Faqat Navigator yopilib qolganda va panel yashirin bo'lganda — "Navigator" tugmasi
        restoreBar.visibility = if ((expanded || tripMode) && !inMultiWindow) View.VISIBLE else View.GONE
    }

    /** Navigator yopilib qolgan bo'lsa — uni qayta yoniga ochadi. */
    private fun bringNavigatorBack() {
        prefs().edit().putBoolean("split_failed", false).apply()
        launchNavigatorAdjacent(force = true)
    }

    private val statsTick = object : Runnable {
        override fun run() {
            if (tripMode) updateTripStats()
            handler.postDelayed(this, 30_000)
        }
    }

    /** 6 ta neumorfik katakcha: 3 qator × 2 ustun. */
    private fun buildTripStats() {
        tripStats.removeAllViews()
        statViews.clear()
        val items = listOf(
            "trip" to "Shu safar",
            "avg" to "O'rtacha tezlik",
            "max" to "Eng yuqori tezlik",
            "time" to "Yo'lda vaqt",
            "today" to "Bugun",
            "total" to "Umumiy probeg"
        )
        val depth = dpf(5f)
        val m = NeuDrawable.margin(depth).toInt()
        for (row in 0 until 3) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            tripStats.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            for (col in 0 until 2) {
                val (key, label) = items[row * 2 + col]
                val tile = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = android.view.Gravity.CENTER
                    background = NeuDrawable(pal, NeuDrawable.RECT, dpf(20f), depth, NeuDrawable.RAISED)
                    setPadding(m + dp(4), m, m + dp(4), m)
                }
                val value = TextView(this).apply {
                    textSize = if (Build.VERSION.SDK_INT >= 26) 30f else 22f
                    setTextColor(if (key == "trip") pal.accent else pal.text)
                    typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
                    maxLines = 1
                    gravity = android.view.Gravity.CENTER
                    // Katakchaga sig'masa — shrift o'zi kichrayadi
                    if (Build.VERSION.SDK_INT >= 26) {
                        setAutoSizeTextTypeUniformWithConfiguration(11, 30, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    }
                }
                val cap = TextView(this).apply {
                    text = label
                    textSize = 12f
                    setTextColor(pal.textDim)
                    maxLines = 1
                    gravity = android.view.Gravity.CENTER
                }
                tile.addView(value, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                tile.addView(cap)
                if (key == "today" || key == "total") {
                    // Bosilganda — kamida 1 yillik yurilgan yo'l diagrammasi butun ekranda
                    tile.setOnClickListener { startActivity(Intent(this, MileageActivity::class.java)) }
                }
                if (key == "trip") {
                    tile.setOnLongClickListener {
                        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                            .setMessage("Safar hisobini yangidan boshlaysizmi?")
                            .setPositiveButton("Ha") { _, _ -> Trip.reset(this); updateTripStats() }
                            .setNegativeButton("Yo'q", null).show()
                        true
                    }
                }
                statViews[key] = value
                r.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
        }
        updateTripStats()
    }

    /** Katta raqam + kichik birlik (masalan "46" va "km/soat"), katakchaga sig'ishi uchun. */
    private fun valueText(number: String, unit: String): CharSequence {
        if (unit.isEmpty()) return number
        val sp = android.text.SpannableString("$number $unit")
        sp.setSpan(android.text.style.RelativeSizeSpan(0.45f), number.length, sp.length, 0)
        return sp
    }

    private fun kmNumber(km: Double): String =
        if (km < 100) String.format(java.util.Locale.US, "%.1f", km)
        else String.format(java.util.Locale("ru"), "%,d", km.toLong())

    private fun updateTripStats() {
        if (statViews.isEmpty()) return
        val st = Trip.stats(this)
        val mins = st.movingMs / 60_000
        statViews["trip"]?.text = valueText(kmNumber(st.tripKm), "km")
        statViews["avg"]?.text = valueText(st.avgKmh.toInt().toString(), "km/soat")
        statViews["max"]?.text = valueText(st.maxKmh.toInt().toString(), "km/soat")
        statViews["time"]?.text = valueText(String.format(java.util.Locale.US, "%d:%02d", mins / 60, mins % 60), "soat")
        statViews["today"]?.text = valueText(kmNumber(st.todayKm), "km")
        statViews["total"]?.text = valueText(kmNumber(st.totalKm), "km")
    }

    /**
     * "BT" tugmasi: alohida o'rnatilgan BT Ekran ilovasini ochadi (har qanday versiyasi).
     * O'rnatilmagan bo'lsa — ogohlantirish chiqadi.
     */
    private fun btSoon() {
        val intent = packageManager.getLaunchIntentForPackage("uz.ekranbt")
        if (intent == null) {
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("BT Ekran")
                .setMessage("BT Ekran ilovasi o'rnatilmagan.\nIltimos, BT Ekran ilovasini o'rnating.")
                .setPositiveButton("Yopish", null)
                .show()
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        }
    }

    // =================== Birinchi sozlash ===================

    private fun firstRunSetup() {
        val need = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 23 && !hasLocationPermission()) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION)
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.BLUETOOTH_CONNECT) // Bluetooth ulanganini ko'rsatish uchun
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), REQ_LOCATION)
    }



    // =================== YouTube: butun ekran (Navigator ustida ham) ===================

    private var overlayRoot: FrameLayout? = null
    private var overlayHoldsWeb = false

    private fun canOverlay() = Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(this)

    /** «Boshqa ilovalar ustida» sozlamasini ochish (ba'zi planshetlarda umumiy ro'yxat ochiladi). */
    private fun openOverlaySettings() {
        val tries = listOf(
            Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName")),
            Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))
        )
        for (i in tries) {
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
            }
        }
        Toast.makeText(this, "Bu planshetda «Boshqa ilovalar ustida» sozlamasi topilmadi", Toast.LENGTH_LONG).show()
    }

    private fun askOverlayPermission() {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Butun ekranli video")
            .setMessage(
                "Video butun ekranga, Navigator ustiga ham chiqishi uchun «Boshqa ilovalar ustida ko'rsatish» " +
                        "ruxsati kerak.\n\nKeyingi oynada Avto Launcher'ga ruxsat bering va orqaga qayting."
            )
            .setPositiveButton("Ruxsat berish") { _, _ ->
                try {
                    startActivity(
                        Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName"))
                    )
                } catch (e: Exception) {
                    Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Keyinroq", null)
            .show()
    }

    /** Butun ekranli oynani yaratadi (hamma ilovalar ustida). */
    private fun createOverlay(): FrameLayout? {
        overlayRoot?.let { return it }
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    exitOverlay()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        root.setBackgroundColor(0xFF000000.toInt())
        root.isFocusable = true
        root.isFocusableInTouchMode = true
        @Suppress("DEPRECATION")
        val type = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            // FLAG_NOT_FOCUSABLE: fokus launcherda qoladi — shunda launcher planshetning
            // holat qatori va pastki panelini yashira oladi (immersive rejim)
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            android.graphics.PixelFormat.OPAQUE
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        @Suppress("DEPRECATION")
        root.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        return try {
            wm.addView(root, lp)
            overlayRoot = root
            hideSystemBars()
            if (Build.VERSION.SDK_INT >= 30) {
                root.post {
                    root.windowInsetsController?.let {
                        it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                        it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                }
            }
            root
        } catch (e: Exception) {
            null
        }
    }

    /** Yopish tugmasi (✕) — butun ekranli oynaning yuqori o'ng burchagida. */
    private fun addOverlayCloseButton(root: FrameLayout, onClose: () -> Unit) {
        val close = ImageButton(this).apply {
            setImageResource(R.drawable.ic_close)
            setBackgroundResource(R.drawable.video_btn)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val p = dp(11)
            setPadding(p, p, p, p)
            alpha = 0.8f
            setOnClickListener { onClose() }
        }
        root.addView(close, FrameLayout.LayoutParams(dp(46), dp(46), android.view.Gravity.TOP or android.view.Gravity.END).apply {
            setMargins(dp(14), dp(14), dp(14), dp(14))
        })
    }

    /** Video hozir launcherdan tashqarida (to'liq ekranli oynada). */
    private var webAway = false

    /**
     * 2-bosqich: YouTube HAQIQIY to'liq ekranga — holat qatori va pastki panel yashiriladi.
     * Bo'lingan ekranda buni qilib bo'lmagani uchun launcher avval bosh ekranga o'tadi va
     * u yerdan alohida to'liq ekranli oyna ochiladi. Yopilganda video joyiga qaytadi.
     */
    private fun enterFull() {
        restoreFromBlack()
        if (offOn()) return // internetsiz pleyer launcher oynasida ishlaydi
        Diag.log("Butun ekranga o'tish so'raldi (bosqich=$expandStage, webAway=$webAway, bo'lingan=$inMultiWindow)")
        if (webAway) return
        withPlayingState { playing ->
            webAway = true
            videoClip.removeView(web)
            FullVideoActivity.Link.web = web
            FullVideoActivity.Link.onExit = {
                // Video launcherga qaytadi
                (web.parent as? ViewGroup)?.removeView(web)
                videoClip.addView(web, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                webAway = false
                setExpanded(false)
                expandStage = 0
                syncYtFs(false)
                setClip(false)
                dashControls?.setActive(false)
                web.onResume()
                wakeVideoSurface()
                if (playing || ytPlaying) keepPlaying()
            }
            expandStage = 2
            fullSince = android.os.SystemClock.uptimeMillis()
            syncYtFs(true)
            try {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(MainActivity.EXTRA_FULL_VIDEO, true)
                )
            } catch (e: Exception) {
                Diag.log("XATO: bosh ekranga o'tib bo'lmadi: $e")
            }
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
            if (playing) keepPlaying()
        }
    }

    /** (Eski usul — endi ishlatilmaydi.) */
    private fun enterOverlay() {
        if (!canOverlay()) {
            askOverlayPermission()
            return
        }
        if (overlayHoldsWeb) return
        withPlayingState { playing ->
            val root = createOverlay() ?: return@withPlayingState
            videoClip.removeView(web)
            root.addView(web, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addOverlayCloseButton(root) { exitOverlay() }
            overlayHoldsWeb = true
            expandStage = 2
            fullSince = android.os.SystemClock.uptimeMillis()
            syncYtFs(true)
            if (playing) keepPlaying()
        }
    }

    /** Butun ekrandan chiqish — YouTube oddiy (kichik) holatiga qaytadi. */
    private fun exitOverlay() {
        val root = overlayRoot
        if (root == null) {
            setExpanded(false)
            expandStage = 0
            syncYtFs(false)
            return
        }
        if (customView != null) {
            hideCustomView()
            return
        }
        withPlayingState { playing ->
            if (overlayHoldsWeb) {
                root.removeView(web)
                videoClip.addView(web, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                overlayHoldsWeb = false
            }
            removeOverlayWindow()
            setExpanded(false)
            expandStage = 0
            syncYtFs(false)
            if (playing) keepPlaying()
        }
    }

    /** ⤢ tugmasi (va YouTube'ning o'z to'liq ekran tugmasi):
     *  1-bosish — launcher oynasi ichida kattalashadi, 2-bosish — butun ekranga, 3-bosish — joyiga qaytadi. */
    private var expandStage = 0
    private var fullSince = 0L

    private fun cycleExpand() {
        when (expandStage) {
            0 -> {
                setExpanded(true)
                expandStage = 1
                syncYtFs(false)
                setClip(true) // o'z oynasida faqat video klip
                ctlFull()
                dashControls?.allowSheet = true
                dashControls?.setActive(true)
                withPlayingState { if (it) keepPlaying() }
            }
            1 -> enterFull()
            else -> backToNormal()
        }
    }

    // =================== YouTube nazoratchisi ===================

    private var webWatchMisses = 0
    private var injectUrl = ""
    private var injectStep = 0

    /**
     * Har 20 soniyada (va launcherga qaytganda) YouTube sahifasi tirikligini tekshiradi:
     * javob bermasa yoki sahifa bo'm-bo'sh (qora) bo'lib qolsa — o'zi qayta yuklaydi.
     */
    private val webWatch = object : Runnable {
        override fun run() {
            handler.removeCallbacks(this)
            if (isFinishing || webAway || web.url == null) {
                handler.postDelayed(this, 20_000)
                return
            }
            var answered = false
            web.evaluateJavascript(
                "(function(){var b=document.body;return document.readyState+'|'+(b?b.childElementCount:0)+'|'+(b?b.innerText.length:0);})()"
            ) { r ->
                answered = true
                val parts = (r ?: "").trim('"').split("|")
                val blank = parts.size == 3 && parts[0] == "complete" && (parts[1].toIntOrNull() ?: 1) == 0
                if (blank) {
                    Diag.log("YouTube sahifasi bo'sh — qayta yuklanmoqda")
                    web.reload()
                }
                webWatchMisses = 0
            }
            handler.postDelayed({
                if (!answered && !webAway && !isFinishing) {
                    webWatchMisses++
                    Diag.log("YouTube javob bermadi ($webWatchMisses)")
                    if (webWatchMisses >= 2) {
                        webWatchMisses = 0
                        rebuildWeb()
                    } else {
                        web.onResume()
                        web.resumeTimers()
                    }
                }
            }, 5000)
            handler.postDelayed(this, 20_000)
        }
    }

    /** YouTube qotib qolganda: WebView'ni to'xtatib, sahifani toza holda qayta yuklaymiz. */
    private fun rebuildWeb() {
        if (isFinishing || webAway) return
        try {
            val url = prefs().getString("url", YT_HOME) ?: YT_HOME
            web.stopLoading()
            web.onResume()
            web.resumeTimers()
            web.loadUrl(url)
        } catch (e: Exception) {
            Diag.log("YouTube'ni qayta yuklab bo'lmadi: $e — launcher qayta ochiladi")
            recreate()
        }
    }

    /** Videoning tasvir qatlami qora bo'lib qolmasligi uchun uni "uyg'otamiz". */
    private fun wakeVideoSurface() {
        web.resumeTimers()
        web.requestLayout()
        web.invalidate()
        handler.postDelayed({
            web.evaluateJavascript(
                "(function(){var v=document.querySelector('video');if(v&&v.readyState>0){var p=v.paused;v.style.transform='translateZ(0)';setTimeout(function(){v.style.transform='';},50);if(!p)v.play().catch(function(){});}window.dispatchEvent(new Event('resize'));})()",
                null
            )
        }, 300)
    }

    /** Faqat video klipni ko'rsatish (YouTube sahifasining qolgan qismi yashiriladi). */
    /** Video sahifasida faqat videoning o'zi ko'rinadi (kichik oynada ham, katta ekranda ham). */
    @Suppress("UNUSED_PARAMETER")
    private fun setClip(on: Boolean) = applyClip()

    /** Hozir kichik oynada "faqat video" ko'rsatilyaptimi (video sahifasi, tor ko'rinish). */
    private fun onlyVideoMode(): Boolean {
        if (expandStage != 0 || webAway || wideLayout) return false
        val u = web.url ?: return false
        return u.contains("/watch") || u.contains("/shorts/") || u.contains("/live")
    }

    /** Keng (3 ustunli) ko'rinishda — video ostida keyingi videolar takliflari ko'rinadi. */
    private var wideLayout = false

    /**
     * "Faqat video" rejimi: kattalashtirilganda har doim; kichik oynada esa faqat tor (2 qatorli)
     * ko'rinishda. Keng (3 ustunli) ko'rinishda video ostida keyingi videolar ro'yxati qoladi.
     */
    private fun applyClip() {
        if (!::web.isInitialized) return
        val clip = expandStage >= 1 || webAway || !wideLayout || (skinActive != 0 && skinActive != 5)
        val small = expandStage == 0 && !webAway
        web.evaluateJavascript(
            "document.documentElement.classList.toggle('avto-clip', $clip);" +
            "document.documentElement.classList.toggle('avto-small', $small);", null
        )
    }

    /** Mashinadagi 📞 tugmasi: YouTube butun ekranga ↔ joyiga. */
    private fun carKeyToggle() {
        Diag.log("📞 Mashina tugmasi: YouTube ekranini almashtirish (bosqich=$expandStage)")
        if (expandStage == 0 && !webAway) enterFull() else backToNormal()
    }

    /** YouTube pleyeriga launcher holatini bildiradi (to'liq ekranda emasmi yoki ekanmi). */
    private fun syncYtFs(on: Boolean) {
        web.evaluateJavascript("window.__avtoSetFs && window.__avtoSetFs($on);", null)
    }

    /** Har qanday kattalashtirilgan holatdan — oddiy ko'rinishga (panel bilan). */
    private fun backToNormal() {
        if (webAway) {
            FullVideoActivity.Link.close()
        } else if (overlayRoot != null) {
            exitOverlay()
        } else {
            setExpanded(false)
            expandStage = 0
            syncYtFs(false)
            setClip(false)
            dashControls?.setActive(false)
        }
    }

    /** Video hozir o'ynayaptimi — JavaScript orqali aniqlab, keyin amalni bajaradi. */
    private fun withPlayingState(action: (Boolean) -> Unit) {
        var done = false
        web.evaluateJavascript("(function(){var v=document.querySelector('video');return !!(v&&!v.paused&&!v.ended);})()") {
            if (!done) {
                done = true
                action(it == "true")
            }
        }
        // JavaScript javob bermasa ham amal bajarilsin
        handler.postDelayed({ if (!done) { done = true; action(ytPlaying) } }, 400)
    }

    /** Oyna almashgandan keyin video to'xtab qolgan bo'lsa — bir necha marta qayta yoqadi. */
    private fun keepPlaying() {
        val js = "(function(){var v=document.querySelector('video');if(v&&v.paused&&!v.ended){window.__avtoWant=true;v.play().catch(function(){});}})()"
        for (delay in longArrayOf(150, 500, 1000, 1800, 3000)) {
            handler.postDelayed({ web.evaluateJavascript(js, null) }, delay)
        }
    }

    private fun removeOverlayWindow() {
        val root = overlayRoot ?: return
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(root)
        } catch (e: Exception) {
        }
        overlayRoot = null
    }

    private var wasPlaying = false

    private fun rememberPlaying() {
        web.evaluateJavascript("(function(){var v=document.querySelector('video');return !!(v&&!v.paused&&!v.ended);})()") {
            wasPlaying = it == "true"
        }
    }

    /** Oyna almashganda video to'xtab qolgan bo'lsa — davom ettiradi. */
    private fun resumeIfWasPlaying() {
        handler.postDelayed({
            web.evaluateJavascript(
                "(function(){var v=document.querySelector('video');if(v&&v.paused&&!v.ended&&window.__avtoWant){v.play().catch(function(){});}})()",
                null
            )
        }, 600)
    }

    // =================== Musiqa tugmalari: YouTube yoki boshqa pleyer ===================

    private var ytPlaying = false
    private var lastSource = "other"

    /** YouTube sahifasidan keladigan xabarlar. */
    inner class Bridge {
        @android.webkit.JavascriptInterface
        fun toggle() {
            runOnUiThread { cycleExpand() }
        }

        /** Video nomi — magnitofon ekranida ko'rsatish uchun. */
        @android.webkit.JavascriptInterface
        fun meta(title: String?) {
            runOnUiThread {
                val t = (title ?: "").removeSuffix(" - YouTube").trim()
                if (t != ytTitle) {
                    ytTitle = t
                    updateSession()
                    BgPlayService.title = t
                    BgPlayService.refresh(this@DashActivity)
                }
            }
        }

        /** YouTube'ning o'z "to'liq ekran" tugmasi — darhol butun ekranga. */
        @android.webkit.JavascriptInterface
        fun enter() {
            runOnUiThread {
                when {
                    // To'liq ekranda YouTube tugmasi yana bosilsa — ✕ kabi: joyiga qaytadi
                    expandStage == 2 -> {
                        if (android.os.SystemClock.uptimeMillis() - fullSince > 800) backToNormal()
                        else syncYtFs(true)
                    }
                    else -> enterFull()
                }
            }
        }

        /** YouTube'ning "to'liq ekrandan chiqish" tugmasi — oddiy holatga. */
        @android.webkit.JavascriptInterface
        fun exit() {
            runOnUiThread { backToNormal() }
        }

        @android.webkit.JavascriptInterface
        fun state(playing: Boolean) {
            runOnUiThread {
                // Himoya: ekran bloklangan va mashina Bluetooth'i ulanmagan bo'lsa — planshet karnayidan
                // hech qachon chalinmasin (masalan, YouTube o'zi keyingi videoni boshlasa)
                if (playing && !screenOn() && carAudioSurelyOff()) {
                    Diag.log("Ekran bloklangan, Bluetooth yo'q — YouTube ijrosi to'xtatildi")
                    hardPause()
                    return@runOnUiThread
                }
                ytPlaying = playing
                if (playing) lastSource = "yt"
                updatePlayIcon()
                updateSession()
                BgPlayService.playing = playing
                BgPlayService.refresh(this@DashActivity)
            }
        }
    }

    /** Qaysi pleyerni boshqarish kerak: YouTube o'ynayotgan bo'lsa — YouTube; boshqa pleyer o'ynayotgan bo'lsa — o'sha. */
    private fun ytIsTarget(): Boolean = when {
        ytPlaying -> true
        audio.isMusicActive -> false
        else -> lastSource == "yt"
    }

    private fun updatePlayIcon() {
        val playing = if (offOn()) offline.playing else if (ytIsTarget()) ytPlaying else localPlaying
        btnPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private fun mediaPlayPause() {
        if (offOn()) { offline.toggle(); return }
        if (ytIsTarget()) {
            web.evaluateJavascript(YT_TOGGLE_JS) { r ->
                if (r == "\"none\"") {
                    lastSource = "other"
                    otherPlayPause()
                }
            }
        } else otherPlayPause()
    }

    private fun otherPlayPause() {
        lastSource = "other"
        updateSession()
        sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        localPlaying = !localPlaying
        updatePlayIcon()
    }

    private fun mediaNext() {
        if (offOn()) { offline.next(); return }
        if (ytIsTarget()) web.evaluateJavascript(YT_NEXT_JS, null)
        else {
            lastSource = "other"
            updateSession()
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
        }
    }

    private fun mediaPrev() {
        if (offOn()) { offline.prev(); return }
        if (ytIsTarget()) web.evaluateJavascript(YT_PREV_JS, null)
        else {
            lastSource = "other"
            updateSession()
            sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
    }

    // =================== Mashina magnitofoni (Bluetooth) orqali YouTube'ni boshqarish ===================

    /**
     * Magnitofondagi ⏮ ⏯ ⏭ tugmalari planshetdagi "media sessiya"ga keladi.
     * YouTube oynasida o'z sessiyasi yo'q — shuning uchun launcher YouTube uchun sessiya ochadi:
     * YouTube o'ynayotganda magnitofon tugmalari YouTube'ni boshqaradi, ekranida esa video nomi chiqadi.
     */
    private var session: android.media.session.MediaSession? = null
    private var ytTitle = ""

    // =================== YouTube fon rejimi ===================

    private fun bgPlayEnabled() = prefs().getBoolean("bg_play", true)

    private fun startBgPlay() {
        BgPlayService.title = ytTitle
        BgPlayService.playing = true
        BgPlayService.token = session?.sessionToken
        BgPlayService.control = { a ->
            runOnUiThread {
                when (a) {
                    BgPlayService.ACTION_PREV -> if (offOn()) offline.prev() else web.evaluateJavascript(YT_PREV_JS, null)
                    BgPlayService.ACTION_NEXT -> if (offOn()) offline.next() else web.evaluateJavascript(YT_NEXT_JS, null)
                    BgPlayService.ACTION_TOGGLE -> if (ytPlaying) ytPause() else ytPlay()
                    BgPlayService.ACTION_STOP -> {
                        ytPause()
                        handler.postDelayed({ if (!hasWindowFocus()) web.onPause() }, 400)
                    }
                }
            }
        }
        BgPlayService.start(this)
    }

    private fun askNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        if (prefs().getBoolean("asked_notif", false)) return
        prefs().edit().putBoolean("asked_notif", true).apply()
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 91)
    }

    private fun setupSession() {
        try {
            val ms = android.media.session.MediaSession(this, "AvtoLauncherYouTube")
            @Suppress("DEPRECATION")
            ms.setFlags(
                android.media.session.MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                        android.media.session.MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            ms.setCallback(object : android.media.session.MediaSession.Callback() {
                override fun onPlay() = ytPlay()
                override fun onPause() = ytPause()
                override fun onStop() = ytPause()
                override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                    @Suppress("DEPRECATION")
                    val ev = mediaButtonIntent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                    if (ev != null && ev.action == KeyEvent.ACTION_DOWN) Diag.log("Magnitola tugmasi: ${KeyEvent.keyCodeToString(ev.keyCode)}")
                    if (ev != null && ev.keyCode == KeyEvent.KEYCODE_CALL) {
                        if (ev.action == KeyEvent.ACTION_UP) carKeyToggle()
                        return true
                    }
                    return super.onMediaButtonEvent(mediaButtonIntent)
                }
                override fun onSkipToNext() {
                    if (offOn()) { offline.next(); return }
                    lastSource = "yt"
                    web.evaluateJavascript(YT_NEXT_JS, null)
                }

                override fun onSkipToPrevious() {
                    if (offOn()) { offline.prev(); return }
                    lastSource = "yt"
                    web.evaluateJavascript(YT_PREV_JS, null)
                }
            }, handler)
            session = ms
            updateSession()
        } catch (e: Exception) {
        }
    }

    private fun ytPlay() {
        if (offOn()) { offline.resume(); return }
        lastSource = "yt"
        web.evaluateJavascript(YT_PLAY_JS, null)
    }

    private fun ytPause() {
        if (offOn()) { offline.pause(); return }
        web.evaluateJavascript(YT_PAUSE_JS, null)
    }

    /** Sessiya faqat YouTube o'ynayotganda (yoki oxirgi ishlatilgan pleyer YouTube bo'lsa) faol bo'ladi. */
    private fun updateSession() {
        val ms = session ?: return
        val active = ytPlaying || (lastSource == "yt" && !audio.isMusicActive)
        try {
            ms.setPlaybackState(
                android.media.session.PlaybackState.Builder()
                    .setActions(
                        android.media.session.PlaybackState.ACTION_PLAY or
                                android.media.session.PlaybackState.ACTION_PAUSE or
                                android.media.session.PlaybackState.ACTION_PLAY_PAUSE or
                                android.media.session.PlaybackState.ACTION_STOP or
                                android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT or
                                android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    )
                    .setState(
                        if (ytPlaying) android.media.session.PlaybackState.STATE_PLAYING
                        else android.media.session.PlaybackState.STATE_PAUSED,
                        android.media.session.PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                        if (ytPlaying) 1f else 0f
                    )
                    .build()
            )
            ms.setMetadata(
                android.media.MediaMetadata.Builder()
                    .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, ytTitle.ifEmpty { "YouTube" })
                    .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, "YouTube")
                    .build()
            )
            if (ms.isActive != active) ms.isActive = active
        } catch (e: Exception) {
        }
    }

    // =================== YouTube ===================

    /**
     * YouTube'ning yuqori paneli (qidiruv va h.k.) va launcherning video tugmalari odatda yashirin turadi —
     * faqat video ko'rinadi. Video ustiga bosilsa, 4 soniyaga chiqadi.
     */
    private val hideVideoChrome = Runnable {
        videoBtns.animate().alpha(0f).setDuration(300).withEndAction {
            videoBtns.visibility = View.INVISIBLE
        }.start()
        web.evaluateJavascript(YT_HIDE_BAR_JS, null)
    }

    private fun showVideoButtons() {
        handler.removeCallbacks(hideVideoChrome)
        videoBtns.animate().cancel()
        videoBtns.visibility = View.VISIBLE
        videoBtns.alpha = 1f
        web.evaluateJavascript(YT_SHOW_BAR_JS, null)
        handler.postDelayed(hideVideoChrome, 4000)
    }

    private fun setupVideo(state: Bundle?) {
        CookieManager.getInstance().setAcceptCookie(true)
        web.setBackgroundColor(0xFF000000.toInt())
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            // Sahifani "kompyuter kengligida" chizib kichraytirmaymiz — bu kichik oynada qotishga sabab bo'lardi
            loadWithOverviewMode = false
            useWideViewPort = false
            // YouTube WebView'ni tanib, cheklangan pleyer bermasligi uchun oddiy Chrome sifatida tanishtiramiz
            userAgentString = userAgentString.replace("; wv)", ")").replace(Regex("Version/\\d+\\.\\d+ "), "")
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme ?: return true
                return scheme != "http" && scheme != "https"
            }

            /** YouTube jarayoni xotira yetmay o'chib qolsa — ilova yopilmaydi, YouTube qaytadan yuklanadi. */
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                Diag.log("YouTube jarayoni to'xtadi (xotira?) — qayta yuklanadi")
                handler.post { rebuildWeb() }
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                super.onReceivedError(view, request, error)
                // Asosiy sahifa internet yo'qligi sababli ochilmadi — internet qaytganda qayta yuklaymiz
                if (request.isForMainFrame) {
                    webError = true
                    handler.postDelayed({ onNetworkMaybeBack() }, 5000)
                }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                view.evaluateJavascript(KEEP_VISIBLE_JS, null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                view.evaluateJavascript(KEEP_VISIBLE_JS, null)
                view.evaluateJavascript(YT_CSS_JS, null)
                view.evaluateJavascript(YT_UPNEXT_JS, null)
                setClip(true)
                handler.removeCallbacks(hideVideoChrome)
                handler.postDelayed(hideVideoChrome, 4000)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                view.evaluateJavascript(KEEP_VISIBLE_JS, null)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customCallback = callback
                val ov = if (canOverlay()) createOverlay() else null
                if (ov != null) {
                    // Navigator ustida ham — butun ekran
                    ov.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    addOverlayCloseButton(ov) { hideCustomView() }
                } else {
                    fullHolder.addView(view, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    fullHolder.visibility = View.VISIBLE
                    findViewById<View>(R.id.btnExitFull).bringToFront()
                }
            }

            override fun onHideCustomView() = hideCustomView()

            override fun onProgressChanged(view: WebView, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                // Skriptlarni har bir foizda emas, sahifa yuklanishida 2 marta yuboramiz (qotmaslik uchun)
                val step = if (newProgress >= 80) 2 else if (newProgress >= 10) 1 else 0
                val u = view.url ?: ""
                if (u != injectUrl) {
                    injectUrl = u
                    injectStep = 0
                }
                if (step > injectStep) {
                    injectStep = step
                    view.evaluateJavascript(KEEP_VISIBLE_JS, null)
                    view.evaluateJavascript(YT_CSS_JS, null)
                    view.evaluateJavascript(YT_UPNEXT_JS, null)
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 26) {
            // Video panel faol bo'lmaganda ham (masalan, Navigator bosilganda) to'xtab qolmasin
            web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }
        web.settings.javaScriptCanOpenWindowsAutomatically = false
        web.setOnTouchListener { _, e ->
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) showVideoButtons()
            // "Faqat video" kichik oynada videoga tegish YouTube'ga yetib bormaydi: aks holda ko'rinmas
            // tugmalar yoki video ortidagi havolalar bosilib ketardi. Tegish faqat launcher tugmalarini ko'rsatadi.
            onlyVideoMode()
        }
        showVideoButtons()
        web.addJavascriptInterface(Bridge(), "AvtoBridge")
        web.setBackgroundColor(0xFF000000.toInt())
        // YouTube sahifasini biroz keyin yuklaymiz: avval launcher chiziladi va Navigator yonma-yon
        // ochiladi — ikkalasi bir vaqtda bo'lsa, ochilishda qotish sezilardi
        if (web.url == null) {
            handler.postDelayed({
                if (!isFinishing && web.url == null) web.loadUrl(prefs().getString("url", YT_HOME) ?: YT_HOME)
            }, 1500)
        }

        findViewById<ImageButton>(R.id.btnVideoBack).setOnClickListener { if (web.canGoBack()) web.goBack() }
        findViewById<ImageButton>(R.id.btnVideoHome).setOnClickListener { web.loadUrl(YT_HOME) }
        findViewById<ImageButton>(R.id.btnVideoExpand).setOnClickListener { cycleExpand() }
        // To'g'ridan-to'g'ri butun planshet ekraniga (Navigator ustiga ham)
        findViewById<ImageButton>(R.id.btnVideoTablet).setOnClickListener { enterFull() }
    }

    /** YouTube butun oynani egallaydi (alohida ekrandek). */
    private fun setExpanded(on: Boolean) {
        if (expanded == on && infoSwipe.visibility == (if (on) View.GONE else View.VISIBLE)) return
        expanded = on
        infoSwipe.visibility = if (on) View.GONE else View.VISIBLE
        updateRestoreBar()
        root.post { relayout() }
    }

    private fun hideCustomView() {
        val v = customView ?: return
        customView = null
        (v.parent as? ViewGroup)?.removeView(v)
        fullHolder.visibility = View.GONE
        val cb = customCallback
        customCallback = null
        cb?.onCustomViewHidden()
        // Butun ekranli oyna faqat shu video uchun ochilgan bo'lsa — yopamiz
        if (overlayRoot != null && !overlayHoldsWeb) removeOverlayWindow()
        else overlayRoot?.let { r ->
            // web hali oynada: faqat ortiqcha ✕ tugmalarini tozalaymiz
            for (i in r.childCount - 1 downTo 0) if (r.getChildAt(i) is ImageButton) r.removeViewAt(i)
            addOverlayCloseButton(r) { exitOverlay() }
        }
        resumeIfWasPlaying()
    }


    // =================== Navigator yonida ===================

    /** Home bosilganda: Navigator hali yonida bo'lmasa, uni yoniga ochamiz. */
    private fun autoNavigator() {
        // Holatni joyida tekshiramiz (saqlangan qiymat kechikishi mumkin)
        val mw = if (Build.VERSION.SDK_INT >= 24) isInMultiWindowMode else false
        if (inMultiWindow || mw || waitingForSplit) return
        if (builtinMap()) return // launcher xaritasi bor — Navigator faqat tugma bilan ochiladi
        if (prefs().getBoolean("split_failed", false)) return
        launchNavigatorAdjacent(force = false)
    }

    /** Ekranni ikkiga bo'lib ochish mumkinmi (planshet va telefonlarda Android 12+, yoki allaqachon bo'lingan). */
    private fun canSplit() = inMultiWindow || Build.VERSION.SDK_INT >= 31

    private fun launchNavigatorAdjacent(force: Boolean) {
        val pkg = Slots.navigatorPackage(this)
        if (pkg == null) {
            if (force) Toast.makeText(this, R.string.no_navigator, Toast.LENGTH_LONG).show()
            return
        }
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return
        if (canSplit()) {
            i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
            waitingForSplit = !inMultiWindow
            try {
                startActivity(i)
            } catch (e: Exception) {
                waitingForSplit = false
            }
        } else if (force || !prefs().getBoolean("help_shown", false)) {
            showSplitHelp()
        }
    }

    // ---- Qo'shimcha ilova tugmalari: WB taksi, Kontrakt, istalgan ilova ----

    private fun appIcon(pkg: String?): android.graphics.drawable.Drawable? =
        try { pkg?.let { packageManager.getApplicationIcon(it) } } catch (e: Exception) { null }

    /** Slotdagi ilova: tanlangan bo'lsa — o'sha; Kontrakt uchun — nomida "kontrakt" bo'lgan ilova. */
    private fun slotPkg(key: String): String? {
        prefs().getString(key, null)?.let { if (packageManager.getLaunchIntentForPackage(it) != null) return it }
        if (key == "slot_kontrakt") {
            // ContraCam antiradar (Google Play / Pro / RuStore versiyalari)
            listOf("com.mybedy.antiradar", "com.mybedy.antiradar.pro", "com.mybedy.antiradar.rustore")
                .firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }?.let { return it }
            val found = launchableApps().firstOrNull { (lbl, _) ->
                val l = lbl.lowercase()
                l.contains("contracam") || l.contains("контркам") || l.contains("антирадар") || l.contains("antiradar")
            }
            return found?.second
        }
        return null
    }

    private fun launchableApps(): List<Pair<String, String>> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            packageManager.queryIntentActivities(i, 0)
                .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
                .filter { it.second != packageName }
                .distinctBy { it.second }
                .sortedBy { it.first.lowercase() }
        } catch (e: Exception) { emptyList() }
    }

    // ---- Soat kartasi: tepada chapda katta soat, o'ngda ob-havo, o'rtada holat tugmalari, pastda 6 tugma ----
    // Ikki ko'rinish: 0 — "Shisha", 1 — "Gradient soat". O'ngga surish — Gradient, chapga — Shisha.
    private val cellIds = intArrayOf(R.id.cell0, R.id.cell1, R.id.cell2, R.id.cell3, R.id.cell4, R.id.cell5)
    private val cellLblIds = intArrayOf(R.id.cellLbl0, R.id.cellLbl1, R.id.cellLbl2, R.id.cellLbl3, R.id.cellLbl4, R.id.cellLbl5)
    private fun infoStyle() = if (skinId() == 6) 0 else getSharedPreferences("dash", MODE_PRIVATE).getInt("info_style", 0)

    private fun cellButtons() = listOf(btnNav, btnTaxi, btnWb, btnTheme, btnApp1, btnApp2)

    private fun cellColors() = intArrayOf(pal.accent, 0xFFF5C518.toInt(), 0xFFE14BB8.toInt(),
        LauncherTheme.withAlpha(pal.text, 0xB0), 0xFF3AD29F.toInt(), 0xFF3AA8FF.toInt())

    private fun setupInfoCells() {
        val btns = cellButtons()
        cellIds.forEachIndexed { i, id ->
            val cell = btnRowV.findViewById<View>(id)
            cell.setOnClickListener { btns[i].performClick() }
            cell.setOnLongClickListener { btns[i].performLongClick() }
        }
        (clockCard as? SwipeFrame)?.onSwipe = { dir -> switchInfoStyle(if (dir < 0) 1 else 0) }
    }

    private fun switchInfoStyle(to: Int) {
        val inner: View = clockInnerV
        if (to == infoStyle()) {
            // Shu ko'rinishda turibdi — yengil "tebranish"
            inner.animate().translationX(if (to == 1) -dpf(14f) else dpf(14f)).setDuration(90)
                .withEndAction { inner.animate().translationX(0f).setDuration(160).start() }.start()
            return
        }
        getSharedPreferences("dash", MODE_PRIVATE).edit().putInt("info_style", to).apply()
        val off = clockCard.width * 0.25f * (if (to == 1) 1 else -1)
        inner.animate().translationX(off).alpha(0f).setDuration(130).withEndAction {
            styleInfoCard()
            updateStatus()
            inner.translationX = -off
            inner.animate().translationX(0f).alpha(1f).setDuration(200).start()
        }.start()
        Diag.log("Soat kartasi ko'rinishi: " + (if (to == 1) "Gradient" else "Shisha"))
    }

    private fun chipFrac(chip: TextView, f: Float, color: Int) {
        (chip.background as? CellBg)?.let { it.frac = f; it.stripe = color }
    }

    /** Ko'rinishga qarab fonlar, shriftlar, yozuvlar. */
    private fun styleInfoCard() {
        val st = infoStyle()
        val d = resources.displayMetrics.density
        val btns = cellButtons()
        val colors = cellColors()
        cellIds.forEachIndexed { i, id ->
            val cell = btnRowV.findViewById<View>(id)
            cell.background = CellBg(pal, 16 * d, d).apply { style = st; stripe = colors[i] }
            btnRowV.findViewById<TextView>(cellLblIds[i]).apply {
                visibility = if (st == 0) View.VISIBLE else View.GONE
                setTextColor(LauncherTheme.withAlpha(pal.text, 0xC8))
            }
            btns[i].background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(LauncherTheme.withAlpha(pal.accent, 0x40)), null,
                android.graphics.drawable.GradientDrawable().apply { cornerRadius = 14 * d; setColor(Color.WHITE) })
        }
        for (chip in arrayOf(wifiChip, btChip, batteryChip, statusText)) {
            val old = chip.background as? CellBg
            chip.background = CellBg(pal, (if (st == 0) 18 else 11) * d, d).apply {
                style = st; frac = if (st == 1) (old?.frac?.takeIf { it >= 0 } ?: 0f) else -1f
                stripe = old?.stripe ?: pal.accent
            }
            chip.setPadding(dp(4), 0, dp(4), if (st == 1) dp(7) else 0)
            chip.setTextColor(pal.text)
            chip.typeface = Typeface.create(if (st == 1) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        }
        val time = clockCard.findViewById<TextClock>(R.id.timeClock)
        time.typeface = Typeface.create(if (st == 1) "sans-serif-medium" else "sans-serif-light", Typeface.NORMAL)
        time.letterSpacing = if (st == 1) -0.03f else -0.02f
        time.paint.shader = null
        clockCard.findViewById<TextView>(R.id.dateClock).setTextColor(if (st == 1) LauncherTheme.withAlpha(pal.text, 0xCC) else pal.accent)
        btnRowV.requestLayout()
        clockCard.post { layoutSideButtons(true) }
        btnRowV.post { fitDetachedButtons() }
    }

    /** O'lchamlar kartaga moslanadi: soat qancha joy bo'lsa shuncha katta, hech narsa ustma-ust tushmaydi. */
    private var chipIconPx = 0
    private var fitKey = ""

    private fun layoutSideButtons(force: Boolean = false) {
        if (clockCard.width == 0) return
        val st = infoStyle()
        val W = clockCard.width - clockCard.paddingLeft - clockCard.paddingRight
        val H = clockCard.height - clockCard.paddingTop - clockCard.paddingBottom
        if (W <= 0 || H <= 0) return
        // Faqat o'lcham yoki matn o'zgarganda qayta moslanadi (aks holda cheksiz qayta chizish bo'ladi)
        val key = "$W,$H,$st,${buttonsDetached()},${weatherTemp.text},${weatherDesc.text}"
        if (!force && key == fitKey) return
        fitKey = key
        val sd = resources.displayMetrics.scaledDensity
        val chipRow = clockCard.findViewById<View>(R.id.chipRow)
        val btnRow: View = btnRowV
        val chipH = (H * 0.14f).toInt().coerceIn(dp(24), dp(40))
        val detached = buttonsDetached()
        val btnH = if (detached) 0 else (H * (if (st == 0) 0.27f else 0.23f)).toInt().coerceIn(dp(36), dp(80))
        fun setH(v: View, h: Int) { val lp = v.layoutParams; if (lp.height != h) { lp.height = h; v.layoutParams = lp } }
        setH(chipRow, chipH); if (!detached) setH(btnRow, btnH)
        // Belgilar o'lchami
        if (!detached) for (b in cellButtons()) {
            val pad = ((btnH - (if (st == 0) dp(16) else 0)) * 0.2f).toInt().coerceAtLeast(dp(4))
            if (b.paddingTop != pad) b.setPadding(pad, pad, pad, pad)
        }
        // Holat tugmalari: tor kartada belgisiz, yozuv sig'adigan o'lchamda
        val chipW = (W - dp(18)) / 4f
        val iconPx = if (chipW < dp(66)) 0 else dp(15)
        if (iconPx != chipIconPx) { chipIconPx = iconPx; updateStatus() }
        val chipTs = minOf(chipH * 0.36f / sd, (chipW - iconPx - dp(10)) / sd / 2.6f).coerceIn(8f, 14f)
        for (c in arrayOf(wifiChip, btChip, batteryChip, statusText)) if (abs(c.textSize / sd - chipTs) > 0.3f) c.textSize = chipTs
        // Tepada soat (chapda) va ob-havo (o'ngda) — ikkalasi ham kartadan chiqmasin
        val topH = (H - chipH - btnH - dp(14)).coerceAtLeast(dp(30))
        val weather = clockCard.findViewById<LinearLayout>(R.id.weatherBox)
        val clockBox = clockCard.findViewById<View>(R.id.clockBox)
        val time = clockCard.findViewById<TextClock>(R.id.timeClock)
        val date = clockCard.findViewById<TextView>(R.id.dateClock)
        val compassWell = clockCard.findViewById<View>(R.id.compassWell)
        val unspec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        // Ob-havo: kartaning balandligiga qarab, eni 42% dan oshmasin
        var wBig = (topH * 0.2f).coerceIn(dpf(11f), dpf(22f))
        var wSmall = (topH * 0.11f).coerceIn(dpf(8f), dpf(13f))
        val wMax = (W * 0.42f).toInt()
        weatherDesc.maxWidth = wMax; compassText.maxWidth = wMax - dp(20)
        weatherDesc.ellipsize = android.text.TextUtils.TruncateAt.END
        compassText.ellipsize = android.text.TextUtils.TruncateAt.END
        var ww = 0; var wh = 0
        for (k in 0 until 8) {
            weatherTemp.setTextSize(TypedValue.COMPLEX_UNIT_PX, wBig)
            weatherIcon.setTextSize(TypedValue.COMPLEX_UNIT_PX, wBig * 0.85f)
            weatherDesc.setTextSize(TypedValue.COMPLEX_UNIT_PX, wSmall)
            compassText.setTextSize(TypedValue.COMPLEX_UNIT_PX, wSmall)
            val cs = (wSmall * 1.5f).toInt()
            compassWell.layoutParams = compassWell.layoutParams.apply { width = cs; height = cs }
            weather.measure(unspec, unspec)
            ww = minOf(weather.measuredWidth, wMax); wh = weather.measuredHeight
            if (wh <= topH) break
            wBig *= 0.88f; wSmall = (wSmall * 0.9f).coerceAtLeast(dpf(7f))
        }
        // Soat: eng katta, lekin chapdagi bo'sh joyga to'liq sig'adigan o'lcham
        var ts = minOf(topH / 1.45f, (W - ww - dp(8)) / 2.7f).coerceAtLeast(dpf(14f))
        for (k in 0 until 14) {
            val ds = (ts * 0.19f).coerceIn(dpf(8f), dpf(20f))
            time.setTextSize(TypedValue.COMPLEX_UNIT_PX, ts)
            date.setTextSize(TypedValue.COMPLEX_UNIT_PX, ds)
            clockBox.measure(unspec, unspec)
            if (clockBox.measuredWidth + ww + dp(6) <= W && clockBox.measuredHeight <= topH) break
            if (ts <= dpf(14f)) break
            ts *= 0.92f
        }
        date.maxWidth = (W - ww - dp(6)).coerceAtLeast(dp(40))
        date.ellipsize = android.text.TextUtils.TruncateAt.END
        // Gradient soat: oqdan rang tusiga
        if (st == 1) time.post {
            val w = time.paint.measureText("00:00").coerceAtLeast(1f)
            time.paint.shader = LinearGradient(0f, 0f, w, 0f, pal.text, pal.accent, Shader.TileMode.CLAMP)
            time.invalidate()
        } else if (time.paint.shader != null) { time.paint.shader = null; time.invalidate() }
    }

    private fun refreshSlotIcons() {
        val wb = listOf("uz.wildberries.taxi.driver", "ru.wildberries.taxi.driver").firstOrNull { appIcon(it) != null }
        btnWb.setImageDrawable(appIcon(wb) ?: getDrawable(R.drawable.ic_taxi)?.mutate()?.apply { setTint(0xFFCB11AB.toInt()) })
        btnApp1.setImageDrawable(appIcon(slotPkg("slot_kontrakt")) ?: getDrawable(R.drawable.ic_plus_app))
        btnApp2.setImageDrawable(appIcon(slotPkg("slot_custom")) ?: getDrawable(R.drawable.ic_plus_app))
        btnRowV.findViewById<TextView>(R.id.cellLbl2)?.text = "WB Taksi"
        btnRowV.findViewById<TextView>(R.id.cellLbl4)?.text = appLabel(slotPkg("slot_kontrakt")) ?: "ContraCam"
        btnRowV.findViewById<TextView>(R.id.cellLbl5)?.text = appLabel(slotPkg("slot_custom")) ?: "Qo'shish"
    }

    private fun appLabel(pkg: String?): String? {
        if (pkg == null) return null
        return try {
            val l = packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            if (l.length > 11) l.take(10) + "…" else l
        } catch (e: Exception) { null }
    }

    private fun openSlot(key: String) {
        val p = slotPkg(key)
        if (p == null && key == "slot_kontrakt") {
            openAdjacent(listOf("com.mybedy.antiradar"), "com.mybedy.antiradar", "ContraCam antiradar")
            return
        }
        if (p == null) { pickSlotApp(key); return }
        openAdjacent(listOf(p), null, p)
    }

    /** Tugmaga ilova tanlash (uzoq bosilganda ham). */
    private fun pickSlotApp(key: String) {
        val apps = launchableApps()
        if (apps.isEmpty()) return
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(if (key == "slot_kontrakt") "Antiradar ilovasini tanlang" else "Tugmaga ilova tanlang")
            .setItems(apps.map { it.first }.toTypedArray()) { _, i ->
                prefs().edit().putString(key, apps[i].second).apply()
                refreshSlotIcons()
                Toast.makeText(this, "Tanlandi: ${apps[i].first}. O'zgartirish uchun tugmani uzoq bosing.", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Bekor qilish", null)
            .show()
    }

    /** Ilovani Navigator o'rnida (ekranning yonida) ochish; o'rnatilmagan bo'lsa — do'kondagi sahifasi. */
    private fun openAdjacent(pkgs: List<String>, storeId: String?, name: String) {
        val pkg = pkgs.firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
        if (pkg == null) {
            Toast.makeText(this, "$name o'rnatilmagan", Toast.LENGTH_LONG).show()
            if (storeId != null) try {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=$storeId"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { }
            return
        }
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return
        if (canSplit()) {
            i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
            waitingForSplit = !inMultiWindow
            try { startActivity(i) } catch (e: Exception) { waitingForSplit = false }
        } else {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { startActivity(i) } catch (e: Exception) { }
        }
    }

    /** Taksi haydovchilari uchun: Yandex Pro (Таксометр) Navigator o'rnida — ekranning yonida ochiladi. */
    private fun openTaxiAdjacent() {
        val pkg = listOf("ru.yandex.taximeter", "ru.yandex.taxi", "com.yandex.taxi")
            .firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
        if (pkg == null) {
            Toast.makeText(this, "Yandex Pro (taksi haydovchilari ilovasi) o'rnatilmagan", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=ru.yandex.taximeter"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { }
            return
        }
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return
        if (canSplit()) {
            i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
            waitingForSplit = !inMultiWindow
            try { startActivity(i) } catch (e: Exception) { waitingForSplit = false }
        } else {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { startActivity(i) } catch (e: Exception) { }
        }
    }

    /** Madina holati: model, mikrofon, Bluetooth; modelni yuklab olish va ovozni sinash. */
    private fun showMadinaPanel() {
        val model = ModelStore.ready(this) != null
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val bt = btState() == 2
        val pr = ModelStore.progress
        val msg = buildString {
            append("Holati: ").append(if (voiceOn()) "yoqiq" else "o'chiq").append('\n')
            append(if (model) "✅ Nutq modeli yuklangan" else if (pr >= 0) "⏳ Nutq modeli yuklanmoqda: $pr%" else "❌ Nutq modeli yo'q (~50 MB yuklab olish kerak)").append('\n')
            append(if (mic) "✅ Mikrofon ruxsati bor" else "❌ Mikrofon ruxsati yo'q").append('\n')
            append(if (bt) "✅ Mashina Bluetooth'i ulangan" else "⚠️ Mashina Bluetooth'i ulanmagan — Madina faqat mashinada tinglaydi").append('\n')
            append(if (VoiceService.running) "✅ Madina hozir tinglayapti" else "⏸ Madina hozir tinglamayapti").append("\n\n")
            append("Chaqirish: «Madina» yoki «Chevrolet» (masalan: «Ayim Chevrolet»)")
        }
        val b = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("🎙 Madina")
            .setMessage(msg)
            .setNegativeButton(if (voiceOn()) "O'chirish" else "Yoqish") { _, _ -> toggleVoice() }
            .setNeutralButton("🔊 Ovozni sinash") { _, _ -> madinaSay(listOf("Labbay.")) }
        if (!model) b.setPositiveButton("⬇️ Yuklab olish") { _, _ ->
            Toast.makeText(this, "Nutq modeli yuklanmoqda (~50 MB). Tugagach Madina o'zi ishga tushadi.", Toast.LENGTH_LONG).show()
            ModelStore.ensure(this) { dir ->
                if (dir != null) {
                    Toast.makeText(this, "✅ Madina uchun nutq modeli yuklandi", Toast.LENGTH_LONG).show()
                    if (!voiceOn()) toggleVoice() else updateVoice()
                } else Toast.makeText(this, "❌ Yuklab bo'lmadi — internetni tekshiring", Toast.LENGTH_LONG).show()
            }
        } else if (!mic) b.setPositiveButton("Mikrofon ruxsati") { _, _ ->
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 93)
        } else b.setPositiveButton("Yopish", null)
        b.show()
    }

    private fun licenseLabel(): String {
        val u = License.until(this) ?: return if (License.valid(this)) "muddatsiz" else "faollashtirilmagan"
        return (if (License.isTrial(this)) "bepul sinov, " else "") +
            java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.US).format(java.util.Date(u)) + " gacha"
    }

    private fun showLicenseInfo() {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("🔑 Litsenziya")
            .setMessage("Planshet harflari: ${License.letters(this)}\nHolati: ${licenseLabel()}")
            .setPositiveButton("Yangi kod kiritish") { _, _ -> startActivity(Intent(this, LicenseActivity::class.java).putExtra("manual", true)) }
            .setNegativeButton("Yopish", null)
            .show()
    }

    private fun showSplitHelp() {
        prefs().edit().putBoolean("help_shown", true).apply()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Navigator'ni yoniga qo'yish")
            .setMessage(
                "Planshet Navigator'ni avtomatik yonma-yon qo'ya olmadi. Bir marta qo'lda qiling:\n\n" +
                        "1. «Oxirgi ilovalar» (□) tugmasini bosing.\n" +
                        "2. Yandex Navigator oynasi tepasidagi ikonkani bosing → «Ekranni bo'lish».\n" +
                        "3. Ikkinchi yarmiga «Avto Launcher»ni tanlang.\n" +
                        "4. O'rtadagi chiziqni surib, o'lchamni sozlang.\n\n" +
                        "Keyinroq qayta urinish: 🎨 → «Navigator'ni yonida ochish»."
            )
            .setPositiveButton("Navigator'ni ochish") { _, _ ->
                Slots.navigatorPackage(this)?.let { Slots.open(this, it) }
            }
            .setNegativeButton("Yopish", null)
            .show()
    }

    // =================== GPS: tezlik va kompas ===================

    private fun hasLocationPermission() = Build.VERSION.SDK_INT < 23 ||
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 93) updateVoice()
        if (requestCode == REQ_LOCATION) {
            startGps()
            refreshWeatherIfNeeded()
            updateStatus()
        }
    }

    private var lastGpsWall = -100_000L

    /** Faollashtirilmagan yoki muddati tugagan bo'lsa — kod oynasi. Tugashiga 7 kun qolsa — eslatma. */
    private fun checkLicense() {
        // Birinchi ochilishda — oddiy sozlash ustasi (asosiy ekran, ruxsatlar)
        if (!prefs().getBoolean("setup_done", false)) {
            if (SetupActivity.allDone(this)) prefs().edit().putBoolean("setup_done", true).apply()
            else {
                try { startActivity(Intent(this, SetupActivity::class.java)) } catch (e: Exception) { }
                return
            }
        }
        if (!License.valid(this)) {
            try { startActivity(Intent(this, LicenseActivity::class.java)) } catch (e: Exception) { }
            return
        }
        val until = License.until(this) ?: return
        val days = ((until - License.now(this)) / 86_400_000L).toInt()
        val today = License.monthIndex(System.currentTimeMillis()) * 40 + java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH)
        if (days in 0..6 && prefs().getInt("lic_warned", -1) != today) {
            prefs().edit().putInt("lic_warned", today).apply()
            Toast.makeText(this,
                if (License.isTrial(this)) "🔑 Bepul sinov $days kundan keyin tugaydi. Kod olish uchun sotuvchiga murojaat qiling."
                else "🔑 Litsenziya $days kundan keyin tugaydi. Yangi kod uchun sotuvchiga murojaat qiling.", Toast.LENGTH_LONG).show()
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            // Zaxira manbadan faqat GPS ma'lumotlari (tarmoq joylashuvida tezlik yo'q)
            val prov = location.provider
            val ok = prov == LocationManager.GPS_PROVIDER ||
                (prov == "fused" && location.hasAccuracy() && location.accuracy <= 30f)
            if (!ok) return
            // GPS'ning o'zi ishlab turgan bo'lsa — Google'ning nuqtalari olinmaydi (ikki manba aralashib, mashina sakramasin)
            val nowWall = android.os.SystemClock.elapsedRealtime()
            if (prov == LocationManager.GPS_PROVIDER) lastGpsWall = nowWall
            else if (nowWall - lastGpsWall < 3000) return
            // Bir xil nuqta ikki manbadan kelsa — bittasini olamiz
            lastLocation?.let { if (it.time == location.time) return }
            gpsRetries = 0
            if (prov == LocationManager.GPS_PROVIDER) License.seeTime(applicationContext, location.time)
            val firstFix = lastLocation == null
            lastLocation = location
            val kmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
            gauge.setSpeed(if (kmh < 2f) 0f else kmh)
            gaugeBig.setSpeed(if (kmh < 2f) 0f else kmh)
            skinSpeed(kmh)
            lmap?.onLocation(location)
            if (speedLimitSetting() == -1) SpeedZone.onLocation(location)
            EduAlert.check(location) { onEdu(it) }
            checkSpeed(kmh)
            // Masofa va tezlik statistikasi faqat mashina Bluetooth'iga ulanganda hisoblanadi
            if (carConnected()) {
                Trip.onLocation(applicationContext, location)
                checkService()
            } else Trip.pause()
            if (tripMode) updateTripStats()
            if (location.hasBearing() && kmh >= 5f) {
                compassArrow.rotation = location.bearing
                compassText.text = Weather.direction(location.bearing)
            }
            if (firstFix || gpsHint.text.startsWith("📍") || gpsHint.text == getString(R.string.gps_wait)) {
                gpsHint.setOnClickListener(null)
                gpsHint.visibility = View.GONE
                showZoneHint()
            }
            handler.removeCallbacks(gpsTimeout)
            handler.postDelayed(gpsTimeout, GPS_TIMEOUT_MS)
            if (firstFix) refreshWeatherIfNeeded()
        }

        override fun onProviderEnabled(provider: String) {
            gpsHint.setText(R.string.gps_wait)
            gpsHint.setOnClickListener(null)
        }

        override fun onProviderDisabled(provider: String) {
            gauge.setSpeed(0f)
            gaugeBig.setSpeed(0f)
            showGpsDisabled()
        }

        @Deprecated("Eski Android versiyalari uchun kerak")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private var gpsRetries = 0

    private val gpsTimeout = Runnable {
        gauge.setSpeed(0f)
        gaugeBig.setSpeed(0f)
        gpsHint.setText(R.string.gps_wait)
        gpsHint.visibility = View.VISIBLE
        handler.postDelayed(gpsRevive, 15_000)
    }

    /** GPS uzoq vaqt jim bo'lsa — kuzatuvchini qaytadan ulaymiz (planshet GPS'i "qotib" qolganda). */
    private val gpsRevive: Runnable = Runnable {
        if (isFinishing) return@Runnable
        // Diqqat: hali birinchi joy topilmagan bo'lsa GPS'ni qayta yoqmaymiz — sovuq holatda chip
        // sun'iy yo'ldoshlarni topishi uchun bir necha daqiqa uzluksiz ishlashi kerak
        val last = lastLocation?.time
        if (last == null) {
            handler.postDelayed(gpsRevive, 30_000)
        } else if (System.currentTimeMillis() - last > 60_000) {
            gpsRetries++
            Diag.log("GPS javob bermayapti — qayta ulanmoqda ($gpsRetries)")
            startGps()
        } else handler.postDelayed(gpsRevive, 30_000)
    }

    /** GPS o'chiq bo'lsa — buni aytamiz va bosilganda joylashuv sozlamalarini ochamiz. */
    private fun showGpsDisabled() {
        gpsHint.text = "📍 GPS o'chiq — yoqish uchun bosing"
        gpsHint.visibility = View.VISIBLE
        gpsHint.setOnClickListener { openSettings(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS) }
    }

    private fun startGps() {
        if (!hasLocationPermission()) {
            gpsHint.setText(R.string.gps_off)
            gpsHint.visibility = View.VISIBLE
            return
        }
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        locationManager = lm
        try {
            lm.removeUpdates(locationListener)
            if (lm.allProviders.contains(LocationManager.GPS_PROVIDER)) {
                // Sovuq startni tezlashtirish: vaqt va sun'iy yo'ldosh orbitalari (A-GPS) ma'lumotini so'raymiz
                if (lastLocation == null) try {
                    lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_time_injection", android.os.Bundle())
                    lm.sendExtraCommand(LocationManager.GPS_PROVIDER, "force_xtra_injection", android.os.Bundle())
                } catch (e: Exception) { }
                startFused()
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, locationListener, Looper.getMainLooper())
                // Zaxira: boshqa ilova (masalan, Yandex Navigator) olgan GPS ma'lumotlarini ham qabul qilamiz —
                // planshet GPS'i bizga javob bermay qolsa ham spidometr ishlayveradi
                if (lm.allProviders.contains(LocationManager.PASSIVE_PROVIDER)) {
                    lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 0L, 0f, locationListener, Looper.getMainLooper())
                }
                if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    showGpsDisabled()
                    return
                }
                // Oxirgi ma'lum joy — xarita darhol shu yerni ko'rsatsin
                if (lastLocation == null) try {
                    lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { lmap?.onLocation(it) }
                } catch (e: Exception) { }
                gpsHint.setText(R.string.gps_wait)
                gpsHint.setOnClickListener(null)
                handler.removeCallbacks(gpsRevive)
                if (gpsRetries < 40) handler.postDelayed(gpsRevive, 20_000)
            } else {
                gpsHint.setText(R.string.gps_off)
            }
            gpsHint.visibility = View.VISIBLE
        } catch (e: SecurityException) {
            gpsHint.setText(R.string.gps_off)
            gpsHint.visibility = View.VISIBLE
        }
    }

    // Google joylashuv xizmati (bo'lsa): Yandex kabi tez va aniq joy topadi
    private var fusedCb: Any? = null

    private fun startFused() {
        if (fusedCb != null) return
        try {
            if (com.google.android.gms.common.GoogleApiAvailability.getInstance()
                    .isGooglePlayServicesAvailable(this) != com.google.android.gms.common.ConnectionResult.SUCCESS) return
            val client = com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(this)
            val req = com.google.android.gms.location.LocationRequest.Builder(
                com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                .setMinUpdateIntervalMillis(500L).build()
            val cb = object : com.google.android.gms.location.LocationCallback() {
                override fun onLocationResult(r: com.google.android.gms.location.LocationResult) {
                    r.lastLocation?.let { l ->
                        if (l.provider != LocationManager.GPS_PROVIDER) l.provider = "fused"
                        locationListener.onLocationChanged(l)
                    }
                }
            }
            client.requestLocationUpdates(req, cb, Looper.getMainLooper())
            fusedCb = cb
            Diag.log("GPS: Google joylashuv xizmati ulandi")
        } catch (e: SecurityException) {
        } catch (e: Throwable) {
            Diag.log("GPS: Google xizmati yo'q ($e)")
        }
    }

    private fun stopFused() {
        val cb = fusedCb as? com.google.android.gms.location.LocationCallback ?: return
        try {
            com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(cb)
        } catch (e: Throwable) { }
        fusedCb = null
    }

    private fun stopGps() {
        stopFused()
        handler.removeCallbacks(gpsTimeout)
        handler.removeCallbacks(gpsRevive)
        try {
            locationManager?.removeUpdates(locationListener)
        } catch (e: Exception) {
        }
    }

    // =================== Sana (o'zbekcha) ===================

    private val uzDays = arrayOf("yakshanba", "dushanba", "seshanba", "chorshanba", "payshanba", "juma", "shanba")
    private val uzMonths = arrayOf(
        "yanvar", "fevral", "mart", "aprel", "may", "iyun",
        "iyul", "avgust", "sentabr", "oktabr", "noyabr", "dekabr"
    )

    /** Planshet tili qanday bo'lishidan qat'i nazar, sana o'zbekcha ko'rsatiladi. */
    private var dateView: TextView? = null
    private lateinit var btnRowV: LinearLayout
    private lateinit var clockInnerV: LinearLayout

    private fun updateDate() {
        if (isDestroyed) return
        val c = java.util.Calendar.getInstance()
        val text = "${uzDays[c.get(java.util.Calendar.DAY_OF_WEEK) - 1]}, ${c.get(java.util.Calendar.DAY_OF_MONTH)} ${uzMonths[c.get(java.util.Calendar.MONTH)]}"
        val v = dateView ?: findViewById<TextView?>(R.id.dateClock)?.also { dateView = it }
        v?.text = text
    }

    private val timeTickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            try { updateDate() } catch (e: Throwable) { Diag.log("XATO: sana yangilanmadi: $e") }
        }
    }

    // =================== Ob-havo ===================

    private fun showWeather(n: Weather.Now) {
        val (icon, temp, name) = Weather.parts(n)
        weatherIcon.text = icon
        weatherTemp.text = temp
        weatherDesc.text = name
        clockCard.post { layoutSideButtons() }
    }

    private fun bestKnownLocation(): Location? {
        lastLocation?.let { return it }
        if (!hasLocationPermission()) return null
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return try {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                .filter { lm.allProviders.contains(it) }
                .mapNotNull { lm.getLastKnownLocation(it) }
                .maxByOrNull { it.time }
        } catch (e: SecurityException) {
            null
        }
    }

    // =================== "Madina" — ovozli boshqaruv ===================

    private fun voiceOn() = prefs().getBoolean("voice_on", true)

    /** Faqat yoqilgan bo'lsa va mashina Bluetooth'i ulangan paytda tinglaydi. */
    private val createdAt = android.os.SystemClock.uptimeMillis()

    /** Madina modeli yo'q bo'lsa — internet borida yuklab olinadi; bo'lmasa 2 daqiqadan keyin yana urinadi. */
    private val modelRetry: Runnable = Runnable {
        if (isFinishing || !voiceOn() || ModelStore.ready(this) != null) return@Runnable
        ModelStore.ensure(this) { dir ->
            if (dir != null) updateVoice() else handler.postDelayed(modelRetry, 120_000)
        }
    }
    private val voiceLater = Runnable { if (!isFinishing) updateVoice() }

    private fun updateVoice() {
        lmap?.setBt(btState() == 2)
        val want = voiceOn() && !carAudioSurelyOff() && btState() == 2
        if (want && !VoiceService.running) {
            // Launcher ochilgandan keyin 8 soniya kutamiz — ochilish paytida ekran qotmasin
            val wait = 8000 - (android.os.SystemClock.uptimeMillis() - createdAt)
            if (wait > 0) {
                handler.removeCallbacks(voiceLater)
                handler.postDelayed(voiceLater, wait)
                return
            }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Diag.log("Madina: mikrofon ruxsati yo'q")
                if (!prefs().getBoolean("asked_mic", false)) {
                    prefs().edit().putBoolean("asked_mic", true).apply()
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 93)
                } else {
                    Toast.makeText(this, "🎙 Madina uchun mikrofon ruxsati kerak: Ruxsatlar → Mikrofon → Ruxsat berish", Toast.LENGTH_LONG).show()
                }
                return
            }
            Diag.log("Madina: Bluetooth ulangan — tinglash yoqilmoqda")
            VoiceService.start(this)
            handler.postDelayed({ buildDock() }, 600)
        } else if (!want && VoiceService.running) {
            Diag.log("Madina: o'chirildi yoki Bluetooth uzildi")
            VoiceService.stop(this)
            handler.postDelayed({ buildDock() }, 600)
        }
    }

    private fun toggleVoice() {
        val on = !voiceOn()
        prefs().edit().putBoolean("voice_on", on).apply()
        if (on && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) || !prefs().getBoolean("asked_mic", false)) {
                prefs().edit().putBoolean("asked_mic", true).apply()
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 93)
            } else {
                // Ruxsat butunlay rad etilgan — ilova sozlamalarini ochamiz
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) { }
                Toast.makeText(this, "🎙 Ruxsatlar → Mikrofon → «Ruxsat berish»ni tanlang", Toast.LENGTH_LONG).show()
            }
        }
        if (on) {
            if (ModelStore.ready(this) == null) {
                Toast.makeText(this, "🎙 Madina uchun nutq modeli yuklanmoqda (bir marta, ~50 MB)…", Toast.LENGTH_LONG).show()
                handler.removeCallbacks(modelRetry)
                handler.post(modelRetry)
            }
            handler.postDelayed({ updateVoice() }, 800)
        } else handler.postDelayed({ updateVoice() }, 300)
        handler.postDelayed({ buildDock() }, 600)
        Toast.makeText(
            this,
            if (on) "🎙 Madina yoqildi — mashina Bluetooth'iga ulanganda \"Madina\" deb chaqiring"
            else "🎙 Madina o'chirildi",
            Toast.LENGTH_LONG
        ).show()
        updateVoice()
    }

    private fun openApp(vararg hints: String): Boolean {
        val pm = packageManager
        for (h in hints) pm.getLaunchIntentForPackage(h)?.let {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        }
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, 0)
        for (h in hints) {
            val hit = apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(h.lowercase()) } ?: continue
            pm.getLaunchIntentForPackage(hit.activityInfo.packageName)?.let {
                startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            }
        }
        return false
    }

    private fun handleVoice(act: VoiceCommands.Action) {
        val cmd = act.cmd
        Diag.log("Madina buyrug'i: ${cmd.label}${act.arg?.let { " \"$it\"" } ?: ""}")
        try {
            when (cmd) {
                VoiceCommands.Cmd.YT_SEARCH -> {
                    val q = act.arg.orEmpty().trim()
                    if (q.isNotEmpty()) {
                        if (expandStage != 0 && !webAway) backToNormal()
                        web.loadUrl("https://m.youtube.com/results?search_query=" + java.net.URLEncoder.encode(q, "UTF-8"))
                    }
                }
                VoiceCommands.Cmd.SPEED_SAY -> {
                    val l = lastLocation
                    val kmh = if (l != null && System.currentTimeMillis() - l.time < 5000) Math.round(l.speed * 3.6f) else 0
                    var list: List<String> = listOf("Hozirgi tezlik") + numWords(kmh) + "kilometr soat."
                    val lim = speedLimit()
                    if (lim > 0) list = list + "Chegara" + numWords(lim)
                    madinaSay(list)
                }
                VoiceCommands.Cmd.TRIP_SAY -> {
                    val st = Trip.stats(this)
                    madinaSay(
                        listOf("Bugun") + numWords(Math.round(st.todayKm).toInt()) + "kilometr yurdik." +
                                "Umumiy probeg" + numWords(Math.round(st.totalKm).toInt()) + "kilometr."
                    )
                }
                VoiceCommands.Cmd.OIL_SAY -> {
                    val rem = Service.oilRemaining(this)
                    madinaSay(
                        when {
                            rem == null -> listOf("Servis daftarchasi to'ldirilmagan.")
                            rem <= 0 -> listOf("Moy almashtirish vaqti o'tgan!")
                            else -> listOf("Moy almashtirishga") + numWords(rem) + "kilometr qoldi."
                        }
                    )
                }
                VoiceCommands.Cmd.TIME_SAY -> {
                    val c = java.util.Calendar.getInstance()
                    val m = c.get(java.util.Calendar.MINUTE)
                    madinaSay(listOf("Soat") + numWords(c.get(java.util.Calendar.HOUR_OF_DAY)) + (if (m > 0) numWords(m) else emptyList()))
                }
                VoiceCommands.Cmd.DATE_SAY -> {
                    val c = java.util.Calendar.getInstance()
                    madinaSay(listOf("Bugun", ordinalWord(c.get(java.util.Calendar.DAY_OF_MONTH)), MONTHS_UZ[c.get(java.util.Calendar.MONTH)]))
                }
                VoiceCommands.Cmd.THANKS, VoiceCommands.Cmd.SLEEP, VoiceCommands.Cmd.REPEAT -> {}
                VoiceCommands.Cmd.SAVE_HOME -> savePlaceHere(Slots.HOME)
                VoiceCommands.Cmd.SAVE_WORK -> savePlaceHere(Slots.WORK)
                VoiceCommands.Cmd.MUTE -> if (Build.VERSION.SDK_INT >= 23) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                VoiceCommands.Cmd.UNMUTE -> if (Build.VERSION.SDK_INT >= 23) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                VoiceCommands.Cmd.VOL_SET -> {
                    val pct = act.arg?.toIntOrNull() ?: 50
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(max * pct / 100f), 0)
                    showStat("vol")
                }
                VoiceCommands.Cmd.SEEK_FWD, VoiceCommands.Cmd.SEEK_BACK -> {
                    val sec = (act.arg?.toIntOrNull() ?: 10) * (if (cmd == VoiceCommands.Cmd.SEEK_BACK) -1 else 1)
                    web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v)v.currentTime=Math.max(0,v.currentTime+($sec));})()", null)
                }
                VoiceCommands.Cmd.RESTART -> web.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){v.currentTime=0;v.play();}})()", null)
                VoiceCommands.Cmd.YT_HOME -> {
                    if (expandStage != 0 && !webAway) backToNormal()
                    web.loadUrl(YT_HOME)
                }
                VoiceCommands.Cmd.BG_TOGGLE -> {
                    val on = !bgPlayEnabled()
                    prefs().edit().putBoolean("bg_play", on).apply()
                    Toast.makeText(this, if (on) "🎵 Fon rejimi yoqildi" else "Fon rejimi o'chirildi", Toast.LENGTH_SHORT).show()
                }
                VoiceCommands.Cmd.NAV_BACK -> bringNavigatorBack()
                VoiceCommands.Cmd.BRIGHT_UP -> setBrightness((currentBrightness() + 0.2f).coerceAtMost(1f))
                VoiceCommands.Cmd.BRIGHT_DOWN -> setBrightness((currentBrightness() - 0.2f).coerceAtLeast(0.1f))
                VoiceCommands.Cmd.BRIGHT_MAX -> setBrightness(1f)
                VoiceCommands.Cmd.THEME_DAY, VoiceCommands.Cmd.THEME_NIGHT -> {
                    LauncherTheme.setMode(this, if (cmd == VoiceCommands.Cmd.THEME_DAY) LauncherTheme.MODE_DAY else LauncherTheme.MODE_NIGHT)
                    applyTheme()
                }
                VoiceCommands.Cmd.SCREEN_OFF -> lockScreen()
                VoiceCommands.Cmd.OPEN_APP -> openAppByName(act.arg.orEmpty())
                VoiceCommands.Cmd.SHOW_BATTERY -> showStat("bat")
                VoiceCommands.Cmd.SHOW_VOLUME -> showStat("vol")
                VoiceCommands.Cmd.APPS -> Slots.open(this, Slots.APPS)
                VoiceCommands.Cmd.BTEKRAN_ON, VoiceCommands.Cmd.BTEKRAN_OFF -> {
                    // BT Ekran boshqa ilovalarga uni yoqish/o'chirishga ruxsat bermaydi — ilovaning o'zini ochamiz
                    if (!openApp("uz.ekranbt", "BT Ekran")) toastMissing("BT Ekran")
                    else Toast.makeText(
                        this, if (cmd == VoiceCommands.Cmd.BTEKRAN_ON) "BT Ekran ochildi — yoqish tugmasini bosing"
                        else "BT Ekran ochildi — o'chirish tugmasini bosing", Toast.LENGTH_LONG
                    ).show()
                }
                VoiceCommands.Cmd.YT_BIG -> if (expandStage == 0 && !webAway) enterFull()
                VoiceCommands.Cmd.YT_SMALL -> backToNormal()
                VoiceCommands.Cmd.NAV_BIG -> startActivity(
                    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(MainActivity.EXTRA_NAV_FULL, true)
                )
                VoiceCommands.Cmd.NAV_SMALL -> startActivity(
                    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                VoiceCommands.Cmd.NEXT -> mediaNext()
                VoiceCommands.Cmd.PREV -> mediaPrev()
                VoiceCommands.Cmd.PAUSE -> if (ytIsTarget()) ytPause() else sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                VoiceCommands.Cmd.PLAY -> if (ytIsTarget()) ytPlay() else sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                VoiceCommands.Cmd.VOL_UP -> repeat(2) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0) }
                VoiceCommands.Cmd.VOL_DOWN -> repeat(2) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0) }
                VoiceCommands.Cmd.ROUTE_HOME -> Slots.open(this, Slots.HOME)
                VoiceCommands.Cmd.ROUTE_WORK -> Slots.open(this, Slots.WORK)
                VoiceCommands.Cmd.WEATHER -> speakWeather(auto = false)
                VoiceCommands.Cmd.CLOCK -> showClockOverlay()
                VoiceCommands.Cmd.TELEGRAM -> if (!openApp("org.telegram.messenger", "org.telegram.messenger.web", "telegram")) toastMissing("Telegram")
                VoiceCommands.Cmd.MUSIC -> if (!openApp("ru.yandex.music", "Яндекс Музыка", "Yandex Music", "Музыка")) toastMissing("Yandex Musiqa")
                VoiceCommands.Cmd.RADAR -> if (!openApp("ContraCam", "Контркам", "КонтрКам", "contracam", "Антирадар", "antiradar", "radar")) toastMissing("ContraCam")
                VoiceCommands.Cmd.BLUETOOTH -> openSettings(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
                VoiceCommands.Cmd.WIFI -> {
                    if (Build.VERSION.SDK_INT < 29) {
                        @Suppress("DEPRECATION")
                        (applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager).isWifiEnabled = true
                    } else {
                        // Android 10+ da ilova Wi-Fi'ni o'zi yoqa olmaydi — tezkor panel ochiladi
                        startActivity(Intent(android.provider.Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }
        } catch (e: Exception) {
            Diag.log("Madina buyrug'i bajarilmadi: $e")
        }
    }

    private val MONTHS_UZ = listOf("yanvar", "fevral", "mart", "aprel", "may", "iyun", "iyul", "avgust", "sentabr", "oktabr", "noyabr", "dekabr")
    private val ONES_UZ = listOf("nol", "bir", "ikki", "uch", "to'rt", "besh", "olti", "yetti", "sakkiz", "to'qqiz")
    private val TENS_UZ = listOf("", "o'n", "yigirma", "o'ttiz", "qirq", "ellik", "oltmish", "yetmish", "sakson", "to'qson")

    private fun under100(n: Int): String = if (n < 10) ONES_UZ[n] else TENS_UZ[n / 10] + (if (n % 10 > 0) " " + ONES_UZ[n % 10] else "")

    /** Sonni yozib olingan bo'laklarga ajratish: 1245 → ["ming", "ikki yuz", "qirq besh"]. */
    private fun numWords(n0: Int): List<String> {
        val n = Math.abs(n0)
        val out = ArrayList<String>()
        if (n0 < 0) out.add("minus")
        if (n >= 1000) {
            val th = n / 1000
            if (th > 1) out.addAll(numWords(th))
            out.add("ming")
        }
        val r = n % 1000
        if (r >= 100) out.add(if (r / 100 == 1) "yuz" else ONES_UZ[r / 100] + " yuz")
        if (r % 100 > 0 || n == 0) out.add(under100(r % 100))
        return out
    }

    private fun ordinalWord(d: Int): String {
        val w = under100(d)
        return w + if (w.last() in "aeiou") "nchi" else "inchi"
    }

    private fun madinaSay(list: List<String>) = ObHavoOvoz.Ovoz.ayt(this, list, ding = false, pauza = 90L)

    // ---- Internetsiz pleyer: internet uzilsa AvtoVideo papkasidan qo'yadi ----
    private fun offlineAuto() = prefs().getBoolean("offline_auto", true)
    private var netCb: android.net.ConnectivityManager.NetworkCallback? = null
    private var manualOffline = false

    private val goOffline = Runnable {
        if (!offlineAuto() || offOn() || webAway || !SetupActivity.mediaOk(this)) return@Runnable
        if (::web.isInitialized) web.evaluateJavascript(YT_PAUSE_JS, null)
        if (offline.start()) {
            manualOffline = false
            dashControls?.setActive(false)
            Diag.log("Internet yo'q — AvtoVideo papkasidan qo'yilmoqda")
            Toast.makeText(this, "📴 Internet yo'q — AvtoVideo'dagi videolar qo'yildi", Toast.LENGTH_LONG).show()
        }
    }

    private fun goOnline() {
        handler.removeCallbacks(goOffline)
        if (!offOn() || manualOffline) return
        offline.stop()
        Diag.log("Internet qaytdi — YouTube")
        Toast.makeText(this, "🌐 Internet qaytdi — YouTube", Toast.LENGTH_SHORT).show()
        if (::web.isInitialized) handler.postDelayed({ web.evaluateJavascript(YT_PLAY_JS, null) }, 1500)
    }

    private fun netValid(): Boolean = try {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (e: Exception) { true }

    private fun onNetChanged() {
        if (netValid()) goOnline()
        else if (!offOn()) { handler.removeCallbacks(goOffline); handler.postDelayed(goOffline, 8000) }
    }

    private fun watchNetwork() {
        try {
            val cm = getSystemService(android.net.ConnectivityManager::class.java)
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: android.net.Network, c: android.net.NetworkCapabilities) { runOnUiThread { onNetChanged() } }
                override fun onLost(n: android.net.Network) { runOnUiThread { onNetChanged() } }
                override fun onAvailable(n: android.net.Network) { runOnUiThread { onNetChanged() } }
            }
            cm.registerDefaultNetworkCallback(cb)
            netCb = cb
            handler.postDelayed({ onNetChanged() }, 10_000)
        } catch (e: Exception) { }
    }

    /** Sozlamalar: internetsiz videolar. */
    private fun showOfflinePanel() {
        val ok = SetupActivity.mediaOk(this)
        val n = if (ok) offline.scan(this).size else -1
        val msg = buildString {
            append("Internet uzilganda launcher YouTube o'rniga «AvtoVideo» papkasidagi kliplar va qo'shiqlarni qo'yadi. Internet qaytganda — yana YouTube.\n\n")
            append("Papka: Ichki xotira › Movies › AvtoVideo (qo'shiqlar — Music › AvtoVideo)\n")
            append(if (!ok) "❌ Videolarni o'qish ruxsati yo'q" else "📁 Hozir: $n ta fayl")
        }
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (!ok) items.add("🔓 Ruxsat berish" to { requestPermissions(SetupActivity.mediaPerms(), 95) })
        items.add("➕ Klip/qo'shiq qo'shish (fayllarni tanlang)" to { pickClips() })
        items.add("📂 Papkani ochish" to { openClipFolder() })
        if (offOn()) items.add("⏹ To'xtatish (YouTube'ga qaytish)" to { manualOffline = false; offline.stop() })
        else items.add("▶ Hozir qo'yish" to {
            if (::web.isInitialized) web.evaluateJavascript(YT_PAUSE_JS, null)
            if (offline.start()) { manualOffline = true; dashControls?.setActive(false) }
            else Toast.makeText(this, "AvtoVideo papkasida fayl yo'q — avval «Klip qo'shish» ni bosing", Toast.LENGTH_LONG).show()
        })
        items.add("⚙ Internet yo'qolsa avtomatik qo'yish: " + (if (offlineAuto()) "yoqiq" else "o'chiq") to {
            prefs().edit().putBoolean("offline_auto", !offlineAuto()).apply()
        })
        val list = android.widget.ListView(this)
        list.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, items.map { it.first })
        val dlg = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("🎞 Internetsiz videolar")
            .setMessage(msg)
            .setView(list)
            .setNegativeButton("Yopish", null)
            .create()
        list.setOnItemClickListener { _, _, i, _ -> dlg.dismiss(); items[i].second() }
        dlg.show()
    }

    private val REQ_CLIPS = 4772

    /** Fayl tanlash oynasidan kliplarni tanlab, AvtoVideo papkasiga nusxalash. */
    private fun pickClips() {
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE, android.Manifest.permission.READ_EXTERNAL_STORAGE), 96)
            Toast.makeText(this, "Ruxsat bering va yana «Klip qo'shish» ni bosing", Toast.LENGTH_LONG).show()
            return
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "audio/*"))
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), REQ_CLIPS
            )
            Toast.makeText(this, "Kliplarni tanlang (bir nechtasini birdan belgilash mumkin)", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Fayl tanlash oynasi ochilmadi", Toast.LENGTH_LONG).show()
        }
    }

    private fun importClips(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        Toast.makeText(this, "⏳ ${uris.size} ta fayl AvtoVideo papkasiga ko'chirilmoqda…", Toast.LENGTH_LONG).show()
        val app = applicationContext
        Thread({
            var done = 0
            var fail = 0
            val have = try { offline.scanNames(app) } catch (e: Exception) { emptySet<String>() }
            for (u in uris) {
                try {
                    var name = "klip_${System.currentTimeMillis()}"
                    app.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0)?.let { name = it }
                    }
                    if (name.lowercase() in have) { done++; continue }
                    val mime = app.contentResolver.getType(u) ?: (if (name.endsWith(".mp3", true)) "audio/mpeg" else "video/mp4")
                    val audio = mime.startsWith("audio")
                    if (Build.VERSION.SDK_INT >= 29) {
                        val base = if (audio) android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        val cv = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
                            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                                (if (audio) android.os.Environment.DIRECTORY_MUSIC else android.os.Environment.DIRECTORY_MOVIES) + "/AvtoVideo")
                            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                        val dst = app.contentResolver.insert(base, cv) ?: throw Exception("joy ochilmadi")
                        app.contentResolver.openInputStream(u)?.use { i ->
                            app.contentResolver.openOutputStream(dst)?.use { o -> i.copyTo(o, 256 * 1024) }
                        }
                        cv.clear(); cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                        app.contentResolver.update(dst, cv, null, null)
                    } else {
                        @Suppress("DEPRECATION")
                        val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(
                            if (audio) android.os.Environment.DIRECTORY_MUSIC else android.os.Environment.DIRECTORY_MOVIES), "AvtoVideo")
                        dir.mkdirs()
                        val f = java.io.File(dir, name)
                        app.contentResolver.openInputStream(u)?.use { i -> f.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
                        android.media.MediaScannerConnection.scanFile(app, arrayOf(f.absolutePath), null, null)
                    }
                    done++
                } catch (e: Exception) {
                    fail++
                    Diag.log("AvtoVideo: fayl ko'chirilmadi ($e)")
                }
            }
            runOnUiThread {
                val total = try { offline.scan(this).size } catch (e: Exception) { 0 }
                Toast.makeText(this, (if (fail == 0) "✅ " else "⚠️ ") + "Qo'shildi: $done" + (if (fail > 0) ", xato: $fail" else "") +
                    ". AvtoVideo papkasida jami $total ta fayl", Toast.LENGTH_LONG).show()
            }
        }, "clip-import").start()
    }

    /** Fayl menejerida AvtoVideo papkasini ochish. */
    private fun openClipFolder() {
        val docUri = android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Movies/AvtoVideo")
        val tries = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(docUri, android.provider.DocumentsContract.Document.MIME_TYPE_DIR),
            Intent(Intent.ACTION_VIEW).setDataAndType(docUri, "resource/folder"),
            Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply { if (Build.VERSION.SDK_INT >= 26) putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, docUri) }
        )
        for (t in tries) {
            try {
                t.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(t)
                Toast.makeText(this, "📂 Ichki xotira › Movies › AvtoVideo", Toast.LENGTH_LONG).show()
                return
            } catch (_: Exception) {}
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("📂 AvtoVideo papkasi")
            .setMessage("Fayl menejerini oching va shu yo'lga o'ting:\n\nIchki xotira › Movies › AvtoVideo\n\nPapka hali yo'q bo'lsa — «Klip qo'shish» orqali birinchi faylni qo'shing, papka o'zi yaratiladi.")
            .setPositiveButton("Klip qo'shish") { _, _ -> pickClips() }
            .setNegativeButton("Yopish", null).show()
    }

    // ---- Xaritani fayldan yuklash (internetsiz: kompyuterdan/telefondan olingan uz.pmtiles) ----
    private val REQ_MAP = 4771

    private fun pickMapFile() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_MAP)
            Toast.makeText(this, "uz.pmtiles faylini tanlang (odatda «Загрузки / Download» papkasida)", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Fayl tanlash oynasi ochilmadi", Toast.LENGTH_LONG).show()
        }
    }

    private fun importMap(uri: android.net.Uri) {
        Toast.makeText(this, "🗺 Xarita yuklanmoqda…", Toast.LENGTH_SHORT).show()
        val app = applicationContext
        Thread({
            var ok = false
            var msg = "❌ Bu xarita fayli emas (uz.pmtiles kerak)"
            try {
                val hasMap = UzTiles.path != null
                val dst = java.io.File(app.filesDir, if (hasMap) "uz.pmtiles.new" else "uz.pmtiles")
                val tmp = java.io.File(app.filesDir, "uz.pmtiles.import")
                app.contentResolver.openInputStream(uri)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
                val head = ByteArray(7)
                java.io.RandomAccessFile(tmp, "r").use { it.readFully(head) }
                if (String(head) == "PMTiles" && tmp.length() > 1_000_000) {
                    dst.delete()
                    ok = tmp.renameTo(dst)
                    msg = if (hasMap) "✅ Xarita saqlandi — launcher qayta ochilganda ishlatiladi"
                    else "✅ Xarita yuklandi (${tmp.length() / 1048576} MB) — bir daqiqa ichida ko'rinadi"
                } else tmp.delete()
                Diag.log("Xarita fayldan: $msg")
            } catch (e: Exception) {
                msg = "❌ Xarita yuklanmadi: ${e.message}"
            }
            runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
        }, "map-import").start()
    }

    // ---- Ikki barmoq: video o'rniga ekvalayzer (ovoz davom etadi) ----
    private var blackView: View? = null

    /** Ikki barmoq bilan YouTube oynasiga tegilganda: video yashiriladi, o'rnida ekvalayzer o'ynaydi. */
    private fun blackOut() {
        if (blackView != null) return
        val eq = EqualizerView(this).apply {
            playing = { if (offOn()) offline.playing else ytPlaying }
            accent = pal.accent
            onExit = { restoreFromBlack() }
            onToggle = { mediaPlayPause() }
            onNext = { mediaNext() }
            onPrev = { mediaPrev() }
        }
        videoClip.addView(eq, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        blackView = eq
        Diag.log("Ekvalayzer rejimi (ikki barmoq)")
    }

    private fun restoreFromBlack() {
        val v = blackView ?: return
        (v.parent as? ViewGroup)?.removeView(v)
        blackView = null
    }

    /** Ovozli xabar paytida YouTube ovozi 40% gacha pasayadi, keyin asliga qaytadi. */
    private fun setupDucking() {
        ObHavoOvoz.Ovoz.onStart = {
            if (::web.isInitialized) web.evaluateJavascript(
                "(function(){var v=document.querySelector('video');if(v&&!v.__avtoDuck){v.__avtoDuck=v.volume;v.volume=Math.min(v.volume,v.volume*0.4);}})()", null)
        }
        ObHavoOvoz.Ovoz.onEnd = {
            if (::web.isInitialized) web.postDelayed({
                web.evaluateJavascript(
                    "(function(){var v=document.querySelector('video');if(v&&v.__avtoDuck){v.volume=v.__avtoDuck;v.__avtoDuck=0;}})()", null)
            }, 300)
        }
    }

    /** Ilovani nomi bilan topish (ruscha nomlar ham: "Камера" = "kamera"). */
    private fun openAppByName(name0: String) {
        val name = VoiceCommands.norm(name0).replace(" ", "")
        if (name.length < 3) return
        val pm = packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        fun lat(s: String): String {
            val m = mapOf('а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo", 'ж' to "j", 'з' to "z",
                'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s",
                'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "x", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sh", 'ы' to "i",
                'э' to "e", 'ю' to "yu", 'я' to "ya", 'ў' to "o", 'қ' to "q", 'ғ' to "g", 'ҳ' to "h")
            return s.lowercase().map { m[it] ?: it.toString() }.joinToString("").replace(Regex("[^a-z0-9]"), "")
        }
        val best = apps.map { it to lat(it.loadLabel(pm).toString()) }
            .filter { (_, l) -> l.isNotEmpty() && (l.startsWith(name.take(5)) || name.startsWith(l.take(5)) || l.contains(name)) }
            .minByOrNull { (_, l) -> Math.abs(l.length - name.length) }
        if (best == null) {
            madinaSay(listOf("Topilmadi."))
            return
        }
        pm.getLaunchIntentForPackage(best.first.activityInfo.packageName)?.let {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Ekranni o'chirish / bloklash (bir marta "administrator" ruxsati so'raladi). */
    private fun lockScreen() {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
        val comp = android.content.ComponentName(this, AdminReceiver::class.java)
        if (dpm.isAdminActive(comp)) {
            try {
                dpm.lockNow()
            } catch (e: Exception) {
                Diag.log("Ekranni bloklab bo'lmadi: $e")
            }
            return
        }
        Toast.makeText(this, "Ekranni o'chirish uchun bir marta ruxsat bering: «Faollashtirish / Активировать»", Toast.LENGTH_LONG).show()
        try {
            startActivity(
                Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, comp)
                    .putExtra(android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Madina \"ekranni o'chir\" buyrug'ini bajarishi uchun. Boshqa hech narsa qilinmaydi.")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
        }
    }

    private fun toastMissing(name: String) =
        Toast.makeText(this, "$name planshetga o'rnatilmagan", Toast.LENGTH_LONG).show()

    // =================== Ob-havo ovozi (Nur Soat moduli) ===================

    private var lastWeatherSpeak = 0L
    private var netWasUp: Boolean? = null

    private fun speakWeather(auto: Boolean) {
        val now = System.currentTimeMillis()
        // Avtomatik — 20 daqiqada ko'pi bilan bir marta (internet uzilib-ulanib tursa takrorlamasin)
        if (auto && now - lastWeatherSpeak < 20 * 60_000L) return
        val loc = bestKnownLocation()
        val lat = loc?.latitude ?: prefs().getFloat("wx_lat", Float.NaN).toDouble()
        val lon = loc?.longitude ?: prefs().getFloat("wx_lon", Float.NaN).toDouble()
        if (lat.isNaN() || lon.isNaN()) {
            if (!auto) Toast.makeText(this, "Joylashuv hali aniqlanmadi", Toast.LENGTH_SHORT).show()
            return
        }
        lastWeatherSpeak = now
        prefs().edit().putFloat("wx_lat", lat.toFloat()).putFloat("wx_lon", lon.toFloat()).apply()
        Diag.log("Ob-havo aytilmoqda (${if (auto) "internet ulandi" else "bosildi"})")
        // Soat aytilmaydi (yarim soatda ham "soat 11 bo'ldi" der edi) — o'rniga vaqtga mos salom
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val salom = when (h) {
            in 5..10 -> "Xayrli tong."
            in 11..16 -> "Xayrli kun."
            in 17..21 -> "Xayrli kech."
            else -> "Xayrli tun."
        }
        Diag.log("Ob-havo salomi: soat $h → $salom (planshet vaqt mintaqasi: ${java.util.TimeZone.getDefault().id})")
        val app = applicationContext
        Thread {
            val w = try { ObHavoOvoz.yuklash(lat, lon) } catch (e: Exception) { null }
            runOnUiThread {
                if (w == null) return@runOnUiThread
                // Yozuvi bo'lmagan gap o'tkazib yuboriladi (Nur Soat ovozida yozib olingandan keyin o'zi aytiladi)
                ObHavoOvoz.Ovoz.ayt(app, listOf(salom) + ObHavoOvoz.gaplar(w) + listOf("Oq yo'l!"))
            }
        }.start()
    }

    /** Internet yo'q → bor bo'lganda 2 soniyadan keyin ob-havo aytiladi. */
    private fun checkNetForWeather() {
        val up = internetAvailable()
        val was = netWasUp
        netWasUp = up
        if (up && was != true) handler.postDelayed({ if (internetAvailable()) speakWeather(auto = true) }, 2000)
    }

    private fun refreshWeatherIfNeeded() {
        if (weatherLoading || !Weather.needsRefresh(this)) return
        val loc = bestKnownLocation() ?: return
        weatherLoading = true
        Thread {
            val now = Weather.fetch(applicationContext, loc.latitude, loc.longitude)
            runOnUiThread {
                weatherLoading = false
                if (now != null && !isFinishing) showWeather(now)
            }
        }.start()
    }

    // =================== Batareya va musiqa ===================

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (isDestroyed) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            if (level < 0 || scale <= 0) return
            batteryPct = level * 100 / scale
            batteryCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            val t = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
            batteryTemp = if (t > 0) t / 10f else -1f
            updateStatus()
        }
    }

    /** Oxirgi ishlatilgan musiqa ilovasiga tugma signalini yuboradi (ruxsat kerak emas). */
    private fun sendMediaKey(code: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
}
