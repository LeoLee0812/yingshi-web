package site.leolee.clean;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.util.Log;

/**
 * 调投影仪的灯。系统设置里的「亮度」只改画面明暗，真正的灯在 /sys/class/projector/misc/bl_value（出厂 85），
 * 只有 root 能写，所以借本机 ADB。按键守护绑定后发消息，what 就是 0 到 100。
 * 断电重开会回到 85，由按键守护开机时再发一次。
 */
public class LampService extends Service {
    private static final int FACTORY = 85;
    private HandlerThread thread;
    private Messenger door;

    @Override
    public void onCreate() {
        thread = new HandlerThread("lamp");
        thread.start();
        door = new Messenger(new Handler(thread.getLooper()) {
            @Override public void handleMessage(Message m) {
                if (m.what < 0 || m.what > 100) return;
                for (int i = 0; i < 5; i++) {
                    try {
                        int v = m.what == 0 ? 0 : Math.max(1, Math.round(m.what * FACTORY / 100f));
                        String got = new LocalAdb(LampService.this).shell("su 0 sh -c 'echo " + v + " > /sys/class/projector/misc/bl_value; cat /sys/class/projector/misc/bl_value'", 5555).trim();
                        Log.i("YJClean", "灯 " + m.what + "% → " + got);
                        return;
                    } catch (Exception e) {
                        Log.w("YJClean", "灯没调成，再试：" + e); // 刚开机时 adbd 可能还没起来
                        try { Thread.sleep(2000); } catch (InterruptedException x) { return; }
                    }
                }
            }
        });
    }

    @Override public IBinder onBind(Intent i) { return door.getBinder(); }

    @Override public void onDestroy() { thread.quitSafely(); }
}
