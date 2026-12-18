package site.leolee.home;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.text.TextPaint;
import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.List;

/** 在应用上长按确认弹出的小菜单：挪位置、隐藏、应用信息、卸载、看看藏了哪些 */
final class AppMenu extends Panel {
    private static final int W = 380, ROW = 78, PAD = 14;

    private static final class Item {
        final int icon;
        final String name;
        final Runnable act;
        Item(int i, String n, Runnable a) { icon = i; name = n; act = a; }
    }

    private final List<Item> items;
    private final Paint p = UI.paint();
    private final TextPaint text = UI.text(28, 0xFFFFFFFF, true);
    private final RectF r = new RectF();
    private final float x, y;
    private int at;
    private Runnable then;

    /** left/top 是格子在屏幕上的位置 */
    static AppMenu of(Context c, Host h, Desk desk, Apps.App a, float left, float top) {
        List<Item> items = new ArrayList<>();
        int hidden = Apps.buried(c);
        boolean off = Apps.hidden(c).contains(a.pkg);
        // 家庭版不给应用信息和卸载：误点一下应用就没了
        items.add(new Item(R.drawable.ic_move, Lang.t("挪个位置", "위치 옮기기"), desk::lift));
        items.add(off ? new Item(R.drawable.ic_eye, Lang.t("放回桌面", "홈에 다시 표시"), () -> { Apps.hide(c, a.pkg, false); desk.apps(); })
                : new Item(R.drawable.ic_eye_off, Lang.t("从桌面隐藏", "홈에서 숨기기"), () -> { Apps.hide(c, a.pkg, true); desk.apps(); }));
        if (!a.clean() && !Edition.FAMILY) items.add(new Item(R.drawable.ic_info, Lang.t("应用信息", "앱 정보"), () -> open(c, new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.pkg)))));
        if (!a.system && !Edition.FAMILY) items.add(new Item(R.drawable.ic_trash, Lang.t("卸载", "삭제"), () -> open(c, new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + a.pkg)))));
        if (hidden > 0) items.add(new Item(R.drawable.ic_layout_grid, desk.all() ? Lang.t("收起隐藏的", "숨긴 앱 접기") : Lang.t("看看隐藏的 · ", "숨긴 앱 보기 · ") + hidden, desk::reveal));
        float tall = items.size() * ROW + 2 * PAD, x = Math.max(UI.X0 - 20, Math.min(UI.X1 - W + 20, left + UI.TW / 2f - W / 2f));
        boolean above = top - tall - 40 > 30; // 上面放得下就放上面
        return new AppMenu(c, h, items, x, above ? top - tall - 40 : Math.min(UI.H - tall - 30, top + UI.TH + 82), above);
    }

    private AppMenu(Context c, Host h, List<Item> l, float x, float y, boolean above) {
        super(c, h, 0.62f, x - 60, y - 50, W + 120, l.size() * ROW + 2 * PAD + 120, x + W / 2f, above ? y + l.size() * ROW + 2 * PAD : y, 0);
        items = l;
        this.x = x;
        this.y = y;
        open();
    }

    private static void open(Context c, Intent i) {
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (RuntimeException e) { Hud.say(c, R.drawable.ic_info, Lang.t("这个打不开", "열 수 없어요")); }
    }

    @Override
    public void move(int k, long held) {
        int d = k == KeyEvent.KEYCODE_DPAD_UP ? -1 : k == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
        if (closing || d == 0) return;
        at = held > 0 ? Math.max(0, Math.min(items.size() - 1, at + d)) : (at + d + items.size()) % items.size();
        redraw();
    }

    @Override public void click() { if (closing) return; then = items.get(at).act; close(); }

    @Override void gone() { super.gone(); if (then != null) post(then); }

    @Override
    void paint(Canvas c) {
        float h = items.size() * ROW + 2 * PAD;
        r.set(x, y, x + W, y + h);
        UI.shadow(c, r, 40, 12, 0.45f, p);
        p.setColor(0xF5211E27);
        c.drawRoundRect(r, 40, 40, p);
        for (int i = 0; i < items.size(); i++) {
            Item m = items.get(i);
            float ry = y + PAD + i * ROW;
            boolean me = i == at;
            if (me) { r.set(x + PAD, ry, x + W - PAD, ry + ROW); p.setColor(0xFFFFFFFF); c.drawRoundRect(r, 28, 28, p); }
            int ink = me ? 0xFF1C1A20 : 0xFFFFFFFF;
            UI.icon(c, getContext(), m.icon, x + PAD + 42, ry + ROW / 2f, 36, p, ink);
            text.setColor(ink);
            c.drawText(m.name, x + PAD + 78, ry + ROW / 2f + 10, text);
        }
    }
}
