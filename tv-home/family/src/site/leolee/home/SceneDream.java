package site.leolee.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.service.dreams.DreamService;
import android.text.TextPaint;
import android.util.Log;
import android.view.View;
import java.util.Calendar;

/**
 * 屏保：一张张风景慢慢换，左下角是时间、日期和天气。停着的时候一帧都不画，不费电也不发热。
 * 放哪张跟桌面共用一份记录，退出来桌面上就是刚才那张。
 */
public class SceneDream extends DreamService {
    private static final long STAY = 45000;
    private Scene scene;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        UI.init(this);
        setInteractive(false); // 按任意键就退出
        setFullscreen(true);
        setContentView(scene = new Scene(this));
    }

    @Override public void onDreamingStarted() { super.onDreamingStarted(); scene.start(); }
    @Override public void onDreamingStopped() { scene.stop(); super.onDreamingStopped(); }

    private static final class Scene extends View {
        private final RectF full = new RectF(0, 0, UI.W, UI.H);
        private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG), dusk = new Paint(Paint.DITHER_FLAG);
        private final TextPaint big = UI.text(150, 0xFFFFFFFF, true), small = UI.text(36, 0xE6FFFFFF, false);
        private Papers.Paper now, next;
        private float t; // 换图走到哪了
        private ValueAnimator anim;
        private boolean on;

        Scene(Context c) {
            super(c);
            big.setLetterSpacing(-0.02f);
            big.setFontFeatureSettings("tnum");
            dusk.setShader(new LinearGradient(0, 620, 0, UI.H, 0, 0x99000000, Shader.TileMode.CLAMP));
        }

        void start() { on = true; tick.run(); turn.run(); }

        void stop() {
            on = false;
            UI.main.removeCallbacks(tick);
            UI.main.removeCallbacks(turn);
            if (anim != null) anim.cancel();
        }

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                invalidate();
                if (on) UI.main.postDelayed(this, 60000 - System.currentTimeMillis() % 60000 + 30);
            }
        };

        private final Runnable turn = new Runnable() {
            @Override public void run() {
                Context c = getContext();
                boolean first = now == null;
                UI.work(() -> {
                    Papers.Paper got = null;
                    try {
                        if (!first) { Papers.refresh(c); Weather.refresh(c); }
                        String id = Papers.pick(c, Theme.SCENE, !first);
                        if (id != null && (now == null || !id.equals(now.id))) got = Papers.load(c, id, null);
                    } catch (Exception | OutOfMemoryError e) { Log.w(UI.TAG, "屏保这张没换成", e); }
                    Papers.Paper g = got;
                    UI.main.post(() -> {
                        if (!on) { if (g != null) g.drop(false); return; }
                        if (g != null) fade(g);
                        UI.main.postDelayed(turn, STAY);
                    });
                });
            }
        };

        private void fade(Papers.Paper g) {
            if (now == null) { now = g; invalidate(); return; }
            next = g;
            anim = ValueAnimator.ofFloat(0, 1);
            anim.setDuration(1800);
            anim.addUpdateListener(a -> {
                t = (float) a.getAnimatedValue();
                if (t == 1) { now.drop(false); now = next; next = null; t = 0; }
                invalidate();
            });
            anim.start();
        }

        private void sheet(Canvas c, Papers.Paper w, float a) {
            Bitmap b = w == null ? null : w.sharp;
            if (b == null) return;
            p.setAlpha(Math.round(255 * a));
            c.drawBitmap(b, null, full, p);
        }

        @Override
        protected void onDraw(Canvas c) {
            c.scale(getWidth() / (float) UI.W, getHeight() / (float) UI.H);
            c.drawColor(0xFF000000);
            sheet(c, now, 1);
            if (next != null) sheet(c, next, t);
            c.drawRect(0, 620, UI.W, UI.H, dusk);
            Calendar d = Calendar.getInstance();
            c.drawText(String.format(java.util.Locale.US, "%02d:%02d", d.get(Calendar.HOUR_OF_DAY), d.get(Calendar.MINUTE)), 104, 930, big);
            float x = 112;
            String s = Lang.date(d);
            c.drawText(s, x, 996, small);
            if (!Weather.known(getContext())) return;
            x += small.measureText(s) + 30;
            UI.icon(c, getContext(), Weather.icon(getContext()), x + 20, 983, 40, p, 0xE6FFFFFF);
            c.drawText(Weather.text(getContext()) + "  " + Store.sp(getContext()).getString("place", ""), x + 52, 996, small);
        }
    }
}
