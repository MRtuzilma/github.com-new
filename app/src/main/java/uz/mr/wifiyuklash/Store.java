package uz.mr.wifiyuklash;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

/** Sozlamalar va yordamchi funksiyalar. */
public final class Store {
    public static final int HTTP_PORT = 8765;
    public static final int UDP_PORT = 8766;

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

    /** "primary:Download/Kompyuter" -> "Download/Kompyuter" */
    public static String folderName(Context c) {
        Uri u = folder(c);
        if (u == null) return "Tanlanmagan";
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
