package uz.mr.wifiyuklash;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.service.quicksettings.TileService;
import android.webkit.MimeTypeMap;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fon xizmati, ikki holatda ishlaydi:
 *  - YOQIQ: HTTP server (fayllar) + UDP (kompyuter telefonni topishi uchun);
 *  - KUTISH: server o'chiq, faqat Wi-Fi ulanishini kuzatadi va tanish Wi-Fi'da o'zi yoqiladi.
 */
public class UploadService extends Service {
    public static final String ACTION_ON = "uz.mr.wifiyuklash.ON";
    public static final String ACTION_OFF = "uz.mr.wifiyuklash.OFF";
    public static final String ACTION_TOGGLE = "uz.mr.wifiyuklash.TOGGLE";
    public static final String ACTION_WATCH = "uz.mr.wifiyuklash.WATCH";
    private static final String CH = "wy_kanal";
    private static final String CH_WAIT = "wy_kutish";
    private static final int NID = 7;

    // Ekranda ko'rsatish uchun holat
    public static volatile boolean running = false;
    public static volatile boolean watching = false;
    public static volatile int received = 0;
    public static volatile int waiting = 0;         // kompyuterda navbatda turgan fayllar

    /** Bitta faylning o'tishi — ilova ekranidagi ro'yxat uchun. */
    public static final class Xfer {
        public static final int ACTIVE = 0, OK = 1, FAIL = 2;
        public final String name, folder;
        public final long size;
        public volatile long done;
        public volatile int state = ACTIVE;
        Xfer(String name, String folder, long size) { this.name = name; this.folder = folder; this.size = size; }
        public int pct() { return state == OK ? 100 : size <= 0 ? 0 : (int) Math.min(99, done * 100 / size); }
    }

    private static final ArrayList<Xfer> LOG = new ArrayList<>();   // eng yangisi boshida

    public static List<Xfer> transfers() { synchronized (LOG) { return new ArrayList<>(LOG); } }
    public static boolean busy() {
        synchronized (LOG) { for (Xfer x : LOG) if (x.state == Xfer.ACTIVE) return true; }
        return false;
    }
    public static void clearLog() {
        synchronized (LOG) { for (int i = LOG.size() - 1; i >= 0; i--) if (LOG.get(i).state != Xfer.ACTIVE) LOG.remove(i); }
    }
    private static void track(Xfer x) {
        synchronized (LOG) {
            for (int i = LOG.size() - 1; i >= 0; i--) {   // qayta urinishda eski "uzildi" qatori o'rniga yangisi
                Xfer o = LOG.get(i);
                if (o.state == Xfer.FAIL && o.name.equals(x.name) && o.folder.equals(x.folder)) LOG.remove(i);
            }
            LOG.add(0, x);
            while (LOG.size() > 300) LOG.remove(LOG.size() - 1);
        }
    }

    private ServerSocket server;
    private DatagramSocket udp;
    private ExecutorService pool;
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifiLock;
    private WifiManager.MulticastLock mlock;
    private long lastNotif = 0;
    private final Set<Socket> active = ConcurrentHashMap.newKeySet();
    private final Handler h = new Handler(Looper.getMainLooper());
    private ConnectivityManager.NetworkCallback netCb;
    private volatile boolean wifiUp = false;
    private volatile boolean onKnownWifi = false;

    private static void send(Context c, String action) {
        Intent i = new Intent(c, UploadService.class).setAction(action);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }
    public static void start(Context c) { send(c, ACTION_ON); }
    public static void stop(Context c) { if (running || watching) send(c, ACTION_OFF); }
    /** Sozlama yoki ruxsat o'zgarganda, hamda telefon qayta yonganda chaqiriladi. */
    public static void sync(Context c) {
        if (Store.autoReady(c) || watching) send(c, ACTION_WATCH);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? null : intent.getAction();
        if (!goForeground()) { stopSelf(); return START_NOT_STICKY; }
        if (ACTION_TOGGLE.equals(act)) act = running ? ACTION_OFF : ACTION_ON;
        if (act == null) act = Store.wasOn(this) ? ACTION_ON : ACTION_WATCH;

        if (ACTION_ON.equals(act)) {
            Store.setManualOff(this, null);
            begin();
        } else if (ACTION_OFF.equals(act)) {
            Store.setManualOff(this, Store.ssid(this));
            end();
        }
        return settle() ? START_STICKY : START_NOT_STICKY;
    }

    /** Holatga qarab: ishlashda davom etish, kutish yoki butunlay to'xtash. */
    private boolean settle() {
        boolean auto = Store.autoReady(this);
        if (auto) watch(); else unwatch();
        boolean stay = running || auto;
        if (stay) goForeground(); else stopSelf();
        changed();
        return stay;
    }

    private boolean goForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH_WAIT) == null) {
            NotificationChannel ch = new NotificationChannel(CH, "Fayl qabul qilish", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
            NotificationChannel w = new NotificationChannel(CH_WAIT, "Kutish rejimi", NotificationManager.IMPORTANCE_MIN);
            w.setShowBadge(false);
            nm.createNotificationChannel(w);
        }
        try {
            Notification n = build(running ? "Yoqiq — kompyuterdan fayl kutilmoqda" : "Tanish Wi‑Fi'ga ulanganda o'zi yoqiladi");
            if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(NID, n);
            return true;
        } catch (Exception e) { return false; }   // Android fonda ishga tushirishga ruxsat bermadi
    }

    private Notification build(String text) {
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), fl);
        PendingIntent btn = PendingIntent.getService(this, running ? 1 : 2,
                new Intent(this, UploadService.class).setAction(running ? ACTION_OFF : ACTION_ON), fl);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, running ? CH : CH_WAIT) : new Notification.Builder(this);
        String ip = running ? Store.ip() : null;
        return b.setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("WiFi Yuklash" + (ip != null ? "  •  " + ip : ""))
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, running ? "O'CHIRISH" : "YOQISH", btn).build())
                .build();
    }

    private void notifyText(String text, boolean force) {
        long now = System.currentTimeMillis();
        if (!running || !force && now - lastNotif < 700) return;
        lastNotif = now;
        try {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NID, build(text));
        } catch (Exception ignored) {}
    }

    // ---------------- Server: yoqish / o'chirish ----------------
    private void begin() {
        if (running) return;
        running = true;
        Store.setWasOn(this, true);
        // Batareya tejalsin: uyg'oq tutuvchi qulflar faqat fayl kelayotganda olinadi
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wy:server");
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "wy:wifi");
        mlock = wm.createMulticastLock("wy:udp");
        mlock.setReferenceCounted(false);
        mlock.acquire();
        pool = Executors.newCachedThreadPool();
        pool.execute(this::httpLoop);
        pool.execute(this::udpLoop);
        rememberWifi(0);
    }

    private void end() {
        if (!running) return;
        running = false;
        Store.setWasOn(this, false);
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        try { if (udp != null) udp.close(); } catch (Exception ignored) {}
        for (Socket s : active) try { s.close(); } catch (Exception ignored) {}
        if (pool != null) pool.shutdown();
        try { if (mlock != null && mlock.isHeld()) mlock.release(); } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        boolean on = running;
        end();
        if (on) Store.setWasOn(this, true);   // tizim to'xtatdi — qayta tiklansa yana yoqilsin
        unwatch();
        h.removeCallbacksAndMessages(null);
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true);
        changed();
        super.onDestroy();
    }

    /** Plitka va vidjetni yangilash. */
    private void changed() {
        try { TileService.requestListeningState(this, new android.content.ComponentName(this, ToggleTile.class)); }
        catch (Exception ignored) {}
        PowerWidget.refresh(this);
    }

    // ---------------- Wi-Fi'ni kuzatish ----------------
    private void watch() {
        if (netCb != null) return;
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        netCb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) {
                h.post(() -> { wifiUp = true; h.removeCallbacks(lost); h.postDelayed(() -> arrived(0), 700); });
            }
            @Override public void onLost(Network n) {
                h.post(() -> { wifiUp = false; h.removeCallbacks(lost); h.postDelayed(lost, 10000); });
            }
        };
        cm.registerNetworkCallback(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), netCb);
        watching = true;
    }

    private void unwatch() {
        watching = false;
        if (netCb == null) return;
        try { ((ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netCb); }
        catch (Exception ignored) {}
        netCb = null;
    }

    /** Wi-Fi ulandi: ilgari shu Wi-Fi'da ishlatilgan bo'lsa — yoqamiz. */
    private void arrived(int attempt) {
        if (!wifiUp || running || netCb == null) return;
        String s = Store.ssid(this);
        if (s == null) {
            // Nom hali o'qilmadi (yoki telefonda "Joylashuv" o'chiq) — birozdan keyin yana urinamiz
            if (attempt < 20) h.postDelayed(() -> arrived(attempt + 1), 3000);
            return;
        }
        if (!Store.known(this).contains(s) || s.equals(Store.manualOff(this))) return;
        begin();
        settle();
    }

    /** Wi-Fi 10 soniyadan beri yo'q: kutish rejimiga o'tamiz. */
    private final Runnable lost = () -> {
        if (wifiUp) return;
        Store.setManualOff(this, null);
        if (running && onKnownWifi) { end(); settle(); }
    };

    /** Server yoqilgan Wi-Fi'ni eslab qolish. */
    private void rememberWifi(int attempt) {
        if (attempt == 0) onKnownWifi = false;
        if (!running) return;
        String s = Store.ssid(this);
        if (s != null) { Store.remember(this, s); onKnownWifi = true; }
        else if (attempt < 20) h.postDelayed(() -> { if (!onKnownWifi) rememberWifi(attempt + 1); }, 3000);
    }

    // ---------------- UDP: kompyuter "kim bor?" deb so'raydi ----------------
    private void udpLoop() {
        try {
            DatagramSocket udp = new DatagramSocket(null);
            this.udp = udp;
            udp.setReuseAddress(true);
            udp.setBroadcast(true);
            udp.bind(new InetSocketAddress(Store.UDP_PORT));
            byte[] buf = new byte[512];
            while (running) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                udp.receive(p);
                String s = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                if (s.startsWith("WIFIYUKLASH?")) {
                    String ans = "WIFIYUKLASH!|" + Build.MANUFACTURER + " " + Build.MODEL + "|" + Store.HTTP_PORT
                            + "|" + Store.folderName(this);
                    byte[] out = ans.getBytes(StandardCharsets.UTF_8);
                    udp.send(new DatagramPacket(out, out.length, p.getAddress(), p.getPort()));
                }
            }
        } catch (Exception ignored) {}
    }

    // ---------------- HTTP ----------------
    private void httpLoop() {
        ServerSocket server = null;
        try {
            server = new ServerSocket();
            this.server = server;
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(Store.HTTP_PORT));
            while (running) {
                Socket s = server.accept();
                pool.execute(() -> handle(s));
            }
        } catch (Exception e) {
            if (running && (server == null || !server.isClosed())) notifyText("Xato: port band (" + e.getMessage() + ")", true);
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 16384) throw new IOException("sarlavha juda uzun");
        }
        if (c == -1 && b.size() == 0) return null;
        return b.toString("UTF-8");
    }

    private void handle(Socket s) {
        active.add(s);
        PowerManager.WakeLock wl = wake;
        try { wl.acquire(6 * 3600 * 1000L); } catch (Exception ignored) {}
        try (Socket sock = s) {
            sock.setSoTimeout(60000);
            sock.setReceiveBufferSize(512 * 1024);
            InputStream in = new BufferedInputStream(sock.getInputStream(), 256 * 1024);
            OutputStream out = sock.getOutputStream();
            String req = readLine(in);
            if (req == null) return;
            String[] parts = req.split(" ");
            if (parts.length < 2) return;
            String method = parts[0].toUpperCase(Locale.ROOT);
            String target = parts[1];
            Map<String, String> h = new HashMap<>();
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int i = line.indexOf(':');
                if (i > 0) h.put(line.substring(0, i).trim().toLowerCase(Locale.ROOT), line.substring(i + 1).trim());
            }
            String path = target, query = "";
            int q = target.indexOf('?');
            if (q >= 0) { path = target.substring(0, q); query = target.substring(q + 1); }

            if (method.equals("OPTIONS")) { send(out, 204, "text/plain", ""); return; }
            if (method.equals("GET") && path.equals("/info")) {
                send(out, 200, "application/json", "{\"name\":\"" + esc(Build.MANUFACTURER + " " + Build.MODEL)
                        + "\",\"folder\":\"" + esc(Store.folderName(this)) + "\"}");
                return;
            }
            if (method.equals("GET") && (path.equals("/") || path.equals("/index.html"))) {
                send(out, 200, "text/html; charset=utf-8", PAGE);
                return;
            }
            if ((method.equals("PUT") || method.equals("POST")) && path.equals("/upload")) {
                String rel = param(query, "path");
                long len = Long.parseLong(h.getOrDefault("content-length", "-1"));
                if (rel == null || rel.isEmpty() || len < 0) { send(out, 400, "text/plain", "path yoki hajm yo'q"); return; }
                String left = param(query, "left");
                try { waiting = left == null ? 0 : Integer.parseInt(left); } catch (NumberFormatException e) { waiting = 0; }
                WifiManager.WifiLock wf = wifiLock;
                try { wf.acquire(); } catch (Exception ignored) {}
                try {
                    String saved = save(rel, len, in);
                    send(out, 200, "text/plain; charset=utf-8", "OK " + saved);
                } catch (Exception e) {
                    notifyText("Xato: " + e.getMessage(), true);
                    send(out, 500, "text/plain; charset=utf-8", "XATO: " + e.getMessage());
                } finally {
                    try { wf.release(); } catch (Exception ignored) {}
                }
                return;
            }
            send(out, 404, "text/plain", "topilmadi");
        } catch (Exception ignored) {
        } finally {
            active.remove(s);
            try { wl.release(); } catch (Exception ignored) {}
        }
    }

    private static String esc(String s) { return s.replace("\\", "\\\\").replace("\"", "\\\""); }

    private static String param(String query, String key) throws Exception {
        for (String kv : query.split("&")) {
            int i = kv.indexOf('=');
            if (i > 0 && kv.substring(0, i).equals(key)) return URLDecoder.decode(kv.substring(i + 1), "UTF-8");
        }
        return null;
    }

    private static void send(OutputStream out, int code, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String st = code == 200 ? "OK" : code == 204 ? "No Content" : code == 400 ? "Bad Request" : code == 500 ? "Error" : "Not Found";
        String head = "HTTP/1.1 " + code + " " + st + "\r\nContent-Type: " + type + "\r\nContent-Length: " + b.length
                + "\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, PUT, POST, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: *\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(b);
        out.flush();
    }

    // ---------------- Faylni tanlangan papkaga yozish ----------------
    private static String clean(String n) {
        n = n.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").trim();
        if (n.equals(".") || n.equals("..")) n = "_";
        return n;
    }

    private String save(String rel, long len, InputStream in) throws Exception {
        String[] segs = rel.replace('\\', '/').split("/");
        // Saralash: yakka fayllar turiga qarab papkaga (apk, mp3, mp4...). Butun papka yuborilsa tuzilishi saqlanadi.
        if (segs.length == 1 && Store.sort(this)) segs = new String[]{Store.sortFolder(segs[0].trim()), segs[0]};
        List<String> dirs = new ArrayList<>();
        for (int i = 0; i < segs.length - 1; i++) { String d = clean(segs[i]); if (!d.isEmpty()) dirs.add(d); }
        String name = clean(segs[segs.length - 1]);
        if (name.isEmpty()) name = "fayl";

        Xfer x = new Xfer(name, android.text.TextUtils.join("/", dirs), len);
        track(x);
        Uri tree = Store.folder(this);
        try {
            String saved = tree != null ? saveToTree(tree, dirs, name, in, x) : saveToDefault(dirs, name, in, x);
            x.state = Xfer.OK;
            received++;
            notifyText("Qabul qilindi: " + saved + "  (jami " + received + " ta)", true);
            return dirs.isEmpty() ? saved : x.folder + "/" + saved;
        } finally {
            if (x.state != Xfer.OK) x.state = Xfer.FAIL;
        }
    }

    /** Foydalanuvchi tanlagan papkaga. */
    private String saveToTree(Uri tree, List<String> dirs, String name, InputStream in, Xfer x) throws Exception {
        ContentResolver cr = getContentResolver();
        Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        for (String d : dirs) {
            Uri found;
            synchronized (UploadService.class) {
                found = child(cr, tree, dir, d, true);
                if (found == null) found = DocumentsContract.createDocument(cr, dir, Document.MIME_TYPE_DIR, d);
            }
            if (found == null) throw new IOException("Papka yaratilmadi: " + d);
            dir = found;
        }
        name = unique(cr, tree, dir, name);
        int dot = name.lastIndexOf('.');
        String mime = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
        Uri file = DocumentsContract.createDocument(cr, dir, mime == null ? "application/octet-stream" : mime, name);
        if (file == null) throw new IOException("Fayl yaratilmadi");
        try (OutputStream os = cr.openOutputStream(file, "w")) {
            copy(in, os, x);
        } catch (Exception e) {
            try { DocumentsContract.deleteDocument(cr, file); } catch (Exception ignored) {}
            throw e;
        }
        return name;
    }

    /** Papka tanlanmagan: Download/WiFi Yuklash papkasini o'zimiz yaratamiz. */
    private String saveToDefault(List<String> dirs, String name, InputStream in, Xfer x) throws Exception {
        if (Store.needsStorage(this)) throw new IOException("Telefonda ilovani ochib, xotira ruxsatini bering");
        File dir = Store.defaultDir();
        for (String d : dirs) dir = new File(dir, d);
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Papka yaratilmadi: " + dir.getName());
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        File f = new File(dir, name);
        for (int i = 1; ; i++) {
            try { if (f.createNewFile()) break; }
            catch (IOException e) { if (i > 200) throw e; }
            f = new File(dir, base + " (" + i + ")" + ext);
        }
        try (OutputStream os = new FileOutputStream(f)) {
            copy(in, os, x);
        } catch (Exception e) {
            f.delete();
            throw e;
        }
        MediaScannerConnection.scanFile(this, new String[]{f.getPath()}, null, null);   // musiqa/galereyada ko'rinsin
        return f.getName();
    }

    private void copy(InputStream in, OutputStream os, Xfer x) throws IOException {
        byte[] buf = new byte[256 * 1024];
        int shown = -1;
        while (x.done < x.size) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, x.size - x.done));
            if (n < 0) throw new IOException("Uzilib qoldi");
            os.write(buf, 0, n);
            x.done += n;
            if (x.pct() != shown) {
                shown = x.pct();
                notifyText("Qabul qilinmoqda: " + x.name + "  " + shown + "%", false);
            }
        }
    }

    /** Papka ichidan nomi bo'yicha qidirish. */
    private static Uri child(ContentResolver cr, Uri tree, Uri parent, String name, boolean wantDir) {
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent));
        try (Cursor c = cr.query(kids, new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c == null) return null;
            while (c.moveToNext()) {
                if (!name.equalsIgnoreCase(c.getString(1))) continue;
                boolean isDir = Document.MIME_TYPE_DIR.equals(c.getString(2));
                if (wantDir && !isDir) continue;
                return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0));
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** Shu nomli fayl bo'lsa: "rasm (1).jpg", "rasm (2).jpg" ... */
    private static String unique(ContentResolver cr, Uri tree, Uri dir, String name) {
        java.util.HashSet<String> names = new java.util.HashSet<>();
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir));
        try (Cursor c = cr.query(kids, new String[]{Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null) while (c.moveToNext()) names.add(c.getString(0));
        } catch (Exception ignored) {}
        if (!names.contains(name)) return name;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            String n = base + " (" + i + ")" + ext;
            if (!names.contains(n)) return n;
        }
    }

    // Brauzer orqali ham yuborish mumkin bo'lsin (kompyuterda dastur bo'lmasa)
    private static final String PAGE = "<!doctype html><html><head><meta charset=utf-8>"
            + "<meta name=viewport content='width=device-width,initial-scale=1'><title>WiFi Yuklash</title>"
            + "<style>body{font-family:Segoe UI,Arial;background:#eef1f5;margin:0;display:flex;justify-content:center}"
            + ".b{margin:40px 16px;max-width:560px;width:100%}h1{color:#1e88e5;font-size:26px}"
            + "#z{border:3px dashed #1e88e5;border-radius:22px;background:#fff;padding:60px 20px;text-align:center;"
            + "font-size:20px;color:#456;cursor:pointer;box-shadow:6px 6px 14px #cfd5dd,-6px -6px 14px #fff}"
            + "#z.o{background:#e3f0ff}.r{margin:8px 0;padding:10px 14px;background:#fff;border-radius:12px}"
            + "progress{width:100%;height:14px}</style></head><body><div class=b><h1>WiFi Yuklash</h1>"
            + "<div id=z>Fayllarni shu yerga tashlang<br>yoki bosib tanlang</div><input id=f type=file multiple hidden>"
            + "<div id=l></div></div><script>"
            + "var z=document.getElementById('z'),f=document.getElementById('f'),l=document.getElementById('l'),q=[],busy=0;"
            + "z.onclick=function(){f.click()};f.onchange=function(){add(f.files);f.value=''};"
            + "z.ondragover=function(e){e.preventDefault();z.className='o'};z.ondragleave=function(){z.className=''};"
            + "z.ondrop=function(e){e.preventDefault();z.className='';add(e.dataTransfer.files)};"
            + "function add(fs){for(var i=0;i<fs.length;i++)q.push(fs[i]);next()}"
            + "function next(){if(busy||!q.length)return;busy=1;var file=q.shift(),d=document.createElement('div');"
            + "d.className='r';d.innerHTML=file.name+'<progress max=100 value=0></progress>';l.prepend(d);"
            + "var x=new XMLHttpRequest();x.open('PUT','/upload?path='+encodeURIComponent(file.name));"
            + "x.upload.onprogress=function(e){d.lastChild.value=e.loaded*100/e.total};"
            + "x.onload=function(){d.innerHTML=(x.status==200?'✅ ':'❌ ')+file.name;busy=0;next()};"
            + "x.onerror=function(){d.innerHTML='❌ '+file.name;busy=0;next()};x.send(file)}"
            + "</script></body></html>";
}
