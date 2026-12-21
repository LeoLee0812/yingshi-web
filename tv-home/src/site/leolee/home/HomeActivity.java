package site.leolee.home;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.KeyEvent;

/** 桌面页面，只管生命周期；东西都在 Desk 里 */
public class HomeActivity extends Activity {
    static volatile Desk desk;
    /** 桌面在不在屏幕上（上面盖着半透明的设置栏也算） */
    static volatile boolean visible;
    /** 桌面在最前面、正收着按键 */
    static volatile boolean resumed;
    /** 从哪一刻开始算「回桌面用了多久」：按键守护收到主页键时记下 */
    static volatile long since;
    private Desk mine;
    private boolean korean;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        UI.init(this);
        getWindow().setBackgroundDrawable(null); // 壁纸自己会铺满，省一层
        fill();
    }

    private void fill() {
        korean = Lang.korean();
        mine = desk = new Desk(this);
        setContentView(mine);
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        if (android.os.SystemClock.uptimeMillis() - since > 3000) since = android.os.SystemClock.uptimeMillis();
        mine.wake();
        mine.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                mine.getViewTreeObserver().removeOnPreDrawListener(this);
                mark("第一帧");
                return true;
            }
        });
    }

    static void mark(String what) { android.util.Log.i(UI.TAG, "回桌面：" + what + " " + (android.os.SystemClock.uptimeMillis() - since) + " 毫秒"); }
    @Override protected void onResume() { super.onResume(); resumed = true; }

    /** 系统忙的时候主页键偶尔会漏给固件，把它的空壳桌面叫到我们前面来：看见是它就马上抢回来 */
    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
        UI.main.postDelayed(this::reclaim, 150);
        UI.main.postDelayed(this::reclaim, 700);
    }

    @SuppressWarnings("deprecation")
    private void reclaim() {
        if (resumed || isDestroyed()) return;
        java.util.List<android.app.ActivityManager.RunningTaskInfo> l = ((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).getRunningTasks(1);
        if (l.isEmpty() || l.get(0).topActivity == null || !Keys.HUSK.equals(l.get(0).topActivity.getClassName())) return;
        android.util.Log.i(UI.TAG, "被空壳桌面顶掉了，抢回来");
        if (Keys.live != null) Keys.live.sweep(6000);
        startActivity(new Intent(Intent.ACTION_MAIN).setClass(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    @Override protected void onStop() { super.onStop(); visible = false; mine.sleep(); }
    @Override protected void onDestroy() { super.onDestroy(); if (desk == mine) desk = null; }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); mine.home(); }

    /** 换了系统语言才整个重摆。遥控器是蓝牙的，睡着再连上也会报一次「键盘变了」，那个不用管 */
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        boolean ko = Lang.korean();
        if (ko == korean) return;
        if (visible) mine.sleep();
        fill();
        if (visible) mine.wake();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) { return mine.remote.key(e) || super.dispatchKeyEvent(e); }

    @Override public void onBackPressed() { } // 桌面没有上一页
}
