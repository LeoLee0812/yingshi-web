package site.leolee.home;

import android.view.KeyEvent;

/**
 * 把遥控器的原始按键变成几件事：移动（按住会连着动，限了速，动画跟得上）、点确认、长按确认、返回。
 * 桌面自己和浮在别的 App 上的控制中心共用。
 */
final class Remote {
    interface Target {
        /** held 是这个键已经按住多久（毫秒），第一下是 0 */
        void move(int key, long held);
        void click();
        void hold();
        void back();
    }

    private static final long HOLD = 520, STEP = 105;
    private final Target to;
    private int down; // 正按着、归我们管的键
    private long stepped;
    private boolean fired;

    Remote(Target t) { to = t; }

    void reset() { down = 0; }

    /** 归桌面管的键：方向、确认、返回 */
    static boolean mine(int k) {
        return UI.ok(k) || k >= KeyEvent.KEYCODE_DPAD_UP && k <= KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE;
    }

    /** 返回 false 表示这个键不归桌面管（音量、电源这些） */
    boolean key(KeyEvent e) {
        int k = e.getKeyCode();
        boolean ok = UI.ok(k), arrow = k >= KeyEvent.KEYCODE_DPAD_UP && k <= KeyEvent.KEYCODE_DPAD_RIGHT;
        if (!mine(k)) return false;
        long now = e.getEventTime(), held = now - e.getDownTime();
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (e.getRepeatCount() == 0) {
                down = k;
                fired = false;
                stepped = now;
                if (arrow) to.move(k, 0);
                else if (!ok) to.back();
            } else if (k != down) return true; // 上一个画面里按下没松开的，不算
            else if (arrow && now - stepped >= STEP) { stepped = now; to.move(k, Math.max(1, held)); }
            else if (ok && !fired && held >= HOLD) { fired = true; to.hold(); }
        } else if (k == down) {
            down = 0;
            if (ok && !fired && !e.isCanceled()) to.click();
        }
        return true;
    }
}
