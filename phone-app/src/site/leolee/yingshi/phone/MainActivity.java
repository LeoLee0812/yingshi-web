package site.leolee.yingshi.phone;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.util.Base64;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 手机端影视 App 壳：
 * 1. 自动连上次的 Mac，连不上就扫当前局域网（/24）找 5299 端口上的影视站；也支持手动输入地址（如 Tailscale IP）
 * 2. 完整支持 WebView 全屏横屏播放、挖孔安全区与软键盘避让，横屏全屏时右边也能直接展开台词讲解与追问答疑
 * 3. 原生桥接 window.YSPhone：高清截图直接存进手机相册、调用系统分享面板搜图/发微信、手势滑调亮度与媒体音量
 * 4. 不向服务端发 /api/tv/hello，不会覆盖投影仪的设备记录
 */
public class MainActivity extends Activity {
    private static final String TAG = "YingshiPhone";
    private static final int PORT = 5299;

    private FrameLayout root;
    private FrameLayout contentWrap;
    private FrameLayout fsWrap;
    private WebView web;
    private LinearLayout statusPane;
    private TextView statusTitle;
    private TextView statusMsg;
    private EditText manualInput;
    private LinearLayout manualRow;

    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;

    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean scanning = false;
    private String base = null;
    private long lastBack = 0;
    private boolean jsKeepAwake = false;
    private boolean lightBarIcons = false;
    private OnBackInvokedCallback backCallback;

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("yingshi_phone", MODE_PRIVATE);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#10161f"));

        contentWrap = new FrameLayout(this);
        root.addView(contentWrap, new FrameLayout.LayoutParams(-1, -1));

        fsWrap = new FrameLayout(this);
        fsWrap.setBackgroundColor(Color.BLACK);
        fsWrap.setVisibility(View.GONE);
        fsWrap.setFocusable(true);
        fsWrap.setFocusableInTouchMode(true);
        root.addView(fsWrap, new FrameLayout.LayoutParams(-1, -1));

        buildWeb();
        buildStatusPane();
        setContentView(root);
        setupInsets();
        setupBack();
        applyBars(false);
        find(false);
    }

    private void buildWeb() {
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUserAgentString(s.getUserAgentString() + " YingshiPhone/1");
        web.setBackgroundColor(Color.parseColor("#10161f"));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.addJavascriptInterface(new Bridge(), "YSPhone");

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customCallback = callback;
                fsWrap.removeAllViews();
                fsWrap.addView(view, new FrameLayout.LayoutParams(-1, -1));
                fsWrap.setVisibility(View.VISIBLE);
                contentWrap.setVisibility(View.INVISIBLE);
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                applyBars(true);
                syncKeepScreenOn();
            }

            @Override
            public void onHideCustomView() {
                hideFullscreen(false);
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                Log.d(TAG, cm.message() + " @" + cm.sourceId() + ":" + cm.lineNumber());
                return true;
            }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if (u == null) return false;
                String b = base;
                if (b != null && u.toString().startsWith(b)) return false;
                // 外部链接（如字幕来源页）交给系统浏览器打开
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                    return true;
                } catch (Exception ignored) {
                    return false;
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) lost();
            }
        });

        web.setVisibility(View.INVISIBLE);
        contentWrap.addView(web, new FrameLayout.LayoutParams(-1, -1));
    }

    private void buildStatusPane() {
        statusPane = new LinearLayout(this);
        statusPane.setOrientation(LinearLayout.VERTICAL);
        statusPane.setGravity(Gravity.CENTER);
        statusPane.setBackgroundColor(Color.parseColor("#10161f"));
        int pad = dp(28);
        statusPane.setPadding(pad, pad, pad, pad);

        statusTitle = new TextView(this);
        statusTitle.setText("影视");
        statusTitle.setTextColor(Color.parseColor("#ffffff"));
        statusTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        statusTitle.setGravity(Gravity.CENTER);
        statusPane.addView(statusTitle);

        statusMsg = new TextView(this);
        statusMsg.setTextColor(Color.parseColor("#9fb0c7"));
        statusMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        statusMsg.setGravity(Gravity.CENTER);
        statusMsg.setLineSpacing(0, 1.45f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
        mp.topMargin = dp(16);
        statusPane.addView(statusMsg, mp);

        manualRow = new LinearLayout(this);
        manualRow.setOrientation(LinearLayout.VERTICAL);
        manualRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(24);

        manualInput = new EditText(this);
        manualInput.setHint("手动输入，如 192.168.1.229:5299");
        manualInput.setHintTextColor(Color.parseColor("#667890"));
        manualInput.setTextColor(Color.WHITE);
        manualInput.setSingleLine(true);
        manualInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        manualInput.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable inpBg = new GradientDrawable();
        inpBg.setColor(Color.parseColor("#1a2333"));
        inpBg.setCornerRadius(dp(10));
        inpBg.setStroke(dp(1), Color.parseColor("#2d3c54"));
        manualInput.setBackground(inpBg);
        manualRow.addView(manualInput, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = dp(12);

        Button retryBtn = makeBtn("重新扫描", Color.parseColor("#243247"), Color.WHITE);
        retryBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { find(true); }
        });
        Button goBtn = makeBtn("连接", Color.parseColor("#1a73e8"), Color.WHITE);
        goBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { connectManual(); }
        });
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        b1.rightMargin = dp(10);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        btns.addView(retryBtn, b1);
        btns.addView(goBtn, b2);
        manualRow.addView(btns, bp);
        statusPane.addView(manualRow, rp);

        contentWrap.addView(statusPane, new FrameLayout.LayoutParams(-1, -1));
    }

    private Button makeBtn(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setAllCaps(false);
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(10));
        b.setBackground(d);
        return b;
    }

    private void setupInsets() {
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    Insets sys = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    Insets ime = insets.getInsets(WindowInsets.Type.ime());
                    Insets cut = insets.getInsets(WindowInsets.Type.displayCutout());
                    contentWrap.setPadding(sys.left, sys.top, sys.right, Math.max(sys.bottom, ime.bottom));
                    fsWrap.setPadding(cut.left, 0, cut.right, ime.bottom);
                    return WindowInsets.CONSUMED;
                }
            });
        }
    }

    private void applyBars(boolean fullscreen) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ctl = getWindow().getInsetsController();
            if (ctl != null) {
                if (fullscreen) {
                    ctl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    ctl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else {
                    ctl.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctl.setSystemBarsAppearance(lightBarIcons ? mask : 0, mask);
                }
            }
        } else {
            int flags = fullscreen
                ? (View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
                : View.SYSTEM_UI_FLAG_VISIBLE;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    private void syncKeepScreenOn() {
        if (customView != null || jsKeepAwake) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void hideFullscreen(boolean notifyWeb) {
        if (customView == null) return;
        fsWrap.removeAllViews();
        fsWrap.setVisibility(View.GONE);
        contentWrap.setVisibility(View.VISIBLE);
        customView = null;
        WebChromeClient.CustomViewCallback cb = customCallback;
        customCallback = null;
        if (notifyWeb && cb != null) {
            try { cb.onCustomViewHidden(); } catch (Exception ignored) { }
        }
        applyBars(false);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        ui.postDelayed(new Runnable() {
            public void run() {
                if (!isDestroyed() && customView == null) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            }
        }, 1200);
        syncKeepScreenOn();
    }

    private void setupBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback = new OnBackInvokedCallback() {
                @Override
                public void onBackInvoked() { handleBack(); }
            };
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        handleBack();
    }

    private void handleBack() {
        if (base == null) { finish(); return; }
        web.evaluateJavascript("((window.tvBack&&window.tvBack())||(window.phoneBack&&window.phoneBack()))?'1':'0'", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if (v != null && v.contains("1")) return;
                if (customView != null) { hideFullscreen(true); return; }
                String u = web.getUrl();
                boolean home = u == null || u.endsWith("#/") || u.endsWith("/ko") || !u.contains("#/") || u.endsWith("#");
                if (!home && web.canGoBack()) { web.goBack(); return; }
                if (System.currentTimeMillis() - lastBack < 2000) { finish(); return; }
                lastBack = System.currentTimeMillis();
                Toast.makeText(MainActivity.this, "再按一次退出", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showStatus(final String text, final boolean showManual) {
        ui.post(new Runnable() {
            public void run() {
                statusMsg.setText(text);
                manualRow.setVisibility(showManual ? View.VISIBLE : View.GONE);
                statusPane.setVisibility(View.VISIBLE);
            }
        });
    }

    private void lost() {
        if (customView != null) hideFullscreen(true);
        base = null;
        web.setVisibility(View.INVISIBLE);
        find(false);
    }

    private void connectManual() {
        String raw = manualInput.getText().toString().trim();
        if (raw.isEmpty()) return;
        if (!raw.startsWith("http://") && !raw.startsWith("https://")) raw = "http://" + raw;
        while (raw.endsWith("/")) raw = raw.substring(0, raw.length() - 1);
        if (!raw.matches("^https?://[^/]+:\\d+$")) raw = raw + ":" + PORT;
        final String target = raw;
        showStatus("正在连接 " + target + " …", false);
        new Thread(new Runnable() {
            public void run() {
                if (probe(target, 3000)) {
                    prefs.edit().putString("base", target).apply();
                    ui.post(new Runnable() { public void run() { open(target); } });
                } else {
                    showStatus("连不上 " + target + "\n请确认影视站正在运行且网络互通", true);
                }
            }
        }).start();
    }

    private void find(final boolean forceScan) {
        if (scanning) return;
        scanning = true;
        showStatus("正在寻找局域网里的 Mac 影视站…", false);
        new Thread(new Runnable() {
            public void run() {
                String hit = null;
                String last = prefs.getString("base", null);
                if (!forceScan && last != null && probe(last, 2000)) hit = last;
                if (hit == null) hit = scan();
                scanning = false;
                if (hit != null) {
                    prefs.edit().putString("base", hit).apply();
                    final String h = hit;
                    ui.post(new Runnable() { public void run() { open(h); } });
                } else {
                    showStatus("没找到 Mac 上的影视站\n请确认 Mac 开着影视站、且和手机在同一个 WiFi", true);
                    ui.postDelayed(new Runnable() {
                        public void run() {
                            if (base == null && !isDestroyed() && !manualInput.hasFocus()) find(false);
                        }
                    }, 8000);
                }
            }
        }).start();
    }

    private void open(String h) {
        base = h;
        statusPane.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        web.loadUrl(h + "/#/");
        web.requestFocus();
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

    /** 扫本机所在每个私网 IPv4 /24 网段的 5299 端口 */
    private String scan() {
        List<String> prefixes = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName();
                if (name != null && (name.startsWith("tun") || name.startsWith("rmnet") || name.startsWith("ccmni"))) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        String ip = a.getHostAddress();
                        String p = ip.substring(0, ip.lastIndexOf('.') + 1);
                        if (!prefixes.contains(p)) prefixes.add(p);
                    }
                }
            }
        } catch (Exception ignored) { }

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
                            so.connect(new InetSocketAddress(host, PORT), 500);
                            so.close();
                            String b = "http://" + host + ":" + PORT;
                            if (probe(b, 1800)) found.compareAndSet(null, b);
                        } catch (Exception ignored) {
                            try { so.close(); } catch (Exception e2) { }
                        }
                    }
                });
            }
            pool.shutdown();
            try { pool.awaitTermination(20, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            if (found.get() != null) break;
        }
        return found.get();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 切到后台时暂停播放（网页会自动存进度）；下拉通知栏只走 onPause，不打断观看
        if (web != null) web.evaluateJavascript("document.querySelectorAll('video').forEach(function(v){v.pause()})", null);
    }

    @Override
    protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            try { getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback); } catch (Exception ignored) { }
        }
        if (web != null) web.destroy();
        super.onDestroy();
    }

    private byte[] decodeDataUrl(String dataUrl) {
        if (dataUrl == null || dataUrl.isEmpty()) return null;
        int comma = dataUrl.indexOf(',');
        String b64 = comma >= 0 ? dataUrl.substring(comma + 1) : dataUrl;
        return Base64.decode(b64, Base64.DEFAULT);
    }

    private String safeName(String name) {
        String s = name == null ? "" : name.replaceAll("[^\\w\\u4e00-\\u9fff\\uac00-\\ud7a3.\\- ]", "_").trim();
        if (s.isEmpty()) s = "shot-" + System.currentTimeMillis() + ".jpg";
        if (!s.toLowerCase().endsWith(".jpg") && !s.toLowerCase().endsWith(".jpeg")) s += ".jpg";
        return s;
    }

    /** 暴露给网页的原生能力：存相册、分享识图、手势调亮度音量、常亮、重扫 Mac */
    private class Bridge {
        @JavascriptInterface
        public boolean saveShot(String dataUrl, String filename) {
            try {
                byte[] bytes = decodeDataUrl(dataUrl);
                if (bytes == null || bytes.length == 0) return false;
                String name = safeName(filename);
                ContentResolver cr = getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                if (Build.VERSION.SDK_INT >= 29) {
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/影视截图");
                    cv.put(MediaStore.Images.Media.IS_PENDING, 1);
                }
                Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return false;
                try (OutputStream out = cr.openOutputStream(uri)) {
                    if (out == null) return false;
                    out.write(bytes);
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Images.Media.IS_PENDING, 0);
                    cr.update(uri, done, null, null);
                }
                return true;
            } catch (Exception e) {
                Log.e(TAG, "saveShot failed", e);
                return false;
            }
        }

        @JavascriptInterface
        public void shareShot(String dataUrl, String filename) {
            try {
                byte[] bytes = decodeDataUrl(dataUrl);
                if (bytes == null || bytes.length == 0) return;
                File dir = new File(getCacheDir(), "shots");
                dir.mkdirs();
                // 清理旧缓存，只留最近 8 张
                File[] old = dir.listFiles();
                if (old != null && old.length > 8) {
                    Arrays.sort(old, new Comparator<File>() {
                        public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
                    });
                    for (int i = 0; i < old.length - 8; i++) old[i].delete();
                }
                File f = new File(dir, System.currentTimeMillis() + "-" + safeName(filename));
                try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(bytes); }
                final Uri uri = Uri.parse("content://site.leolee.yingshi.phone.shot/" + Uri.encode(f.getName()));
                ui.post(new Runnable() {
                    public void run() {
                        Intent it = new Intent(Intent.ACTION_SEND);
                        it.setType("image/jpeg");
                        it.putExtra(Intent.EXTRA_STREAM, uri);
                        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(it, "分享截图 / 识图"));
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "shareShot failed", e);
            }
        }

        @JavascriptInterface
        public float getBrightness() {
            float b = getWindow().getAttributes().screenBrightness;
            if (b >= 0f) return b;
            try {
                int sys = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
                return Math.max(0.02f, Math.min(1f, sys / 255f));
            } catch (Exception e) {
                return 0.5f;
            }
        }

        @JavascriptInterface
        public void setBrightness(final float v) {
            final float clamped = Math.max(0.02f, Math.min(1f, v));
            ui.post(new Runnable() {
                public void run() {
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.screenBrightness = clamped;
                    getWindow().setAttributes(lp);
                }
            });
        }

        @JavascriptInterface
        public float getVolume() {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return 0.5f;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            return max > 0 ? (float) am.getStreamVolume(AudioManager.STREAM_MUSIC) / max : 0.5f;
        }

        @JavascriptInterface
        public void setVolume(float v) {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int target = Math.max(0, Math.min(max, Math.round(v * max)));
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        }

        @JavascriptInterface
        public void keepScreenOn(final boolean on) {
            jsKeepAwake = on;
            ui.post(new Runnable() { public void run() { syncKeepScreenOn(); } });
        }

        @JavascriptInterface
        public void setBarColor(final String cssColor) {
            ui.post(new Runnable() {
                public void run() {
                    try {
                        int c = Color.parseColor(cssColor.trim());
                        root.setBackgroundColor(c);
                        getWindow().setStatusBarColor(c);
                        getWindow().setNavigationBarColor(c);
                        double lum = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c);
                        lightBarIcons = lum > 175;
                        if (customView == null) applyBars(false);
                    } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public void rescan() {
            ui.post(new Runnable() {
                public void run() {
                    prefs.edit().remove("base").apply();
                    lost();
                }
            });
        }
    }
}
