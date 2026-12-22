package uz.mr.wifiyuklash;

import android.content.Context;
import android.content.SharedPreferences;
import android.Manifest;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;

import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Sozlamalar va yordamchi funksiyalar. */
public final class Store {
    public static final int HTTP_PORT = 8765;
    public static final int UDP_PORT = 8766;

    /** Papka tanlanmagan bo'lsa ilova o'zi yaratadigan papka (Download ichida). */
    public static final String DEFAULT = "WiFi Yuklash";

    public static File defaultDir() {
        return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), DEFAULT);
    }

    /** Android 10 va eskilarida standart papkaga yozish uchun xotira ruxsati kerak. */
    public static boolean needsStorage(Context c) {
        return folder(c) == null && Build.VERSION.SDK_INT <= 29
                && c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED;
    }

    private Store() {}

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("wy", Context.MODE_PRIVATE);
    }

    public static Uri folder(Context c) {
        String s = p(c).getString("folder", null);
        return s == null ? null : Uri.parse(s);
    }

    public static void setFolder(Context c, Uri u) {
        p(c).edit().putString("folder", u.toString()).apply();
    }

    // ---- Avtomatik yoqilish ----
    public static boolean auto(Context c) { return p(c).getBoolean("auto", true); }
    public static void setAuto(Context c, boolean v) { p(c).edit().putBoolean("auto", v).apply(); }

    /** Avtomatik yoqilish haqiqatan ishlay oladimi (yoqilgan + ruxsat bor)? */
    public static boolean autoReady(Context c) { return auto(c) && canReadSsid(c); }

    /** Android Wi-Fi nomini faqat "joylashuv" ruxsati bilan beradi; fonda esa "har doim" ruxsati kerak. */
    public static boolean canReadSsid(Context c) {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return false;
        return Build.VERSION.SDK_INT < 29
                || c.checkSelfPermission("android.permission.ACCESS_BACKGROUND_LOCATION") == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean locationOn(Context c) {
        if (Build.VERSION.SDK_INT < 28) return true;
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        return lm == null || lm.isLocationEnabled();
    }

    /** Hozir ulangan Wi-Fi nomi (bilib bo'lmasa null). */
    @SuppressWarnings("deprecation")
    public static String ssid(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo wi = wm.getConnectionInfo();
            if (wi == null || wi.getNetworkId() == -1 && wi.getIpAddress() == 0) return null;
            String s = wi.getSSID();
            if (s == null || s.isEmpty() || s.contains("unknown ssid") || s.equals("0x")) return null;
            if (s.length() > 1 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
            return s;
        } catch (Exception e) { return null; }
    }

    public static Set<String> known(Context c) {
        return new HashSet<>(p(c).getStringSet("known", new HashSet<>()));
    }
    public static void remember(Context c, String ssid) {
        Set<String> k = known(c);
        if (k.add(ssid)) p(c).edit().putStringSet("known", k).apply();
    }
    public static void forget(Context c, String ssid) {
        Set<String> k = known(c);
        if (k.remove(ssid)) p(c).edit().putStringSet("known", k).apply();
    }

    /** Foydalanuvchi shu Wi-Fi'da o'zi o'chirgan bo'lsa, qayta ulanmaguncha o'zi yoqilmaydi. */
    public static String manualOff(Context c) { return p(c).getString("manualOff", null); }
    public static void setManualOff(Context c, String ssid) { p(c).edit().putString("manualOff", ssid).apply(); }

    /** Xizmat tizim tomonidan qayta tiklansa, server yoqiq edimi? */
    public static boolean wasOn(Context c) { return p(c).getBoolean("wasOn", false); }
    public static void setWasOn(Context c, boolean v) { p(c).edit().putBoolean("wasOn", v).apply(); }

    // ---- Saralash ----
    public static boolean sort(Context c) { return p(c).getBoolean("sort", true); }
    public static void setSort(Context c, boolean v) { p(c).edit().putBoolean("sort", v).apply(); }

    /** "Qoshiq.MP3" -> "mp3", kengaytmasi yo'q bo'lsa "boshqa" */
    public static String sortFolder(String name) {
        int dot = name.lastIndexOf('.');
        String e = dot > 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        if (!e.matches("[a-z0-9]{1,10}")) return "boshqa";
        return e.equals("jpeg") ? "jpg" : e;
    }

    /** "primary:Download/Kompyuter" -> "Download/Kompyuter" */
    public static String folderName(Context c) {
        Uri u = folder(c);
        if (u == null) return "Download/" + DEFAULT;
        try {
            String id = DocumentsContract.getTreeDocumentId(u);
            int i = id.indexOf(':');
            String rest = i >= 0 ? id.substring(i + 1) : id;
            String vol = i >= 0 ? id.substring(0, i) : "";
            if (rest.isEmpty()) rest = "Ichki xotira";
            if (!vol.equals("primary") && !vol.isEmpty()) rest = "SD karta/" + rest;
            return rest;
        } catch (Exception e) {
            return u.getLastPathSegment();
        }
    }

    /** Telefonning Wi-Fi (yoki hotspot) tarmog'idagi IP manzili. */
    public static String ip() {
        String best = null;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName().toLowerCase();
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    String s = a.getHostAddress();
                    if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan")) return s;
                    if (best == null && a.isSiteLocalAddress() && !name.startsWith("rmnet")) best = s;
                }
            }
        } catch (Exception ignored) {}
        return best;
    }
}
