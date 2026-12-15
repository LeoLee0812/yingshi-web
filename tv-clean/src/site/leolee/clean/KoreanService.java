package site.leolee.clean;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/**
 * 给桌面和设置栏加上韩语（见 tv-korean/）：借本机 ADB 跑 /data/local/ko/apply.sh，已经加过就什么也不做。
 * 固件不把开机广播发给第三方 App，所以由韩语输入法里的按键守护（开机必被系统拉起）绑定这个服务来触发。
 */
public class KoreanService extends Service {
    @Override
    public IBinder onBind(Intent intent) {
        // 切了语言：侧边设置栏常驻后台，不会自己换文字，结束它让系统重新拉起
        String cmd = "language".equals(intent.getAction()) ? "su 0 sh -c 'kill $(pidof cn.formovie.fengos.settings)'" : "su 0 sh /data/local/ko/apply.sh 2>&1";
        new Thread(() -> {
            // 刚开机时本机 adbd 可能还没起来，隔几秒再试
            for (int i = 0; i < 10; i++) {
                try {
                    Log.i("YJClean", "韩语：" + new LocalAdb(this).shell(cmd, 5555).trim());
                    return;
                } catch (Exception e) {
                    Log.w("YJClean", "韩语没加上，稍后再试：" + e);
                    try { Thread.sleep(3000); } catch (InterruptedException x) { return; }
                }
            }
        }).start();
        return new Binder();
    }
}
