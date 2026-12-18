package site.leolee.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * 应用：第一排放在底部的磨砂托盘里，下面几排先露个头，按「下」整页翻上来。
 * 最左边再按左绕到最右边；按住左到头不放，拉出峰米的侧边设置栏。
 */
final class Shelf extends FrameLayout {
    static final int TOP = 742, TRAY_H = 262, ROW = 240;
    private static final int FIRST = TOP + 30, SECOND = 1054, REST = 452; // 第二排平时在哪，翻上来后选中的那排停在哪

    /** 翻页进度：y 是翻了多少像素，t 是 0 到 1（第二排停好时是 1） */
    interface OnScroll { void at(float y, float t); }

    private final FrameLayout page;
    private final Tray tray;
    private final OnScroll on;
    private final List<Tile> tiles = new ArrayList<>();
    private int at;
    private float y;
    private boolean focused, moving;
    private ValueAnimator anim;

    Shelf(Context c, OnScroll s) {
        super(c);
        on = s;
        setClipChildren(false);
        page = new FrameLayout(c);
        page.setClipChildren(false);
        addView(page, new LayoutParams(UI.W, 4000));
        tray = new Tray(c);
        LayoutParams lp = new LayoutParams(UI.W, TRAY_H + 8);
        lp.topMargin = TOP - 4;
        page.addView(tray, lp);
    }

    static Bitmap plate(Bitmap glass) { return UI.plate(glass, Tray.X, TOP, UI.W - 2 * Tray.X, TRAY_H, Tray.R, 0); }

    void glass(Bitmap b) { tray.glass(b); }

    private static int rowY(int r) { return r == 0 ? FIRST : SECOND + (r - 1) * ROW; }

    /** 选中第 r 排时翻到哪：停在中间，但别翻过头，最后一排离底边留一小截就够 */
    private float stop(int r) {
        if (r == 0) return 0;
        float first = SECOND - REST, end = rowY((tiles.size() - 1) / UI.COLS) + UI.TH + 120 - UI.H;
        return Math.min(rowY(r) - REST, Math.max(first, end));
    }

    void show(List<Apps.App> l, String keep) {
        for (Tile t : tiles) page.removeView(t);
        tiles.clear();
        List<String> hidden = Apps.hidden(getContext());
        for (Apps.App a : l) {
            Tile t = new Tile(getContext(), a);
            t.faint = hidden.contains(a.pkg);
            tiles.add(t);
            page.addView(t, new LayoutParams(Tile.VW, Tile.VH));
            if (a.pkg.equals(keep)) at = tiles.size() - 1;
        }
        at = Math.max(0, Math.min(at, tiles.size() - 1));
        place(false);
        if (focused) focus(true);
        scroll(stop(row()), false);
    }

    private void place(boolean glide) {
        for (int i = 0; i < tiles.size(); i++) {
            float x = UI.X0 + i % UI.COLS * UI.PITCH - Tile.M, ty = rowY(i / UI.COLS) - Tile.M;
            Tile t = tiles.get(i);
            if (glide) t.animate().translationX(x).translationY(ty).setStartDelay(0).setDuration(220).setInterpolator(UI.EASE);
            else { t.setTranslationX(x); t.setTranslationY(ty); }
        }
    }

    boolean empty() { return tiles.isEmpty(); }
    int row() { return at / UI.COLS; }
    int col() { return at % UI.COLS; }
    Tile tile() { return tiles.isEmpty() ? null : tiles.get(at); }
    List<Tile> tiles() { return tiles; }

    private void focus(boolean b) {
        focused = b;
        for (int i = 0; i < tiles.size(); i++) tiles.get(i).focus(b && i == at);
    }

    void enter(int col) { at = Math.max(0, Math.min(col, Math.min(UI.COLS, tiles.size()) - 1)); focus(true); }

    void enter() { focus(true); }

    /** 选主题时整排沉下去，让出地方看壁纸 */
    void sink(boolean b) { animate().translationY(b ? 420 : 0).setDuration(b ? 260 : 320).setInterpolator(UI.EASE); }

    void leave() { focus(false); }

    /** 回到第一排第一个 */
    void home(boolean glide) { drop(); at = 0; focus(true); scroll(0, glide); }

    /** 走一步。往上出了第一排返回 false，交给照片墙 */
    boolean move(int k, long held) {
        if (tiles.isEmpty()) return k != KeyEvent.KEYCODE_DPAD_UP;
        int n = at, c = col(), last = Math.min(tiles.size() - 1, row() * UI.COLS + UI.COLS - 1);
        if (k == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (c > 0) n--;
            else if (held == 0 && !moving) n = last; // 到头了，重新按一下绕到最右边；按住不放的是要拉设置栏，Desk 管
            else return true;
        } else if (k == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (at < last) n++;
            else if (held == 0 && !moving) n = row() * UI.COLS;
            else return true;
        } else if (k == KeyEvent.KEYCODE_DPAD_UP) {
            if (row() == 0) return moving;
            n -= UI.COLS;
        } else {
            if (row() == (tiles.size() - 1) / UI.COLS) return true;
            n = Math.min(tiles.size() - 1, at + UI.COLS);
        }
        if (n == at) return true;
        if (moving) { tiles.add(n, tiles.remove(at)); at = n; place(true); tiles.get(at).focus(true); }
        else { at = n; focus(true); }
        scroll(stop(row()), true);
        return true;
    }

    // ---------- 挪位置 ----------

    boolean moving() { return moving; }

    void lift() { moving = true; tile().moving(true); }

    void drop() {
        if (!moving) return;
        moving = false;
        tile().moving(false);
        List<Apps.App> l = new ArrayList<>();
        for (Tile t : tiles) l.add(t.app);
        Apps.order(getContext(), l);
    }

    // ---------- 翻页 ----------

    private void scroll(float to, boolean glide) {
        if (anim != null) anim.cancel();
        if (!glide) { set(to); return; }
        if (to == y) return;
        anim = ValueAnimator.ofFloat(y, to);
        anim.setDuration(340);
        anim.setInterpolator(UI.EASE);
        anim.addUpdateListener(a -> set((float) a.getAnimatedValue()));
        anim.start();
    }

    private void set(float v) {
        y = v;
        page.setTranslationY(-v);
        on.at(v, Math.min(1, v / (SECOND - REST)));
    }

    /** 第一排底下的磨砂托盘：从糊好的壁纸上裁下正后面那一块，加上玻璃边，做成一张图。翻页时跟着走，不重画 */
    private static final class Tray extends View {
        private static final float X = 60, R = 62;
        private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        private Bitmap pic;

        Tray(Context c) { super(c); }

        void glass(Bitmap b) { pic = b; invalidate(); }

        @Override
        protected void onDraw(Canvas c) { if (pic != null) c.drawBitmap(pic, X - 2, 2, p); }

        @Override public boolean hasOverlappingRendering() { return false; }
    }
}
