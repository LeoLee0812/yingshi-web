package site.leolee.clean;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/**
 * 每日贴图壁纸和影视封面的入口，都由按键守护绑定触发（它常驻，固件不许后台直接启动服务）：
 * 不带动作 = 回到桌面时看看要不要换；now = 图库更新了立刻换一批；theme:N = 影视里选了第 N 套主题，封面跟着换
 */
public class StickerService extends Service {
    private static boolean busy;

    @Override
    public IBinder onBind(Intent i) {
        String a = String.valueOf(i.getAction());
        if (a.startsWith("theme:")) Stickers.theme(this, Integer.parseInt(a.substring(6)));
        else run("now".equals(a));
        return new Binder();
    }

    private void run(boolean now) {
        synchronized (StickerService.class) { if (busy) return; busy = true; }
        new Thread(() -> {
            boolean fresh = now;
            try { if (new TgPhotos(getApplicationContext()).poll() > 0) fresh = true; } // 群里来了新照片，马上换一批
            catch (Throwable e) { Log.w("YJSticker", "群里的照片这次没收成，下次再试：" + e); }
            try { new Stickers(getApplicationContext()).run(fresh); }
            catch (Throwable e) { Log.w("YJSticker", "贴图壁纸没换成，下次回桌面再试", e); }
            finally { synchronized (StickerService.class) { busy = false; } }
        }, "stickers").start();
    }
}
