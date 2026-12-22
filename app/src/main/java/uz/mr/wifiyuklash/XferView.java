package uz.mr.wifiyuklash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Qabul qilinayotgan va qabul qilingan fayllar: har biri alohida qator, foizi bilan. */
public class XferView extends View {
    private final float d = getResources().getDisplayMetrics().density;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint t = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private List<UploadService.Xfer> items = new ArrayList<>();

    public XferView(Context c) { super(c); }

    void show(List<UploadService.Xfer> l) {
        boolean size = l.size() != items.size();
        items = l;
        if (size) requestLayout();
        invalidate();
    }

    private float row() { return 38 * d; }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Math.round(items.size() * row()));
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = row();
        for (int i = 0; i < items.size(); i++) {
            UploadService.Xfer x = items.get(i);
            float y = i * h, mid = y + h / 2;
            boolean act = x.state == UploadService.Xfer.ACTIVE, ok = x.state == UploadService.Xfer.OK;
            if (act) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xFFD9E6F5);
                c.drawRoundRect(0, y + 2 * d, w, y + h - 2 * d, 8 * d, 8 * d, p);
                c.save();
                c.clipRect(0, y, w * x.pct() / 100f, y + h);
                p.setColor(0xFFA9D2F8);
                c.drawRoundRect(0, y + 2 * d, w, y + h - 2 * d, 8 * d, 8 * d, p);
                c.restore();
            }
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setTextSize(sp(13));
            t.setTextAlign(Paint.Align.RIGHT);
            t.setColor(ok ? 0xFF1FA867 : act ? 0xFF1E78C8 : 0xFFD93A36);
            float base = mid - (t.ascent() + t.descent()) / 2;
            if (ok) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.4f * d); p.setStrokeCap(Paint.Cap.ROUND); p.setColor(0xFF1FA867);
                float cx = w - 13 * d;
                c.drawLine(cx - 6 * d, mid, cx - 2 * d, mid + 4 * d, p);
                c.drawLine(cx - 2 * d, mid + 4 * d, cx + 6 * d, mid - 5 * d, p);
            } else c.drawText(act ? x.pct() + "%" : "uzildi", w - 7 * d, base, t);
            t.setTypeface(Typeface.DEFAULT);
            t.setTextSize(sp(12));
            t.setColor(0xFF7A8594);
            String sz = human(x.size);
            float right = w - 56 * d;
            c.drawText(sz, right, base, t);
            float room = right - t.measureText("0000 MB") - 14 * d;
            t.setTextAlign(Paint.Align.LEFT);
            t.setTextSize(sp(14));
            t.setColor(ok ? 0xFF4A5563 : 0xFF263238);
            c.drawText(TextUtils.ellipsize(x.name, t, room, TextUtils.TruncateAt.MIDDLE).toString(), 7 * d, base, t);
        }
    }

    private float sp(float v) { return v * getResources().getDisplayMetrics().scaledDensity; }

    static String human(long b) {
        if (b < 1024) return b + " B";
        if (b < 1048576) return b / 1024 + " KB";
        if (b < 1073741824L) return String.format(Locale.US, b < 10485760 ? "%.1f MB" : "%.0f MB", b / 1048576.0);
        return String.format(Locale.US, "%.2f GB", b / 1073741824.0);
    }
}
