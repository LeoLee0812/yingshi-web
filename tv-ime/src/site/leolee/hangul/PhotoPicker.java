package site.leolee.hangul;

import android.accessibilityservice.AccessibilityService;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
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
 * 桌面壁纸上的照片：选中浮起来加框，确认键放大看。
 * 照片是画进壁纸里的，所以在桌面上盖一层，照着 tv-clean 记下的位置（spots.json）把选中那张再画一遍。
 * 按键由 KeyGuard 转过来，盖层自己不收焦点。
 */
class PhotoPicker {
    private static final File HOME = new File(Environment.getExternalStorageDirectory(), "Android/data/site.leolee.clean/files");
    private static final int MARGIN = 30; // 贴纸四周给投影留的边，跟 Stickers.java 一致

    private static class Spot { File file, full; Matrix m = new Matrix(); float x; Bitmap pic; }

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

    PhotoPicker(AccessibilityService c) { ctx = c; }

    boolean on() { return stage != null; }

    /** 选中离 x 最近的照片。没有照片可选就返回 false，按键照常给桌面 */
    boolean show(float x) {
        String id;
        try { id = read(); } catch (Exception e) { Log.w("HangulGuard", "没有桌面照片的位置", e); return false; }
        if (spots.isEmpty()) return false;
        float scale = ctx.getResources().getDisplayMetrics().widthPixels / 1920f;
        at = 0;
        for (int i = 1; i < spots.size(); i++) if (Math.abs(spots.get(i).x * scale - x) < Math.abs(spots.get(at).x * scale - x)) at = i;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        Stage v = new Stage(ctx);
        try { ((WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE)).addView(v, lp); }
        catch (RuntimeException e) { Log.w("HangulGuard", "照片选择没挂上", e); return false; }
        stage = v;
        zoom = false;
        select();
        // 壁纸被换成别的了：位置对不上，马上撤掉
        pool.execute(() -> { if (!current(id)) ui.post(this::hide); });
        return true;
    }

    void hide() {
        ui.removeCallbacks(idle);
        if (stage == null) return;
        stage.anim.cancel();
        try { ((WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE)).removeViewImmediate(stage); } catch (RuntimeException ignored) { }
        stage = null;
        big = null;
        bigOf = null;
        spots = new ArrayList<>();
    }

    void destroy() { hide(); pool.shutdownNow(); }

    /** 返回 false 表示这个键不归我管，继续交给桌面 */
    boolean key(int k) {
        boolean ok = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
            int n = at + (k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
            at = (n + spots.size()) % spots.size();
            select();
        } else if (ok) setZoom(!zoom);
        else if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_DPAD_DOWN) { if (zoom) setZoom(false); else hide(); }
        else if (k == KeyEvent.KEYCODE_DPAD_UP) { if (!zoom) { hide(); return false; } } // 再往上是控制中心
        else return false;
        return true;
    }

    private void setZoom(boolean on) {
        zoom = on;
        stage.go(on ? 1 : 0);
        rest();
    }

    /** 选照片时半分钟没动就收起来；放大着看的多留一会儿 */
    private void rest() {
        ui.removeCallbacks(idle);
        ui.postDelayed(idle, zoom ? 5 * 60 * 1000 : 30 * 1000);
    }

    private void select() {
        rest();
        stage.invalidate();
        Spot s = spots.get(at);
        Stage mine = stage;
        if (bigOf == s) return;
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
            s.pic = BitmapFactory.decodeFile(s.file.getPath());
            if (s.pic == null) continue;
            float[] v = new float[9];
            for (int n = 0; n < 9; n++) v[n] = (float) o.getJSONArray("m").getDouble(n);
            s.m.setValues(v);
            float[] c = {s.pic.getWidth() / 2f, s.pic.getHeight() / 2f};
            s.m.mapPoints(c);
            s.x = c[0];
            l.add(s);
        }
        Collections.sort(l, (p, q) -> Float.compare(p.x, q.x));
        spots = l;
        return j.getString("id");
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
            Spot s = spots.get(at);
            float w = getWidth(), h = getHeight(), k = w / 1920f;
            c.drawColor(((int) (0x73 + (0xE6 - 0x73) * t)) << 24);
            // 贴纸现在的中心、倍数、角度
            s.m.getValues(v);
            float angle = (float) Math.toDegrees(Math.atan2(v[Matrix.MSKEW_Y], v[Matrix.MSCALE_X]));
            float size = (float) Math.hypot(v[Matrix.MSCALE_X], v[Matrix.MSKEW_Y]) * k * 1.08f; // 选中的稍微浮起来
            float[] mid = {s.pic.getWidth() / 2f, s.pic.getHeight() / 2f};
            s.m.mapPoints(mid);
            float sw = (s.pic.getWidth() - 2 * MARGIN) * size, sh = (s.pic.getHeight() - 2 * MARGIN) * size;
            c.save();
            c.translate(mid[0] * k + (w / 2 - mid[0] * k) * t, mid[1] * k + (h / 2 - mid[1] * k) * t);
            c.rotate(angle * (1 - t));
            Bitmap b = bigOf == s ? big : null;
            float fit = b == null ? Math.min(w * 0.9f / sw, h * 0.9f / sh) : 1;
            if (t < 1 || b == null) {
                // 大图没到之前，先把贴纸本身放大
                float bw = b == null ? sw * fit : full(b, w, h)[0], bh = b == null ? sh * fit : full(b, w, h)[1];
                float g = 1 + (Math.min(bw / sw, bh / sh) - 1) * t;
                if (t < 1) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(7 * k);
                    p.setColor(0xFFFFFFFF);
                    p.setAlpha((int) (255 * (1 - t)));
                    float e = 13 * k;
                    r.set(-sw * g / 2 - e, -sh * g / 2 - e, sw * g / 2 + e, sh * g / 2 + e);
                    c.drawRoundRect(r, 20 * k, 20 * k, p);
                    p.setStyle(Paint.Style.FILL);
                }
                p.setAlpha(255);
                float pw = s.pic.getWidth() * size * g / 2, ph = s.pic.getHeight() * size * g / 2;
                r.set(-pw, -ph, pw, ph);
                c.drawBitmap(s.pic, null, r, p);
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
        }

        private float[] full(Bitmap b, float w, float h) {
            float s = Math.min(w * 0.9f / b.getWidth(), h * 0.9f / b.getHeight());
            return new float[] {b.getWidth() * s, b.getHeight() * s};
        }
    }
}
