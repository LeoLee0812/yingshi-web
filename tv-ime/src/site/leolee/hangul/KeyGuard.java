package site.leolee.hangul;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

/**
 * 按键守护（无障碍服务），比系统更早拿到遥控器按键：
 * - 主页键：直接回 Aerial。固件写死了主页键只认自带桌面，不拦就会先闪一下旧桌面的升级页
 * - 语音键：正在打韩语或有 App 在听写时，按住说话、松开出字。遥控器只有按住语音键才送声音
 * - 「全部应用」键：在韩语键盘和中文输入法之间切换，连按两下清内存。它原来打开的旧桌面已经停用，按了没反应
 * - 上下键：桌面第一排和右上角控制中心之间，多一层壁纸上的照片、贴纸和「换一批」按钮（PhotoPicker）
 * - 左键：桌面第一排按住两秒，拉出侧边设置栏；在控制中心上按一下，到它左边的「主题」按钮
 * - 控制中心展开后，下沿接一条亮度（LampBar），最后一行再按「下」就到
 * 另外负责每次开机弹一次语言选择，以及到点启动屏保（固件到点只喊自带的那个，不走安卓标准屏保）。
 */
public class KeyGuard extends AccessibilityService {
    private static final int KEYCODE_VOICE = KeyEvent.KEYCODE_VOICE_ASSIST;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean askLanguage, dreaming, voiceMine;
    private Festive festive;
    private Sweet sweet;
    private Pulse pulse;
    private PhotoPicker picker;
    private ThemePicker themes;
    private LampBar lamp;
    private final Runnable panel = this::panel;
    private boolean opened; // 按确认展开过控制中心，还没确定它收起
    private long panelUntil; // 没看到面板时，最晚找到什么时候
    private int panelMiss; // 亮度条挂着时，连着几次没看到面板
    private int pickKey; // 这次按下被选照片接管了，松开也要一起拦
    private Toast toast;
    private long lastApps;
    private boolean leftMine;
    private final Runnable sidebar = this::sidebar;
    private String front = "";
    private final Runnable ask = this::ask;

    private final ServiceConnection korean = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) { ui.postDelayed(release, 60000); }
        @Override public void onServiceDisconnected(ComponentName n) { }
    };

    /** 活干完就松手，别占着内存 */
    private final Runnable release = this::release;

    private void release() {
        ui.removeCallbacks(release);
        try { unbindService(korean); } catch (IllegalArgumentException ignored) { }
    }

    /** 叫「一键清理」干活（它有本机 ADB 通道）：boot 给桌面和设置栏加韩语，language 让设置栏换语言。没装就算了 */
    private void helper(String what) {
        release();
        bindService(new Intent(what).setClassName("site.leolee.clean", "site.leolee.clean.KoreanService"), korean, BIND_AUTO_CREATE);
    }

    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = String.valueOf(i.getAction());
            if (a.equals(Intent.ACTION_DREAMING_STARTED)) { dreaming = true; if (picker != null) { picker.hide(); themes.hide(); lamp.hide(); } if (festive != null) festive.hide(); if (sweet != null) sweet.hideBadge(); }
            else if (a.equals(Intent.ACTION_DREAMING_STOPPED)) { dreaming = false; if (festive != null && front.equals(Lang.HOME)) { festive.show(); badge(); } }
            else if (a.equals("site.leolee.FESTIVE")) { if (i.getBooleanExtra("on", true)) dress(); else festive.hide(); } // 调试用
            else if (a.equals("site.leolee.STICKERS")) stickers("now"); // 电脑同步完图库
            else if (a.equals("site.leolee.THEME")) retheme(i.getIntExtra("n", 0)); // 影视里选了主题
            else if (a.equals(Intent.ACTION_LOCALE_CHANGED)) helper("language");
            else if (a.equals(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)) {
                if ("screensaver".equals(i.getStringExtra("reason"))) dream();
            } else { askLanguage = true; ui.postDelayed(ask, 1500); if (lamp != null) lamp.restore(); } // 待机式关机再开机
        }
    };

    @Override
    protected void onServiceConnected() {
        festive = new Festive(this);
        picker = new PhotoPicker(this, () -> stickers("swap"), () -> themes.show());
        // 选完主题回到第一排第一个图标。以前停在「主题」按钮上转圈，那层一撤焦点就露在控制中心上，像是跳过去了
        themes = new ThemePicker(this, n -> { picker.hide(); retheme(n); ui.postDelayed(this::firstIcon, 250); });
        lamp = new LampBar(this);
        lamp.restore();
        lamp.resume(); // 睡眠定时没走完的接着倒数
        sweet = new Sweet(this);
        pulse = new Pulse(this, new Pulse.Sink() {
            // 停在桌面或屏保上就马上放；在看片时比心先攒着，照片弹窗照样弹，只是小一号
            @Override public void hearts(String from, int n) { sweet.hearts(from, n, busy()); }
            @Override public void photos(String from, int n, android.graphics.Bitmap thumb) { sweet.photo(from, n, thumb, busy()); stickers("now"); }
        });
        pulse.start();
        ui.postDelayed(this::dress, 1500); // 服务重启时人可能已经停在桌面上，等不到窗口事件
        IntentFilter f = new IntentFilter(Intent.ACTION_DREAMING_STARTED);
        f.addAction(Intent.ACTION_DREAMING_STOPPED);
        f.addAction(Intent.ACTION_LOCALE_CHANGED);
        f.addAction("site.leolee.STICKERS");
        f.addAction("site.leolee.THEME");
        f.addAction("site.leolee.FESTIVE");
        f.addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
        f.addAction("fengos.intent.action.ACTION_FAST_BOOT");
        registerReceiver(events, f);
        helper("boot");
        // 系统每次真正开机都会把 BOOT_COUNT 加一，靠它区分「刚开机」和「服务被系统重启」
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        SharedPreferences sp = getSharedPreferences("guard", MODE_PRIVATE);
        int seen = sp.getInt("boot", -1);
        sp.edit().putInt("boot", boot).apply();
        if (seen != -1 && seen != boot) {
            // 系统自带的开机对焦关掉了（fm_system_ai_auto_focus=0：它每次「回主页」都会误对焦一次），开机后由这里自己对一次
            ui.postDelayed(this::focus, 15000);
            askLanguage = true;
            ui.postDelayed(ask, 12000); // 桌面一直没出来也别干等
        }
    }

    /** 等 Aerial 桌面先出来再弹，免得被它盖住 */
    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        String pkg = String.valueOf(e.getPackageName());
        // 对焦、梯形校正的画面出来了：灯先开到最亮，镜头才看得清，对完 12 秒后调回去
        if (FOCUS.equals(pkg) && lamp != null) lamp.boost(12000);
        // 清理提示、自己的提示这类小窗盖在桌面上时，装饰不用撤
        if (festive != null) { if (Lang.HOME.equals(pkg)) { if (!dreaming) { festive.show(); badge(); } } else if (!SMALL.contains(pkg)) { festive.hide(); sweet.hideBadge(); } }
        if (picker != null && !Lang.HOME.equals(pkg) && !SMALL.contains(pkg)) {
            picker.hide(); themes.hide(); lamp.hide();
            if (opened) watchPanel(); // 后台 App 的提示也会走到这里，控制中心要是还开着就把亮度条接回来
        }
        String was = front;
        if (!SMALL.contains(pkg)) front = pkg; // 自己的盖层、提示也会报窗口变化，不能当成换了 App
        // 回到桌面：让「一键清理」看看今天的贴图壁纸换了没（换过就什么也不做）
        if (front.equals(Lang.HOME) && !was.equals(front)) { ui.removeCallbacks(wallpaper); ui.postDelayed(wallpaper, 3000); if (!dreaming && sweet != null) sweet.home(); }
        if (askLanguage && Lang.HOME.contentEquals(String.valueOf(e.getPackageName()))) {
            ui.removeCallbacks(ask);
            ui.postDelayed(ask, 300);
        }
    }

    private static final String FOCUS = "com.fengmi.projector.imaging";

    /** 开机后自己对一次焦：先开亮，再借 tv-clean 发系统的自动对焦广播 */
    private void focus() {
        if (lamp != null) lamp.focusNow();
    }

    /** 在看片或别的 App 里（不是桌面也不是屏保） */
    private boolean busy() { return !dreaming && !front.equals(Lang.HOME); }

    /** 纪念日牌：跟圣诞装饰一起挂在桌面上，排在倒数牌右边 */
    private void badge() { } // 12-17 用户不要桌面的纪念日牌了，挂牌的调用先留着，改回来只改这一行

    /** 无操作到点了：启动系统设置里选的屏保。接着 HDMI（玩游戏机）或正在出声时不打扰 */
    private void dream() {
        boolean sound = ((AudioManager) getSystemService(AUDIO_SERVICE)).isMusicActive();
        if (dreaming || sound || front.contains("tvinput") || front.equals("site.leolee.hdmi")) return;
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w("HangulGuard", "启动不了屏保", e);
        }
    }

    private final ServiceConnection stickers = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) { ui.postDelayed(drop, 60000); }
        @Override public void onServiceDisconnected(ComponentName n) { }
    };

    private static final java.util.Set<String> SMALL = new java.util.HashSet<>(java.util.Arrays.asList(
            "site.leolee.clean", "site.leolee.hangul", "com.android.systemui"));

    private final Runnable wallpaper = new Runnable() {
        @Override public void run() {
            if (picker != null && (picker.on() || themes.on() || lamp.on())) { ui.removeCallbacks(this); ui.postDelayed(this, 60000); return; } // 正看着照片，别换
            stickers(null);
            // 一直停在桌面上也要按时换：隔 5 分钟看一眼，到没到半小时由它自己判断
            ui.removeCallbacks(this);
            if (front.equals(Lang.HOME)) ui.postDelayed(this, 5 * 60 * 1000);
        }
    };

    /** 换主题：壁纸、贴纸、影视封面由 tv-clean 换，飘的东西这边换 */
    private void retheme(int n) {
        Theme.pick(this, n);
        stickers("theme:" + n);
        if (festive != null && front.equals(Lang.HOME) && !dreaming) { festive.hide(); festive.show(); sweet.hideBadge(); badge(); }
    }

    /** 控制中心现在是不是展开着：焦点落在那块面板里就是。展开就接上亮度条，收起就撤掉 */
    private void panel() {
        if (lamp.focused()) return;
        if (picker.on() || themes.on()) { opened = false; lamp.hide(); return; }
        if (panelFocus() != null) {
            panelMiss = 0;
            lamp.show();
            if (lamp.on()) return;
        } else if (lamp.on()) {
            // 焦点在两个按钮之间切换时会有一瞬间读不到，隔一会儿再看一次，还没有才算收起
            if (++panelMiss >= 2) { lamp.hide(); opened = false; return; }
        }
        // 机器忙的时候面板展开得慢，只看一次会错过，所以接着找几秒
        if (lamp.on() || opened && android.os.SystemClock.uptimeMillis() < panelUntil) ui.postDelayed(panel, 250);
        else opened = false;
    }

    /** 过一会儿开始找控制中心的面板，最多找 4 秒 */
    private void watchPanel() {
        panelMiss = 0;
        panelUntil = android.os.SystemClock.uptimeMillis() + 4000;
        ui.removeCallbacks(panel);
        ui.postDelayed(panel, 450);
    }

    private android.graphics.Rect panelFocus() {
        android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !Lang.HOME.contentEquals(String.valueOf(root.getPackageName()))) return null;
        android.view.accessibility.AccessibilityNodeInfo n = focused(root, new int[]{300});
        if (n == null) return null;
        android.graphics.Rect r = bounds(n);
        int w = getResources().getDisplayMetrics().widthPixels;
        return r.left > w * 0.66 && r.right < w * 0.965 && r.top > w * 0.095 && r.bottom < w * 0.3 ? r : null;
    }

    private final Runnable drop = () -> unbind(this.stickers);

    private void stickers(String what) {
        ui.removeCallbacks(drop); // 上一次的松手计时别掐断这一次
        unbind(stickers);
        bindService(new Intent(what).setClassName("site.leolee.clean", "site.leolee.clean.StickerService"), stickers, BIND_AUTO_CREATE);
    }

    private void unbind(ServiceConnection c) {
        try { unbindService(c); } catch (IllegalArgumentException ignored) { }
    }

    /** 现在就在桌面上的话把圣诞装饰挂上 */
    private void dress() {
        android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && festive != null && Lang.HOME.contentEquals(String.valueOf(root.getPackageName()))) {
            festive.show();
            badge();
            front = Lang.HOME;
            ui.removeCallbacks(wallpaper);
            ui.postDelayed(wallpaper, 3000); // 顺便把半小时换贴图的计时接上
        }
    }

    /** 焦点在桌面第一排的图标上就返回它，否则 null。只看位置，不读内容 */
    private android.view.accessibility.AccessibilityNodeInfo topRowFocus() {
        android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !Lang.HOME.contentEquals(String.valueOf(root.getPackageName()))) return null;
        android.view.accessibility.AccessibilityNodeInfo n = focused(root, new int[]{300});
        // 只看高度不够：桌面滚到最底下时，最后一排也停在这个高度。上面还露着别的图标行，就不是第一排
        return n != null && topRow(bounds(n)) && !tileAbove(root, bounds(n).top, new int[]{300}) ? n : null;
    }

    /** 焦点那一排上面还有没有图标大小的格子（第一排上面只有壁纸和右上角的小按钮） */
    private boolean tileAbove(android.view.accessibility.AccessibilityNodeInfo n, int top, int[] left) {
        if (n == null || left[0]-- <= 0) return false;
        int w = getResources().getDisplayMetrics().widthPixels;
        android.graphics.Rect r = bounds(n);
        if (n.isFocusable() && r.width() > w * 0.08 && r.width() < w * 0.3 && r.height() > w * 0.05 && r.bottom <= top + 4 && r.bottom > 0) return true;
        for (int i = 0; i < n.getChildCount(); i++) if (tileAbove(n.getChild(i), top, left)) return true;
        return false;
    }

    /** 焦点在右上角控制中心那个胶囊上（没展开）就返回它 */
    private android.view.accessibility.AccessibilityNodeInfo statusFocus() {
        android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !Lang.HOME.contentEquals(String.valueOf(root.getPackageName()))) return null;
        android.view.accessibility.AccessibilityNodeInfo n = focused(root, new int[]{300});
        if (n == null) return null;
        android.graphics.Rect r = bounds(n);
        int w = getResources().getDisplayMetrics().widthPixels;
        Log.i("HangulGuard", "下键时焦点 " + r);
        return r.bottom < w * 0.08 && r.left > w * 0.6 && r.width() < w * 0.25 ? n : null;
    }

    private static android.graphics.Rect bounds(android.view.accessibility.AccessibilityNodeInfo n) {
        android.graphics.Rect r = new android.graphics.Rect();
        n.getBoundsInScreen(r);
        return r;
    }

    /** 有图标那么宽，而且在首页停着时第一排的高度；顶上的状态栏按钮、控制中心和翻下去的列表都不算 */
    private boolean topRow(android.graphics.Rect r) {
        int w = getResources().getDisplayMetrics().widthPixels;
        return r.width() > w * 0.1 && r.width() < w * 0.3 && r.top > w * 0.35 && r.top < w * 0.45;
    }

    /** 把桌面焦点放到第一排最左边的图标上 */
    private void firstIcon() {
        android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !Lang.HOME.contentEquals(String.valueOf(root.getPackageName()))) return;
        android.view.accessibility.AccessibilityNodeInfo best = leftmost(root, null, new int[]{300});
        if (best != null) best.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_FOCUS);
    }

    private android.view.accessibility.AccessibilityNodeInfo leftmost(android.view.accessibility.AccessibilityNodeInfo n, android.view.accessibility.AccessibilityNodeInfo best, int[] left) {
        if (n == null || left[0]-- <= 0) return best;
        if (n.isFocusable() && topRow(bounds(n)) && (best == null || bounds(n).left < bounds(best).left)) best = n;
        for (int i = 0; i < n.getChildCount(); i++) best = leftmost(n.getChild(i), best, left);
        return best;
    }

    /** 已经在最左边：把焦点送到同一排最右边。桌面自己到头是停住的。返回是否接管了这次按键 */
    private boolean wrap(android.view.accessibility.AccessibilityNodeInfo at) {
        int w = getResources().getDisplayMetrics().widthPixels;
        android.view.accessibility.AccessibilityNodeInfo row = at.getParent(), last = null;
        if (bounds(at).left > w * 0.08 || row == null) return false;
        int far = bounds(at).left;
        for (int i = 0; i < row.getChildCount(); i++) {
            android.view.accessibility.AccessibilityNodeInfo c = row.getChild(i);
            if (c == null || !c.isFocusable()) continue;
            android.graphics.Rect r = bounds(c);
            if (topRow(r) && r.left > far) { far = r.left; last = c; }
        }
        return last != null && last.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_FOCUS);
    }

    /** 桌面整块是画出来的，系统的 findFocus 只给到外层画布，所以往里找最深的那个焦点。left 是最多看几个节点 */
    private static android.view.accessibility.AccessibilityNodeInfo focused(android.view.accessibility.AccessibilityNodeInfo n, int[] left) {
        if (n == null || left[0]-- <= 0) return null;
        for (int i = 0; i < n.getChildCount(); i++) {
            android.view.accessibility.AccessibilityNodeInfo f = focused(n.getChild(i), left);
            if (f != null) return f;
        }
        return n.isFocused() ? n : null;
    }

    private void sidebar() {
        if (!front.equals(Lang.HOME)) return; // 这两秒里已经去了别处
        try {
            startActivity(new Intent().setClassName("cn.formovie.fengos.settings", "cn.formovie.fengos.settings.ui.activity.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (RuntimeException e) { Log.w("HangulGuard", "打不开设置栏", e); }
    }

    private void clean() {
        ui.postDelayed(this::dress, 6000); // 清理完再确认一遍装饰还在

        try {
            startActivity(new Intent().setClassName("site.leolee.clean", "site.leolee.clean.CleanActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        } catch (RuntimeException e) { Log.w("HangulGuard", "没装一键清理", e); }
    }

    private void ask() {
        if (!askLanguage) return;
        askLanguage = false;
        startActivity(new Intent(this, LanguageActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN, first = down && e.getRepeatCount() == 0;
        if (e.getKeyCode() == KeyEvent.KEYCODE_HOME) {
            if (first) {
                if (picker != null) { picker.hide(); themes.hide(); lamp.hide(); opened = false; if (lamp.dark()) lamp.wake(); }
                if (dreaming) performGlobalAction(GLOBAL_ACTION_BACK); // 先退出屏保
                Lang.goHome(this);
            }
            return true;
        }
        if (e.getKeyCode() == KeyEvent.KEYCODE_ALL_APPS) {
            if (first) {
                // 连按两下：输入法切过去又切回来等于没动，顺便清内存
                boolean twice = e.getEventTime() - lastApps < 500;
                lastApps = twice ? 0 : e.getEventTime();
                Boolean ko = Lang.toggleIme(this);
                if (toast != null) toast.cancel(); // 连按时只留最后一条
                if (twice) { clean(); return true; }
                toast = Toast.makeText(this, ko == null ? "切换失败 / 전환 실패" : ko ? "한국어 키보드" : "中文输入法", Toast.LENGTH_SHORT);
                toast.show();
            }
            return true;
        }
        if (picker != null) {
            int k = e.getKeyCode();
            if (first) {
                pickKey = 0;
                boolean mine = false;
                if (k == KeyEvent.KEYCODE_BACK) opened = false;
                else if (opened && !lamp.on() && !picker.on() && !themes.on() && panelFocus() != null) lamp.show(); // 按得快，还没轮到下一次检查
                if (lamp.dark() && !lamp.focused()) { lamp.wake(); mine = true; } // 熄着灯，先亮起来
                else if (themes.on()) mine = themes.key(k);
                else if (lamp.focused()) mine = lamp.key(k);
                else if (picker.on()) mine = picker.key(k);
                else if (k == KeyEvent.KEYCODE_DPAD_DOWN && lamp.on()) {
                    android.graphics.Rect r = panelFocus();
                    if (r != null && r.top > getResources().getDisplayMetrics().widthPixels * 0.22) { lamp.focus(true); mine = true; }
                }
                else if (k == KeyEvent.KEYCODE_DPAD_LEFT && front.equals(Lang.HOME) && !dreaming && statusFocus() != null) mine = picker.showTheme();
                else if (k == KeyEvent.KEYCODE_DPAD_UP && front.equals(Lang.HOME) && !dreaming) {
                    android.view.accessibility.AccessibilityNodeInfo at = topRowFocus();
                    mine = at != null && picker.show(bounds(at).centerX(), false);
                } else if (k == KeyEvent.KEYCODE_DPAD_DOWN && front.equals(Lang.HOME) && !dreaming) {
                    android.view.accessibility.AccessibilityNodeInfo at = statusFocus();
                    mine = at != null && picker.show(bounds(at).centerX(), true);
                }
                // 控制中心按确认会展开、按别的可能收起：等它动完看一眼
                boolean ok = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER;
                boolean open = !mine && ok && !lamp.on() && front.equals(Lang.HOME) && !dreaming && statusFocus() != null;
                if (open) opened = true;
                if (!mine && (lamp.on() || open)) watchPanel();
                if (mine) { pickKey = k; return true; }
            } else if (k == pickKey) {
                if (!down) pickKey = 0;
                else if (lamp.focused()) lamp.key(k, true); // 按住左右：睡眠滚轮连着滚
                return true;
            }
        }
        if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
            // 短按照常移动，在最左边再按就绕到最右边；在第一排按住两秒，拉出侧边设置栏
            ui.removeCallbacks(sidebar);
            if (first) {
                leftMine = false;
                android.view.accessibility.AccessibilityNodeInfo at = front.equals(Lang.HOME) && !dreaming ? topRowFocus() : null;
                if (at != null) { ui.postDelayed(sidebar, 2000); leftMine = wrap(at); }
            }
            return leftMine;
        }
        if (e.getKeyCode() == KEYCODE_VOICE) {
            if (first) voiceMine = Dictation.keyDown() || HangulIme.voiceKey();
            boolean mine = voiceMine;
            if (!down) { if (mine) Dictation.keyUp(); voiceMine = false; }
            return mine;
        }
        return false;
    }

    @Override public void onInterrupt() { }

    @Override
    public void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        release();
        if (picker != null) { picker.destroy(); themes.hide(); lamp.destroy(); }
        if (festive != null) festive.destroy();
        if (pulse != null) pulse.stop();
        if (sweet != null) sweet.destroy();
        unbind(stickers);
        try { unregisterReceiver(events); } catch (IllegalArgumentException ignored) { }
        super.onDestroy();
    }
}
