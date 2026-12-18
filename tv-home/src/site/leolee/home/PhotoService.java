package site.leolee.home;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/** 相册 App 删照片走这里：动作是 delete:照片名。要验签名，别的 App 叫不动 */
public class PhotoService extends Service {
    @Override
    public IBinder onBind(Intent i) {
        String a = String.valueOf(i.getAction());
        if (a.startsWith("delete:")) {
            Cloud c = new Cloud(getApplicationContext());
            c.delete(a.substring(7));
            UI.work(() -> { try { c.poll(); } catch (Exception e) { Log.w(UI.TAG, "云端下次再删：" + e); } });
            Desk d = HomeActivity.desk;
            if (d != null) d.library(); // 桌面上正挂着这张的话马上换掉
        }
        return new Binder();
    }
}
