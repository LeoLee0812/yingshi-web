package site.leolee.hangul;

import android.accessibilityservice.AccessibilityService;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 桌面壁纸上的照片和吉伊卡哇贴纸：选中浮起来加框，确认键放大看照片；贴纸是彩蛋，蹦到中间说句话。
 * 照片是画进壁纸里的，所以在桌面上盖一层，照着 tv-clean 记下的位置（spots.json）把选中那张再画一遍。
 * 控制中心正下方的「换一批」和左边的「主题」按钮也是画在壁纸里的，选中时在这里盖一个亮的。
 * 「换一批」按确认换照片；「主题」按确认打开 ThemePicker。
 * 按键由 KeyGuard 转过来，盖层自己不收焦点。
 */
class PhotoPicker {
    private static final File HOME = new File(Environment.getExternalStorageDirectory(), "Android/data/site.leolee.clean/files");
    private static final int MARGIN = 30; // 贴纸四周给投影留的边，跟 Stickers.java 一致

    private static final long EGG = 8000; // 彩蛋演多久
    private static final String[] ZH = {"呀哈～！", "今晚一起看电影吧", "肚子饿了，吃点什么？", "今天也辛苦啦", "总会有办法的！", "抱一下～"};
    private static final String[] KO = {"야하~!", "오늘 같이 영화 볼래?", "배고파, 뭐 먹을까?", "오늘도 수고했어", "어떻게든 될 거야!", "안아줘~"};

    private static class Spot {
        File file, full;
        Matrix m = new Matrix();
        float x;
        int w, h;
        boolean egg; // 吉伊卡哇贴纸：放大时演彩蛋
        private Bitmap pic;

        Bitmap pic() { if (pic == null) pic = BitmapFactory.decodeFile(file.getPath()); return pic; }
    }

    private final AccessibilityService ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Runnable idle = this::hide;
    private List<Spot> spots = new ArrayList<>();
    private Stage stage;
    private int at;
    private boolean zoom;
    private Bitmap big; // 只留当前这一张大图
    private Spot bigOf;
    private boolean fromTop; // 从控制中心下来的：桌面的焦点还在那边
    private String lastId = "";
    private int lastAt, line;
    private long eggAt;

    private final Runnable shuffle; // 叫 tv-clean 换一批
    private final Runnable themes; // 打开选主题
    private RectF button, theme; // 没有就是旧版壁纸，跳过按钮
    private boolean onButton, onTheme, swapping; // onTheme 时 onButton 也是 true
    private long swapAt, wrote;

    PhotoPicker(AccessibilityService c, Runnable shuffle, Runnable themes) { ctx = c; this.shuffle = shuffle; this.themes = themes; }

    /** 从控制中心往左：选中「主题」按钮 */
    boolean showTheme() {
        if (!show(0, true)) return false;
        if (theme == null) { hide(); return false; }
        onButton = onTheme = true;
        stage.invalidate();
        return true;
    }

    /** 刚换了主题：按钮上转圈，等新壁纸 */
    void follow() {
        if (stage == null && !showTheme()) return;
        swap();
    }

    boolean on() { return stage != null; }

    /** 选中离 x 最近的照片。没有照片可选就返回 false，按键照常给桌面 */
    boolean show(float x, boolean top) {
        String id;
        try { id = read(); } catch (Exception e) { Log.w("HangulGuard", "没有桌面照片的位置", e); return false; }
        if (spots.isEmpty()) return false;
        float scale = ctx.getResources().getDisplayMetrics().widthPixels / 1920f;
        fromTop = top;
        onButton = top && button != null; // 从控制中心下来，先到它正下方的按钮
        at = 0;
        if (top && id.equals(lastId)) at = Math.min(lastAt, spots.size() - 1); // 回到刚才看的那张
        else for (int i = 1; i < spots.size(); i++) if (Math.abs(spots.get(i).x * scale - x) < Math.abs(spots.get(at).x * scale - x)) at = i;
        Stage v = new Stage(ctx);
        if (!Overlay.add(ctx, v)) return false;
        stage = v;
        zoom = false;
        lastId = id;
        if (onButton) rest(); else select();
        // 壁纸被换成别的了：位置对不上，马上撤掉
        pool.execute(() -> { if (!current(id)) ui.post(this::hide); });
        return true;
    }

    void hide() {
        ui.removeCallbacks(idle);
        ui.removeCallbacks(curtain);
        ui.removeCallbacks(wait);
        onButton = onTheme = swapping = false;
        if (stage == null) return;
        stage.anim.cancel();
        Overlay.remove(ctx, stage);
        stage = null;
        big = null;
        bigOf = null;
        spots = new ArrayList<>();
    }

    void destroy() { hide(); pool.shutdownNow(); }

    /** 返回 false 表示这个键不归我管，继续交给桌面 */
    boolean key(int k) {
        boolean ok = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (onButton) return buttonKey(k, ok);
        if (button != null && !zoom && (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_RIGHT && at == spots.size() - 1 || k == KeyEvent.KEYCODE_DPAD_LEFT && at == 0)) {
            onButton = true; // 往上，或者左右移到头，都到按钮
            rest();
            stage.invalidate();
        } else if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
            int n = at + (k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
            at = (n + spots.size()) % spots.size();
            select();
        } else if (ok) setZoom(!zoom);
        else if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (zoom) setZoom(false);
            else { hide(); return !(fromTop && k == KeyEvent.KEYCODE_DPAD_DOWN); } // 从上面下来的，这一下让桌面接着移到图标
        } else if (k == KeyEvent.KEYCODE_DPAD_UP) { if (!zoom) { hide(); return fromTop; } } // 再往上是控制中心
        else return false;
        return true;
    }

    private boolean buttonKey(int k, boolean ok) {
        if (k == KeyEvent.KEYCODE_DPAD_UP) { hide(); return fromTop; } // 再往上是控制中心
        if (k == KeyEvent.KEYCODE_BACK) { hide(); return true; }
        if (onTheme && k == KeyEvent.KEYCODE_DPAD_RIGHT) { hide(); return true; } // 右边就是控制中心，桌面的焦点一直在那儿
        boolean left = k == KeyEvent.KEYCODE_DPAD_LEFT, right = k == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (!ok && !left && !right && k != KeyEvent.KEYCODE_DPAD_DOWN) return false;
        if (swapping) return true; // 正在换，照片位置马上要变，先别动
        if (ok && onTheme) { hide(); themes.run(); }
        else if (ok) { swap(); shuffle.run(); }
        else {
            onButton = onTheme = false;
            at = right ? 0 : left ? spots.size() - 1 : Math.min(lastAt, spots.size() - 1);
            select();
        }
        return true;
    }

    private void swap() {
        swapping = true;
        swapAt = android.os.SystemClock.uptimeMillis();
        wrote = new File(HOME, "spots.json").lastModified();
        ui.removeCallbacks(wait);
        ui.postDelayed(wait, 250);
        rest();
        stage.invalidate();
    }

    /** 等 tv-clean 换好壁纸、写下新位置，再接着选。半分钟没等到就算了，按钮照样能再按 */
    private final Runnable wait = new Runnable() {
        @Override public void run() {
            if (!on()) return;
            File f = new File(HOME, "spots.json");
            if (f.lastModified() != wrote && f.length() > 0) {
                try { lastId = read(); } catch (Exception e) { Log.w("HangulGuard", "新照片的位置没读到", e); spots.clear(); }
                swapping = false;
                if (spots.isEmpty()) { hide(); return; }
                at = lastAt = 0;
                rest();
                stage.invalidate();
            } else if (android.os.SystemClock.uptimeMillis() - swapAt > 30000) { swapping = false; stage.invalidate(); }
            else ui.postDelayed(this, 250);
        }
    };

    private void setZoom(boolean on) {
        zoom = on;
        if (on) egg();
        stage.go(on ? 1 : 0);
        rest();
    }

    /** 选照片时半分钟没动就收起来；放大着看的多留一会儿 */
    private void rest() {
        ui.removeCallbacks(idle);
        ui.removeCallbacks(curtain);
        if (zoom && spots.get(at).egg) ui.postDelayed(curtain, EGG);
        else ui.postDelayed(idle, zoom ? 5 * 60 * 1000 : 30 * 1000);
    }

    private final Runnable curtain = () -> { if (on() && zoom) setZoom(false); };

    private void egg() {
        eggAt = android.os.SystemClock.uptimeMillis();
        line++;
    }

    private void select() {
        lastAt = at;
        if (zoom) egg();
        rest();
        stage.invalidate();
        Spot s = spots.get(at);
        Stage mine = stage;
        if (onButton || bigOf == s || s.full.equals(s.file)) return;
        pool.execute(() -> {
            if (stage != mine || spots.isEmpty() || spots.get(Math.min(at, spots.size() - 1)) != s) return; // 已经移到别的照片了
            Bitmap b = null;
            try { b = load(s.full); } catch (RuntimeException | OutOfMemoryError e) { Log.w("HangulGuard", "大图打不开", e); }
            Bitmap got = b;
            ui.post(() -> {
                if (stage != mine || got == null || spots.get(at) != s) return;
                big = got;
                bigOf = s;
                stage.invalidate();
            });
        });
    }

    private static Bitmap load(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inJustDecodeBounds = false;
        for (o.inSampleSize = 1; Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 2000; ) o.inSampleSize *= 2;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    /** 读位置，返回这些位置对应的壁纸编号。图库刚同步过、贴纸对不上的不给选 */
    private String read() throws Exception {
        JSONObject j = new JSONObject(text(new FileInputStream(new File(HOME, "spots.json"))));
        JSONArray a = j.getJSONArray("items");
        List<Spot> l = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Spot s = new Spot();
            s.file = new File(o.getString("file"));
            s.full = new File(o.getString("full"));
            if (s.file.length() != o.getLong("size")) continue;
            s.egg = o.optBoolean("egg");
            BitmapFactory.Options op = new BitmapFactory.Options();
            op.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(s.file.getPath(), op);
            s.w = op.outWidth;
            s.h = op.outHeight;
            if (s.w <= 0) continue;
            float[] v = new float[9];
            for (int n = 0; n < 9; n++) v[n] = (float) o.getJSONArray("m").getDouble(n);
            s.m.setValues(v);
            float[] c = {s.w / 2f, s.h / 2f};
            s.m.mapPoints(c);
            s.x = c[0];
            l.add(s);
        }
        Collections.sort(l, (p, q) -> Float.compare(p.x, q.x));
        spots = l;
        JSONArray b = j.optJSONArray("button");
        button = rect(b);
        theme = rect(j.optJSONArray("theme"));
        return j.getString("id");
    }

    private static RectF rect(JSONArray b) throws Exception {
        return b == null ? null : new RectF((float) b.getDouble(0), (float) b.getDouble(1), (float) b.getDouble(2), (float) b.getDouble(3));
    }

    private static boolean current(String id) {
        try {
            String token = new JSONObject(text(new FileInputStream(new File(HOME, "stickers/config.json")))).getString("token");
            HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:8790/" + token + "/api/state").openConnection(Proxy.NO_PROXY);
            c.setConnectTimeout(2000);
            c.setReadTimeout(5000);
            try { return id.equals(new JSONObject(text(c.getInputStream())).optString("selected")); } finally { c.disconnect(); }
        } catch (Exception e) { return true; } // 问不到就当没换
    }

    private static String text(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        try { for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); } finally { in.close(); }
        return o.toString("UTF-8");
    }

    /** t = 0 是在桌面原位选中，1 是放到全屏，中间是飞过去的过程 */
    private class Stage extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF r = new RectF();
        private final float[] v = new float[9];
        private ValueAnimator anim = new ValueAnimator();
        private float t;

        Stage(Context c) { super(c); }

        void go(float to) {
            anim.cancel();
            anim = ValueAnimator.ofFloat(t, to);
            anim.setDuration(280);
            anim.setInterpolator(new DecelerateInterpolator(1.6f));
            anim.addUpdateListener(a -> { t = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            if (spots.isEmpty()) return;
            if (onButton) { button(c, getWidth() / 1920f); return; } // 不压暗，好看着新照片换上来
            Spot s = spots.get(at);
            float w = getWidth(), h = getHeight(), k = w / 1920f;
            c.drawColor(((int) (0x73 + (0xE6 - 0x73) * t)) << 24);
            // 贴纸现在的中心、倍数、角度
            s.m.getValues(v);
            float angle = (float) Math.toDegrees(Math.atan2(v[Matrix.MSKEW_Y], v[Matrix.MSCALE_X]));
            float size = (float) Math.hypot(v[Matrix.MSCALE_X], v[Matrix.MSKEW_Y]) * k * 1.08f; // 选中的稍微浮起来
            Bitmap pic = s.pic();
            if (pic == null) return;
            float[] mid = {s.w / 2f, s.h / 2f};
            s.m.mapPoints(mid);
            float sw = (s.w - 2 * MARGIN) * size, sh = (s.h - 2 * MARGIN) * size;
            float sec = (android.os.SystemClock.uptimeMillis() - eggAt) / 1000f;
            if (s.egg && t > 0) rain(c, pic, sec, w, h, k);
            c.save();
            c.translate(mid[0] * k + (w / 2 - mid[0] * k) * t, mid[1] * k + (h / 2 - mid[1] * k) * t);
            c.rotate(angle * (1 - t));
            Bitmap b = bigOf == s ? big : null;
            if (s.egg) {
                float g = 1 + (Math.min(w * 0.5f / sw, h * 0.5f / sh) - 1) * t, beat = (float) Math.abs(Math.sin(sec * 4.2)); // 一蹦一蹦
                if (t < 1) frame(c, sw * g, sh * g, k);
                c.translate(0, (0.1f * h - beat * 0.13f * h) * t);
                c.rotate((float) Math.sin(sec * 4.2) * 7 * t);
                float flat = (1 - beat) * (1 - beat) * 0.1f * t; // 落地时压扁一点
                c.scale(1 + flat, 1 - flat, 0, sh * g / 2);
                float pw = b != null ? sw * g / 2 : s.w * size * g / 2, ph = b != null ? sh * g / 2 : s.h * size * g / 2;
                r.set(-pw, -ph, pw, ph);
                p.setAlpha(255);
                c.drawBitmap(b != null ? b : pic, null, r, p);
                c.restore();
                if (t > 0.6f) say(c, w, h, k);
                if (zoom || t > 0) postInvalidateOnAnimation();
                return;
            }
            float fit = b == null ? Math.min(w * 0.9f / sw, h * 0.9f / sh) : 1;
            if (t < 1 || b == null) {
                // 大图没到之前，先把贴纸本身放大
                float bw = b == null ? sw * fit : full(b, w, h)[0], bh = b == null ? sh * fit : full(b, w, h)[1];
                float g = 1 + (Math.min(bw / sw, bh / sh) - 1) * t;
                if (t < 1) {
                    frame(c, sw * g, sh * g, k);
                }
                p.setAlpha(255);
                float pw = s.w * size * g / 2, ph = s.h * size * g / 2;
                r.set(-pw, -ph, pw, ph);
                c.drawBitmap(pic, null, r, p);
            }
            if (b != null && t > 0) { // 大图渐显，盖住贴纸
                float[] f = full(b, w, h);
                float g = Math.min(sw / f[0], sh / f[1]), z = g + (1 - g) * t, e = 12 * k;
                r.set(-f[0] * z / 2, -f[1] * z / 2, f[0] * z / 2, f[1] * z / 2);
                int alpha = (int) (255 * Math.min(1, t * 1.6f));
                p.setColor(0xFFFFFCF6);
                p.setAlpha(alpha);
                c.drawRoundRect(r.left - e, r.top - e, r.right + e, r.bottom + e, 8 * k, 8 * k, p);
                c.drawBitmap(b, null, r, p);
            }
            c.restore();
            // 放大看详情时才写哪天几点发的（平时桌面上不写）
            String when = t > 0.5f ? site.leolee.shared.When.of(s.full.getName() + " " + s.file.getName(), Lang.korean()) : null;
            if (when != null) {
                p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                p.setTextAlign(Paint.Align.CENTER);
                p.setTextSize(30 * k);
                p.setColor(0xFFFFFFFF);
                p.setAlpha((int) (255 * Math.min(1, (t - 0.5f) * 2)));
                p.setShadowLayer(8 * k, 0, 0, 0xCC000000);
                c.drawText(when, w / 2, h - 22 * k, p);
                p.clearShadowLayer();
                p.setAlpha(255);
            }
        }

        /** 选中的按钮：白底深字、放大一点，正好盖住壁纸里画的那个（Stickers.button()）；换的时候箭头转圈 */
        private void button(Canvas c, float k) {
            RectF at = onTheme ? theme : button;
            boolean ko = "ko".equals(getResources().getConfiguration().locale.getLanguage());
            c.save();
            c.scale(k, k);
            if (fromTop) { // 桌面的焦点还留在控制中心上，压暗它，免得像两个都选中
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x99000000);
                c.drawRoundRect(1601, 54, 1844, 127, 37, 37, p);
            }
            c.translate(at.centerX(), at.centerY());
            c.scale(1.14f, 1.14f);
            float w = at.width() / 2, h = at.height() / 2;
            r.set(-w, -h, w, h);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            c.drawRoundRect(r, h, h, p);
            String s = onTheme ? (ko ? "테마" : "主题") : ko ? "바꾸기" : "换一批";
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.LEFT);
            p.setTextSize(27);
            p.setColor(0xFF33261F);
            float x = -(p.measureText(s) + 36) / 2;
            c.drawText(s, x + 36, 10, p);
            c.translate(x + 12, 0);
            if (onTheme && !swapping) {
                heart.rewind();
                heart.moveTo(0, 12);
                heart.cubicTo(-20, -1, -13, -15, 0, -6);
                heart.cubicTo(13, -15, 20, -1, 0, 12);
                p.setColor(0xFFF4789A);
                c.drawPath(heart, p);
                c.restore();
                return;
            }
            if (swapping) c.rotate((android.os.SystemClock.uptimeMillis() - swapAt) * 0.4f % 360);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3.2f);
            r.set(-12, -12, 12, 12);
            c.drawArc(r, -40, 290, false, p);
            p.setStyle(Paint.Style.FILL);
            heart.rewind();
            heart.moveTo(12, -15);
            heart.lineTo(12, -3);
            heart.lineTo(0.5f, -5);
            heart.close();
            c.drawPath(heart, p);
            c.restore();
            if (swapping) postInvalidateOnAnimation();
        }

        private void frame(Canvas c, float fw, float fh, float k) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(7 * k);
            p.setColor(0xFFFFFFFF);
            p.setAlpha((int) (255 * (1 - t)));
            float e = 13 * k;
            r.set(-fw / 2 - e, -fh / 2 - e, fw / 2 + e, fh / 2 + e);
            c.drawRoundRect(r, 20 * k, 20 * k, p);
            p.setStyle(Paint.Style.FILL);
        }

        /** 掉爱心，夹着几个小分身 */
        private void rain(Canvas c, Bitmap pic, float sec, float w, float h, float k) {
            for (int i = 0; i < 30; i++) {
                float speed = 0.22f + (i * 7 % 10) * 0.02f, y = (sec * speed - (i * 13 % 30) / 30f) * h * 1.2f - 80 * k;
                if (y < -80 * k || y > h + 80 * k) continue;
                float x = ((i * 37 + 11) % 100) / 100f * w + (float) Math.sin(sec * 1.6 + i) * 24 * k;
                c.save();
                c.translate(x, y);
                c.rotate((float) Math.sin(sec * 2 + i) * 18);
                p.setAlpha(255);
                if (i % 4 == 0) {
                    float half = 62 * k, tall = half * pic.getHeight() / pic.getWidth();
                    r.set(-half, -tall, half, tall);
                    p.setAlpha((int) (255 * t));
                    c.drawBitmap(pic, null, r, p);
                } else {
                    float z = (15 + i * 5 % 14) * k;
                    heart.rewind();
                    heart.moveTo(0, z);
                    heart.cubicTo(-z * 1.7f, -z * 0.1f, -z * 0.9f, -z * 1.3f, 0, -z * 0.4f);
                    heart.cubicTo(z * 0.9f, -z * 1.3f, z * 1.7f, -z * 0.1f, 0, z);
                    p.setColor(i % 3 == 0 ? 0xFFFFC2D1 : 0xFFFF7FA1);
                    p.setAlpha((int) (235 * t));
                    c.drawPath(heart, p);
                }
                c.restore();
            }
            p.setAlpha(255);
        }

        private final android.graphics.Path heart = new android.graphics.Path();

        /** 头顶上的对话泡泡 */
        private void say(Canvas c, float w, float h, float k) {
            String[] lines = "ko".equals(getResources().getConfiguration().locale.getLanguage()) ? KO : ZH;
            String words = lines[line % lines.length];
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            p.setTextSize(54 * k);
            p.setTextAlign(Paint.Align.CENTER);
            int a = (int) (255 * Math.min(1, (t - 0.6f) / 0.4f));
            float half = p.measureText(words) / 2 + 44 * k, y = h * 0.12f;
            p.setColor(0xFFFFFFFF);
            p.setAlpha(a);
            c.drawRoundRect(w / 2 - half, y - 56 * k, w / 2 + half, y + 56 * k, 56 * k, 56 * k, p);
            heart.rewind();
            heart.moveTo(w / 2 - 20 * k, y + 50 * k);
            heart.lineTo(w / 2 + 24 * k, y + 50 * k);
            heart.lineTo(w / 2 + 4 * k, y + 86 * k);
            heart.close();
            c.drawPath(heart, p);
            p.setColor(0xFF4A2F2A);
            p.setAlpha(a);
            c.drawText(words, w / 2, y + 19 * k, p);
            p.setAlpha(255);
        }

        private float[] full(Bitmap b, float w, float h) {
            float s = Math.min(w * 0.9f / b.getWidth(), h * 0.9f / b.getHeight());
            return new float[] {b.getWidth() * s, b.getHeight() * s};
        }
    }
}
