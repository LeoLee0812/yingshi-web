package site.leolee.hangul;

import android.content.Context;
import java.util.Calendar;

/**
 * 整个桌面用哪套主题：1 吉伊卡哇 3 圣诞（只在 12 月 1 到 26 日）4 风景 · 照片（必应壁纸当底，只贴我们的照片）。
 * 0 像素小家伙、2 噜噜噜妹 12-17 按用户要求下掉了，以前选过它们或「每天轮换」(-1) 的一律当没选。
 * 没选过：圣诞季用圣诞，平时用风景 · 照片。跟 tv-clean 的 Stickers.cover() 一致。
 */
class Theme {
    static final int AUTO = -1, CHII = 1, XMAS = 3, SCENE = 4;

    static boolean christmas() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.MONTH) == Calendar.DECEMBER && c.get(Calendar.DAY_OF_MONTH) <= 26;
    }

    /** 人选的是哪个；圣诞过了，选的圣诞就不算了 */
    static int picked(Context c) {
        int n = c.getSharedPreferences("guard", Context.MODE_PRIVATE).getInt("theme", AUTO);
        return n == CHII || n == SCENE || n == XMAS && christmas() ? n : AUTO;
    }

    static int now(Context c) {
        int n = picked(c);
        if (n != AUTO) return n;
        return christmas() ? XMAS : SCENE;
    }

    /** 影视打开时自己来问（ThemeProvider），不用通知它：固件不让后台叫醒别的 App */
    static void pick(Context c, int n) { c.getSharedPreferences("guard", Context.MODE_PRIVATE).edit().putInt("theme", n).apply(); }
}
