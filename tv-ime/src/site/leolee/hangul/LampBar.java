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
 * 下面再接一条「睡眠」：在亮度条上按「下」到它，左右像滚轮一样一分钟一格（最长 60 分钟，按住连滚，
 * 5/10/15/30/60 这几个常用值会稍微顿一下），停手 2 秒就开始倒数；最后一分钟灯慢慢暗下去，到点关机。
 */
class LampBar {
    private static final int[] STEPS = {0, 5, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100};
    private final AccessibilityService ctx;
    private final SharedPreferences sp;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Bar view;
    private boolean focus;
    private int row; // 选中的是哪一条：0 亮度，1 睡眠
    private int pick; // 睡眠滚轮上正在选的分钟数，0 是关
    private long held; // 上次在常用值上顿住的时间
    private static final int[] STOPS = {5, 10, 15, 30, 60};
    private int level;
    private Messenger lamp;
    private final java.util.ArrayList<Integer> waiting = new java.util.ArrayList<>(); // 服务还没连上时先排着（调亮、对焦可能连着来）

    private final ServiceConnection link = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            lamp = new Messenger(b);
            java.util.List<Integer> q = new java.util.ArrayList<>(waiting);
            waiting.clear();
            for (int v : q) push(v);
        }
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

    // ---------- 睡眠定时 ----------

    private long sleepAt() { return sp.getLong("sleepAt", 0); }

    /** 开机或服务重启时接上没走完的倒数；已经过点的作废（关过机了） */
    void resume() {
        long left = sleepAt() - System.currentTimeMillis();
        if (left <= 0 || left > 61 * 60000L) sp.edit().remove("sleepAt").apply();
        else schedule();
    }

    private final Runnable start = this::begin;

    /** 停手 2 秒：按滚轮上的分钟数开始倒数，滚到「关」就取消 */
    private void begin() {
        if (pick <= 0) sp.edit().remove("sleepAt").apply();
        else sp.edit().putLong("sleepAt", System.currentTimeMillis() + pick * 60000L).apply();
        schedule();
        if (view != null) view.invalidate();
    }

    private final Runnable tick = this::tick;

    private void schedule() { ui.removeCallbacks(tick); if (sleepAt() > 0) ui.post(tick); }

    /** 倒数：亮着条时每秒刷一下；最后一分钟每 3 秒把灯压暗一点；到点关机 */
    private void tick() {
        long at = sleepAt(), left = at - System.currentTimeMillis();
        if (at == 0) return;
        if (left <= 0) {
            sp.edit().remove("sleepAt").apply();
            pick = 0;
            push(LAMP_SLEEP);
            return;
        }
        if (left < 60000) {
            int keep = sp.getInt("lamp", 100), dim = Math.max(1, Math.round(keep * left / 60000f));
            if (level > 0 && dim < level) { level = dim; push(dim); } // 熄着灯就不管；不记进设置，开机还是原来的亮度
        }
        if (view != null) view.invalidate();
        ui.postDelayed(tick, view != null ? 1000 : left < 60000 ? 3000 : Math.min(left - 59000, 60000));
    }

    private static final int LAMP_SLEEP = 200; // 跟 tv-clean 的 LampService.SLEEP 一致

    private void wheel(int k, boolean repeat) {
        int d = k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
        long now = android.os.SystemClock.uptimeMillis();
        boolean stop = false;
        for (int s0 : STOPS) if (pick == s0) stop = true;
        if (repeat && stop && now - held < 450) return; // 按住连滚时，在常用值上顿一下
        int next = Math.max(0, Math.min(60, pick + d));
        if (next == pick) return;
        pick = next;
        for (int s0 : STOPS) if (pick == s0) held = now;
        ui.removeCallbacks(start);
        ui.postDelayed(start, 2000);
        if (view != null) view.invalidate();
    }

    boolean dark() { return level == 0; }

    /** 开机后灯会回到出厂亮度，把上次调的补上；没调过就不管 */
    void restore() {
        level = sp.getInt("lamp", 100);
        if (level != 100) set(level);
    }

    // ---------- 对焦时临时开亮 ----------
    private boolean boosted;
    private final Runnable unboost = () -> { boosted = false; push(level); };

    /** 对焦靠镜头看画面清不清楚，灯太暗它看不准。对焦这段时间先开到最亮，ms 毫秒后回到原来的亮度（熄灯的不管） */
    void boost(long ms) {
        if (level == 0 && !boosted) return;
        ui.removeCallbacks(unboost);
        if (!boosted && level < 100) { boosted = true; push(100); }
        ui.postDelayed(unboost, ms);
    }

    /** 先开亮再叫自动对焦（tv-clean 的 LampService.FOCUS = 201） */
    void focusNow() { boost(14000); push(201); }

    /** 熄灯时按了键：亮回熄灯前那一档 */
    void wake() { set(sp.getInt("lamp", 100)); }

    void show() {
        if (view != null) return;
        Bar v = new Bar();
        if (Overlay.add(ctx, v)) { view = v; focus = false; row = 0; refresh(); }
    }

    void hide() {
        Overlay.remove(ctx, view);
        view = null;
        focus = false;
    }

    void focus(boolean on) { focus = on; row = 0; if (view != null) view.invalidate(); }

    /** 选中时的按键。返回 false 交给控制中心（返回键照常关掉它） */
    boolean key(int k) { return key(k, false); }

    boolean key(int k, boolean repeat) {
        if (row == 1) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) wheel(k, repeat);
            else if (k == KeyEvent.KEYCODE_DPAD_UP) { row = 0; view.invalidate(); }
            else if (k == KeyEvent.KEYCODE_BACK) { hide(); return false; }
            return true;
        }
        if (k == KeyEvent.KEYCODE_DPAD_DOWN) { // 亮度条下面是睡眠
            row = 1;
            long left = sleepAt() - System.currentTimeMillis();
            pick = left > 0 ? (int) Math.min(60, (left + 59999) / 60000) : 0;
            view.invalidate();
            return true;
        }
        if (repeat) return true;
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
        if (lamp != null) try { lamp.send(Message.obtain(null, n)); return; } catch (RemoteException e) { unlink(); }
        if (n <= 100) waiting.removeIf(v -> v <= 100); // 亮度只留最新一档，关机、对焦照排
        boolean first = waiting.isEmpty();
        waiting.add(n);
        if (!first) return;
        ctx.bindService(new Intent().setClassName("site.leolee.clean", "site.leolee.clean.LampService"), link, Context.BIND_AUTO_CREATE);
    }

    private void unlink() {
        lamp = null;
        try { ctx.unbindService(link); } catch (IllegalArgumentException ignored) { }
    }

    void destroy() { hide(); ui.removeCallbacksAndMessages(null); unlink(); }

    /** 条亮着时倒数每秒刷新 */
    private void refresh() { if (sleepAt() > 0) schedule(); }

    private class Bar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Bar() { super(ctx); }

        @Override
        protected void onDraw(Canvas c) {
            float k = getWidth() / 1920f;
            c.scale(k, k);
            sleep(c);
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
            boolean mine = focus && row == 0;
            p.setColor(mine ? 0xFFF6F4F8 : 0x14FFFFFF);
            c.drawRoundRect(r, 28, 28, p);
            int ink = mine ? 0xFF1E1B22 : 0xFFFFFFFF;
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
            p.setColor(mine ? 0xFFFF9F43 : 0xFFFFFFFF);
            if (level > 0) c.drawRoundRect(1376, y - 6, 1376 + 306 * level / 100f, y + 6, 6, 6, p);
            p.setColor(ink);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.RIGHT);
            p.setTextSize(28);
            c.drawText(level == 0 ? (Lang.korean() ? "끄기" : "熄灯") : level + "%", 1796, y + 10, p);
            p.setTextAlign(Paint.Align.LEFT);
        }

        /** 亮度条下面的睡眠条：没选中时只显示状态；选中时中间是滚轮，左右两边淡淡露出前后的分钟数 */
        private void sleep(Canvas c) {
            boolean ko = Lang.korean(), mine = focus && row == 1;
            long left = sleepAt() - System.currentTimeMillis();
            r.set(1256, 715, 1853, 821);
            p.setColor(0xF2443A36);
            c.drawRoundRect(r, 40, 40, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2);
            p.setColor(0x40FFFFFF);
            c.drawRoundRect(r, 40, 40, p);
            p.setStyle(Paint.Style.FILL);
            r.inset(20, 14);
            p.setColor(mine ? 0xFFF6F4F8 : 0x14FFFFFF);
            c.drawRoundRect(r, 28, 28, p);
            int ink = mine ? 0xFF1E1B22 : 0xFFFFFFFF;
            float y = r.centerY();
            // 月亮
            p.setColor(ink);
            c.drawCircle(1318, y, 15, p);
            p.setColor(mine ? 0xFFF6F4F8 : 0xFF4A403C);
            c.drawCircle(1327, y - 7, 13, p);
            p.setColor(ink);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(28);
            p.setTextAlign(Paint.Align.LEFT);
            c.drawText(ko ? "취침" : "睡眠", 1352, y + 10, p);
            p.setTextAlign(Paint.Align.CENTER);
            if (mine) {
                // 滚轮：中间大字，两边各露两格，越远越淡
                for (int d = -2; d <= 2; d++) {
                    int v = pick + d;
                    if (v < 0 || v > 60) continue;
                    p.setTextSize(d == 0 ? 40 : 28 - Math.abs(d) * 3);
                    p.setColor(d == 0 ? 0xFFFF7A45 : (Math.abs(d) == 1 ? 0x991E1B22 : 0x4D1E1B22));
                    String t = v == 0 ? (ko ? "끄기" : "关") : String.valueOf(v);
                    c.drawText(t, 1600 + d * 78, y + (d == 0 ? 14 : 10), p);
                }
                p.setTextSize(22);
                p.setColor(0x991E1B22);
                if (pick > 0) c.drawText(ko ? "분" : "分钟", 1600 + 40, y + 14, p);
                p.setTextAlign(Paint.Align.LEFT);
                c.drawText("‹", 1440, y + 10, p);
                p.setTextAlign(Paint.Align.RIGHT);
                c.drawText("›", 1800, y + 10, p);
            } else {
                p.setTextAlign(Paint.Align.RIGHT);
                p.setTextSize(28);
                String t = left > 0 ? String.format(java.util.Locale.US, "%d:%02d", left / 60000, left / 1000 % 60) : (ko ? "끄기" : "关");
                p.setColor(left > 0 ? 0xFFFFB27A : 0xB3FFFFFF);
                c.drawText(t, 1796, y + 10, p);
            }
            p.setTextAlign(Paint.Align.LEFT);
        }
    }
}
