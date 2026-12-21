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
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.service.quicksettings.TileService;
import android.webkit.MimeTypeMap;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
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
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Fonda ishlaydigan qabul qiluvchi: HTTP server (fayllar) + UDP (kompyuter telefonni topishi uchun). */
public class UploadService extends Service {
    public static final String ACTION_STOP = "uz.mr.wifiyuklash.STOP";
    private static final String CH = "wy_kanal";
    private static final int NID = 7;

    // Ekranda ko'rsatish uchun holat
    public static volatile boolean running = false;
    public static volatile int received = 0;
    public static volatile String lastFile = null;
    public static volatile String current = null;   // hozir qabul qilinayotgan fayl
    public static volatile int currentPct = 0;

    private ServerSocket server;
    private DatagramSocket udp;
    private ExecutorService pool;
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifiLock;
    private WifiManager.MulticastLock mlock;
    private long lastNotif = 0;

    public static void start(Context c) {
        Intent i = new Intent(c, UploadService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, UploadService.class));
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        goForeground("Yoqilgan — kompyuterdan fayl kutilmoqda");
        if (!running) begin();
        return START_STICKY;
    }

    private void goForeground(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
            NotificationChannel ch = new NotificationChannel(CH, "WiFi Yuklash", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Notification n = build(text);
        if (Build.VERSION.SDK_INT >= 29) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NID, n);
    }

    private Notification build(String text) {
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), fl);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, UploadService.class).setAction(ACTION_STOP), fl);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        String ip = Store.ip();
        return b.setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("WiFi Yuklash" + (ip != null ? "  •  " + ip : ""))
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "O'CHIRISH", stop).build())
                .build();
    }

    private void notifyText(String text, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotif < 700) return;
        lastNotif = now;
        try {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NID, build(text));
        } catch (Exception ignored) {}
    }

    private void begin() {
        running = true;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wy:server");
        wake.acquire();
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "wy:wifi");
        wifiLock.acquire();
        mlock = wm.createMulticastLock("wy:udp");
        mlock.setReferenceCounted(false);
        mlock.acquire();
        pool = Executors.newCachedThreadPool();
        pool.execute(this::httpLoop);
        pool.execute(this::udpLoop);
        refreshTile();
    }

    @Override
    public void onDestroy() {
        running = false;
        current = null;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        try { if (udp != null) udp.close(); } catch (Exception ignored) {}
        if (pool != null) pool.shutdownNow();
        try { if (wake != null && wake.isHeld()) wake.release(); } catch (Exception ignored) {}
        try { if (wifiLock != null && wifiLock.isHeld()) wifiLock.release(); } catch (Exception ignored) {}
        try { if (mlock != null && mlock.isHeld()) mlock.release(); } catch (Exception ignored) {}
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true);
        refreshTile();
        super.onDestroy();
    }

    private void refreshTile() {
        try { TileService.requestListeningState(this, new android.content.ComponentName(this, ToggleTile.class)); }
        catch (Exception ignored) {}
    }

    // ---------------- UDP: kompyuter "kim bor?" deb so'raydi ----------------
    private void udpLoop() {
        try {
            udp = new DatagramSocket(null);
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
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(Store.HTTP_PORT));
            while (running) {
                Socket s = server.accept();
                pool.execute(() -> handle(s));
            }
        } catch (Exception e) {
            if (running) notifyText("Xato: port band (" + e.getMessage() + ")", true);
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
                try {
                    String saved = save(rel, len, in);
                    send(out, 200, "text/plain; charset=utf-8", "OK " + saved);
                } catch (Exception e) {
                    notifyText("Xato: " + e.getMessage(), true);
                    send(out, 500, "text/plain; charset=utf-8", "XATO: " + e.getMessage());
                }
                return;
            }
            send(out, 404, "text/plain", "topilmadi");
        } catch (Exception e) {
            current = null;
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
        Uri tree = Store.folder(this);
        if (tree == null) throw new IOException("Papka tanlanmagan");
        ContentResolver cr = getContentResolver();
        Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));

        String[] segs = rel.replace('\\', '/').split("/");
        StringBuilder shown = new StringBuilder();
        for (int i = 0; i < segs.length - 1; i++) {
            String d = clean(segs[i]);
            if (d.isEmpty()) continue;
            Uri found = child(cr, tree, dir, d, true);
            if (found == null) found = DocumentsContract.createDocument(cr, dir, Document.MIME_TYPE_DIR, d);
            if (found == null) throw new IOException("Papka yaratilmadi: " + d);
            dir = found;
            shown.append(d).append('/');
        }
        String name = clean(segs[segs.length - 1]);
        if (name.isEmpty()) name = "fayl";
        name = unique(cr, tree, dir, name);
        String ext = MimeTypeMap.getFileExtensionFromUrl(Uri.encode(name));
        int dot = name.lastIndexOf('.');
        if ((ext == null || ext.isEmpty()) && dot > 0) ext = name.substring(dot + 1);
        String mime = ext == null ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(Locale.ROOT));
        if (mime == null) mime = "application/octet-stream";

        Uri file = DocumentsContract.createDocument(cr, dir, mime, name);
        if (file == null) throw new IOException("Fayl yaratilmadi");
        current = name;
        currentPct = 0;
        long done = 0;
        boolean ok = false;
        try (OutputStream os = cr.openOutputStream(file, "w")) {
            byte[] buf = new byte[256 * 1024];
            while (done < len) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, len - done));
                if (r < 0) throw new IOException("Uzilib qoldi");
                os.write(buf, 0, r);
                done += r;
                int pct = len == 0 ? 100 : (int) (done * 100 / len);
                if (pct != currentPct) {
                    currentPct = pct;
                    notifyText("Qabul qilinmoqda: " + name + "  " + pct + "%", false);
                }
            }
            ok = true;
        } finally {
            current = null;
            if (!ok) { try { DocumentsContract.deleteDocument(cr, file); } catch (Exception ignored) {} }
        }
        received++;
        lastFile = shown + name;
        notifyText("Qabul qilindi: " + name + "  (jami " + received + " ta)", true);
        return shown + name;
    }

    /** Papka ichidan nomi bo'yicha qidirish. */
    private static Uri child(ContentResolver cr, Uri tree, Uri parent, String name, boolean wantDir) {
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent));
        try (Cursor c = cr.query(kids, new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c == null) return null;
            while (c.moveToNext()) {
                if (!name.equals(c.getString(1))) continue;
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
