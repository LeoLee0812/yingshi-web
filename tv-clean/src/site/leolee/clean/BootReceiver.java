package site.leolee.clean;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * 开机后把梯子（FlClash）拉起来。系统里也设了「始终开启的 VPN」，这里是第二道保险：
 * 开机 8 秒后（等网络和 Aerial 桌面就绪）用 FlClash 自带的快捷入口发「START」，已经开着就什么也不发生。
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        final PendingResult pr = goAsync();
        final Context app = ctx.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                Intent it = new Intent("com.follow.clash.action.START");
                it.setComponent(new ComponentName("com.follow.clash", "com.follow.clash.QuickActionActivity"));
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                app.startActivity(it);
            } catch (Exception ignored) {
            } finally {
                pr.finish();
            }
        }, 8000);
    }
}
