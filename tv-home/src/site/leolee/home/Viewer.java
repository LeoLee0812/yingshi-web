package site.leolee.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.KeyEvent;
import android.view.View;

/**
 * 放大看照片：从墙上原来的位置飞到中间，背后铺同一张照片的虚化。左右换，确认或返回放回墙上。
 * 主题贴纸是彩蛋：蹦到中间说句话，掉一阵爱心，8 秒后自己回去。
 */
final class Viewer extends View implements Sheet {
    private static final long EGG = 8000;
    private static final String[] ZH = {"呀哈～！", "今晚一起看电影吧", "肚子饿了，吃点什么？", "今天也辛苦啦", "总会有办法的！", "抱一下～"};
    private static final String[] KO = {"야하~!", "오늘 같이 영화 볼래?", "배고파, 뭐 먹을까?", "오늘도 수고했어", "어떻게든 될 거야!", "안아줘~"};
    private static int line;

    /** 正在看的一张 */
    private static final class Shot {
        Gallery.Photo from;
        Bitmap big, haze;
        float fade; // 大图解好后盖住小图

        /** 大图几 MB，看完马上还掉 */
        void drop() {
            for (Bitmap b : new Bitmap[] {big, haze}) if (b != null) b.recycle();
            big = haze = null;
            fade = 0;
        }
    }

    private final Host host;
    private final Gallery wall;
    private final Paint p = UI.paint();
    private final TextPaint text = UI.text(30, 0xFFFFFFFF, true);
    private final RectF r = new RectF(), full = new RectF(0, 0, UI.W, UI.H);
    private final Matrix m = new Matrix();
    private final Path path = new Path();
    private Shot now, old;
    private float t, turn = 1;
    private int dir;
    private boolean closing;
    private long eggAt;
    private ValueAnimator anim, slide;

    Viewer(Context c, Host h, Gallery g) {
        super(c);
        host = h;
        wall = g;
        text.setTextAlign(Paint.Align.CENTER);
        take(0);
        go(1);
        host.shade(0, 300);
    }

    /** 照片放大看，礼物盒打开。视频另开一页播，返回 null */
    static Sheet of(Context c, Host h, Gallery g) {
        Prints.Print p = g.cell(g.at()).print;
        if (p.clip > 0) { PlayActivity.open(c, Prints.stem(p.file)); return null; }
        return p.gift ? new GiftBox(c, h) : new Viewer(c, h, g);
    }

    @Override public View view() { return this; }

    private void take(int d) {
        if (now != null) now.from.setVisibility(VISIBLE);
        if (old != null) old.drop();
        old = d == 0 ? null : now;
        dir = d;
        Shot s = new Shot();
        s.from = wall.cell(wall.at());
        s.from.setVisibility(INVISIBLE);
        now = s;
        eggAt = SystemClock.uptimeMillis();
        long landed = eggAt + 360;
        line++;
        UI.main.removeCallbacks(curtain);
        if (s.from.print.egg) UI.main.postDelayed(curtain, EGG);
        UI.work(() -> {
            Bitmap b = Prints.big(s.from.print.full);
            if (b == null) return;
            Bitmap small = s.from.print.egg ? null : Papers.frost(b);
            long wait = landed - SystemClock.uptimeMillis();
            if (wait > 0) try { Thread.sleep(wait); } catch (InterruptedException e) { return; } // 等它飞到位再换上清楚的，飞的时候少干点活
            Bitmap got = UI.vram(b);
            UI.main.post(() -> {
                if (closing || s != now) { got.recycle(); if (small != null) small.recycle(); return; } // 等它解好时已经翻过去了
                s.big = got;
                s.haze = small;
                ValueAnimator a = ValueAnimator.ofFloat(0, 1);
                a.setDuration(200);
                a.addUpdateListener(x -> { s.fade = (float) x.getAnimatedValue(); invalidate(); });
                a.start();
            });
        });
        if (d != 0) {
            if (slide != null) slide.cancel();
            slide = ValueAnimator.ofFloat(0, 1);
            slide.setDuration(300);
            slide.setInterpolator(UI.EASE);
            slide.addUpdateListener(a -> { turn = (float) a.getAnimatedValue(); if (turn == 1 && old != null) { old.drop(); old = null; } invalidate(); });
            slide.start();
        }
    }

    private final Runnable curtain = this::close;

    private void go(float to) {
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(t, to);
        anim.setDuration(to > 0 ? 340 : 260);
        anim.setInterpolator(UI.EASE);
        anim.addUpdateListener(a -> {
            t = (float) a.getAnimatedValue();
            invalidate();
            if (t == 0 && closing) { now.from.setVisibility(VISIBLE); now.drop(); host.drop(this); }
        });
        anim.start();
    }

    @Override
    public void move(int k, long held) {
        if (closing) return;
        int d = k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
        if (d != 0) { if (held == 0 && wall.turn(d)) take(d); }
        else if (held == 0 && k == KeyEvent.KEYCODE_DPAD_DOWN) close();
    }

    @Override public void click() { close(); }
    @Override public void hold() { }
    @Override public void back() { close(); }

    @Override
    public void close() {
        if (closing) return;
        closing = true;
        UI.main.removeCallbacks(curtain);
        if (old != null) old.drop();
        old = null;
        turn = 1;
        go(0);
        host.shade(1, 260);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (old != null) haze(c, old, (1 - turn) * t);
        haze(c, now, (old != null ? turn : 1) * t);
        if (old != null) shot(c, old, 1 - turn, -dir * 160 * turn);
        shot(c, now, turn, dir * 160 * (1 - turn));
    }

    /** 同一张照片缩得很小再铺满，就是虚化；压暗一点，主角才突出 */
    private void haze(Canvas c, Shot s, float a) {
        if (s.haze == null || a <= 0) return;
        r.set(full);
        UI.fill(m, s.haze, r, 0.5f);
        c.save();
        c.concat(m);
        p.setAlpha(Math.round(130 * a * s.fade));
        c.drawBitmap(s.haze, 0, 0, p);
        c.restore();
        p.setAlpha(255);
    }

    private void shot(Canvas c, Shot s, float a, float dx) {
        Prints.Print pr = s.from.print;
        float cx = UI.lerp(s.from.cx, UI.W / 2f, t) + dx, cy = UI.lerp(s.from.cy, UI.H / 2f - (pr.egg ? 0 : 14), t);
        if (pr.egg) { egg(c, s, cx, cy); return; }
        Bitmap b = s.big;
        float bw = b != null ? b.getWidth() : pr.w, bh = b != null ? b.getHeight() : pr.h;
        float k = Math.min(UI.W * 0.88f / bw, UI.H * 0.82f / bh), w = UI.lerp(pr.w, bw * k, t), h = UI.lerp(pr.h, bh * k, t), round = UI.lerp(Prints.R, 30, t);
        c.save();
        c.translate(cx, cy);
        c.rotate(s.from.tilt * (1 - t));
        r.set(-w / 2, -h / 2, w / 2, h / 2);
        float e = UI.lerp(Prints.EDGE, 12, t);
        r.inset(-e * t, -e * t); // 放大后白边长在照片外面，不盖住画面
        // 白边只描一圈，不整块铺：照片反正会盖住中间，整块铺等于白画大半屏
        r.inset(e / 2, e / 2);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(e + 2);
        p.setColor(UI.fade(0xFFFDFBF8, a));
        c.drawRoundRect(r, round - e / 2, round - e / 2, p);
        p.setStyle(Paint.Style.FILL);
        r.inset(e / 2, e / 2);
        float in = Math.max(4, round - e);
        if (b == null || s.fade < 1 && a >= 1) { // 大图没到，先用小图顶着
            BitmapShader sh = new BitmapShader(pr.pic, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            m.setRectToRect(new RectF(Prints.M + Prints.EDGE, Prints.M + Prints.EDGE, Prints.M + pr.w - Prints.EDGE, Prints.M + pr.h - Prints.EDGE), r, Matrix.ScaleToFit.FILL);
            sh.setLocalMatrix(m);
            p.setShader(sh);
            p.setColor(UI.fade(0xFFFFFFFF, a));
            c.drawRoundRect(r, in, in, p);
            p.setShader(null);
        }
        if (b != null) {
            BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            UI.fill(m, b, r, 0.4f);
            sh.setLocalMatrix(m);
            p.setShader(sh);
            p.setColor(UI.fade(0xFFFFFFFF, a * s.fade));
            c.drawRoundRect(r, in, in, p);
            p.setShader(null);
        }
        c.restore();
        if (pr.when != null && t > 0.4f) {
            text.setTextSize(28);
            text.setColor(UI.fade(0xFFFFFFFF, (t - 0.4f) / 0.6f * a));
            c.drawText(pr.when, UI.W / 2f + dx, UI.H - 34, text);
        }
        p.setColor(0xFFFFFFFF);
    }

    // ---------- 彩蛋 ----------

    private void egg(Canvas c, Shot s, float cx, float cy) {
        Prints.Print pr = s.from.print;
        float sec = (SystemClock.uptimeMillis() - eggAt) / 1000f, beat = (float) Math.abs(Math.sin(sec * 4.2));
        if (t > 0) rain(c, pr.pic, sec);
        float g = 1 + (Math.min(UI.W * 0.5f / pr.w, UI.H * 0.5f / pr.h) - 1) * t;
        c.save();
        c.translate(cx, cy + (108 - beat * 140) * t); // 一蹦一蹦
        c.rotate(s.from.tilt * (1 - t) + (float) Math.sin(sec * 4.2) * 7 * t);
        float flat = (1 - beat) * (1 - beat) * 0.1f * t; // 落地时压扁一点
        c.scale(1 + flat, 1 - flat, 0, pr.h * g / 2);
        boolean big = s.big != null && !pr.full.equals(pr.file);
        float pw = (big ? pr.w : pr.pic.getWidth()) * g / 2, ph = (big ? pr.h : pr.pic.getHeight()) * g / 2;
        r.set(-pw, -ph, pw, ph);
        c.drawBitmap(big ? s.big : pr.pic, null, r, p);
        c.restore();
        if (t > 0.6f) say(c, Math.min(1, (t - 0.6f) / 0.4f));
        if (t > 0) postInvalidateOnAnimation();
    }

    private void rain(Canvas c, Bitmap pic, float sec) {
        for (int i = 0; i < 26; i++) {
            float speed = 0.22f + (i * 7 % 10) * 0.02f, y = (sec * speed - (i * 13 % 26) / 26f) * UI.H * 1.2f - 80;
            if (y < -80 || y > UI.H + 80) continue;
            c.save();
            c.translate(((i * 37 + 11) % 100) / 100f * UI.W + (float) Math.sin(sec * 1.6 + i) * 24, y);
            c.rotate((float) Math.sin(sec * 2 + i) * 18);
            if (i % 4 == 0) {
                float half = 62, tall = half * pic.getHeight() / pic.getWidth();
                r.set(-half, -tall, half, tall);
                p.setAlpha((int) (255 * t));
                c.drawBitmap(pic, null, r, p);
            } else {
                p.setColor(UI.fade(i % 3 == 0 ? 0xFFFFC2D1 : 0xFFFF7FA1, 0.92f * t));
                c.drawPath(Sweet.heart(path, 0, 0, 15 + i * 5 % 14), p);
            }
            c.restore();
        }
        p.setColor(0xFFFFFFFF);
    }

    /** 头顶上的对话泡泡 */
    private void say(Canvas c, float a) {
        String[] l = Lang.korean() ? KO : ZH;
        String s = l[line % l.length];
        text.setTextSize(52);
        float half = text.measureText(s) / 2 + 46, y = 128;
        p.setColor(UI.fade(0xFFFFFFFF, a));
        c.drawRoundRect(UI.W / 2f - half, y - 56, UI.W / 2f + half, y + 56, 56, 56, p);
        path.rewind();
        path.moveTo(UI.W / 2f - 20, y + 52);
        path.lineTo(UI.W / 2f + 24, y + 52);
        path.lineTo(UI.W / 2f + 4, y + 88);
        path.close();
        c.drawPath(path, p);
        text.setColor(UI.fade(0xFF4A2F2A, a));
        c.drawText(s, UI.W / 2f, y + 18, text);
        p.setColor(0xFFFFFFFF);
    }
}
