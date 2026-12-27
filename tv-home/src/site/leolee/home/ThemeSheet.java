package site.leolee.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.KeyEvent;
import java.io.File;

/**
 * 选主题：底部升起一块磨砂面板，一排封面。左右挑的时候后面的桌面跟着换壁纸，看到什么就是什么；
 * 确认用上，返回换回原来那套。节日主题多一个开关：飘落的雪花金箔、彩灯灯笼和音乐要不要。
 */
final class ThemeSheet extends Panel {
    private static final float X = 60, Y = 640, H = 396, ROUND = 62, CW = 372, CH = 209, GAP = 44;
    private final Desk desk;
    private final int[] ids = Theme.all();
    private final Bitmap[] pics = new Bitmap[ids.length];
    private final Paint p = UI.paint();
    private final TextPaint text = UI.text(28, 0xFFFFFFFF, true);
    private final RectF r = new RectF();
    private final float[] grow = new float[ids.length + 1];
    private final int was;
    private int at;
    private Bitmap back; // 玻璃底
    private boolean kept; // 确认换上了，不用换回原来那套
    private ValueAnimator focus;

    ThemeSheet(Context c, Desk d) {
        super(c, d, 1, 0, Y - 20, UI.W, UI.H - Y + 20, UI.W / 2f, UI.H, UI.H - Y + 30);
        desk = d;
        was = Theme.now(c);
        for (int i = 0; i < ids.length; i++) if (ids[i] == was) at = i;
        grow[at] = 1;
        back = d.sheet();
        UI.work(() -> {
            BitmapFactory.Options o = new BitmapFactory.Options();
            for (int i = 0; i < ids.length; i++) {
                pics[i] = BitmapFactory.decodeFile(new File(Store.dir(c, "stickers/theme"), "p" + ids[i] + ".jpg").getPath(), o);
                UI.main.post(this::redraw);
            }
        });
        open();
    }

    static Bitmap plate(Bitmap glass) { return UI.plate(glass, X, Y, UI.W - 2 * X, H, ROUND, 0x7317141C); }

    /** 后面的壁纸换了，玻璃也跟着换 */
    void glass(Bitmap b) { back = b; redraw(); }

    private void glide() {
        if (focus != null) focus.cancel();
        float[] from = grow.clone();
        focus = ValueAnimator.ofFloat(0, 1);
        focus.setDuration(220);
        focus.setInterpolator(UI.EASE);
        focus.addUpdateListener(a -> { for (int i = 0; i < grow.length; i++) grow[i] = UI.lerp(from[i], i == at ? 1 : 0, (float) a.getAnimatedValue()); redraw(); });
        focus.start();
    }

    private final Runnable look = this::look;

    private void look() { if (!closing && at < ids.length) desk.preview(ids[at]); }

    @Override
    public void move(int k, long held) {
        if (closing || k != KeyEvent.KEYCODE_DPAD_LEFT && k != KeyEvent.KEYCODE_DPAD_RIGHT) return;
        int n = at + (k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1), max = holiday() ? ids.length : ids.length - 1;
        if (n < 0 || n > max) return;
        at = n;
        glide();
        UI.main.removeCallbacks(look);
        UI.main.postDelayed(look, 260); // 停一下再换，快速划过去不折腾
    }

    private boolean holiday() { for (int i : ids) if (i == Theme.XMAS || i == Theme.NEWYEAR) return true; return false; }

    @Override
    public void click() {
        if (closing) return;
        if (at == ids.length) {
            Store.sp(getContext()).edit().putBoolean("festive", !Theme.festive(getContext())).apply();
            desk.festive();
            redraw();
            return;
        }
        kept = true;
        desk.theme(ids[at]);
        close();
    }

    @Override
    void closed() {
        UI.main.removeCallbacks(look);
        if (!kept) desk.preview(was);
        desk.surface();
    }

    @Override
    void paint(Canvas c) {
        p.setColor(0xFFFFFFFF);
        c.drawBitmap(back, X - 2, Y - 2, p);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(30);
        text.setColor(0xFFFFFFFF);
        c.drawText(Lang.t("主题", "테마"), UI.X0, Y + 62, text);
        int use = Theme.now(getContext());
        for (int i = 0; i < ids.length; i++) if (i != at) card(c, i, ids[i] == use);
        if (at < ids.length) card(c, at, ids[at] == use); // 选中的最后画，压在旁边上面
        if (holiday()) decor(c);
    }

    private void card(Canvas c, int i, boolean use) {
        float g = grow[i], k = 1 + 0.1f * g, x = UI.X0 + CW / 2 + i * (CW + GAP), y = Y + 98 + CH / 2;
        r.set(x - CW / 2 * k, y - CH / 2 * k, x + CW / 2 * k, y + CH / 2 * k);
        if (g > 0) UI.shadow(c, r, 36, 12, 0.5f * g, p);
        Bitmap b = pics[i];
        p.setColor(0xFF3A3542);
        if (b != null) { p.setShader(UI.fill(b, r, 0.5f)); p.setColor(0xFFFFFFFF); }
        c.drawRoundRect(r, 28, 28, p);
        p.setShader(null);
        if (g > 0) {
            r.inset(-7, -7);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4.5f);
            p.setColor(UI.fade(0xFFFFFFFF, g));
            c.drawRoundRect(r, 35, 35, p);
            p.setStyle(Paint.Style.FILL);
        }
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(27);
        text.setColor(UI.fade(0xFFFFFFFF, 0.72f + 0.28f * g));
        String s = Theme.name(ids[i]);
        float ty = Y + H - 34;
        c.drawText(s, x + (use ? 16 : 0), ty, text);
        if (use) UI.icon(c, getContext(), R.drawable.ic_check, x - text.measureText(s) / 2 - 8, ty - 9, 28, p, 0xFF8BE39A);
    }

    private void decor(Canvas c) {
        float g = grow[ids.length], x = UI.X0 + ids.length * (CW + GAP) + 20, w = 330, y = Y + 98 + CH / 2 - 46;
        boolean on = Theme.festive(getContext());
        r.set(x, y, x + w, y + 92);
        p.setColor(UI.fade(0xFFFFFFFF, 0.12f + 0.88f * g));
        c.drawRoundRect(r, 46, 46, p);
        int ink = g > 0.5f ? 0xFF1C1A20 : 0xFFFFFFFF;
        UI.icon(c, getContext(), Theme.season() == Theme.NEWYEAR ? R.drawable.ic_sparkles : R.drawable.ic_snowflake, x + 50, y + 46, 38, p, ink);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(27);
        text.setColor(ink);
        c.drawText(Lang.t("节日装饰", "장식"), x + 84, y + 56, text);
        // 开关
        float sx = x + w - 104, sy = y + 24;
        p.setColor(on ? 0xFF35C759 : g > 0.5f ? 0x33000000 : 0x40FFFFFF);
        c.drawRoundRect(sx, sy, sx + 76, sy + 44, 22, 22, p);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(on ? sx + 54 : sx + 22, sy + 22, 18, p);
    }
}
