package site.leolee.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.View;
import android.widget.Toast;

/** 底部中间的一句话提示，黑色小胶囊。新的一句直接顶掉旧的，连按不会排队 */
final class Hud extends View {
    private static Hud now;
    private static Keys on;
    private static final Runnable gone = () -> {
        Hud h = now;
        if (h == null) return;
        now = null;
        Keys k = on;
        h.animate().alpha(0).translationY(16).setDuration(180).withEndAction(() -> Overlay.remove(k, h));
    };

    private final TextPaint text = UI.text(30, 0xFFFFFFFF, true);
    private final Paint p = UI.paint();
    private final String words;
    private final int icon;
    private static final int H = 84;

    private Hud(Context c, int icon, String s) { super(c); this.icon = icon; words = s; }

    static void say(Context c, int icon, String s) { say(c, icon, s, 2400); }

    static void say(Context c, int icon, String s, long ms) {
        Keys k = Keys.live;
        UI.init(c);
        if (k == null) { Toast.makeText(c.getApplicationContext(), s, Toast.LENGTH_SHORT).show(); return; }
        UI.main.removeCallbacks(gone);
        Hud old = now, h = new Hud(k, icon, s);
        int w = (int) (h.text.measureText(s) + 76 + 44) + 24;
        if (!Overlay.add(k, h, w, H + 24, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 56)) return;
        if (old != null) Overlay.remove(on, old);
        else { h.setAlpha(0); h.setTranslationY(16); h.animate().alpha(1).translationY(0).setDuration(200).setInterpolator(UI.EASE); }
        now = h;
        on = k;
        UI.main.postDelayed(gone, ms);
    }

    @Override
    protected void onDraw(Canvas c) {
        p.setColor(0xF0141318);
        c.drawRoundRect(12, 4, getWidth() - 12, 4 + H, H / 2f, H / 2f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setColor(0x2EFFFFFF);
        c.drawRoundRect(13, 5, getWidth() - 13, 3 + H, H / 2f, H / 2f, p);
        p.setStyle(Paint.Style.FILL);
        UI.icon(c, getContext(), icon, 12 + 48, 4 + H / 2f, 36, p, 0xFFFFFFFF);
        c.drawText(words, 12 + 76, 4 + H / 2f + 11, text);
    }
}
