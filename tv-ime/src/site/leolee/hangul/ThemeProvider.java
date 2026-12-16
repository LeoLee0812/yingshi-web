package site.leolee.hangul;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

/** 影视来问桌面现在是哪套主题：call("theme") 返回 n，已经把「每天轮换」算成具体哪一套 */
public class ThemeProvider extends ContentProvider {
    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle b = new Bundle();
        b.putInt("n", Theme.now(getContext()));
        return b;
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
