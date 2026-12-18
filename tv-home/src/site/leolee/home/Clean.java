package site.leolee.home;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 一键清理：强停后台的 App，再让系统回收空闲进程，腾了多少内存在底部说一声。
 * 机器只有 1GB 内存，开几个 App 就卡。入口有三个：桌面格子、控制中心、「全部应用」键连按两下。
 */
final class Clean {
    /** 关了会出事的：输入法（被强停后系统会自己换成别的）、投屏要常驻、梯子关了断网 */
    private static final Set<String> KEEP = new HashSet<>(Arrays.asList("com.sohu.inputmethod.sogou.tv", "site.leolee.hangul", "com.hpplay.happyplay.aw", "com.follow.clash", "android"));
    /** 出厂自带、但关掉不影响系统的 App */
    private static final String[] EXTRA = {"com.gitvdemo.video", "com.ktcp.video", "com.tencent.qqmusictv", "com.shafa.market", "com.android.tv.settings", "com.android.packageinstaller", "cn.formovie.fengos.videoplayer"};
    private static boolean busy;

    private Clean() { }

    static void run(Context c0) {
        Context c = c0.getApplicationContext();
        if (busy) return;
        busy = true;
        Hud.say(c, R.drawable.ic_brush_cleaning, Lang.t("正在清理…", "정리하는 중…"), 15000);
        long before = free(c);
        StringBuilder b = new StringBuilder();
        for (ApplicationInfo a : c.getPackageManager().getInstalledApplications(0))
            if ((a.flags & ApplicationInfo.FLAG_SYSTEM) == 0 && !KEEP.contains(a.packageName) && !a.packageName.equals(c.getPackageName())) b.append("am force-stop ").append(a.packageName).append(';');
        for (String p : EXTRA) b.append("am force-stop ").append(p).append(';');
        Adb.run(c, b + "am kill-all", 2, got -> UI.main.postDelayed(() -> {
            busy = false;
            long after = free(c), gain = Math.max(0, after - before);
            Hud.say(c, R.drawable.ic_brush_cleaning, got == null ? Lang.t("清理没成功，再按一次试试", "정리하지 못했어요. 다시 눌러 주세요")
                    : Lang.t("清理好了 · 腾出 " + gain + " MB · 可用 " + after + " MB", "정리 완료 · " + gain + "MB 확보 · 여유 " + after + "MB"), 3200);
        }, 800));
    }

    static long free(Context c) {
        ActivityManager.MemoryInfo i = new ActivityManager.MemoryInfo();
        ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(i);
        return i.availMem / (1024 * 1024);
    }
}
