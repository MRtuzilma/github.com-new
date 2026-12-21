package uz.mr.wifiyuklash;

import android.app.Activity;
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
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int PICK = 11;
    private static final int BG = 0xFFE9EDF2;
    private static final int GREEN = 0xFF2BB673;
    private static final int GREY = 0xFF7A8594;

    private TextView power, powerLabel, addr, folder, stats, hint;
    private FrameLayout powerBox;
    private boolean startAfterPick = false;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); h.postDelayed(this, 700); }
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
        col.setPadding(dp(22), dp(28), dp(22), dp(28));
        sv.addView(col);

        TextView title = text("WiFi Yuklash", 28, 0xFF1E88E5, true);
        col.addView(title);
        TextView sub = text("Kompyuterdan telefonga fayl qabul qilish", 15, GREY, false);
        sub.setPadding(0, dp(4), 0, dp(26));
        col.addView(sub);

        // --- Katta YOQISH / O'CHIRISH tugmasi ---
        powerBox = new FrameLayout(this);
        int size = dp(210);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(size, size);
        powerBox.setLayoutParams(plp);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);
        power = text("⏻", 64, GREY, true);
        powerLabel = text("O'CHIQ", 20, GREY, true);
        inner.addView(power);
        inner.addView(powerLabel);
        powerBox.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        powerBox.setClickable(true);
        powerBox.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) v.setBackground(neu(true, true, 999));
            else if (e.getAction() == MotionEvent.ACTION_CANCEL) refresh();
            return false;
        });
        powerBox.setOnClickListener(v -> toggle());
        col.addView(powerBox);

        hint = text("", 14, GREY, false);
        hint.setPadding(0, dp(14), 0, dp(20));
        col.addView(hint);

        // --- Ma'lumot kartasi ---
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        card.setBackground(neu(false, false, 22));
        col.addView(card, new LinearLayout.LayoutParams(-1, -2));

        card.addView(label("Telefon manzili"));
        addr = text("—", 20, 0xFF263238, true);
        addr.setGravity(Gravity.START);
        card.addView(addr);
        card.addView(space(14));
        card.addView(label("Fayllar tushadigan papka"));
        folder = text("—", 18, 0xFF263238, true);
        folder.setGravity(Gravity.START);
        card.addView(folder);
        card.addView(space(14));
        stats = text("", 14, GREY, false);
        stats.setGravity(Gravity.START);
        card.addView(stats);

        col.addView(space(22));
        TextView pick = text("📁  Papkani tanlash", 18, 0xFF1E88E5, true);
        pick.setPadding(dp(16), dp(16), dp(16), dp(16));
        pick.setBackground(neu(false, false, 18));
        pick.setClickable(true);
        pick.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) v.setBackground(neu(true, false, 18));
            else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL)
                v.setBackground(neu(false, false, 18));
            return false;
        });
        pick.setOnClickListener(v -> { startAfterPick = false; pickFolder(); });
        col.addView(pick, new LinearLayout.LayoutParams(-1, -2));

        col.addView(space(22));
        TextView help = text("Tezkor yoqish: ekran tepasidan pastga suring → ✏️ (tahrirlash) → «WiFi Yuklash» plitkasini "
                + "panelga qo'shing. Keyin bitta bosishda yoqiladi/o'chadi.\n\n"
                + "Telefon va kompyuter bitta Wi‑Fi tarmog'ida bo'lishi kerak. Kompyuterda «WiFi Yuklash» dasturini "
                + "oching — telefon o'zi topiladi.", 13, GREY, false);
        help.setGravity(Gravity.START);
        col.addView(help);

        setContentView(sv);
        if (Store.folder(this) == null) hint.setText("Avval fayllar tushadigan papkani tanlang");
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

    private void toggle() {
        if (UploadService.running) {
            UploadService.stop(this);
        } else {
            if (Store.folder(this) == null) {
                startAfterPick = true;
                Toast.makeText(this, "Fayllar tushadigan papkani tanlang", Toast.LENGTH_SHORT).show();
                pickFolder();
                return;
            }
            UploadService.start(this);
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
        if (req != PICK || res != RESULT_OK || data == null || data.getData() == null) { startAfterPick = false; return; }
        Uri u = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(u,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception ignored) {}
        Store.setFolder(this, u);
        if (startAfterPick && !UploadService.running) UploadService.start(this);
        startAfterPick = false;
        refresh();
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    private void refresh() {
        boolean on = UploadService.running;
        powerBox.setBackground(neu(on, on, 999));
        power.setTextColor(on ? GREEN : GREY);
        powerLabel.setTextColor(on ? GREEN : GREY);
        powerLabel.setText(on ? "YOQIQ" : "O'CHIQ");
        String ip = Store.ip();
        addr.setText(ip == null ? "Wi‑Fi ulanmagan" : ip + ":" + Store.HTTP_PORT);
        folder.setText(Store.folderName(this));
        if (Store.folder(this) == null) hint.setText("Avval fayllar tushadigan papkani tanlang");
        else hint.setText(on ? "Kompyuterdan fayl kutilmoqda…  (o'chirish uchun bosing)" : "Yoqish uchun bosing");
        StringBuilder s = new StringBuilder();
        if (UploadService.current != null) s.append("⬇ Qabul qilinmoqda: ").append(UploadService.current)
                .append("  ").append(UploadService.currentPct).append("%\n");
        if (UploadService.received > 0) s.append("Qabul qilindi: ").append(UploadService.received).append(" ta fayl\nOxirgisi: ")
                .append(UploadService.lastFile);
        stats.setText(s.length() == 0 ? (on ? "Hozircha fayl kelmadi" : "") : s.toString());
        stats.setVisibility(stats.getText().length() == 0 ? View.GONE : View.VISIBLE);
    }
}
