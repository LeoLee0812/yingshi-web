package site.leolee.yingshi;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;

/** 桌面现在是哪套主题，跟 tv-ime 的 ThemeProvider 要。没装就返回 -2，按影视自己的算 */
class DeskTheme {
    static int get(Context c) {
        try {
            Bundle b = c.getContentResolver().call(Uri.parse("content://site.leolee.hangul.theme"), "theme", null, null);
            return b == null ? -2 : b.getInt("n", -2);
        } catch (RuntimeException e) { return -2; }
    }
}
