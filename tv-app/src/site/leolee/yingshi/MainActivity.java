package site.leolee.yingshi;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 影视 App 壳：
 * 1. 先试上次连上的地址，不行就扫当前局域网（/24 网段）找开着 5299 端口、/api/status 正常的那台 Mac
 * 2. 找到后用 WebView 打开韩国版或中文版（跟随系统语言），UA 带 YingshiTV，网页据此切到遥控器操作的电视模式
 * 3. 返回键先交给网页（全屏时退出全屏），再网页后退，到首页了按两次退出
 * 4. 菜单键：重新找 Mac 并刷新
 */
public class MainActivity extends Activity {
    private static final int PORT = 5299;

    private WebView web;
    private TextView status;
    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean scanning = false;
    private String base = null;
    private long lastBack = 0;
    private Agent agent;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("yingshi", MODE_PRIVATE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#37274f"));

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(s.getUserAgentString() + " YingshiTV/1");
        web.setBackgroundColor(Color.parseColor("#37274f"));
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        // 网页里选了主题：告诉按键守护，桌面上的封面跟着换
        web.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void theme(int n) { sendBroadcast(new android.content.Intent("site.leolee.THEME").putExtra("n", n)); }
        }, "YS");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                // 主页面打不开（Mac 关了、换网了）：回到找 Mac 的界面
                if (req.isForMainFrame()) lost();
            }

            @Override
            @SuppressWarnings("deprecation")
            public void onReceivedError(WebView view, int code, String desc, String url) {
                if (base != null && url != null && url.startsWith(base) && !url.contains("/api/")) lost();
            }
        });
        web.setVisibility(View.INVISIBLE);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));

        status = new TextView(this);
        status.setTextColor(Color.parseColor("#fff8f1"));
        status.setTextSize(30);
        status.setGravity(Gravity.CENTER);
        status.setLineSpacing(0, 1.4f);
        status.setPadding(80, 80, 80, 80);
        root.addView(status, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
        agent = new Agent(this);
        agent.start();
        find();
    }

    private void say(final String text) {
        ui.post(new Runnable() {
            public void run() {
                status.setText(text);
                status.setVisibility(View.VISIBLE);
            }
        });
    }

    private void lost() {
        base = null;
        web.setVisibility(View.INVISIBLE);
        find();
    }

    /** 找 Mac：上次的地址 → 扫网段；找不到就 5 秒后再来 */
    private void find() {
        if (scanning) return;
        scanning = true;
        say("영화관 · 影视\n\n…");
        new Thread(new Runnable() {
            public void run() {
                String hit = null;
                String last = prefs.getString("base", null);
                if (last != null && probe(last, 2500)) hit = last;
                if (hit == null) hit = scan();
                scanning = false;
                if (hit != null) {
                    prefs.edit().putString("base", hit).apply();
                    final String h = hit;
                    ui.post(new Runnable() {
                        public void run() { open(h); }
                    });
                } else {
                    say("没找到 Mac · Mac을 찾지 못했어요\n\nMac 开着影视站、和投影仪连同一个网络");
                    ui.postDelayed(new Runnable() {
                        public void run() { if (base == null) find(); }
                    }, 5000);
                }
            }
        }).start();
    }

    private void open(String h) {
        base = h;
        agent.allow(Uri.parse(h).getHost());
        hello(h);
        status.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        // 跟着投影仪的系统语言走：韩语进韩国版（自动韩语字幕），其他进中文版。换语言时系统会重建本页面
        web.loadUrl(h + ("ko".equals(getResources().getConfiguration().locale.getLanguage()) ? "/ko#/" : "/#/"));
        web.requestFocus();
    }

    /** 把设备信息和已装应用列表报给 Mac（影视站记下投影仪地址，Mac 上的 tv.sh 就能找到它） */
    private void hello(final String b) {
        new Thread(new Runnable() {
            public void run() {
                HttpURLConnection c = null;
                try {
                    org.json.JSONObject o = agent.info();
                    o.put("apps", agent.apps());
                    byte[] body = o.toString().getBytes("UTF-8");
                    c = (HttpURLConnection) new URL(b + "/api/tv/hello").openConnection();
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setConnectTimeout(3000);
                    c.setRequestProperty("Content-Type", "application/json");
                    c.getOutputStream().write(body);
                    c.getResponseCode();
                } catch (Exception ignored) {
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        }).start();
    }

    /** 访问 /api/status，返回里有 sources 字段才算是影视站 */
    private static boolean probe(String b, int timeout) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(b + "/api/status").openConnection();
            c.setConnectTimeout(timeout);
            c.setReadTimeout(timeout * 2);
            if (c.getResponseCode() != 200) return false;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < 8192) out.write(buf, 0, n);
            return out.toString("UTF-8").contains("\"sources\"");
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 本机所在的每个私网 IPv4 网段，逐个 /24 扫 5299 端口 */
    private String scan() {
        List<String> prefixes = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        String ip = a.getHostAddress();
                        String p = ip.substring(0, ip.lastIndexOf('.') + 1);
                        if (!prefixes.contains(p)) prefixes.add(p);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        final AtomicReference<String> found = new AtomicReference<>(null);
        for (final String p : prefixes) {
            ExecutorService pool = Executors.newFixedThreadPool(48);
            for (int i = 1; i < 255; i++) {
                final String host = p + i;
                pool.execute(new Runnable() {
                    public void run() {
                        if (found.get() != null) return;
                        Socket so = new Socket();
                        try {
                            so.connect(new InetSocketAddress(host, PORT), 600);
                            so.close();
                            String b = "http://" + host + ":" + PORT;
                            if (probe(b, 2000)) found.compareAndSet(null, b);
                        } catch (Exception ignored) {
                            try { so.close(); } catch (Exception e2) { }
                        }
                    }
                });
            }
            pool.shutdown();
            try { pool.awaitTermination(30, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            if (found.get() != null) break;
        }
        return found.get();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK) {
            if (e.getAction() == KeyEvent.ACTION_UP) back();
            return true;
        }
        if (k == KeyEvent.KEYCODE_MENU) {
            if (e.getAction() == KeyEvent.ACTION_UP) {
                Toast.makeText(this, "…", Toast.LENGTH_SHORT).show();
                prefs.edit().remove("base").apply();
                lost();
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private void back() {
        if (base == null) { finish(); return; }
        web.evaluateJavascript("(window.tvBack&&window.tvBack())?'1':'0'", new android.webkit.ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (v != null && v.contains("1")) return;
                String u = web.getUrl();
                boolean home = u == null || u.endsWith("/start") || u.endsWith("#/") || u.endsWith("/ko") || !u.contains("#/") || u.endsWith("#");
                if (!home && web.canGoBack()) { web.goBack(); return; }
                if (System.currentTimeMillis() - lastBack < 2000) { finish(); return; }
                lastBack = System.currentTimeMillis();
                Toast.makeText(MainActivity.this, "再按一次退出 · 한 번 더 누르면 종료", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 切走/待机：暂停播放（网页会顺手存进度）
        if (web != null) web.evaluateJavascript("document.querySelectorAll('video').forEach(function(v){v.pause()})", null);
    }

    @Override
    protected void onActivityResult(int req, int code, android.content.Intent data) {
        super.onActivityResult(req, code, data);
        if (req == Agent.REQ_CAPTURE) agent.onCaptureResult(code, data);
    }

    @Override
    protected void onDestroy() {
        if (agent != null) agent.stop();
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
