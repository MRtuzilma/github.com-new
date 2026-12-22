package uz.mr.wifiyuklash;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.RemoteViews;

/** Bosh ekrandagi oddiy tugma: bir bosishda yoqish / o'chirish. */
public class PowerWidget extends AppWidgetProvider {

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { m.updateAppWidget(ids, view(c)); }

    static void refresh(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, PowerWidget.class));
            if (ids.length > 0) m.updateAppWidget(ids, view(c));
        } catch (Exception ignored) {}
    }

    private static RemoteViews view(Context c) {
        boolean on = UploadService.running;
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.power_widget);
        v.setImageViewResource(R.id.w_btn, on ? R.drawable.w_on : R.drawable.w_off);
        v.setTextViewText(R.id.w_txt, on ? "Yoqiq" : UploadService.watching ? "Kutmoqda" : "O'chiq");
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi;
        if (Store.folder(c) == null) {
            pi = PendingIntent.getActivity(c, 5, new Intent(c, MainActivity.class), fl);
        } else {
            Intent i = new Intent(c, UploadService.class).setAction(UploadService.ACTION_TOGGLE);
            pi = Build.VERSION.SDK_INT >= 26 ? PendingIntent.getForegroundService(c, 6, i, fl) : PendingIntent.getService(c, 6, i, fl);
        }
        v.setOnClickPendingIntent(R.id.w_root, pi);
        return v;
    }
}
