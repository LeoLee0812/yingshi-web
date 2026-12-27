package site.leolee.home;

import android.content.Context;

/** 家庭版只有一套：必应每天的风景 */
final class Theme {
    static final int XMAS = 3, SCENE = 4;

    private Theme() { }

    static int now(Context c) { return SCENE; }

    static void pick(Context c, int n) { }

    static boolean decorated(Context c) { return false; }

    static String wish(Context c) { return ""; }
}
