package site.leolee.clean;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.widget.TextView;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 一键清理：把后台的 App 进程都杀掉，腾内存。
 * 投影仪只有 1GB 内存，开几个 App 就卡；最近任务里的「清空全部」要按好几下遥控器，这里点一下就完事。
 * 不动的：桌面（Aerial，它的守护管主页键）、输入法、系统界面。
 */
public class CleanActivity extends Activity {
    private static final Set<String> KEEP = new HashSet<>();
    static {
        KEEP.add("app.orchard.tv");
        KEEP.add("com.android.systemui");
        KEEP.add("com.sohu.inputmethod.sogou.tv");
        KEEP.add("site.leolee.hangul"); // 韩语输入法：被强停后系统会自动换成别的输入法
        KEEP.add("android");
        KEEP.add("com.hpplay.happyplay.aw"); // 乐播投屏要常驻才能接手机投屏
        KEEP.add("com.follow.clash"); // 梯子：关了就断网
    }
    /** 出厂自带、但关掉不影响系统的 App */
    private static final Set<String> EXTRA = new HashSet<>();
    static {
        String[] x = {"com.gitvdemo.video", "com.ktcp.video", "com.tencent.qqmusictv", "com.shafa.market",
                "com.xiaomi.smarthome.tv", "com.fengos.fmexplorer", "com.android.tv.settings",
                "com.android.packageinstaller", "cn.formovie.fengos.videoplayer"};
        // com.formovie.gsettings、com.formovie.tvinput 不再清：它们被强停后重新拉起会触发一次自动对焦（12-17 用户反馈每次清理完都要重新对焦）
        for (String p : x) EXTRA.add(p);
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 底部居中的一行小胶囊，不挡画面
        boolean ko = "ko".equals(getResources().getConfiguration().locale.getLanguage());
        float dp = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(this);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(15);
        tv.setSingleLine();
        tv.setGravity(Gravity.CENTER);
        tv.setPadding((int) (22 * dp), (int) (10 * dp), (int) (22 * dp), (int) (10 * dp));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#D9101C2E"));
        bg.setCornerRadius(99 * dp);
        tv.setBackground(bg);
        tv.setText(ko ? "정리하는 중…" : "正在清理…");
        setContentView(tv, new android.view.ViewGroup.LayoutParams(-2, -2));
        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.width = lp.height = -2;
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = (int) (28 * dp);
        getWindow().setAttributes(lp);

        new Thread(() -> {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            long before = freeMb(am);
            boolean full = true;
            try {
                // 首选：借本机 ADB 强行停止，和最近任务里「清空全部」一样彻底
                new LocalAdb(this).shell(forceStopScript(), 5555);
            } catch (Exception e) {
                android.util.Log.w("YJClean", "本机 ADB 失败", e);
                // ADB 没开或没授权：退回普通清理，只能清掉闲着的进程
                for (ApplicationInfo ai : getPackageManager().getInstalledApplications(0)) {
                    if (!skip(ai.packageName)) am.killBackgroundProcesses(ai.packageName);
                }
                full = false;
            }
            try { Thread.sleep(800); } catch (InterruptedException ignored) { }
            long after = freeMb(am);
            long got = Math.max(0, after - before);
            String msg = ko ? (full ? "정리 완료 · " : "일부만 정리됨 · ") + got + "MB 확보 · 여유 " + after + "MB"
                    : (full ? "清理好了 · 腾出 " : "只清了一部分 · 腾出 ") + got + " MB · 可用 " + after + " MB";
            runOnUiThread(() -> tv.setText(msg));
            new Handler(getMainLooper()).postDelayed(this::finish, 2500);
        }).start();
    }

    private boolean skip(String p) {
        return KEEP.contains(p) || p.equals(getPackageName()) || p.startsWith("com.android.") || p.startsWith("com.mediatek.")
                || p.startsWith("mstar.") || p.startsWith("cn.formovie.fengos.") || p.startsWith("com.formovie.") || p.startsWith("com.fengmi.");
    }

    /** 强停所有用户装的 App 和几个能关的厂商 App，再让系统回收空闲进程 */
    private String forceStopScript() {
        StringBuilder sb = new StringBuilder();
        for (ApplicationInfo ai : getPackageManager().getInstalledApplications(0)) {
            String p = ai.packageName;
            boolean user = (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
            if ((user && !skip(p)) || EXTRA.contains(p)) sb.append("am force-stop ").append(p).append(";");
        }
        sb.append("am kill-all");
        return sb.toString();
    }

    private static long freeMb(ActivityManager am) {
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.availMem / (1024 * 1024);
    }
}
