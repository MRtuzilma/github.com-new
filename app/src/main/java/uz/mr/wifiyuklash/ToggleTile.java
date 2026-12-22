package uz.mr.wifiyuklash;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Bildirishnomalar panelidagi tezkor plitka: bir bosishda yoqish / o'chirish. */
public class ToggleTile extends TileService {

    @Override public void onStartListening() { update(); }

    @Override
    public void onClick() {
        if (UploadService.running) {
            UploadService.stop(this);
        } else if (Store.folder(this) == null) {
            openApp();
            return;
        } else {
            try { UploadService.start(this); }
            catch (Exception e) { openApp(); return; }
        }
        getQsTile().setState(UploadService.running ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
        getQsTile().updateTile();
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this::update, 600);
    }

    private void openApp() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE));
        } else {
            startActivityAndCollapse(i);
        }
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = UploadService.running;
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel("WiFi Yuklash");
        if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(on ? "Yoqiq" : UploadService.watching ? "Kutmoqda" : "O'chiq");
        t.updateTile();
    }
}
