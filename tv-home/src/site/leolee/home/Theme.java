package site.leolee.home;

import android.content.Context;
import java.util.Calendar;

/**
 * 整个桌面用哪套主题，编号跟影视、相册里的一致：1 吉伊卡哇，3 圣诞（只在 12 月 1 到 26 日），4 风景 · 照片（必应壁纸），
 * 5 元旦（只在 12 月 27 到 1 月 3 日）。没选过或者选的那套过季了：节日里用节日那套，平时用风景 · 照片。
 */
final class Theme {
    static final int CHII = 1, XMAS = 3, SCENE = 4, NEWYEAR = 5;

    private Theme() { }

    /** 现在是哪个节：XMAS、NEWYEAR，平时是 0 */
    static int season() {
        Calendar c = Calendar.getInstance();
        int m = c.get(Calendar.MONTH), d = c.get(Calendar.DAY_OF_MONTH);
        return m == Calendar.DECEMBER ? d <= 26 ? XMAS : NEWYEAR : m == Calendar.JANUARY && d <= 3 ? NEWYEAR : 0;
    }

    static int now(Context c) {
        int n = Store.sp(c).getInt("theme", -1), s = season();
        if (n == CHII || n == SCENE || n == s && s != 0) return n;
        return s != 0 ? s : SCENE;
    }

    static void pick(Context c, int n) { Store.sp(c).edit().putInt("theme", n).apply(); }

    static int[] all() { return season() != 0 ? new int[] {SCENE, season(), CHII} : new int[] {SCENE, CHII}; }

    static String name(int n) {
        return n == CHII ? Lang.t("吉伊卡哇", "치이카와") : n == XMAS ? Lang.t("圣诞节", "크리스마스") : n == NEWYEAR ? Lang.t("元旦", "새해") : Lang.t("风景 · 照片", "풍경 · 사진");
    }

    /** 用着节日主题，装饰也开着 */
    static boolean decorated(Context c) { int n = now(c); return (n == XMAS || n == NEWYEAR) && festive(c); }

    /** 元旦主题时接在日期后面的一句：离新年几天，到了就拜年。别的主题是空的 */
    static String wish(Context c) {
        if (now(c) != NEWYEAR) return "";
        Calendar t = Calendar.getInstance();
        if (t.get(Calendar.MONTH) == Calendar.JANUARY) return Lang.t("新年快乐", "새해 복 많이 받으세요");
        int left = 32 - t.get(Calendar.DAY_OF_MONTH), y = t.get(Calendar.YEAR) + 1;
        return Lang.t("离 " + y + " 还有 " + left + " 天", y + "년까지 D-" + left);
    }

    /** 节日主题的飘落物、彩灯灯笼和音乐，可以单独关 */
    static boolean festive(Context c) { return Store.sp(c).getBoolean("festive", true); }
}
