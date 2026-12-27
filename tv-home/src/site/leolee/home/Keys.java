package site.leolee.home;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * 按键守护（无障碍服务），比系统更早拿到遥控器按键，管的都是整机的事：
 * - 主页键：短按回桌面。固件写死了默认桌面只认系统自带的，不拦就会闪出别的东西；按住半秒叫出控制中心，看片时也行
 * - 「全部应用」键：切换韩语键盘和中文输入法，连按两下清内存
 * - 语音键：正在打韩语或有 App 在听写时交给键盘 App，按住说话、松开出字
 * - 熄灯听歌时按任意键先亮回来
 * 按键在单独的线程上应声，界面再卡也不耽误：系统只等 500 毫秒，超时就把键又交给固件，
 * 主页键会闪出空壳桌面，「全部应用」键连按会被固件当成长按，而它长按就是自动对焦。
 * 另外：WiFi 连上时设好防断网（Steady）；开机后把桌面叫出来、问一次语言、对一次焦、灯开到最亮；到点启动屏保；比心和新照片的弹窗。
 * 桌面自己的方向键不归它管，原样放过去。
 */
public class Keys extends AccessibilityService implements Sheet.Host {
    static Keys live;
    private static final String IME = "site.leolee.hangul", IMAGING = "com.fengmi.projector.imaging";
    /** 系统自己的空壳桌面：固件找不到它认的桌面就把这个摆出来，每半秒空转一次 */
    static final String HUSK = "com.android.tv.settings.system.FallbackHome";
    private final Remote remote = new Remote(new Remote.Target() {
        @Override public void move(int k, long held) { if (over != null) over.move(k, held); }
        @Override public void click() { if (over != null) over.click(); }
        @Override public void hold() { }
        @Override public void back() { if (over != null) over.back(); }
    });
    private volatile Sheet over; // 浮在别的 App 上的控制中心
    private volatile Lamp lamp;
    private Sweet sweet;
    private Pulse pulse;
    private boolean dreaming, ask;
    private volatile boolean homeFired;
    private String front = "";
    private volatile long lastApps;
    private int eaten; // 只在按键线程上用。 这个键按下时被我们用掉了，松开也要一起拦

    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            switch (String.valueOf(i.getAction())) {
                case Intent.ACTION_DREAMING_STARTED: dreaming = true; if (over != null) over.close(); break;
                case Intent.ACTION_DREAMING_STOPPED: dreaming = false; break;
                case "site.leolee.STICKERS": if (HomeActivity.desk != null) HomeActivity.desk.library(); break; // 电脑同步完图库
                case "site.leolee.THEME": if (HomeActivity.desk != null) HomeActivity.desk.theme(i.getIntExtra("n", Theme.SCENE)); else Theme.pick(c, i.getIntExtra("n", Theme.SCENE)); break; // 影视里选了主题
                case "site.leolee.SWEET": // 调试用：am broadcast -a site.leolee.SWEET --es from 名字 --ei n 3，加 --ez photo true 是新照片弹窗，--ei midnight 毫秒 是预演节日零点（12 月 27 日起是元旦那场）
                    if (i.hasExtra("midnight")) { sweet.midnight(i.getIntExtra("midnight", 0)); break; }
                    if (i.getBooleanExtra("photo", false)) sweet.photo(i.getStringExtra("from"), i.getIntExtra("n", 1), null, busy(), false);
                    else sweet.hearts(i.getStringExtra("from"), i.getIntExtra("n", 1), busy());
                    break;
                case Intent.ACTION_LOCALE_CHANGED: if (!Edition.FAMILY) korean("su 0 sh -c 'kill $(pidof cn.formovie.fengos.settings)'"); break; // 侧边设置栏常驻后台，不会自己换文字，结束它让系统重新拉起
                case Intent.ACTION_CLOSE_SYSTEM_DIALOGS: if ("screensaver".equals(i.getStringExtra("reason"))) dream(); break; // 没人动到点了，固件只喊自带的屏保
                case WifiManager.WIFI_STATE_CHANGED_ACTION: if (i.getIntExtra(WifiManager.EXTRA_WIFI_STATE, 0) != WifiManager.WIFI_STATE_ENABLED) Steady.lost(); break;
                case WifiManager.NETWORK_STATE_CHANGED_ACTION:
                    NetworkInfo n = i.getParcelableExtra(WifiManager.EXTRA_NETWORK_INFO);
                    if (!Edition.FAMILY && n != null && n.isConnected()) Steady.apply(c);
                    break;
                default: booted(); // 待机式关机再开机
            }
        }
    };

    private HandlerThread ears;
    private volatile boolean connected;

    @Override
    public void onCreate() {
        super.onCreate();
        ears = new HandlerThread("home-keys", Process.THREAD_PRIORITY_URGENT_DISPLAY);
        ears.start();
    }

    /** 系统绑定无障碍服务时问这里要线程，按键和事件以后都送到那上面。只在绑定那一下给按键线程，之后照旧 */
    @Override
    public Looper getMainLooper() { return ears != null && !connected ? ears.getLooper() : super.getMainLooper(); }

    @Override
    protected void onServiceConnected() {
        connected = true;
        Log.i(UI.TAG, "按键线程：" + Thread.currentThread().getName());
        UI.main.post(this::begin);
    }

    private void begin() {
        if (ears == null) return; // 刚绑上就被解绑了
        live = this;
        UI.init(this);
        Store.config(this);
        lamp = Lamp.get(this);
        // 系统每次真正开机都会把 BOOT_COUNT 加一，靠它区分「刚开机」和「服务被系统重启」
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, 0), seen = Store.sp(this).getInt("boot", -1);
        Store.sp(this).edit().putInt("boot", boot).apply();
        boolean fresh = seen != -1 && seen != boot;
        lamp.probe();
        if (!fresh) lamp.restore();
        lamp.resume(); // 睡眠定时没走完的接着倒数
        sweet = new Sweet(this);
        pulse = new Pulse(this, new Pulse.Sink() {
            // 停在桌面上就马上放；在看片时比心先攒着，照片弹窗照样弹，只是小一号
            @Override public void hearts(String from, int n) { sweet.hearts(from, n, busy()); }
            @Override public void photos(String from, int n, Bitmap thumb, boolean video) {
                sweet.photo(from, n, thumb, busy(), video);
                if (HomeActivity.desk != null) HomeActivity.desk.cloud();
            }
        });
        pulse.start();
        IntentFilter f = new IntentFilter(Intent.ACTION_DREAMING_STARTED);
        for (String a : new String[] {Intent.ACTION_DREAMING_STOPPED, Intent.ACTION_LOCALE_CHANGED, Intent.ACTION_CLOSE_SYSTEM_DIALOGS, "site.leolee.STICKERS", "site.leolee.THEME", "site.leolee.SWEET", WifiManager.WIFI_STATE_CHANGED_ACTION, WifiManager.NETWORK_STATE_CHANGED_ACTION, "fengos.intent.action.ACTION_FAST_BOOT"}) f.addAction(a);
        registerReceiver(events, f);
        Log.i(UI.TAG, "按键守护挂上了");
        if (!Edition.FAMILY) korean("su 0 sh /data/local/ko/apply.sh 2>&1");
        if (fresh) {
            goHome();
            sweep(30000); // 系统开机时一定会先摆出空壳桌面
            // 系统自带的开机对焦关掉了（它每次「回主页」都会误对焦一次），开机后由这里自己对一次
            UI.main.postDelayed(lamp::focus, 15000);
            UI.main.postDelayed(this::vpn, 20000);
            booted();
        }
    }

    private void booted() {
        if (!Edition.FAMILY) { ask = true; UI.main.postDelayed(language, 2500); }
        if (lamp != null) lamp.full();
    }

    /** 每次开机问一次韩语还是中文。等桌面先出来再弹，免得被它盖住 */
    private final Runnable language = new Runnable() {
        @Override public void run() {
            if (!ask) return;
            if (!HomeActivity.visible) { UI.main.postDelayed(this, 1000); return; }
            ask = false;
            try { startActivity(new Intent().setClassName(IME, IME + ".LanguageActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)); }
            catch (RuntimeException e) { Log.w(UI.TAG, "语言选择打不开", e); }
        }
    };

    /** 给设置栏加韩语（见 tv-korean/），已经加过就什么也不做 */
    private void korean(String cmd) { Adb.run(this, cmd, 10, got -> Log.i(UI.TAG, "韩语：" + (got == null ? "没跑成" : got.trim()))); }

    /** 系统设了始终开启梯子，这是第二道保险：开机 20 秒了还没起来就喊它一声 */
    private void vpn() {
        UI.work(() -> {
            if (Net.state(this).vpn) return;
            try { startActivity(new Intent("com.follow.clash.action.START").setClassName("com.follow.clash", "com.follow.clash.QuickActionActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)); }
            catch (RuntimeException e) { Log.w(UI.TAG, "梯子没叫起来", e); }
        });
    }

    private boolean busy() { return !dreaming && !HomeActivity.visible; }

    /** 桌面出来了 */
    void home() { if (sweet != null) sweet.home(); }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        String pkg = String.valueOf(e.getPackageName()), cls = String.valueOf(e.getClassName()); // 事件一返回就被回收，先抄下来
        UI.main.post(() -> window(pkg, cls));
    }

    private void window(String pkg, String cls) {
        if (live != this) return;
        if (IMAGING.equals(pkg) && lamp != null) lamp.boost(12000); // 对焦、梯形校正的画面出来了：灯先开到最亮，镜头才看得清
        if (HUSK.equals(cls)) {
            goHome();
            sweep(6000);
        }
        if (!pkg.equals(getPackageName()) && !pkg.equals("com.android.systemui")) front = pkg;
    }

    void sweep(long ms) { UI.main.removeCallbacks(husk); UI.main.postDelayed(husk, ms); }

    /** 我们的桌面已经在前面了，空壳没用了，结束掉省内存也不再空转 */
    private final Runnable husk = new Runnable() {
        @Override public void run() {
            if (HomeActivity.visible) Adb.run(Keys.this, "am force-stop com.android.tv.settings");
            else UI.main.postDelayed(this, 20000); // 正开着语言页或别的 App，等回到桌面再说
        }
    };

    /** 「全部应用」键：在桌面上就翻页；在别的 App 里先回桌面，画面出来了再翻 */
    private void page() {
        if (HomeActivity.resumed && HomeActivity.desk != null) { HomeActivity.desk.page(); return; }
        goHome();
        paging = 0;
        UI.main.postDelayed(turn, 200);
    }

    private int paging;
    private final Runnable turn = new Runnable() {
        @Override public void run() {
            if (HomeActivity.resumed && HomeActivity.desk != null) HomeActivity.desk.page();
            else if (++paging < 15) UI.main.postDelayed(this, 200);
        }
    };

    /**
     * 峰米的侧边设置栏是盖在最上面的一层，不是页面，光把桌面叫到前面它不会收。
     * 平时按主页键系统会喊这一声，现在键被我们接走了，得自己喊
     */
    private void tidy() { sendBroadcast(new Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS).putExtra("reason", "homekey")); }

    private void goHome() {
        if (android.os.SystemClock.uptimeMillis() - HomeActivity.since > 1000) HomeActivity.since = android.os.SystemClock.uptimeMillis();
        if (lamp != null && lamp.dark()) lamp.wake();
        if (dreaming) performGlobalAction(GLOBAL_ACTION_BACK); // 先退出屏保
        if (over != null) over.close();
        tidy();
        // 已经在桌面上：就地回到第一个，别再启动一遍。启动是异步的，系统忙时晚到一秒，会把人家刚移走的焦点又拽回来
        if (HomeActivity.resumed && !dreaming && HomeActivity.desk != null) { HomeActivity.desk.home(); return; }
        // 不能带 CATEGORY_HOME：固件见到它就把非系统自带的 App 从候选里剔掉，指名道姓也不行
        startActivity(new Intent(Intent.ACTION_MAIN).setClass(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    /** 没人动，到点了：启动系统设置里选的屏保。接着 HDMI（玩游戏机）或正在出声时不打扰 */
    private void dream() {
        if (dreaming || ((AudioManager) getSystemService(AUDIO_SERVICE)).isMusicActive()) return;
        if (!HomeActivity.visible && (front.contains("tvinput") || front.equals("site.leolee.hdmi"))) return;
        Control.dream(this);
    }

    // ---------- 控制中心浮在别的 App 上 ----------

    private final Runnable longHome = () -> {
        homeFired = true;
        if (lamp.dark()) lamp.wake();
        if (over != null) { over.close(); return; }
        if (dreaming) return;
        tidy();
        if (HomeActivity.resumed && HomeActivity.desk != null) { HomeActivity.desk.center(); return; }
        Control c = new Control(this, this, null, true);
        if (Overlay.add(this, c)) { over = c; remote.reset(); }
    };

    @Override public void drop(Sheet s) { Overlay.remove(this, s.view()); if (over == s) over = null; }

    @Override public void leave(Runnable open) { if (over != null) over.close(); open.run(); }

    @Override public boolean shade(float light, long ms) { return false; } // 后面是人家的画面，动不了

    // ---------- 按键 ----------

    /** 在按键线程上跑：这里只决定拦不拦，动界面的活一律 post 到主线程 */
    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN, first = down && e.getRepeatCount() == 0;
        if (k == KeyEvent.KEYCODE_HOME) {
            // 一定要马上应声、活放到后面干：系统只等 500 毫秒，忙的时候光启动桌面这一下就不止，
            // 超时它就当没人管，把主页键又交给固件，空壳桌面就冒出来了
            if (first) { homeFired = false; HomeActivity.since = android.os.SystemClock.uptimeMillis(); UI.main.postDelayed(longHome, 500); }
            else if (!down) { UI.main.removeCallbacks(longHome); if (!homeFired) UI.main.post(this::goHome); }
            return true;
        }
        if (k == KeyEvent.KEYCODE_ALL_APPS) {
            if (first) {
                boolean twice = e.getEventTime() - lastApps < 500;
                lastApps = twice ? 0 : e.getEventTime();
                // 连按两下是清内存：刚翻过去的页再翻回来、刚切的输入法再切回来，等于没动
                if (!Edition.FAMILY) ime(!twice);
                else if (!twice || HomeActivity.resumed) UI.main.post(this::page);
                else UI.main.removeCallbacks(turn);
                if (twice) UI.main.post(() -> Clean.run(this));
            }
            return true;
        }
        if (!first && k == eaten) {
            if (!down) { eaten = 0; if (k == KeyEvent.KEYCODE_VOICE_ASSIST) voice("up"); }
            return true;
        }
        if (first && lamp != null && lamp.dark() && over == null && !onPanel()) { UI.main.post(lamp::wake); eaten = k; return true; } // 熄着灯，先亮起来
        if (over != null && Remote.mine(k)) {
            KeyEvent copy = new KeyEvent(e);
            UI.main.post(() -> { if (over != null) remote.key(copy); });
            return true;
        }
        if (k == KeyEvent.KEYCODE_VOICE_ASSIST && first && voice("down")) { eaten = k; return true; }
        return false;
    }

    /** 桌面上的控制中心开着：在里面调亮度，0 是自己调出来的，别抢按键 */
    private boolean onPanel() { return HomeActivity.visible && HomeActivity.desk != null && HomeActivity.desk.centered(); }

    // ---------- 跟键盘 App 打交道 ----------

    private static final Uri BRIDGE = Uri.parse("content://site.leolee.hangul.bridge");

    /** 切输入法。键盘 App 那边可能还没醒，放后台等它 */
    private void ime(boolean tell) {
        UI.work(() -> {
            Bundle b = null;
            try { b = getContentResolver().call(BRIDGE, "toggle", null, null); } catch (RuntimeException e) { Log.w(UI.TAG, "切输入法没成", e); }
            int n = b == null ? -1 : b.getInt("ko", -1);
            if (tell) UI.main.post(() -> { if (lastApps != 0) Hud.say(this, R.drawable.ic_keyboard, n < 0 ? "切换失败 · 전환 실패" : n == 1 ? "한국어 키보드" : "中文输入法", 1600); });
        });
    }

    /** 语音键给不给键盘 App。只有正在用韩语键盘、或者有 App 在听写时才去问，最多等 0.3 秒，别卡住按键 */
    private boolean voice(String what) {
        if (Edition.FAMILY) return false; // 没有韩语键盘，语音键归系统自己的助手
        String now = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        if (!ThemeProvider.dictating && (now == null || !now.startsWith(IME + "/"))) return false;
        FutureTask<Boolean> t = new FutureTask<>(() -> { Bundle b = getContentResolver().call(BRIDGE, "voice", what, null); return b != null && b.getBoolean("mine"); });
        new Thread(t, "voice-key").start();
        try { return t.get(300, TimeUnit.MILLISECONDS); } catch (Exception e) { return false; }
    }

    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        live = null;
        ears.quitSafely();
        ears = null;
        UI.main.removeCallbacks(longHome);
        UI.main.removeCallbacks(language);
        UI.main.removeCallbacks(husk);
        if (over != null) drop(over);
        if (pulse != null) pulse.stop();
        if (sweet != null) sweet.destroy();
        try { unregisterReceiver(events); } catch (IllegalArgumentException ignored) { }
        super.onDestroy();
    }
}
