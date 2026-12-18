package site.leolee.home;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.View;

/**
 * 右上角一条胶囊，三格：换一批照片、主题、控制中心（旁边带着 Wi-Fi、梯子、蓝牙音箱的状态）。
 * 平时只有图标；选到哪格，哪格变成白底、展开写出名字。
 */
final class TopBar extends View {
    static final int SWAP = 0, THEME = 1, CENTER = 2;
    private static final int[] SHOWN = Edition.FAMILY ? new int[] {SWAP, CENTER} : new int[] {SWAP, THEME, CENTER}; // 家庭版只有风景一套，不用选主题
    static final int VW = 900, VH = 170;
    private static final float H = 76, TOP = 10, PAD = 8;
    private final Paint p = UI.paint();
    private final TextPaint text = UI.text(28, 0xFF1C1A20, true);
    private final RectF r = new RectF();
    private final float[] open = new float[3];
    private final int[] icons = {R.drawable.ic_refresh_cw, R.drawable.ic_palette, R.drawable.ic_sliders_horizontal};
    private int at = CENTER;
    private boolean focused, busy;
    private ValueAnimator anim;
    private long spun;
    private Bitmap caption;
    private float capA;
    private final BroadcastReceiver net = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { look(); }
    };
    private Net.State s = new Net.State();

    /** 问一遍网络和蓝牙。要跟系统来回好几趟，放后台，别拖住动画 */
    private void look() {
        UI.work(() -> { Net.State n = Net.state(getContext()); UI.main.post(() -> { s = n; invalidate(); }); });
    }

    TopBar(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_HARDWARE, null); // 平时不变，存成图层
    }

    void live(boolean b) {
        if (b) {
            IntentFilter f = new IntentFilter("android.net.conn.CONNECTIVITY_CHANGE");
            f.addAction("android.net.wifi.RSSI_CHANGED");
            f.addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED");
            getContext().registerReceiver(net, f);
            look();
        } else try { getContext().unregisterReceiver(net); } catch (IllegalArgumentException ignored) { }
    }

    int at() { return at; }

    void enter() { focused = true; go(); }

    void leave() { focused = false; at = CENTER; go(); }

    boolean step(int d) {
        for (int i = 0; i < SHOWN.length; i++) if (SHOWN[i] == at) {
            if (i + d < 0 || i + d >= SHOWN.length) return false;
            at = SHOWN[i + d];
            go();
            return true;
        }
        return false;
    }

    /** 正在换照片：箭头转起来 */
    void busy(boolean b) { busy = b; spun = android.os.SystemClock.uptimeMillis(); invalidate(); }

    boolean busy() { return busy; }

    /** 这张壁纸是哪儿，选到胶囊时在下面淡淡写一行 */
    void caption(String s) { caption = s == null ? null : UI.label(s, 25, 0xD9FFFFFF, false, VW - 60); invalidate(); }

    private void go() {
        if (anim != null) anim.cancel();
        float[] from = open.clone();
        float cap = capA;
        anim = ValueAnimator.ofFloat(0, 1);
        anim.setDuration(230);
        anim.setInterpolator(UI.EASE);
        anim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            for (int i = 0; i < 3; i++) open[i] = UI.lerp(from[i], focused && i == at ? 1 : 0, t);
            capA = UI.lerp(cap, focused ? 1 : 0, t);
            invalidate();
        });
        anim.start();
    }

    private String label(int i) { return i == SWAP ? Edition.FAMILY ? "换一张" : Lang.t("换一批", "바꾸기") : i == THEME ? Lang.t("主题", "테마") : Lang.t("控制中心", "제어 센터"); }

    @Override
    protected void onDraw(Canvas c) {
        float seg = H - 2 * PAD + 14, extra = 0;
        int[] marks = {s.wifi ? R.drawable.ic_wifi : s.wired ? R.drawable.ic_ethernet_port : R.drawable.ic_wifi_off, s.vpn ? R.drawable.ic_shield_check : 0, s.speaker != null ? R.drawable.ic_speaker : 0};
        for (int m : marks) if (m != 0) extra += 42;
        float[] w = new float[3];
        float all = 2 * PAD;
        for (int i : SHOWN) { w[i] = seg + (i == CENTER ? extra + 6 : 0) + open[i] * (text.measureText(label(i)) + 22); all += w[i]; }
        // 底：深色半透明，一圈细亮边
        r.set(VW - 2 - all, TOP, VW - 2, TOP + H);
        p.setColor(0x66120F16);
        c.drawRoundRect(r, H / 2, H / 2, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setColor(0x3DFFFFFF);
        c.drawRoundRect(r, H / 2, H / 2, p);
        p.setStyle(Paint.Style.FILL);
        float x = r.left + PAD, cy = TOP + H / 2, in = H / 2 - PAD;
        for (int i : SHOWN) {
            float f = open[i];
            if (f > 0) {
                r.set(x, TOP + PAD, x + w[i], TOP + H - PAD);
                p.setColor(UI.fade(0xFFFFFFFF, f));
                c.drawRoundRect(r, in, in, p);
            }
            int ink = f > 0.5f ? 0xFF1C1A20 : 0xF2FFFFFF;
            float ix = x;
            if (i == CENTER) {
                ix += 16;
                for (int m : marks) if (m != 0) { UI.icon(c, getContext(), m, ix + 15, cy, 30, p, ink); ix += 42; }
                ix -= 10;
            }
            float mid = ix + seg / 2;
            if (i == SWAP && busy) {
                c.save();
                c.rotate((android.os.SystemClock.uptimeMillis() - spun) * 0.36f % 360, mid, cy);
                UI.icon(c, getContext(), icons[i], mid, cy, 34, p, ink);
                c.restore();
                postInvalidateOnAnimation();
            } else UI.icon(c, getContext(), icons[i], mid, cy, 34, p, ink);
            if (f > 0.35f) {
                text.setAlpha(Math.round(255 * (f - 0.35f) / 0.65f));
                c.drawText(label(i), mid + 27, cy + 10, text);
            }
            x += w[i];
        }
        if (caption != null && capA > 0) {
            p.setColor(0xFFFFFFFF);
            p.setAlpha(Math.round(255 * capA));
            c.drawBitmap(caption, VW - 14 - caption.getWidth() + UI.PAD, TOP + H + 8, p);
        }
    }

    @Override public boolean hasOverlappingRendering() { return false; }
}
