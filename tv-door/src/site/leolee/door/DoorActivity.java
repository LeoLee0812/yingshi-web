package site.leolee.door;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.Collections;

/**
 * 两个大按钮：打开安卓原生的「关于」页（连按版本号进开发者模式），打开「开发者选项」（开 USB 调试）。
 * 做完哪步哪步打勾；最下面写着这台投影仪的地址。两步都好了，电脑上的安装脚本会自己接着往下走。
 */
public class DoorActivity extends Activity {
    private static final String SET = "com.android.tv.settings";
    private final Handler ui = new Handler();
    private TextView title, address, one, two;
    private View first, second;
    private boolean moved, gone;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout page = column();
        page.setPadding(dp(64), dp(40), dp(64), dp(32));
        page.setBackgroundColor(0xFF12151C);
        title = text("", 30, 0xFFFFFFFF, true);
        page.addView(title);
        page.addView(text("按顺序做，每一步做完按「返回」回到这里。", 17, 0xB3FFFFFF, false), gap(4));
        first = card("1", "打开「关于」页", "进去后一直按「下」到最底，停在「内部版本号」上，连按 10 下确认键，\n出现「开发者模式」的提示就成了，按返回。别在「重新启动」上按确认。", v -> go(".about.AboutActivity", Settings.ACTION_DEVICE_INFO_SETTINGS));
        one = first.findViewWithTag("state");
        page.addView(first, gap(22));
        second = card("2", "打开「开发者选项」", "进去后按 6 次「下」，停在「USB 调试」上，按确认键打开，弹窗选「确定」，\n按返回。第一行的总开关别关。", v -> go(".system.development.DevelopmentActivity", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        two = second.findViewWithTag("state");
        page.addView(second, gap(14));
        address = text("", 22, 0xFFFFD37A, true);
        page.addView(address, gap(24));
        setContentView(page);
        first.requestFocus();
    }

    @Override protected void onResume() { super.onResume(); gone = false; look.run(); }
    @Override protected void onPause() { super.onPause(); gone = true; ui.removeCallbacks(look); }

    /** 每秒看一眼两步做到哪了 */
    private final Runnable look = new Runnable() {
        @Override public void run() {
            boolean dev = on(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED), adb = on(Settings.Global.ADB_ENABLED);
            state(one, dev);
            state(two, adb);
            if (dev && !moved) { moved = true; second.requestFocus(); }
            title.setText(adb ? "好了，回电脑上接着看" : "两步打开 USB 调试");
            new Thread(() -> {
                String ip = ip();
                boolean open = open();
                ui.post(() -> address.setText(ip == null ? "还没连上网，先去连 Wi-Fi" : "这台投影仪的地址：" + ip + (open ? "　电脑可以连了" : "")));
            }).start();
            if (!gone) ui.postDelayed(this, 1500);
        }
    };

    private boolean on(String key) { return Settings.Global.getInt(getContentResolver(), key, 0) == 1; }

    private void state(TextView v, boolean ok) {
        v.setText(ok ? "✓ 已打开" : "还没做");
        v.setTextColor(ok ? 0xFF6FE08A : 0x80FFFFFF);
    }

    private void go(String cls, String backup) {
        try { startActivity(new Intent().setComponent(new ComponentName(SET, SET + cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (RuntimeException e) {
            try { startActivity(new Intent(backup).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (RuntimeException x) { title.setText("这台机器上打不开这一页：" + x.getMessage()); ui.removeCallbacks(look); }
        }
    }

    private static String ip() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || !n.getName().startsWith("wlan") && !n.getName().startsWith("eth")) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) if (a instanceof Inet4Address) return a.getHostAddress();
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static boolean open() {
        try (Socket s = new Socket()) { s.connect(new InetSocketAddress("127.0.0.1", 5555), 400); return true; } catch (Exception e) { return false; }
    }

    // ---------- 摆东西 ----------

    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }

    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }

    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(top);
        return p;
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private View card(String n, String name, String how, View.OnClickListener act) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(22), dp(16), dp(22), dp(16));
        row.setFocusable(true);
        row.setClickable(true);
        row.setOnClickListener(act);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, box(0xFF2D62F0, 0xFFFFFFFF));
        bg.addState(new int[0], box(0xFF232835, Color.TRANSPARENT));
        row.setBackground(bg);
        row.addView(text(n, 34, 0xFFFFFFFF, true), new LinearLayout.LayoutParams(dp(44), LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout mid = column();
        mid.addView(text(name, 22, 0xFFFFFFFF, true));
        mid.addView(text(how, 16, 0xD9FFFFFF, false), gap(4));
        row.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView st = text("", 18, 0x80FFFFFF, true);
        st.setTag("state");
        row.addView(st);
        return row;
    }

    private GradientDrawable box(int fill, int line) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(16));
        g.setStroke(dp(2), line);
        return g;
    }
}
