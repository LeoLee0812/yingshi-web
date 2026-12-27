package site.leolee.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextPaint;
import android.view.View;
import java.util.Calendar;

/** 左上角：大大的时间，下面一行日期、城市和天气。一分钟才画一次 */
final class Clock extends View {
    static final int H = 150;
    private final TextPaint big = UI.text(84, 0xFFFFFFFF, true), small = UI.text(28, 0xE6FFFFFF, false);
    private final Paint p = UI.paint();
    private boolean live;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            invalidate();
            if (live) UI.main.postDelayed(this, 60000 - System.currentTimeMillis() % 60000 + 30);
        }
    };

    Clock(Context c) {
        super(c);
        big.setLetterSpacing(-0.02f);
        big.setFontFeatureSettings("tnum");
        big.setShadowLayer(16, 0, 2, 0x59000000);
        small.setShadowLayer(10, 0, 1, 0x80000000);
        setLayerType(LAYER_TYPE_HARDWARE, null); // 一分钟才变一次，存成图层，别的东西动的时候不用陪着重画
    }

    void live(boolean b) {
        live = b;
        UI.main.removeCallbacks(tick);
        if (b) tick.run();
    }

    @Override
    protected void onDraw(Canvas c) {
        Calendar now = Calendar.getInstance();
        c.drawText(String.format(java.util.Locale.US, "%02d:%02d", now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE)), -3, 76, big);
        float x = 1;
        String d = Lang.date(now);
        c.drawText(d, x, 126, small);
        String wish = Theme.wish(getContext());
        if (!Weather.known(getContext())) { if (!wish.isEmpty()) c.drawText(wish, x + small.measureText(d) + 26, 126, small); return; }
        x += small.measureText(d) + 26;
        UI.icon(c, getContext(), Weather.icon(getContext()), x + 16, 116, 32, p, 0xE6FFFFFF);
        x += 42;
        String place = Store.sp(getContext()).getString(Lang.korean() ? "placeKo" : "place", "");
        String w = Weather.text(getContext()) + (place.isEmpty() ? "" : "  " + place);
        c.drawText(w, x, 126, small);
        if (!wish.isEmpty()) c.drawText(wish, x + small.measureText(w) + 26, 126, small);
    }

    @Override public boolean hasOverlappingRendering() { return false; }
}
