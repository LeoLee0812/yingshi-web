package site.leolee.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.widget.FrameLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * 照片墙：五列，每列一张，正对着下面的应用。平时微微错落、歪一点点；选中的扶正、浮起来、加一圈白边。
 * 每张照片一个独立图层，动画只改位置角度，不重画内容。
 */
final class Gallery extends FrameLayout {
    private static final int CY = 450;
    private static final float[] TILT = {-2.4f, 1.7f, -1.2f, 2.1f, -1.8f}, LIFT = {10, -16, 12, -12, 14};
    private final List<Photo> cells = new ArrayList<>();
    private int at;
    private boolean focused;
    private float flip = 1; // 每换一批左右歪的方向反一下，不呆板

    Gallery(Context c) {
        super(c);
        setClipChildren(false);
    }

    boolean empty() { return cells.isEmpty(); }

    int at() { return at; }

    Photo cell(int i) { return cells.get(i); }

    int size() { return cells.size(); }

    /** 换上新的一桌。旧的往上飘走，新的一张张放下来 */
    void show(List<Prints.Print> l, boolean anim) {
        List<Photo> old = new ArrayList<>(cells);
        cells.clear();
        flip = -flip;
        for (int i = 0; i < old.size(); i++) {
            Photo v = old.get(i);
            if (!anim) { toss(v); continue; }
            v.animate().translationYBy(-70).alpha(0).rotationBy(v.tilt > 0 ? 3 : -3).setStartDelay(i * 25L).setDuration(240).setInterpolator(UI.EASE).withEndAction(() -> toss(v));
        }
        for (int i = 0; i < l.size(); i++) {
            Prints.Print p = l.get(i);
            // 不足五张就居中摆
            float cx = UI.X0 + UI.TW / 2f + UI.PITCH * (i + (UI.COLS - l.size()) / 2f);
            Photo v = new Photo(getContext(), p, cx, CY + LIFT[i % 5] * flip, TILT[i % 5] * flip);
            cells.add(v);
            addView(v, new LayoutParams(p.pic.getWidth(), p.pic.getHeight() + Photo.FOOT));
            v.rest(false);
            if (anim) {
                v.setAlpha(0);
                v.setTranslationY(v.ty + 60);
                v.setRotation(v.tilt * 3.4f);
                v.animate().alpha(1).translationY(v.ty).rotation(v.tilt).setStartDelay((old.isEmpty() ? 0 : 170) + i * 55L).setDuration(460).setInterpolator(UI.EASE);
            }
        }
        at = Math.min(at, Math.max(0, cells.size() - 1));
        if (focused) focus(true);
    }

    /** 撤下来的照片，显存马上还掉 */
    private void toss(Photo v) { removeView(v); v.print.pic.recycle(); }

    void release() {
        for (Photo v : cells) { v.animate().cancel(); v.print.pic.recycle(); }
        removeAllViews();
        cells.clear();
    }

    /** 从第 col 列上来 */
    boolean enter(int col) {
        if (cells.isEmpty()) return false;
        at = Math.max(0, Math.min(cells.size() - 1, col - (UI.COLS - cells.size()) / 2));
        focus(true);
        return true;
    }

    int col() { return at + (UI.COLS - cells.size()) / 2; }

    void leave() { focus(false); }

    private void focus(boolean on) {
        focused = on;
        for (int i = 0; i < cells.size(); i++) cells.get(i).focus(on && i == at);
    }

    boolean step(int d) {
        int n = at + d;
        if (n < 0 || n >= cells.size()) return false;
        at = n;
        focus(true);
        return true;
    }

    /** 看大图时左右翻，跳过礼物盒和视频 */
    boolean turn(int d) {
        for (int n = at + d; n >= 0 && n < cells.size(); n += d) if (!cells.get(n).print.gift && cells.get(n).print.clip == 0) { at = n; focus(true); return true; }
        return false;
    }

    /** 往下翻应用时跟着往上走，慢一拍，同时淡掉 */
    void scroll(float y, float t) {
        setTranslationY(-y * 0.6f);
        float a = Math.max(0, 1 - t * 2.6f);
        setVisibility(a <= 0 ? INVISIBLE : VISIBLE);
        for (Photo v : cells) v.setAlpha(a);
    }

    static final class Photo extends View {
        static final int FOOT = 40; // 下面留一截写日期
        final Prints.Print print;
        final float tilt, tx, ty, cx, cy;
        private final Paint p = UI.paint();
        private Bitmap ring, date; // 选中时才做，走开就扔
        private float f;
        private final android.graphics.Path tri = new android.graphics.Path();
        private final Paint size = UI.text(23, 0xFFFFFFFF, true);
        private boolean on;
        private ValueAnimator glow;

        Photo(Context c, Prints.Print p0, float cx, float cy, float tilt) {
            super(c);
            print = p0;
            this.cx = cx;
            this.cy = cy;
            this.tilt = tilt;
            tx = cx - p0.pic.getWidth() / 2f;
            ty = cy - p0.pic.getHeight() / 2f;
            setPivotX(p0.pic.getWidth() / 2f);
            setPivotY(p0.pic.getHeight() / 2f);
        }

        void rest(boolean anim) {
            setTranslationX(tx);
            if (!anim) { setTranslationY(ty); setRotation(tilt); return; }
            animate().translationY(ty).rotation(tilt).scaleX(1).scaleY(1).setStartDelay(0).setDuration(200).setInterpolator(UI.EASE);
        }

        void focus(boolean b) {
            if (on == b) return;
            on = b;
            setTranslationZ(b ? 1 : 0); // 只借它排前后，不要系统画的影子
            if (b) animate().translationY(ty - 6).rotation(0).scaleX(1.1f).scaleY(1.1f).alpha(1).setStartDelay(0).setDuration(260).setInterpolator(UI.POP);
            else rest(true);
            if (glow != null) glow.cancel();
            glow = ValueAnimator.ofFloat(f, b ? 1 : 0);
            glow.setDuration(b ? 180 : 140);
            glow.addUpdateListener(a -> { f = (float) a.getAnimatedValue(); invalidate(); });
            glow.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            p.setColor(0xFFFFFFFF);
            if (print.trim >= 0 && f > 0) ring(c); // 有相框的，白圈垫在下面，别压着蝴蝶结
            p.setAlpha(255);
            c.drawBitmap(print.pic, 0, 0, p);
            if (print.clip > 0) play(c);
            if (f <= 0) { ring = date = null; return; }
            p.setAlpha(Math.round(255 * f));
            if (!print.egg && print.trim < 0) ring(c);
            if (print.when != null) {
                if (date == null) date = UI.label(print.when, 25, 0xFFFFFFFF, true, 400);
                c.drawBitmap(date, (print.pic.getWidth() - date.getWidth()) / 2f, Prints.M + print.h + 44 - 24 - UI.PAD, p);
            }
        }

        /** 视频：中间一个播放钮，右下角写几分几秒 */
        private void play(Canvas c) {
            float x = Prints.M + print.w / 2f, y = Prints.M + print.h / 2f;
            p.setColor(0x80000000);
            c.drawCircle(x, y, 38, p);
            p.setColor(0xFFFFFFFF);
            tri.rewind();
            tri.moveTo(x - 12, y - 19);
            tri.lineTo(x + 21, y);
            tri.lineTo(x - 12, y + 19);
            tri.close();
            c.drawPath(tri, p);
            String s = print.clip / 60 + ":" + (print.clip % 60 < 10 ? "0" : "") + print.clip % 60;
            float w = size.measureText(s) + 24, r = Prints.M + print.w - 24, b = Prints.M + print.h - 24;
            p.setColor(0x99000000);
            c.drawRoundRect(r - w, b - 36, r, b, 18, 18, p);
            c.drawText(s, r - w + 12, b - 10, size);
            p.setColor(0xFFFFFFFF);
        }

        private void ring(Canvas c) {
            if (ring == null) ring = UI.halo(print.w, print.h, Prints.R, print.trim < 0 ? 8 : 13, 5, 0xFFFFFFFF, 0);
            p.setAlpha(Math.round(255 * f));
            c.drawBitmap(ring, Prints.M - UI.HALO, Prints.M - UI.HALO, p);
        }

        @Override public boolean hasOverlappingRendering() { return false; }
    }
}
