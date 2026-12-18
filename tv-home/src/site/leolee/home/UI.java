package site.leolee.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.Log;
import android.view.KeyEvent;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 整个桌面共用的尺寸、字体、图标和小工具。界面一律按 1920×1080 画，别的分辨率由 Desk 整体缩放 */
final class UI {
    static final String TAG = "LeoHome";
    static final int W = 1920, H = 1080;
    /** 五列：应用和照片共用这几列，所以从应用按「上」就是正上方那张照片 */
    static final int COLS = 5, TW = 300, TH = 169, PITCH = 349, X0 = 112, X1 = X0 + PITCH * (COLS - 1) + TW;

    static final Interpolator EASE = new PathInterpolator(0.2f, 0.75f, 0.2f, 1f);
    /** 带一点回弹，选中放大时用 */
    static final Interpolator POP = new PathInterpolator(0.25f, 1.4f, 0.45f, 1f);
    static final Handler main = new Handler(Looper.getMainLooper());
    static Typeface semi = Typeface.DEFAULT_BOLD, medium = Typeface.DEFAULT;

    /** 读图、联网都在这几条线程上；闲 15 秒自己收掉 */
    private static final ThreadPoolExecutor pool = new ThreadPoolExecutor(4, 4, 15, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> new Thread(r, "home-work"));
    static { pool.allowCoreThreadTimeOut(true); }

    private UI() { }

    static void init(Context c) {
        if (semi != Typeface.DEFAULT_BOLD) return;
        try {
            semi = c.getResources().getFont(R.font.inter_semibold);
            medium = c.getResources().getFont(R.font.inter_medium);
        } catch (RuntimeException e) { Log.w(TAG, "字体没读到，用系统的", e); }
    }

    static void work(Runnable r) {
        pool.execute(() -> {
            try { r.run(); } catch (RuntimeException | OutOfMemoryError e) { Log.w(TAG, "后台活没干成", e); }
        });
    }

    static TextPaint text(float size, int color, boolean bold) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTypeface(bold ? semi : medium);
        p.setTextSize(size);
        p.setColor(color);
        return p;
    }

    static Paint paint() { return new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG); }

    static String cut(String s, TextPaint p, float w) { return TextUtils.ellipsize(s, p, w, TextUtils.TruncateAt.END).toString(); }

    static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    /** 给颜色乘一个透明度 */
    static int fade(int color, float a) { return color & 0xFFFFFF | Math.round((color >>> 24) * Math.max(0, Math.min(1, a))) << 24; }

    static boolean ok(int k) { return k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER || k == KeyEvent.KEYCODE_BUTTON_A; }

    // ---------- 图标：矢量图先栅格成只有透明度的小图，画的时候再上色，同一帧里用几次、几种颜色都行 ----------

    private static final Map<Long, Bitmap> glyphs = new HashMap<>();

    private static Bitmap glyph(Context x, int res, int size) {
        long key = (long) res << 12 | size;
        Bitmap b = glyphs.get(key);
        if (b == null) {
            Bitmap t = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Drawable d = x.getDrawable(res);
            d.setBounds(0, 0, size, size);
            d.draw(new Canvas(t));
            b = t.extractAlpha();
            glyphs.put(key, b);
        }
        return b;
    }

    static void icon(Canvas c, Context x, int res, float cx, float cy, int size, Paint p, int color) {
        Bitmap b = glyph(x, res, size);
        p.setColor(color);
        c.drawBitmap(b, cx - size / 2f, cy - size / 2f, p);
    }

    // ---------- 投影：糊好的小图，用的时候拉大，比实时算阴影省得多 ----------

    private static Bitmap shade;
    private static final int SHADE = 16; // 小图四周留的边

    /** 给圆角矩形 r 画一层柔和的影子。spread 是影子往外化开多远 */
    static void shadow(Canvas c, RectF r, float spread, float dy, float a, Paint p) {
        if (shade == null) {
            Bitmap b = Bitmap.createBitmap(96, 64, Bitmap.Config.ALPHA_8);
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            q.setMaskFilter(new BlurMaskFilter(11, BlurMaskFilter.Blur.NORMAL));
            new Canvas(b).drawRoundRect(SHADE, SHADE, 96 - SHADE, 64 - SHADE, 8, 8, q);
            shade = b;
        }
        float kx = (r.width() + 2 * spread) / 96, ky = (r.height() + 2 * spread) / 64;
        p.setColor(0xFF000000);
        p.setAlpha(Math.round(255 * a));
        tmp.set(r.centerX() - 48 * kx, r.centerY() - 32 * ky + dy, r.centerX() + 48 * kx, r.centerY() + 32 * ky + dy);
        c.drawBitmap(shade, null, tmp, p);
        p.setAlpha(255);
    }

    private static final RectF tmp = new RectF();

    // ---------- 先画成图再贴：带影子的字、光圈。这台机器的显卡每帧现算模糊要十几毫秒，贴图几乎不要钱 ----------

    private static Method make, lock, post, wrap;
    private static boolean tried;

    /**
     * 把图放进显存，内存里那份扔掉。要紧：低内存机型上系统给每个 App 的贴图缓存只有几 MB，一张整屏壁纸就超了，
     * 超了就每一帧都重传一遍图，掉到 20 帧；放进显存的不占这个额度。
     * 官方的 copy(Config.HARDWARE) 在这台机器上搬一张整屏图要 330 毫秒，还把绘制线程堵死；
     * 这里直接让 CPU 往显存缓冲里写，30 毫秒。用的是安卓 9 的隐藏接口，拿不到就退回普通图。后台线程叫
     */
    static Bitmap vram(Bitmap b) {
        if (b == null || b.getConfig() == Bitmap.Config.HARDWARE) return b;
        try {
            synchronized (UI.class) {
                if (!tried) {
                    tried = true;
                    Class<?> g = Class.forName("android.graphics.GraphicBuffer");
                    lock = g.getMethod("lockCanvas");
                    post = g.getMethod("unlockCanvasAndPost", Canvas.class);
                    wrap = Bitmap.class.getDeclaredMethod("createHardwareBitmap", g);
                    wrap.setAccessible(true);
                    make = g.getMethod("create", int.class, int.class, int.class, int.class);
                }
            }
            if (make == null) return b;
            Object g = make.invoke(null, b.getWidth(), b.getHeight(), 1, 0x133); // RGBA_8888；CPU 读写 + 显卡当贴图
            Canvas c = (Canvas) lock.invoke(g);
            Paint p = new Paint();
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC)); // 新缓冲里是脏的，整个盖掉
            c.drawBitmap(b, 0, 0, p);
            post.invoke(g, c);
            Bitmap h = (Bitmap) wrap.invoke(null, g);
            if (h == null) return b;
            h.setHasAlpha(b.hasAlpha());
            b.recycle();
            return h;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "放不进显存，用普通图", e);
            return b;
        }
    }

    /** 图铺满 r，多出来的裁掉。top 是竖着裁时上面留多少：人脸多半偏上，所以少裁上面 */
    static BitmapShader fill(Bitmap b, RectF r, float top) {
        BitmapShader s = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        fill(m, b, r, top);
        s.setLocalMatrix(m);
        return s;
    }

    static void fill(Matrix m, Bitmap b, RectF r, float top) {
        float k = Math.max(r.width() / b.getWidth(), r.height() / b.getHeight());
        m.setScale(k, k);
        m.postTranslate(r.left - (b.getWidth() * k - r.width()) / 2, r.top - (b.getHeight() * k - r.height()) * top);
    }

    /** 一块磨砂玻璃：从糊好的壁纸上裁下 (x, y, w, h) 正后面那一块，罩一层颜色，描一圈上亮下暗的边。四周多留 2 像素 */
    static Bitmap plate(Bitmap frost, float x, float y, float w, float h, float round, int tint) {
        Bitmap t = Bitmap.createBitmap((int) w + 4, (int) h + 4, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(t);
        Paint q = paint();
        RectF r = new RectF(2, 2, 2 + w, 2 + h);
        if (frost != null) {
            BitmapShader s = new BitmapShader(frost, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setScale((float) W / frost.getWidth(), (float) H / frost.getHeight());
            m.postTranslate(2 - x, 2 - y);
            s.setLocalMatrix(m);
            q.setShader(s);
            c.drawRoundRect(r, round, round, q);
            q.setShader(null);
        }
        q.setColor(frost != null ? tint : 0xF21D1A22);
        c.drawRoundRect(r, round, round, q);
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeWidth(2);
        q.setColor(0xFFFFFFFF);
        q.setShader(new LinearGradient(0, 2, 0, 2 + h, 0x8CFFFFFF, 0x1FFFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, round, round, q);
        return vram(t);
    }

    static final int PAD = 14; // 字的小图四周留给影子的边

    /** 一行带影子的白字。画的时候左上角要往左上让出 PAD */
    static Bitmap label(String s, float size, int color, boolean bold, float max) {
        TextPaint p = text(size, color, bold);
        p.setShadowLayer(8, 0, 2, 0x99000000);
        String q = cut(s, p, max);
        Paint.FontMetrics m = p.getFontMetrics();
        Bitmap b = Bitmap.createBitmap((int) Math.ceil(p.measureText(q)) + 2 * PAD, (int) Math.ceil(m.descent - m.ascent) + 2 * PAD, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawText(q, PAD, PAD - m.ascent, p);
        return vram(b);
    }

    /** 选中时的白圈和影子，卡片多大就做多大。四周比卡片多出 HALO */
    static final int HALO = 46;

    static Bitmap halo(int w, int h, float round, float gap, float thick, int color, float shade) {
        Bitmap b = Bitmap.createBitmap(w + 2 * HALO, h + 2 * HALO, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = paint();
        RectF r = new RectF(HALO, HALO, HALO + w, HALO + h);
        if (shade > 0) {
            p.setColor(fade(0xFF000000, shade));
            p.setMaskFilter(new BlurMaskFilter(22, BlurMaskFilter.Blur.NORMAL));
            c.drawRoundRect(r.left + 2, r.top + 12, r.right - 2, r.bottom + 12, round, round, p);
            p.setMaskFilter(null);
        }
        r.inset(-gap, -gap);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(thick);
        p.setColor(color);
        c.drawRoundRect(r, round + gap, round + gap, p);
        return vram(b);
    }
}
