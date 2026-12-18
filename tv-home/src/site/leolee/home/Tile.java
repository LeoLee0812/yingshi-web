package site.leolee.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 一个应用格子。没选中时就是一张图；选中时放大、垫影子、套白圈，下面露出名字 */
final class Tile extends View {
    static final int R = 28, M = 46, FOOT = 64;
    static final int VW = UI.TW + 2 * M, VH = UI.TH + M + FOOT;
    Apps.App app;
    boolean faint; // 隐藏着的应用，翻出来看时半透明
    private static Bitmap white, gold; // 光圈大家共用
    private final Paint p = UI.paint();
    private final RectF r = new RectF(M, M, M + UI.TW, M + UI.TH), halo = new RectF(M - UI.HALO, M - UI.HALO, M + UI.TW + UI.HALO, M + UI.TH + UI.HALO);
    private Bitmap name;
    private String named;
    private float f;
    private boolean on, moving;
    private ValueAnimator glow;

    Tile(Context c, Apps.App a) {
        super(c);
        app = a;
        setPivotX(M + UI.TW / 2f);
        setPivotY(M + UI.TH / 2f);
    }

    boolean on() { return on; }

    void focus(boolean b) {
        if (on == b) return;
        on = b;
        setTranslationZ(b ? 1 : 0); // 只借它排前后，不要系统画的影子
        float k = b ? 1.12f : 1;
        animate().scaleX(k).scaleY(k).setStartDelay(0).setDuration(b ? 240 : 170).setInterpolator(b ? UI.POP : UI.EASE);
        if (glow != null) glow.cancel();
        glow = ValueAnimator.ofFloat(f, b ? 1 : 0);
        glow.setDuration(b ? 170 : 130);
        glow.addUpdateListener(a -> { f = (float) a.getAnimatedValue(); invalidate(); });
        glow.start();
    }

    /** 按下去的一小下，让人知道按到了 */
    void press() {
        animate().scaleX(1.04f).scaleY(1.04f).setDuration(80).setInterpolator(UI.EASE).withEndAction(() -> {
            float k = on ? 1.12f : 1;
            animate().scaleX(k).scaleY(k).setDuration(200).setInterpolator(UI.POP);
        });
    }

    void moving(boolean b) { moving = b; invalidate(); }

    @Override
    protected void onDraw(Canvas c) {
        if (f > 0) {
            if (moving && gold == null) gold = UI.halo(UI.TW, UI.TH, R, 7, 4.5f, 0xFFFFC94D, 0.5f);
            if (white == null) white = UI.halo(UI.TW, UI.TH, R, 7, 4.5f, 0xFFFFFFFF, 0.5f);
            p.setAlpha(Math.round(255 * f));
            c.drawBitmap(moving ? gold : white, null, halo, p);
        }
        p.setColor(faint ? 0x73FFFFFF : 0xFFFFFFFF);
        if (app.art != null) c.drawBitmap(app.art, null, r, p);
        else { p.setColor(0x33FFFFFF); c.drawRoundRect(r, R, R, p); }
        if (f <= 0) return;
        String s = moving ? Lang.t("方向键挪位置，确认放下", "방향키로 옮기고 확인") : app.label;
        if (!s.equals(named)) { named = s; name = UI.label(s, 25 * 1.12f, moving ? 0xFFFFC94D : 0xFFFFFFFF, true, (UI.TW + 2 * M - 8) * 1.12f); }
        p.setAlpha(Math.round(255 * f));
        // 字按放大后的大小做，画时缩回去，放大完正好一比一
        float w = name.getWidth() / 1.12f, h = name.getHeight() / 1.12f, x = M + UI.TW / 2f - w / 2, y = M + UI.TH + 41 - 25 - UI.PAD;
        tmp.set(x, y, x + w, y + h);
        c.drawBitmap(name, null, tmp, p);
    }

    private static final RectF tmp = new RectF();

    @Override public boolean hasOverlappingRendering() { return false; }
}
