package site.leolee.clean;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.util.Log;

/**
 * 每日贴图壁纸和影视封面的入口，都由按键守护绑定触发（它常驻，固件不许后台直接启动服务）：
 * 不带动作 = 回到桌面时看看要不要换；now = 图库更新了立刻换一批；swap = 按了桌面上的「换一批」，不等云端直接换；theme:N = 选了第 N 套主题（-1 每天轮换），壁纸、贴纸、影视封面一起换
 */
public class StickerService extends Service {
    /** 相册 App 用的入口：动作是 delete:照片名。单开一个是因为要验签名，别的 App 叫不动 */
    public static class Delete extends StickerService {
        @Override
        public IBinder onBind(Intent i) {
            String a = String.valueOf(i.getAction());
            if (a.startsWith("delete:")) { new Cloud(getApplicationContext()).delete(a.substring(7)); run(false, true); }
            return new Binder();
        }
    }

    private static boolean busy, again, nowAgain, cloudAgain;

    @Override
    public IBinder onBind(Intent i) {
        String a = String.valueOf(i.getAction());
        if (a.startsWith("theme:")) { Stickers.theme(this, Integer.parseInt(a.substring(6))); run(true, false); }
        else run("now".equals(a) || "swap".equals(a), !"swap".equals(a));
        return new Binder();
    }

    void run(boolean now, boolean cloud) {
        // 正忙着时又有人叫：记下来，忙完补一次
        synchronized (StickerService.class) { if (busy) { again = true; cloudAgain |= cloud; nowAgain |= now; return; } busy = true; }
        new Thread(() -> {
            boolean fresh = now;
            if (cloud) try { if (new Cloud(getApplicationContext()).poll() > 0) fresh = true; } // 云端来了新照片，马上换一批
            catch (Throwable e) { Log.w("YJSticker", "云端的照片这次没拉成，下次再试：" + e); }
            try { new Stickers(getApplicationContext()).run(fresh); }
            catch (Throwable e) { Log.w("YJSticker", "贴图壁纸没换成，下次回桌面再试", e); }
            finally {
                boolean more, n, c;
                synchronized (StickerService.class) {
                    more = again; n = nowAgain; c = cloudAgain;
                    busy = again = nowAgain = cloudAgain = false;
                }
                if (more) run(n, c);
            }
        }, "stickers").start();
    }
}
