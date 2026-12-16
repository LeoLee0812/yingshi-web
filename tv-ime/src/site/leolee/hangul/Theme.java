package site.leolee.hangul;

import android.content.Context;
import java.util.Calendar;

/**
 * 整个桌面用哪套主题：0 像素小家伙 1 吉伊卡哇 2 噜噜噜妹 3 圣诞（只在 12 月 1 到 26 日），-1 每天轮换。
 * 在桌面或影视里选过就一直用，两边同步；轮换的算法跟网页、tv-clean 的 Stickers.cover() 一致。
 */
class Theme {
    static final int AUTO = -1, XMAS = 3;

    static boolean christmas() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.MONTH) == Calendar.DECEMBER && c.get(Calendar.DAY_OF_MONTH) <= 26;
    }

    /** 人选的是哪个；圣诞过了，选的圣诞就不算了 */
    static int picked(Context c) {
        int n = c.getSharedPreferences("guard", Context.MODE_PRIVATE).getInt("theme", AUTO);
        return n == XMAS && !christmas() ? AUTO : n;
    }

    static int now(Context c) {
        int n = picked(c);
        if (n != AUTO) return n;
        long ms = System.currentTimeMillis();
        return christmas() ? XMAS : (int) ((ms + java.util.TimeZone.getDefault().getOffset(ms)) / 86400000L % 3);
    }

    /** 影视打开时自己来问（ThemeProvider），不用通知它：固件不让后台叫醒别的 App */
    static void pick(Context c, int n) { c.getSharedPreferences("guard", Context.MODE_PRIVATE).edit().putInt("theme", n).apply(); }
}
