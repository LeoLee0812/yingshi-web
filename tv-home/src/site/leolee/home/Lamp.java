package site.leolee.home;

import android.content.Context;
import android.util.Log;

/**
 * 投影仪的灯和睡眠定时。系统设置里的「亮度」只改画面明暗，真正的灯在 /sys/class/projector/misc/bl_value（出厂 85），
 * 只有 root 能写，所以借本机 ADB。这里一律用 0 到 100，100 就是出厂亮度，0 是熄灯听歌。
 * 每次开机都是最亮：头天晚上睡前调暗的，不带到第二天。睡眠定时到点前最后一分钟灯慢慢暗下去，然后进待机。
 * 新一点的固件拿不到 root：灯走 Beam，只有标准和省电两档；自动对焦改成打开系统的对焦页。
 */
final class Lamp {
    private static final int FACTORY = 85;
    static final int[] STEPS = {0, 5, 10, 20, 30, 40, 50, 60, 70, 80, 90, 100};
    private static Lamp one;
    private final Context ctx;
    private volatile int level; // 按键线程也要看它是不是熄着
    private static final int SAVING = 60; // 省电档：灯 50，约等于出厂亮度的六成
    private boolean boosted, root, beam;
    Runnable watch; // 控制中心开着时，数字变了叫它重画

    static Lamp get(Context c) { return one != null ? one : (one = new Lamp(c.getApplicationContext())); }

    private Lamp(Context c) { ctx = c; level = Store.sp(c).getInt("lamp", 100); root = Store.sp(c).getBoolean("root", true); }

    boolean root() { return root; }

    /** 没有 root，但还能在标准和省电两档之间换 */
    boolean twoStep() { return !root && beam; }

    /** 问一声有没有 root。连不上 ADB 时说明不了什么，保持原来的判断 */
    void probe() {
        Adb.run(ctx, "su 0 id", 10, got -> {
            if (got == null) return;
            root = got.contains("uid=0") && !Store.sp(ctx).getBoolean("noroot", false); // noroot：在有 root 的机器上假装没有，测试用
            Store.sp(ctx).edit().putBoolean("root", root).apply();
            if (!root) new Thread(() -> {
                int now = Beam.get(ctx);
                UI.main.post(() -> {
                    beam = now > 0;
                    Log.i(UI.TAG, "这台拿不到 root，灯" + (beam ? "分两档调，现在 " + now : "也调不了"));
                    if (beam) restore(); else level = 100;
                    changed();
                });
            }).start();
        });
    }

    int level() { return level; }

    boolean dark() { return level == 0; }

    /** 开机：从最亮开始，头天调暗的作废 */
    void full() { set(100); }

    /** 只是桌面自己重启（装新版、被系统收掉）：接着用刚才的亮度 */
    void restore() {
        level = Store.sp(ctx).getInt("lamp", 100);
        if (twoStep()) { lit = 0; set(level < 80 ? SAVING : 100); } // 这一档系统会存住，睡眠定时压暗过的要亮回来
        else if (level != 100) set(level);
    }

    void step(int d) {
        if (twoStep()) { set(d < 0 ? SAVING : 100); return; }
        int i = 0;
        while (i < STEPS.length - 1 && STEPS[i] < level) i++;
        set(STEPS[Math.max(0, Math.min(STEPS.length - 1, i + d))]);
    }

    void set(int n) {
        level = n;
        if (n > 0) Store.sp(ctx).edit().putInt("lamp", n).apply(); // 熄灯不记，重开机总是亮的
        push(n);
        changed();
    }

    /** 熄灯时按了键：亮回熄灯前那一档 */
    void wake() { set(Store.sp(ctx).getInt("lamp", 100)); }

    private int wanted = -1;
    private volatile int lit; // lit：两档的机器上，灯现在在哪一档

    private void push(int n) {
        if (twoStep()) { beam(n < 80 ? Beam.ECO : Beam.FULL); return; }
        if (!root) return;
        boolean idle = wanted < 0;
        wanted = n;
        if (idle) write();
    }

    private void beam(int mode) {
        if (mode == lit) return;
        lit = mode;
        new Thread(() -> {
            synchronized (Beam.class) {
                if (mode == lit) Log.i(UI.TAG, "灯 → " + (mode == Beam.ECO ? "省电" : "标准") + (Beam.set(ctx, mode) ? "" : "，没调成"));
            }
        }).start();
    }

    /** 连着调时只写最后那一档，不排长队 */
    private void write() {
        int n = wanted, v = n == 0 ? 0 : Math.max(1, Math.round(n * FACTORY / 100f));
        Adb.run(ctx, "su 0 sh -c 'echo " + v + " > /sys/class/projector/misc/bl_value; cat /sys/class/projector/misc/bl_value'", 5, got -> {
            Log.i(UI.TAG, "灯 " + n + "% → " + (got == null ? "没调成" : got.trim()));
            if (wanted != n) write(); else wanted = -1;
        });
    }

    private void changed() { if (watch != null) watch.run(); }

    // ---------- 对焦 ----------

    private final Runnable unboost = () -> { boosted = false; push(level); };

    /** 对焦靠镜头看画面清不清楚，灯太暗它看不准。先开到最亮，ms 毫秒后回到原来的亮度（熄灯的不管） */
    void boost(long ms) {
        if (level == 0 && !boosted) return;
        UI.main.removeCallbacks(unboost);
        if (!boosted && level < 100) { boosted = true; push(100); }
        UI.main.postDelayed(unboost, ms);
    }

    /** 叫一次自动对焦：广播是系统级的，普通 adb 身份也发不了（会报 Permission Denial），要用 root */
    void focus() {
        if (!root) return;
        boost(20000); // 开机头一次要从头到尾扫一遍，十七八秒
        Adb.run(ctx, "su 0 am broadcast -a fengos.intent.action.START_FOCUS -p com.fengmi.projector.imaging");
    }

    // ---------- 睡眠定时 ----------

    long sleepAt() { return Store.sp(ctx).getLong("sleepAt", 0); }

    long left() { return sleepAt() - System.currentTimeMillis(); }

    void sleepIn(int minutes) {
        if (minutes <= 0) {
            Store.sp(ctx).edit().remove("sleepAt").apply();
            level = Store.sp(ctx).getInt("lamp", 100); // 可能已经暗下去一截了，亮回来
            push(level);
        } else Store.sp(ctx).edit().putLong("sleepAt", System.currentTimeMillis() + minutes * 60000L).apply();
        schedule();
        changed();
    }

    /** 开机或服务重启时接上没走完的倒数；已经过点的作废（关过机了） */
    void resume() {
        long left = left();
        if (left <= 0 || left > 61 * 60000L) Store.sp(ctx).edit().remove("sleepAt").apply();
        else schedule();
    }

    private final Runnable tick = this::tick;

    private void schedule() { UI.main.removeCallbacks(tick); if (sleepAt() > 0) UI.main.post(tick); }

    /** 倒数：控制中心开着时每秒刷一下；最后一分钟每 3 秒把灯压暗一点；到点关机 */
    private void tick() {
        if (sleepAt() == 0) return;
        long left = left();
        if (left <= 0) {
            Store.sp(ctx).edit().remove("sleepAt").apply();
            off();
            return;
        }
        if (left < 60000) {
            int keep = Store.sp(ctx).getInt("lamp", 100), dim = Math.max(1, Math.round(keep * left / 60000f));
            if (level > 0 && dim < level) { level = dim; push(dim); } // 熄着灯就不管；不记进设置
        }
        changed();
        UI.main.postDelayed(tick, watch != null ? 1000 : left < 60000 ? 3000 : Math.min(left - 59000, 60000));
    }

    /** 跟按遥控器电源键一样，进待机 */
    void off() { Adb.run(ctx, "input keyevent 26"); }
}
