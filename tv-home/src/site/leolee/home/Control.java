package site.leolee.home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.media.AudioManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextPaint;
import android.util.Log;
import android.view.KeyEvent;

/**
 * 控制中心：右上角展开的一块面板。上面两排圆按钮，下面三条：音量、亮度、睡眠定时。
 * 在桌面上从右上角打开；在别的 App 里按住主页键也能叫出来，浮在画面上，看片时调亮度不用退出来。
 * 亮度调的是投影仪的灯，调到头是熄灯听歌，再按任意键亮回来。睡眠像滚轮一样一分钟一格，停手 2 秒开始倒数。
 */
final class Control extends Panel {
    private static final int SOURCE = 0, WIFI = 1, SETTINGS = 2, CLEAN = 3, FOCUS = 4, DREAM = 5, LANG = 6, POWER = 7;
    /** 家庭版少两个（游戏机、语言），一排三个，大一点 */
    private static final int[] SHOWN = Edition.FAMILY ? new int[] {WIFI, SETTINGS, CLEAN, FOCUS, DREAM, POWER} : new int[] {SOURCE, WIFI, SETTINGS, CLEAN, FOCUS, DREAM, LANG, POWER};
    private static final int COLS = SHOWN.length / 2;
    private static final int[] ICONS = {R.drawable.ic_gamepad_2, R.drawable.ic_wifi, R.drawable.ic_settings, R.drawable.ic_brush_cleaning,
            R.drawable.ic_focus, R.drawable.ic_images, R.drawable.ic_languages, R.drawable.ic_power};
    private static final float PX = 1168, PY = 44, PW = 640, PAD = 34, CELL = (PW - 2 * PAD) / COLS, HEAD = 74, LINE = 158, BAR = 92, GAP = 14, ROUND = 58;
    private static final float PH = PAD + HEAD + 2 * LINE + 8 + 3 * BAR + 2 * GAP + PAD;
    private static final int[] STOPS = {5, 10, 15, 30, 60}; // 睡眠滚轮滚到这几个常用值会顿一下

    private final Bitmap back; // 玻璃底，只做一次
    private final Paint p = UI.paint();
    private final TextPaint text = UI.text(24, 0xFFFFFFFF, false);
    private final RectF r = new RectF();
    private final Path clip = new Path();
    private final AudioManager am;
    private final Lamp lamp;
    private Net.State net = new Net.State();
    private int row, col, last; // 0、1 是按钮，2、3、4 是三条
    private boolean sure; // 待机按过一下了
    private int pick = -1; // 睡眠滚轮上正在选的分钟，-1 是没动过
    private long held;

    /** 面板的玻璃底，上面压一层深色，白字才清楚。没有糊好的壁纸（浮在别的 App 上）就是深色底。要画十几毫秒，最好先在后台备好 */
    static Bitmap plate(Bitmap glass) { return UI.plate(glass, PX, PY, PW, PH, ROUND, 0x8C17141C); }

    /** floating 是浮在别的 App 上 */
    Control(Context c, Host h, Bitmap plate, boolean floating) {
        super(c, h, floating ? 0.75f : 0.6f, PX - 40, PY - 30, PW + 80, PH + 70, PX + PW - 60, PY + 10, 0);
        back = plate != null ? plate : plate(null);
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        lamp = Lamp.get(c);
        lamp.watch = this::redraw;
        UI.work(() -> { Net.State n = Net.state(c); UI.main.post(() -> { net = n; redraw(); }); });
        if (floating) row = 2; // 看片时叫出来多半是调音量、亮度
        open();
        rest();
    }

    private final Runnable idle = this::close;

    private void rest() { UI.main.removeCallbacks(idle); UI.main.postDelayed(idle, 45000); }

    @Override
    void closed() {
        lamp.watch = null;
        UI.main.removeCallbacks(idle);
        UI.main.removeCallbacks(start);
        if (pick >= 0) start.run(); // 滚到一半就关面板：按已经选的算
    }

    // ---------- 按键 ----------

    @Override
    public void move(int k, long h) {
        if (closing) return;
        rest();
        sure = false;
        boolean left = k == KeyEvent.KEYCODE_DPAD_LEFT, right = k == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (k == KeyEvent.KEYCODE_DPAD_UP) { if (row > 0) { row--; if (row == 1) col = last; } }
        else if (k == KeyEvent.KEYCODE_DPAD_DOWN) { if (row < 4) { if (row < 2) last = col; row++; } }
        else if (row < 2) col = Math.max(0, Math.min(COLS - 1, col + (left ? -1 : 1)));
        else if (row == 2) {
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), v = am.getStreamVolume(AudioManager.STREAM_MUSIC), d = h > 900 ? 2 : 1;
            am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, Math.min(max, v + (left ? -d : d))), 0);
        } else if (row == 3) { if (lamp.root() || lamp.twoStep()) lamp.step(left ? -1 : 1); }
        else if (left || right) wheel(right ? 1 : -1, h > 0);
        redraw();
    }

    private void wheel(int d, boolean repeat) {
        if (pick < 0) { long l = lamp.left(); pick = l > 0 ? (int) Math.min(60, (l + 59999) / 60000) : 0; }
        long now = SystemClock.uptimeMillis();
        for (int s : STOPS) if (repeat && pick == s && now - held < 430) return; // 按住连滚时在常用值上顿一下
        pick = Math.max(0, Math.min(60, pick + d));
        for (int s : STOPS) if (pick == s) held = now;
        UI.main.removeCallbacks(start);
        UI.main.postDelayed(start, 2000);
    }

    private final Runnable start = new Runnable() {
        @Override public void run() {
            if (pick < 0) return;
            lamp.sleepIn(pick);
            pick = -1;
            redraw();
        }
    };

    @Override
    public void click() {
        if (closing) return;
        rest();
        Context c = getContext();
        if (row == 2) {
            boolean mute = am.isStreamMute(AudioManager.STREAM_MUSIC);
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, mute ? AudioManager.ADJUST_UNMUTE : AudioManager.ADJUST_MUTE, 0);
        } else if (row == 3 && lamp.twoStep()) lamp.step(lamp.level() < 80 ? 1 : -1);
        else if (row == 3 && !lamp.root()) open(side());
        else if (row == 3) { if (lamp.dark()) lamp.wake(); else lamp.set(0); }
        else if (row == 4) { if (pick >= 0) { UI.main.removeCallbacks(start); start.run(); } else if (lamp.left() > 0) lamp.sleepIn(0); }
        else switch (SHOWN[row * COLS + col]) {
            case SOURCE: open(new Intent().setClassName("site.leolee.hdmi", "site.leolee.hdmi.HdmiActivity")); break;
            case WIFI: open(new Intent(Settings.ACTION_WIFI_SETTINGS)); break;
            case SETTINGS: open(side()); break;
            case CLEAN: close(); Clean.run(c); break;
            case FOCUS:
                if (!lamp.root()) { open(focus()); break; }
                close(); Hud.say(c, R.drawable.ic_focus, Lang.t("正在对焦…", "초점 맞추는 중…"), 4000); lamp.focus(); break;
            case DREAM: host.leave(() -> dream(c)); break;
            case LANG: open(new Intent().setClassName("site.leolee.hangul", "site.leolee.hangul.LanguageActivity")); break;
            default:
                if (sure) { close(); lamp.off(); } else sure = true;
        }
        redraw();
    }

    /** 峰米自己的对焦页，打开就自动对一次。没有 root 时用它 */
    static Intent focus() { return new Intent("com.fengmi.projector.imaging.action.START_FOCUS").setPackage("com.fengmi.projector.imaging"); }

    /** 峰米自己的侧边设置栏：画面、声音、校正都在里面 */
    static Intent side() { return new Intent().setClassName("cn.formovie.fengos.settings", "cn.formovie.fengos.settings.ui.activity.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION); }

    static void dream(Context c) {
        try { c.startActivity(new Intent(Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (RuntimeException e) { Log.w(UI.TAG, "启动不了屏保", e); }
    }

    private void open(Intent i) {
        Context c = getContext();
        host.leave(() -> {
            try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (RuntimeException e) { Log.w(UI.TAG, "打不开", e); Hud.say(c, R.drawable.ic_info, Lang.t("这个打不开", "열 수 없어요")); }
        });
    }

    // ---------- 画 ----------

    private static String name(int i) {
        switch (i) {
            case SOURCE: return "Switch";
            case WIFI: return Lang.t("网络", "네트워크");
            case SETTINGS: return Lang.t("设置", "설정");
            case CLEAN: return Lang.t("清理", "정리");
            case FOCUS: return Lang.t("对焦", "초점");
            case DREAM: return Lang.t("屏保", "화면 보호기");
            case LANG: return Lang.t("语言", "언어");
            default: return Lang.t("待机", "대기 모드");
        }
    }

    @Override
    void paint(Canvas c) {
        p.setColor(0xFFFFFFFF);
        c.drawBitmap(back, PX - 2, PY - 2, p);
        head(c);
        for (int i = 0; i < SHOWN.length; i++) button(c, i);
        float y = PY + PAD + HEAD + 2 * LINE + 8;
        volume(c, y);
        bright(c, y + BAR + GAP);
        night(c, y + 2 * (BAR + GAP));
    }

    /** 第一行：连着哪个 Wi-Fi、梯子开没开、声音从哪儿出 */
    private void head(Canvas c) {
        float x = PX + PAD + 8, y = PY + PAD + 22;
        text.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(UI.medium);
        text.setTextSize(23);
        String w = net.ssid != null ? net.ssid : net.wifi ? Lang.t("Wi-Fi 已连接", "Wi-Fi 연결됨") : net.wired ? Lang.t("网线", "유선") : Lang.t("没联网", "연결 안 됨");
        x = chip(c, x, y, net.wifi ? R.drawable.ic_wifi : net.wired ? R.drawable.ic_ethernet_port : R.drawable.ic_wifi_off, w);
        if (net.vpn) x = chip(c, x, y, R.drawable.ic_shield_check, Edition.FAMILY ? "VPN" : Lang.t("梯子", "VPN"));
        if (net.speaker != null) chip(c, x, y, R.drawable.ic_speaker, net.speaker);
    }

    private float chip(Canvas c, float x, float y, int icon, String s) {
        UI.icon(c, getContext(), icon, x + 13, y, 26, p, 0xCCFFFFFF);
        text.setColor(0xCCFFFFFF);
        String q = UI.cut(s, text, Math.max(60, PX + PW - PAD - x - 36));
        c.drawText(q, x + 36, y + 8, text);
        return x + 36 + text.measureText(q) + 30;
    }

    private void button(Canvas c, int i) {
        boolean me = row == i / COLS && col == i % COLS;
        int what = SHOWN[i];
        float x = PX + PAD + CELL * (i % COLS + 0.5f), y = PY + PAD + HEAD + LINE * (i / COLS) + 48, rad = me ? 52 : 46;
        if (me) { r.set(x - rad, y - rad, x + rad, y + rad); UI.shadow(c, r, 22, 8, 0.4f, p); }
        boolean warn = what == POWER && me && sure;
        p.setColor(warn ? 0xFFFF5A4F : me ? 0xFFFFFFFF : 0x29FFFFFF);
        c.drawCircle(x, y, rad, p);
        UI.icon(c, getContext(), ICONS[what], x, y, me ? 46 : 42, p, warn || !me ? 0xFFFFFFFF : 0xFF1C1A20);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(me ? UI.semi : UI.medium);
        text.setTextSize(23);
        text.setColor(me ? 0xFFFFFFFF : 0xBFFFFFFF);
        c.drawText(UI.cut(warn ? Lang.t("再按一次", "한 번 더") : name(what), text, CELL + 6), x, y + 84, text);
    }

    /** 一条：里面从左填到 v，图标和名字在左边，数值在右边 */
    private void bar(Canvas c, float y, boolean me, float v, int icon, String name, String value, int tint) {
        r.set(PX + PAD, y, PX + PW - PAD, y + BAR);
        float k = BAR / 2;
        p.setColor(me ? 0x40FFFFFF : 0x1FFFFFFF);
        c.drawRoundRect(r, k, k, p);
        if (v > 0) {
            c.save();
            clip.rewind();
            clip.addRoundRect(r, k, k, Path.Direction.CW);
            c.clipPath(clip);
            p.setColor(me ? tint : UI.fade(tint, 0.42f));
            c.drawRect(r.left, y, r.left + Math.max(BAR * 0.9f, r.width() * v), y + BAR, p);
            c.restore();
        }
        if (me) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4);
            p.setColor(0xFFFFFFFF);
            r.inset(-5, -5);
            c.drawRoundRect(r, k + 5, k + 5, p);
            p.setStyle(Paint.Style.FILL);
            r.inset(5, 5);
        }
        boolean dark = me && v > 0.12f; // 填到图标底下了，图标改深色
        UI.icon(c, getContext(), icon, r.left + 50, y + k, 38, p, dark ? 0xFF1C1A20 : 0xFFFFFFFF);
        text.setTypeface(UI.semi);
        text.setTextSize(27);
        if (name != null) {
            text.setTextAlign(Paint.Align.LEFT);
            text.setColor(me && v > 0.3f ? 0xFF1C1A20 : 0xFFFFFFFF);
            c.drawText(name, r.left + 84, y + k + 10, text);
        }
        if (value != null) {
            text.setTextAlign(Paint.Align.RIGHT);
            text.setColor(me && v > 0.96f ? 0xFF1C1A20 : 0xFFFFFFFF);
            c.drawText(value, r.right - 32, y + k + 10, text);
        }
    }

    private void volume(Canvas c, float y) {
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), v = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        boolean mute = am.isStreamMute(AudioManager.STREAM_MUSIC) || v == 0;
        bar(c, y, row == 2, mute ? 0 : (float) v / max, mute ? R.drawable.ic_volume_x : v * 2 < max ? R.drawable.ic_volume_1 : R.drawable.ic_volume_2, Lang.t("音量", "음량"), mute ? Lang.t("静音", "음소거") : String.valueOf(v), 0xFFFFFFFF);
    }

    private void bright(Canvas c, float y) {
        if (lamp.twoStep()) {
            boolean eco = lamp.level() < 80;
            bar(c, y, row == 3, eco ? 0.5f : 1, eco ? R.drawable.ic_sun_dim : R.drawable.ic_sun, Lang.t("亮度", "밝기"), eco ? Lang.t("省电", "절전") : Lang.t("标准", "표준"), 0xFFFFD37A);
            return;
        }
        if (!lamp.root()) { bar(c, y, row == 3, 0, R.drawable.ic_sun, Lang.t("亮度", "밝기"), Lang.t("在设置 · 图像里调", "설정 · 화면에서"), 0xFFFFD37A); return; }
        int v = lamp.level();
        bar(c, y, row == 3, v / 100f, v == 0 ? R.drawable.ic_moon : v < 50 ? R.drawable.ic_sun_dim : R.drawable.ic_sun, Lang.t("亮度", "밝기"), v == 0 ? Lang.t("熄灯", "끄기") : v + "%", 0xFFFFD37A);
    }

    private void night(Canvas c, float y) {
        boolean me = row == 4;
        long left = lamp.left();
        if (!me) {
            bar(c, y, false, 0, R.drawable.ic_moon_star, Lang.t("睡眠定时", "취침 예약"), left > 0 ? String.format(java.util.Locale.US, "%d:%02d", left / 60000, left / 1000 % 60) : Lang.t("关", "끔"), 0xFFB9A7FF);
            return;
        }
        bar(c, y, true, 0, R.drawable.ic_moon_star, Lang.t("睡眠", "취침"), null, 0xFFB9A7FF);
        // 滚轮：中间大字，两边各露两格，越远越淡
        int now = pick >= 0 ? pick : left > 0 ? (int) Math.min(60, (left + 59999) / 60000) : 0;
        float mid = PX + PW - PAD - 196, cy = y + BAR / 2;
        text.setTextAlign(Paint.Align.CENTER);
        for (int d = -2; d <= 2; d++) {
            int v = now + d;
            if (v < 0 || v > 60) continue;
            text.setTextSize(d == 0 ? 38 : 27 - Math.abs(d) * 2);
            text.setColor(d == 0 ? 0xFFFFD37A : Math.abs(d) == 1 ? 0x99FFFFFF : 0x4DFFFFFF);
            c.drawText(v == 0 ? Lang.t("关", "끔") : String.valueOf(v), mid + d * 72, cy + (d == 0 ? 13 : 9), text);
        }
        if (now > 0) {
            text.setTextAlign(Paint.Align.LEFT);
            text.setTextSize(18);
            text.setColor(0xB3FFFFFF);
            c.drawText(Lang.t("分", "분"), mid + (now > 9 ? 25 : 14), cy + 12, text);
        }
        UI.icon(c, getContext(), R.drawable.ic_chevron_left, mid - 190, cy, 30, p, 0x99FFFFFF);
        UI.icon(c, getContext(), R.drawable.ic_chevron_right, mid + 176, cy, 30, p, 0x99FFFFFF);
    }
}
