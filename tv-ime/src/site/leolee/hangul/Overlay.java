package site.leolee.hangul;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.PixelFormat;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;

/** 盖在桌面上的全屏画面：不收焦点、不挡遥控器，按键由 KeyGuard 转过来 */
class Overlay {
    static boolean add(AccessibilityService c, View v) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        try { ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).addView(v, lp); return true; }
        catch (RuntimeException e) { Log.w("HangulGuard", "盖层没挂上", e); return false; }
    }

    static void remove(AccessibilityService c, View v) {
        if (v == null) return;
        try { ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).removeViewImmediate(v); } catch (RuntimeException ignored) { }
    }
}
