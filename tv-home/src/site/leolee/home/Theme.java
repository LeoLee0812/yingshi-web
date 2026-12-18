package site.leolee.home;

import android.content.Context;
import java.util.Calendar;

/**
 * 整个桌面用哪套主题，编号跟影视、相册里的一致：1 吉伊卡哇，3 圣诞（只在 12 月 1 到 26 日），4 风景 · 照片（必应壁纸）。
 * 没选过：圣诞季用圣诞，平时用风景 · 照片。
 */
final class Theme {
    static final int CHII = 1, XMAS = 3, SCENE = 4;

    private Theme() { }

    static boolean christmas() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.MONTH) == Calendar.DECEMBER && c.get(Calendar.DAY_OF_MONTH) <= 26;
    }

    static int now(Context c) {
        int n = Store.sp(c).getInt("theme", -1);
        if (n == CHII || n == SCENE || n == XMAS && christmas()) return n;
        return christmas() ? XMAS : SCENE;
    }

    static void pick(Context c, int n) { Store.sp(c).edit().putInt("theme", n).apply(); }

    static int[] all() { return christmas() ? new int[] {SCENE, XMAS, CHII} : new int[] {SCENE, CHII}; }

    static String name(int n) {
        return n == CHII ? Lang.t("吉伊卡哇", "치이카와") : n == XMAS ? Lang.t("圣诞节", "크리스마스") : Lang.t("风景 · 照片", "풍경 · 사진");
    }

    /** 圣诞主题的飘雪、彩灯和音乐，可以单独关 */
    static boolean festive(Context c) { return Store.sp(c).getBoolean("festive", true); }
}
