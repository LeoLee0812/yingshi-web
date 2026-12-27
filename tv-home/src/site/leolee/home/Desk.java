package site.leolee.home;

import android.animation.ValueAnimator;
import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 桌面本身，从下往上几层：壁纸、照片墙、飘雪、应用、时钟和右上角胶囊，再上面临时盖一层面板。
 * 焦点自己管，不用系统那套：应用按「上」到正上方的照片，再上到胶囊；按「下」原路回来。
 * 静止时一帧都不画。离开桌面 8 秒后把壁纸和照片扔掉，内存让给别的 App；回来先垫糊的底，图解好了再对上焦。
 */
final class Desk extends FrameLayout implements Remote.Target, Sheet.Host {
    private static final int BAR = 0, WALL = 1, APPS = 2;
    private static final long ROUND = 30 * 60 * 1000, CLOUD = 5 * 60 * 1000, KEEP = 8000;

    final Remote remote = new Remote(this);
    private final FrameLayout scene; // 面板以外的所有东西
    private final Backdrop back;
    private final Gallery wall;
    private final Festive snow;
    private final Shelf shelf;
    private final Clock clock;
    private final TopBar bar;
    private Sheet over;
    private int zone = APPS, papers, deals;
    private boolean awake, all;
    private String listed = "";
    private long edge; // 按住左键时，在最左边停了多久
    private boolean pulled;

    private final BroadcastReceiver packs = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { apps(); }
    };
    /** 刚连上网、系统对好了时间（刚开机时钟是错的）：马上补一遍杂活，别等下一个 5 分钟 */
    private final BroadcastReceiver world = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (isInitialStickyBroadcast()) return;
            clock.live(true);
            UI.main.removeCallbacks(chores);
            UI.main.postDelayed(chores, 3000);
        }
    };

    Desk(Context c) {
        super(c);
        setClipChildren(false);
        scene = new FrameLayout(c);
        scene.setClipChildren(false);
        addView(scene, new LayoutParams(UI.W, UI.H));
        back = new Backdrop(c);
        wall = new Gallery(c);
        snow = new Festive(c);
        clock = new Clock(c);
        bar = new TopBar(c);
        shelf = new Shelf(c, this::scrolled);
        for (View v : new View[] {back, wall, snow, shelf}) scene.addView(v, new LayoutParams(UI.W, UI.H));
        LayoutParams l = new LayoutParams(900, Clock.H);
        l.leftMargin = UI.X0;
        l.topMargin = 44;
        scene.addView(clock, l);
        l = new LayoutParams(TopBar.VW, TopBar.VH);
        l.leftMargin = UI.X1 - TopBar.VW + 2;
        l.topMargin = 42;
        scene.addView(bar, l);
        shelf.enter();
    }

    /** 画面一律按 1920×1080 摆，屏幕不是这么大就整体缩放 */
    @Override
    protected void onMeasure(int w, int h) {
        super.onMeasure(MeasureSpec.makeMeasureSpec(UI.W, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(UI.H, MeasureSpec.EXACTLY));
        float k = MeasureSpec.getSize(w) / (float) UI.W;
        if (k > 0 && k != getScaleX()) { setPivotX(0); setPivotY(0); setScaleX(k); setScaleY(k); }
    }

    private void scrolled(float y, float t) {
        wall.scroll(y, t);
        snow.scroll(t);
        back.frost(Math.min(1, t * 1.35f));
        float a = Math.max(0, 1 - t * 2.6f);
        for (View v : new View[] {clock, bar}) { v.setAlpha(a); v.setTranslationY(-y * 0.3f); v.setVisibility(a == 0 ? INVISIBLE : VISIBLE); }
    }

    private Bitmap glass() { return back.paper() == null ? null : back.paper().glass; }

    // 控制中心和主题面板的玻璃底：选到右上角胶囊时在后台先做好，按确认就能马上开
    private Bitmap center, sheet;

    private void prepare() {
        Bitmap g = glass();
        UI.work(() -> {
            Bitmap a = Control.plate(g), b = ThemeSheet.plate(g);
            UI.main.post(() -> { if (g == glass() && zone == BAR) { center = a; sheet = b; } });
        });
    }

    Bitmap sheet() { return sheet != null ? sheet : ThemeSheet.plate(glass()); }

    // ---------- 来和走 ----------

    void wake() {
        if (awake) return;
        awake = true;
        remote.reset();
        UI.main.removeCallbacks(free);
        Store.config(getContext());
        clock.live(true);
        bar.live(true);
        IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        getContext().registerReceiver(packs, f);
        f = new IntentFilter("android.net.conn.CONNECTIVITY_CHANGE");
        f.addAction(Intent.ACTION_TIME_CHANGED);
        getContext().registerReceiver(world, f);
        boolean due = due();
        if (due || back.empty()) paper(due);
        if (due || wall.empty()) photos(due);
        apps();
        festive();
        UI.main.post(chores);
        if (Keys.live != null) Keys.live.home();
    }

    void sleep() {
        if (!awake) return;
        awake = false;
        if (over != null) over.close();
        shelf.drop();
        if (zone != APPS) back(); // 下次回来焦点在应用上，不留在照片或胶囊上
        clock.live(false);
        bar.live(false);
        snow.run(false);
        getContext().unregisterReceiver(packs);
        getContext().unregisterReceiver(world);
        UI.main.removeCallbacks(chores);
        UI.main.removeCallbacks(idle);
        UI.main.postDelayed(free, KEEP);
        if (later) { later = false; Store.sp(getContext()).edit().putLong("dealt", 0).apply(); } // 欠着的那批，下次回来再换
        if (all) { all = false; listed = ""; }
    }

    private final Runnable free = this::free;

    private void free() { back.release(); wall.release(); center = sheet = null; }

    /** 按主页键：收掉面板，回到第一排第一个 */
    void home() {
        if (over != null) over.close();
        if (zone == BAR) bar.leave(); else if (zone == WALL) wall.leave();
        zone = APPS;
        shelf.home(true);
    }

    // ---------- 壁纸和照片 ----------

    private boolean due() {
        long now = System.currentTimeMillis(), at = Store.sp(getContext()).getLong("dealt", 0);
        return now - at > ROUND || now < at;
    }

    private void paper(boolean next) { paper(Theme.now(getContext()), next, null); }

    private void paper(int theme, boolean next, Runnable done) {
        int mine = ++papers;
        Context c = getContext();
        Papers.Paper had = back.paper();
        UI.work(() -> {
            Papers.Paper p = null;
            try {
                String id = Papers.pick(c, theme, next);
                if (id == null && theme == Theme.SCENE && Papers.refresh(c)) id = Papers.pick(c, theme, next);
                if (id != null) p = Papers.load(c, id, had);
            } catch (Exception | OutOfMemoryError e) { Log.w(UI.TAG, "壁纸没换成", e); }
            Papers.Paper got = p;
            Bitmap plate = got != null && over instanceof ThemeSheet ? ThemeSheet.plate(got.glass) : null;
            UI.main.post(() -> {
                if (done != null) done.run();
                if (got == null) return;
                if (mine != papers || !awake) { // 等它解好时已经换了主意：显存马上还掉，跟正挂着的那张共用的别动
                    got.drop(back.paper() != null && got.soft[2] == back.paper().soft[2]);
                    return;
                }
                if (back.empty()) HomeActivity.mark("壁纸");
                back.show(got);
                shelf.glass(got.tray);
                bar.caption(Lang.korean() ? null : got.place); // 地名是必应给的中文
                center = sheet = null;
                if (plate != null && over instanceof ThemeSheet) ((ThemeSheet) over).glass(plate);
                if (zone == BAR) prepare();
            });
        });
    }

    private void photos(boolean next) { photos(next, null); }

    private boolean later; // 正看着大图时来了新照片，等看完再换

    private void photos(boolean next, Runnable done) {
        if (over instanceof Viewer) { later = true; if (done != null) done.run(); return; }
        int mine = ++deals, theme = Theme.now(getContext());
        Context c = getContext();
        if (next) Store.sp(c).edit().putLong("dealt", System.currentTimeMillis()).apply();
        UI.work(() -> {
            List<Prints.Print> l = Prints.deal(c, theme, next);
            Runnable ready = () -> UI.main.post(() -> {
                l.removeIf(p -> p.pic == null);
                if (done != null) done.run();
                if (over instanceof Viewer) later = true; // 解到一半时点开了大图：别把人家正看的那张抽走
                if (mine != deals || !awake || over instanceof Viewer) { for (Prints.Print p : l) p.pic.recycle(); return; }
                if (zone == WALL && over == null && l.isEmpty()) { zone = APPS; shelf.enter(); }
                if (wall.empty()) HomeActivity.mark("照片");
                wall.show(l, true);
            });
            if (l.isEmpty()) { ready.run(); return; }
            AtomicInteger left = new AtomicInteger(l.size()); // 几张分头解，最后一张好了一起摆上
            for (Prints.Print p : l) UI.work(() -> { try { Prints.load(c, p); } finally { if (left.decrementAndGet() == 0) ready.run(); } });
        });
    }

    /** 换一批：壁纸和照片一起换，两样都好了箭头才停 */
    private void swap() {
        if (bar.busy()) return;
        bar.busy(true);
        long at = SystemClock.uptimeMillis();
        int[] left = {2};
        Runnable one = () -> { if (--left[0] == 0) UI.main.postDelayed(() -> bar.busy(false), Math.max(0, 600 - (SystemClock.uptimeMillis() - at))); };
        paper(Theme.now(getContext()), true, one);
        photos(true, one);
    }

    /** 图库变了（电脑同步、相册里删了、云端来了新的）：重新摆一桌 */
    void library() { listed = ""; if (awake) { photos(true); paper(false); apps(); } else { free.run(); Store.sp(getContext()).edit().putLong("dealt", 0).apply(); } }

    /** 选主题时边选边看 */
    void preview(int theme) { paper(theme, false, null); }

    /** 主题面板开始往下收 */
    void surface() { shelf.sink(false); }

    void theme(int n) {
        Theme.pick(getContext(), n);
        paper(false);
        photos(false);
        festive();
        clock.invalidate(); // 元旦主题多一句倒数
        listed = "";
        apps(); // 影视的封面跟着主题走
    }

    void festive() { snow.run(awake && Theme.decorated(getContext())); }

    /** 停在桌面上时隔一阵干点杂活：到半小时换一批，看看云端、天气、必应 */
    private final Runnable chores = new Runnable() {
        @Override public void run() {
            if (!awake) return;
            if (due() && zone == APPS && over == null) { paper(true); photos(true); }
            cloud();
            Context c = getContext();
            UI.work(() -> { if (Weather.refresh(c)) clock.postInvalidate(); Papers.refresh(c); });
            UI.main.postDelayed(this, CLOUD);
        }
    };

    void cloud() {
        Context c = getContext();
        UI.work(() -> {
            try { if (new Cloud(c).poll() > 0) UI.main.post(() -> { if (awake) photos(true); else Store.sp(c).edit().putLong("dealt", 0).apply(); }); }
            catch (Exception e) { Log.w(UI.TAG, "云端的照片这次没拉成，下次再试：" + e); }
        });
    }

    // ---------- 应用 ----------

    boolean all() { return all; }

    void reveal() { all = !all; listed = ""; apps(); }

    void lift() { shelf.lift(); }

    void apps() {
        Context c = getContext();
        boolean every = all;
        Tile t = shelf.tile();
        String keep = t == null ? null : t.app.pkg;
        UI.work(() -> {
            List<Apps.App> l = Apps.load(c, every);
            StringBuilder b = new StringBuilder().append(Lang.korean()).append(Theme.now(c));
            for (Apps.App a : l) b.append(a.pkg).append(a.label).append('|');
            String sign = b.toString();
            if (sign.equals(listed)) return;
            for (Apps.App a : l) Apps.art(c, a);
            UI.main.post(() -> { listed = sign; shelf.show(l, keep); });
        });
    }

    private void launch(Tile t) {
        if (t == null) return;
        t.press();
        if (t.app.clean()) { Clean.run(getContext()); return; }
        try { getContext().startActivity(Apps.intent(t.app), ActivityOptions.makeScaleUpAnimation(t, Tile.M, Tile.M, UI.TW, UI.TH).toBundle()); }
        catch (RuntimeException e) {
            Log.w(UI.TAG, "打不开 " + t.app.pkg, e);
            Hud.say(getContext(), R.drawable.ic_info, Lang.t("「" + t.app.label + "」打不开", "‘" + t.app.label + "’ 앱을 열 수 없어요"));
            listed = "";
            apps();
        }
    }

    // ---------- 盖在上面的面板 ----------

    private void open(Sheet s) {
        if (over != null) drop(over);
        over = s;
        addView(s.view(), new LayoutParams(UI.W, UI.H));
    }

    @Override
    public void drop(Sheet s) {
        removeView(s.view());
        if (over == s) over = null;
        if (later && awake && !(over instanceof Viewer)) { later = false; photos(true); }
    }

    @Override public void leave(Runnable open) { if (over != null) over.close(); open.run(); }

    private final Paint tint = new Paint();
    private float light = 1;
    private ValueAnimator dusk;

    /** 把整个桌面存成一张图再调暗，比盖一层黑省一整屏的活；面板开合时后面也不用陪着重画。暗到 0 就干脆不画 */
    @Override
    public boolean shade(float to, long ms) {
        if (dusk != null) dusk.cancel();
        scene.setVisibility(VISIBLE);
        scene.setLayerType(LAYER_TYPE_HARDWARE, tint);
        dusk = ValueAnimator.ofFloat(light, to);
        dusk.setDuration(ms);
        dusk.addUpdateListener(a -> {
            light = (float) a.getAnimatedValue();
            int v = Math.round(255 * light);
            tint.setColorFilter(light >= 1 ? null : new LightingColorFilter(v << 16 | v << 8 | v, 0));
            scene.setLayerPaint(tint);
            if (light >= 1 && to >= 1) scene.setLayerType(LAYER_TYPE_NONE, null);
            if (light <= 0 && to <= 0) scene.setVisibility(INVISIBLE); // 往回亮时第一帧也是 0，别把它又藏起来
        });
        dusk.start();
        return true;
    }

    boolean centered() { return over instanceof Control; }

    void center() { if (!(over instanceof Control)) open(new Control(getContext(), this, center != null ? center : Control.plate(glass()), false)); else over.close(); }

    // ---------- 遥控器 ----------

    private final Runnable idle = () -> { if (over == null && zone != APPS) back(); };

    @Override
    public void move(int k, long held) {
        if (over != null) { over.move(k, held); return; }
        UI.main.removeCallbacks(idle);
        UI.main.postDelayed(idle, 60000); // 选着照片走开了，一分钟后自己回到应用
        boolean up = k == KeyEvent.KEYCODE_DPAD_UP, down = k == KeyEvent.KEYCODE_DPAD_DOWN, left = k == KeyEvent.KEYCODE_DPAD_LEFT;
        if (zone == APPS) {
            if (left && pull(held)) return;
            if (shelf.move(k, held) || held > 0) return; // 按住往上只到第一排，别一路冲到顶
            int col = shelf.col();
            shelf.leave();
            if (wall.enter(col)) zone = WALL; else { bar.enter(); zone = BAR; prepare(); }
        } else if (zone == WALL) {
            if (up) { if (held == 0) { wall.leave(); bar.enter(); zone = BAR; prepare(); } }
            else if (down) { int col = wall.col(); wall.leave(); shelf.enter(col); zone = APPS; }
            else wall.step(left ? -1 : 1);
        } else if (down) {
            center = sheet = null;
            bar.leave();
            if (wall.enter(wall.empty() ? 0 : wall.col())) zone = WALL; else { shelf.enter(); zone = APPS; }
        } else if (!up) bar.step(left ? -1 : 1);
    }

    /** 「全部应用」键：翻到第二排，所有应用一屏看全；已经翻上去了就回第一排 */
    void page() {
        if (over != null) over.close();
        if (zone == BAR) bar.leave(); else if (zone == WALL) wall.leave();
        boolean down = zone == APPS && shelf.row() == 0 || zone != APPS;
        zone = APPS;
        shelf.home(true);
        if (down) shelf.move(KeyEvent.KEYCODE_DPAD_DOWN, 0);
    }

    /** 按住左键到了最左边还不放：从左边拉出侧边设置栏 */
    private boolean pull(long held) {
        long now = SystemClock.uptimeMillis();
        if (held == 0) { pulled = false; edge = shelf.col() == 0 ? now : 0; return false; }
        if (pulled || shelf.moving() || shelf.col() != 0) return pulled;
        if (edge == 0) edge = now;
        if (now - edge < 620) return true;
        pulled = true;
        try { getContext().startActivity(Control.side()); } catch (RuntimeException e) { Log.w(UI.TAG, "打不开设置栏", e); }
        return true;
    }

    @Override
    public void click() {
        if (over != null) { over.click(); return; }
        if (zone == APPS) { if (shelf.moving()) shelf.drop(); else launch(shelf.tile()); }
        else if (zone == WALL) { if (!wall.empty()) { Sheet s = Viewer.of(getContext(), this, wall); if (s != null) open(s); } }
        else if (bar.at() == TopBar.SWAP) swap();
        else if (bar.at() == TopBar.THEME) { shelf.sink(true); open(new ThemeSheet(getContext(), this)); }
        else center();
    }

    @Override
    public void hold() {
        if (over != null) { over.hold(); return; }
        Tile t = shelf.tile();
        if (zone != APPS || t == null || shelf.moving()) return;
        open(AppMenu.of(getContext(), this, this, t.app, t.getTranslationX() + Tile.M, shelf.row() == 0 ? Shelf.TOP + 30 : 452));
    }

    @Override
    public void back() {
        if (over != null) { over.back(); return; }
        if (zone != APPS) { if (zone == BAR) bar.leave(); else wall.leave(); zone = APPS; shelf.enter(); }
        else if (shelf.moving()) shelf.drop();
        else if (shelf.row() > 0) shelf.home(true);
    }
}
