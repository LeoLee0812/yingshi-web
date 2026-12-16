package site.leolee.hangul;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.view.KeyEvent;
import android.view.View;

/**
 * 控制中心里的亮度条。控制中心是桌面自己画的，插不进去，所以贴着它下沿接一条，样子和它的音量条一样：
 * 在最后一行再按「下」就到，左右调，按「上」回去。调的是投影仪的灯（tv-clean 的 LampService）。
 * 调到 0 就是熄灯听歌，这时按任意键先亮回来，免得对着黑屏不知道怎么办。
 */
class LampBar {
    private static final int[] STEPS = {0, 5, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100};
    private final AccessibilityService ctx;
    private final SharedPreferences sp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Bar view;
    private boolean focus;
    private int level;
    private Messenger lamp;
    private int waiting = -1; // 服务还没连上时先记着要调到多少

    private final ServiceConnection link = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) { lamp = new Messenger(b); if (waiting >= 0) push(waiting); }
        @Override public void onServiceDisconnected(ComponentName n) { lamp = null; }
    };
    private final Runnable drop = this::unlink;

    LampBar(AccessibilityService c) {
        ctx = c;
        sp = c.getSharedPreferences("guard", Context.MODE_PRIVATE);
        level = sp.getInt("lamp", 100);
    }

    boolean on() { return view != null; }

    boolean focused() { return view != null && focus; }

    boolean dark() { return level == 0; }

    /** 开机后灯会回到出厂亮度，把上次调的补上；没调过就不管 */
    void restore() {
        level = sp.getInt("lamp", 100);
        if (level != 100) set(level);
    }

    /** 熄灯时按了键：亮回熄灯前那一档 */
    void wake() { set(sp.getInt("lamp", 100)); }

    void show() {
        if (view != null) return;
        Bar v = new Bar();
        if (Overlay.add(ctx, v)) { view = v; focus = false; }
    }

    void hide() {
        Overlay.remove(ctx, view);
        view = null;
        focus = false;
    }

    void focus(boolean on) { focus = on; if (view != null) view.invalidate(); }

    /** 选中时的按键。返回 false 交给控制中心（返回键照常关掉它） */
    boolean key(int k) {
        if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
            int i = 0;
            while (i < STEPS.length - 1 && STEPS[i] < level) i++;
            set(STEPS[Math.max(0, Math.min(STEPS.length - 1, i + (k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1)))]);
        } else if (k == KeyEvent.KEYCODE_DPAD_UP) focus(false);
        else if (k == KeyEvent.KEYCODE_BACK) { hide(); return false; }
        return true;
    }

    private void set(int n) {
        level = n;
        if (n > 0) sp.edit().putInt("lamp", n).apply(); // 熄灯不记，重开机总是亮的
        if (view != null) view.invalidate();
        push(n);
        ui.removeCallbacks(drop);
        ui.postDelayed(drop, 60000);
    }

    private void push(int n) {
        waiting = -1;
        if (lamp != null) try { lamp.send(Message.obtain(null, n)); return; } catch (RemoteException e) { unlink(); }
        waiting = n;
        ctx.bindService(new Intent().setClassName("site.leolee.clean", "site.leolee.clean.LampService"), link, Context.BIND_AUTO_CREATE);
    }

    private void unlink() {
        lamp = null;
        try { ctx.unbindService(link); } catch (IllegalArgumentException ignored) { }
    }

    void destroy() { hide(); ui.removeCallbacksAndMessages(null); unlink(); }

    private class Bar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Bar() { super(ctx); }

        @Override
        protected void onDraw(Canvas c) {
            float k = getWidth() / 1920f;
            c.scale(k, k);
            if (focus) { // 焦点在这条上时把控制中心压暗，免得看着像有两个选中
                p.setColor(0x73000000);
                c.drawRoundRect(1256, 48, 1853, 581, 40, 40, p);
            }
            r.set(1256, 595, 1853, 701);
            p.setColor(0xF2443A36);
            c.drawRoundRect(r, 40, 40, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2);
            p.setColor(0x40FFFFFF);
            c.drawRoundRect(r, 40, 40, p);
            p.setStyle(Paint.Style.FILL);
            r.inset(20, 14);
            p.setColor(focus ? 0xFFF6F4F8 : 0x14FFFFFF);
            c.drawRoundRect(r, 28, 28, p);
            int ink = focus ? 0xFF1E1B22 : 0xFFFFFFFF;
            float y = r.centerY(), x = 1318;
            p.setColor(ink);
            c.drawCircle(x, y, 8, p); // 小太阳
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3.5f);
            p.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4;
                c.drawLine(x + (float) Math.cos(a) * 13, y + (float) Math.sin(a) * 13, x + (float) Math.cos(a) * 18, y + (float) Math.sin(a) * 18, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(ink & 0xFFFFFF | 0x40000000);
            c.drawRoundRect(1376, y - 6, 1682, y + 6, 6, 6, p);
            p.setColor(focus ? 0xFFFF9F43 : 0xFFFFFFFF);
            if (level > 0) c.drawRoundRect(1376, y - 6, 1376 + 306 * level / 100f, y + 6, 6, 6, p);
            p.setColor(ink);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.RIGHT);
            p.setTextSize(28);
            c.drawText(level == 0 ? (Lang.korean() ? "끄기" : "熄灯") : level + "%", 1796, y + 10, p);
            p.setTextAlign(Paint.Align.LEFT);
        }
    }
}
