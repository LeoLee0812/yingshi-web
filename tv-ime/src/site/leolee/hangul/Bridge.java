package site.leolee.hangul;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/**
 * 桌面（tv-home）的按键守护来叫：
 * toggle 切换韩语键盘和中文输入法，返回 ko：1 换成了韩语，0 换成了中文，没换成就没有这一项；
 * voice + down / up 是语音键按下和松开，返回 mine：这一下归不归键盘管。只认同一把签名的 App。
 */
public class Bridge extends ContentProvider {
    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context c = getContext();
        Bundle b = new Bundle();
        if (c == null || c.getPackageManager().checkSignatures(Binder.getCallingUid(), android.os.Process.myUid()) < 0) return b;
        if ("toggle".equals(method)) {
            Boolean ko = main(() -> Lang.toggleIme(c));
            if (ko != null) b.putInt("ko", ko ? 1 : 0);
        } else if ("voice".equals(method)) {
            if ("up".equals(arg)) Dictation.keyUp();
            else b.putBoolean("mine", Boolean.TRUE.equals(main(() -> Dictation.keyDown() || HangulIme.voiceKey())));
        }
        return b;
    }

    /** 键盘的界面只能在主线程碰 */
    private static <T> T main(Callable<T> job) {
        FutureTask<T> t = new FutureTask<>(job);
        new Handler(Looper.getMainLooper()).post(t);
        try { return t.get(); } catch (Exception e) { return null; }
    }

    /** 开始和结束听写时告诉桌面一声，它才知道语音键该不该来问 */
    static void dictating(Context c, boolean on) {
        new Thread(() -> {
            try { c.getContentResolver().call(Uri.parse("content://site.leolee.home.theme"), "dictating", on ? "1" : "0", null); } catch (RuntimeException ignored) { }
        }).start();
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
