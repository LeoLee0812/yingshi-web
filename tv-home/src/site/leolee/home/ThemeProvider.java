package site.leolee.home;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/**
 * 别的 App 来问话：影视和相册问 call("theme") 现在是哪套主题，返回 n；
 * 键盘 App 告诉 call("dictating", "1"/"0") 正不正在听写，按键守护靠它决定语音键给不给。
 */
public class ThemeProvider extends ContentProvider {
    static volatile boolean dictating;

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle b = new Bundle();
        if ("dictating".equals(method)) { dictating = "1".equals(arg); return b; }
        Context c = getContext();
        b.putInt("n", c == null ? -2 : Theme.now(c));
        return b;
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
