package site.leolee.home;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;
import fengmi.hardware.BinderCursor;

/**
 * 没有 root 时调灯的路子：峰米的 ProjectorService。要在清单里声明 fengmi.permission.MANAGE_PROJECTOR，普通级别，装上就有。
 * 它只认两档：230 = 标准（灯 85，出厂就是最亮），111 = 省电（灯 50）。写别的数灯不会动。会自己存住，重开机还在。
 * 会卡住线程，别在主线程叫。
 */
final class Beam {
    static final int FULL = 230, ECO = 111;
    private static final String FACE = "fengmi.hardware.display.IProjectorService";
    private static final int SET = 5, GET = 8; // IProjectorService 里的 setProjectorBrightness、getProjectorBrightness
    private static IBinder service;

    private Beam() { }

    /** 现在是哪一档，叫不动返回 -1 */
    static int get(Context c) { return call(c, GET, 0); }

    static boolean set(Context c, int mode) { return call(c, SET, mode) >= 0 && get(c) == mode; }

    private static synchronized int call(Context c, int code, int v) {
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            if (service == null || !service.isBinderAlive()) service = find(c);
            if (service == null) return -1;
            in.writeInterfaceToken(FACE);
            if (code == SET) in.writeInt(v);
            service.transact(code, in, out, 0);
            out.readException();
            return out.readInt();
        } catch (Exception e) {
            Log.w(UI.TAG, "投影服务叫不动", e);
            return -1;
        } finally { in.recycle(); out.recycle(); }
    }

    private static IBinder find(Context c) {
        try (Cursor q = c.getContentResolver().query(Uri.parse("content://com.fengmi.binder.service/binder"), null, null, new String[] {"ProjectorService"}, null)) {
            if (q == null) return null;
            Bundle b = q.getExtras();
            b.setClassLoader(Beam.class.getClassLoader());
            BinderCursor.BinderParcelable p = b.getParcelable("binder");
            return p == null ? null : p.binder;
        }
    }
}
