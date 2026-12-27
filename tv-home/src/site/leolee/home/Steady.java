package site.leolee.home;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.system.Os;
import android.util.Log;
import java.io.File;

/**
 * WiFi 防断网。家里两个路由节点会催投影仪换节点（802.11v），这块网卡一换就断，几秒到几分钟连不回来。
 * 让系统的 wpa_supplicant 不理这种请求（disable_btm）。它只记在内存里，开机、关开 WiFi 都会丢，所以每次 WiFi 开启后连上就补设一次。
 * 补设要 root：借本机 ADB 用 app_process 跑这个类的 main，跑完就退出。
 */
final class Steady {
    private static final String DIR = "/data/vendor/wifi/wpa/sockets/";
    private static boolean done;

    private Steady() { }

    /** WiFi 关了，下次连上要重新设 */
    static void lost() { done = false; }

    static void apply(Context c) {
        if (done) return;
        done = true;
        Adb.run(c, "su 0 sh -c 'CLASSPATH=" + c.getPackageCodePath() + " app_process / site.leolee.home.Steady 2>&1'", 10, got -> {
            boolean ok = got != null && got.contains("disable_btm=1");
            if (!ok) done = false; // 下次连上再试
            Log.i(UI.TAG, "WiFi 防断网：" + (ok ? "设好了" : "没设成 " + got));
        });
    }

    public static void main(String[] a) throws Exception {
        String me = DIR + "leo_steady";
        new File(me).delete();
        try (LocalSocket s = new LocalSocket(LocalSocket.SOCKET_DGRAM)) {
            s.bind(new LocalSocketAddress(me, LocalSocketAddress.Namespace.FILESYSTEM));
            Os.chmod(me, 0777); // 对面是 wifi 用户，要能回话
            s.connect(new LocalSocketAddress(DIR + "wlan0", LocalSocketAddress.Namespace.FILESYSTEM));
            s.setSoTimeout(3000);
            ask(s, "SET disable_btm 1");
            System.out.println("disable_btm=" + ask(s, "GET disable_btm"));
        } finally { new File(me).delete(); }
        System.exit(0);
    }

    private static String ask(LocalSocket s, String q) throws Exception {
        s.getOutputStream().write(q.getBytes("UTF-8"));
        byte[] b = new byte[256];
        return new String(b, 0, Math.max(0, s.getInputStream().read(b)), "UTF-8").trim();
    }
}
