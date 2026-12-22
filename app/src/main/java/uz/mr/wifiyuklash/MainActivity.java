package uz.mr.wifiyuklash;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int PICK = 11;
    private static final int BG = 0xFFE9EDF2;
    private static final int GREEN = 0xFF2BB673;
    private static final int GREY = 0xFF7A8594;

    private static final int PERM_FINE = 21, PERM_BG = 22, PERM_STORE = 23;
    private static final int SHORT = 6;
    private LinearLayout xferCard;
    private TextView xferHead, xferMore;
    private XferView xfers;
    private boolean showAll = false;
    private Boolean drawnOn = null;
    private ImageView power;
    private Switch swAuto, swSort;
    private TextView autoInfo, sortInfo, powerLabel, addr, folder, hint;
    private FrameLayout powerBox;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); h.postDelayed(this, UploadService.busy() ? 250 : 700); }
    };

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(20), dp(22), dp(20), dp(24));
        sv.addView(col);

        TextView title = text("WiFi Yuklash", 28, 0xFF1E88E5, true);
        col.addView(title);
        TextView sub = text("Kompyuterdan telefonga fayl qabul qilish", 15, GREY, false);
        sub.setPadding(0, dp(2), 0, dp(18));
        col.addView(sub);

        // --- Katta YOQISH / O'CHIRISH tugmasi ---
        powerBox = new FrameLayout(this);
        int size = dp(164);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(size, size);
        powerBox.setLayoutParams(plp);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);
        power = new ImageView(this);
        power.setImageResource(R.drawable.ic_power);
        power.setLayoutParams(new LinearLayout.LayoutParams(dp(58), dp(58)));
        powerLabel = text("O'CHIQ", 17, GREY, true);
        powerLabel.setPadding(0, dp(6), 0, 0);
        inner.addView(power);
        inner.addView(powerLabel);
        powerBox.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        powerBox.setClickable(true);
        powerBox.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) v.setBackground(neu(true, true, 999));
            else if (e.getAction() == MotionEvent.ACTION_CANCEL) { drawnOn = null; refresh(); }
            return false;
        });
        powerBox.setOnClickListener(v -> toggle());
        col.addView(powerBox);

        hint = text("", 14, GREY, false);
        hint.setPadding(0, dp(10), 0, dp(16));
        col.addView(hint);

        // --- Fayllar ro'yxati ---
        xferCard = new LinearLayout(this);
        xferCard.setOrientation(LinearLayout.VERTICAL);
        xferCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        xferCard.setBackground(neu(false, false, 22));
        LinearLayout head = new LinearLayout(this);
        xferHead = text("", 15, 0xFF263238, true);
        xferHead.setGravity(Gravity.START);
        head.addView(xferHead, new LinearLayout.LayoutParams(0, -2, 1));
        TextView clr = text("Tozalash", 14, 0xFF1E88E5, true);
        clr.setPadding(dp(10), dp(4), dp(6), dp(4));
        clr.setOnClickListener(v -> { UploadService.clearLog(); refresh(); });
        head.addView(clr);
        head.setPadding(dp(6), 0, 0, dp(6));
        xferCard.addView(head, new LinearLayout.LayoutParams(-1, -2));
        xfers = new XferView(this);
        xferCard.addView(xfers, new LinearLayout.LayoutParams(-1, -2));
        xferMore = text("", 14, 0xFF1E88E5, true);
        xferMore.setPadding(0, dp(8), 0, dp(4));
        xferMore.setOnClickListener(v -> { showAll = !showAll; refresh(); });
        xferCard.addView(xferMore, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(-1, -2);
        xlp.bottomMargin = dp(16);
        col.addView(xferCard, xlp);

        // --- Ma'lumot kartasi ---
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        card.setBackground(neu(false, false, 22));
        col.addView(card, new LinearLayout.LayoutParams(-1, -2));

        card.addView(label("Kompyuter brauzerida shu manzilni oching"));
        addr = text("—", 20, 0xFF263238, true);
        addr.setGravity(Gravity.START);
        card.addView(addr);
        card.addView(space(14));
        card.addView(label("Fayllar tushadigan papka"));
        folder = text("—", 18, 0xFF263238, true);
        folder.setGravity(Gravity.START);
        card.addView(folder);
        // --- Sozlamalar kartasi ---
        col.addView(space(16));
        LinearLayout set = new LinearLayout(this);
        set.setOrientation(LinearLayout.VERTICAL);
        set.setPadding(dp(20), dp(14), dp(20), dp(16));
        set.setBackground(neu(false, false, 22));
        col.addView(set, new LinearLayout.LayoutParams(-1, -2));

        swAuto = sw("Tanish Wi‑Fi'da o'zi yoqilsin", Store.auto(this));
        set.addView(swAuto, new LinearLayout.LayoutParams(-1, -2));
        autoInfo = label("");
        autoInfo.setPadding(0, dp(2), 0, dp(12));
        autoInfo.setOnClickListener(v -> autoInfoClick());
        set.addView(autoInfo, new LinearLayout.LayoutParams(-1, -2));
        swAuto.setOnCheckedChangeListener((v, on) -> {
            Store.setAuto(this, on);
            if (on && !Store.canReadSsid(this)) askAuto(); else UploadService.sync(this);
            h.postDelayed(this::refresh, 300);
        });

        swSort = sw("Fayllarni turiga qarab saralash", Store.sort(this));
        set.addView(swSort, new LinearLayout.LayoutParams(-1, -2));
        sortInfo = label("apk → «apk» papkaga, mp3 → «mp3» papkaga, mp4 → «mp4» papkaga va hokazo");
        sortInfo.setPadding(0, dp(2), 0, 0);
        set.addView(sortInfo);
        swSort.setOnCheckedChangeListener((v, on) -> Store.setSort(this, on));

        col.addView(space(16));
        TextView pick = text("Papkani tanlash", 17, 0xFF1E88E5, true);
        button(pick, this::pickFolder);
        col.addView(pick, new LinearLayout.LayoutParams(-1, -2));

        if (Build.VERSION.SDK_INT >= 26 && getSystemService(AppWidgetManager.class).isRequestPinAppWidgetSupported()) {
            col.addView(space(12));
            TextView wid = text("Vidjetni bosh ekranga qo'yish", 17, 0xFF1E88E5, true);
            button(wid, () -> getSystemService(AppWidgetManager.class)
                    .requestPinAppWidget(new ComponentName(this, PowerWidget.class), null, null));
            col.addView(wid, new LinearLayout.LayoutParams(-1, -2));
        }

        col.addView(space(18));
        TextView help = text("Telefon va kompyuter bitta Wi‑Fi'da bo'lishi kerak. Kompyuterda Chrome yoki Edge'ni ochib, "
                + "yuqoridagi manzilni yozing va fayllarni sahifaga tashlang.", 13, GREY, false);
        help.setGravity(Gravity.START);
        col.addView(help);

        setContentView(sv);
    }

    private Switch sw(String t, boolean on) {
        Switch w = new Switch(this);
        w.setText(t);
        w.setTextSize(16);
        w.setTextColor(0xFF263238);
        w.setTypeface(Typeface.DEFAULT_BOLD);
        w.setChecked(on);
        w.setMinHeight(dp(40));
        return w;
    }

    private void button(TextView t, Runnable act) {
        t.setPadding(dp(14), dp(14), dp(14), dp(14));
        t.setBackground(neu(false, false, 18));
        t.setClickable(true);
        t.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) v.setBackground(neu(true, false, 18));
            else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL)
                v.setBackground(neu(false, false, 18));
            return false;
        });
        t.setOnClickListener(v -> act.run());
    }

    // ---------------- Avtomatik yoqilish: ruxsatlar ----------------
    private void askAuto() {
        if (checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) {
            new AlertDialog.Builder(this).setTitle("Joylashuv ruxsati kerak")
                    .setMessage("Ilova qaysi Wi‑Fi'ga ulanganini bilishi uchun Android «Joylashuv» ruxsatini talab qiladi. "
                            + "Joylashuvingiz saqlanmaydi va hech qayerga yuborilmaydi.\n\nKeyingi oynada «Aniq» (Точное) joylashuvni qoldirib, ruxsat bering.")
                    .setPositiveButton("Davom etish", (d, w) -> {
                        getPreferences(MODE_PRIVATE).edit().putBoolean("reqFine", true).apply();
                        requestPermissions(new String[]{
                            "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"}, PERM_FINE);
                    })
                    .setNegativeButton("Keyinroq", null).show();
        } else if (!Store.canReadSsid(this)) {
            new AlertDialog.Builder(this).setTitle("Yana bitta qadam")
                    .setMessage("Ilova yopiq turganda ham o'zi yoqilishi uchun keyingi oynada «Har doim ruxsat berish» "
                            + "(Разрешить в любом режиме) ni tanlang va orqaga qayting.")
                    .setPositiveButton("Davom etish", (d, w) -> requestPermissions(new String[]{
                            "android.permission.ACCESS_BACKGROUND_LOCATION"}, PERM_BG))
                    .setNegativeButton("Keyinroq", null).show();
        } else {
            UploadService.sync(this);
            askBattery();
        }
    }

    /** Telefon fondagi ilovani o'ldirib qo'ymasligi uchun. */
    private void askBattery() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm.isIgnoringBatteryOptimizations(getPackageName())) return;
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) {}
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (code == PERM_STORE) {
            if (!Store.needsStorage(this)) turnOn();
        } else if (code == PERM_FINE) {
            if (checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == PackageManager.PERMISSION_GRANTED) askAuto();
        } else if (code == PERM_BG && Store.canReadSsid(this)) {
            if (UploadService.running) UploadService.start(this);
            askAuto();
        }
        refresh();
    }

    private void autoInfoClick() {
        if (!Store.auto(this)) return;
        if (!Store.canReadSsid(this)) {
            // Ruxsat ikki marta rad etilgan bo'lsa tizim oynasi chiqmaydi — sozlamalarni ochamiz
            if (denied()) startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            else askAuto();
            return;
        }
        if (!Store.locationOn(this)) { startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); return; }
        String[] names = Store.known(this).toArray(new String[0]);
        if (names.length == 0) return;
        new AlertDialog.Builder(this).setTitle("Unutish uchun Wi‑Fi'ni tanlang")
                .setItems(names, (d, i) -> { Store.forget(this, names[i]); refresh(); })
                .setNegativeButton("Yopish", null).show();
    }

    private boolean denied() {
        return getPreferences(MODE_PRIVATE).getBoolean("reqFine", false)
                && checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED
                && !shouldShowRequestPermissionRationale("android.permission.ACCESS_FINE_LOCATION");
    }

    private View space(int h) { View v = new View(this); v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(h))); return v; }

    private TextView label(String s) {
        TextView t = text(s, 13, GREY, false);
        t.setGravity(Gravity.START);
        return t;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    /** Bo'rtma (neumorphic) yoki botiq fon. */
    private Drawable neu(boolean pressed, boolean on, int radiusDp) {
        float r = dp(radiusDp);
        int off = dp(5);
        GradientDrawable light = new GradientDrawable();
        light.setCornerRadius(r);
        light.setColor(pressed ? 0xFFC9D0DA : Color.WHITE);
        GradientDrawable dark = new GradientDrawable();
        dark.setCornerRadius(r);
        dark.setColor(pressed ? Color.WHITE : 0xFFC3CAD4);
        GradientDrawable face = new GradientDrawable();
        face.setCornerRadius(r);
        if (on) face.setColors(new int[]{0xFFDFF7EA, 0xFFCDEFDD});
        else face.setColor(pressed ? 0xFFE1E6EC : BG);
        face.setOrientation(GradientDrawable.Orientation.TL_BR);
        if (on) face.setStroke(dp(3), GREEN);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{light, dark, face});
        ld.setLayerInset(0, 0, 0, off, off);
        ld.setLayerInset(1, off, off, 0, 0);
        ld.setLayerInset(2, off / 2, off / 2, off / 2, off / 2);
        return ld;
    }

    private void turnOn() {
        if (Store.needsStorage(this)) {
            requestPermissions(new String[]{"android.permission.WRITE_EXTERNAL_STORAGE"}, PERM_STORE);
            return;
        }
        UploadService.start(this);
        // Birinchi yoqishda avtomatik rejim uchun ruxsat so'raymiz (bir marta)
        if (Store.auto(this) && !Store.canReadSsid(this) && !getPreferences(MODE_PRIVATE).getBoolean("asked", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply();
            askAuto();
        }
    }

    private void toggle() {
        if (UploadService.running) {
            UploadService.stop(this);
        } else {
            turnOn();
        }
        h.postDelayed(this::refresh, 300);
    }

    private void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try { startActivityForResult(i, PICK); }
        catch (Exception e) { Toast.makeText(this, "Papka tanlash oynasi ochilmadi", Toast.LENGTH_LONG).show(); }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri u = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(u,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception ignored) {}
        Store.setFolder(this, u);
        PowerWidget.refresh(this);
        UploadService.sync(this);
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        h.post(tick);
        if (!UploadService.running && !UploadService.watching) UploadService.sync(this);
    }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    private void refresh() {
        boolean on = UploadService.running;
        if (drawnOn == null || drawnOn != on) { powerBox.setBackground(neu(on, on, 999)); drawnOn = on; }
        power.setColorFilter(on ? GREEN : GREY);
        powerLabel.setTextColor(on ? GREEN : GREY);
        powerLabel.setText(on ? "YOQIQ" : UploadService.watching ? "KUTMOQDA" : "O'CHIQ");
        String ip = Store.ip();
        addr.setText(ip == null ? "Wi‑Fi ulanmagan" : "http://" + ip + ":" + Store.HTTP_PORT);
        folder.setText(Store.folderName(this));
        hint.setText(on ? "Kompyuterdan fayl kutilmoqda…  (o'chirish uchun bosing)" : UploadService.watching ? "Tanish Wi‑Fi'da o'zi yoqiladi.  Hozir yoqish uchun bosing" : "Yoqish uchun bosing");
        refreshAuto();
        java.util.List<UploadService.Xfer> all = UploadService.transfers();
        xferCard.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        if (!all.isEmpty()) {
            int ok = 0;
            for (UploadService.Xfer x : all) if (x.state == UploadService.Xfer.OK) ok++;
            boolean busy = UploadService.busy();
            xferHead.setText("Qabul qilindi: " + ok + " ta" + (busy && UploadService.waiting > 0 ? "  •  navbatda " + UploadService.waiting + " ta" : ""));
            xferMore.setVisibility(all.size() > SHORT ? View.VISIBLE : View.GONE);
            xferMore.setText(showAll ? "Qisqartirish" : "Hammasini ko'rsatish (" + all.size() + ")");
            xfers.show(showAll || all.size() <= SHORT ? all : all.subList(0, SHORT));
        }
    }

    private void refreshAuto() {
        String t; int c = GREY;
        if (!Store.auto(this)) t = "O'chirilgan";
        else if (!Store.canReadSsid(this)) { t = "Ruxsat kerak — shu yerni bosing"; c = 0xFFD9822B; }
        else if (!Store.locationOn(this)) { t = "Telefonda «Joylashuv» (GPS) o'chiq — yoqish uchun bosing"; c = 0xFFD9822B; }
        else {
            java.util.Set<String> k = Store.known(this);
            t = k.isEmpty() ? "Wi‑Fi'ga ulanib bir marta yoqing — shu Wi‑Fi eslab qolinadi"
                    : "Eslab qolingan: " + android.text.TextUtils.join(", ", new java.util.TreeSet<>(k));
        }
        autoInfo.setText(t);
        autoInfo.setTextColor(c);
    }
}
