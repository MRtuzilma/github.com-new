package uz.mr.wifiyuklash;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Telefon qayta yonganda yoki ilova yangilanganda kutish rejimini tiklaydi. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
        Store.setWasOn(c, false);
        try { UploadService.sync(c); } catch (Exception ignored) {}
        PowerWidget.refresh(c);
    }
}
