package site.leolee.album;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Camera;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 屏保画面：一张拍立得放在虚化的同一张照片上，飘着花瓣和爱心。换照片有五种方式，洗牌轮着用：
 * 心跳两下后爱心打开、花瓣被风卷过去、新拍立得落下来慢慢显影、像明信片一样翻面、金色光斑漫过。
 * 相框、阴影、虚化都在后台线程先画好，播放时每帧只贴几张图，投影仪带得动。
 */
class Slides extends View {
    private static final File DIR = new File(android.os.Environment.getExternalStorageDirectory(), "Android/data/site.leolee.clean/files/album");
    private static final long HOLD = 8000; // 每张看多久，不算换的时间
    private static final int HEART = 0, WIND = 1, DEVELOP = 2, FLIP = 3, GLOW = 4, WAYS = 5;
    private static final long[] SPAN = {3400, 2600, 4200, 1900, 3000};
    private static final int BITS = 18, SWARM = 70;

    /** 一张照片画好的样子 */
    private static class Shot {
        Bitmap card, back;
        RectF photo; // 照片在相框里的位置，显影时盖住它
        float tilt;
        long since;
    }

    private final Random rnd = new Random();
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final Camera cam = new Camera();
    private final Matrix m = new Matrix();
    private final float[] bx = new float[BITS], by = new float[BITS], bz = new float[BITS], bp = new float[BITS];
    private final float[] sx = new float[SWARM], sy = new float[SWARM], sz = new float[SWARM];
    private final List<File> deck = new ArrayList<>();
    private final List<Integer> ways = new ArrayList<>();
    private Bitmap petal, heart, glow;
    private Shot now, next;
    private boolean on, loading;
    private int way = -1; // 正在用哪种方式换，-1 是没在换
    private long turn, born, last;

    Slides(Context c) {
        super(c);
        setBackgroundColor(0xFF1A0F0C);
        for (int i = 0; i < BITS; i++) { bx[i] = rnd.nextFloat(); by[i] = rnd.nextFloat(); bz[i] = 0.4f + rnd.nextFloat() * 0.6f; bp[i] = rnd.nextFloat() * 6.28f; }
        for (int i = 0; i < SWARM; i++) { sx[i] = rnd.nextFloat(); sy[i] = rnd.nextFloat(); sz[i] = 0.5f + rnd.nextFloat(); }
    }

    void start() { on = true; born = SystemClock.uptimeMillis(); invalidate(); }

    void stop() { on = false; }

    void close() { stop(); pool.shutdownNow(); }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        petal = petal((int) (h * 0.034f));
        heart = heart((int) (h * 0.034f));
        glow = glow(96);
        if (now == null) load();
    }

    // ---------- 备照片 ----------

    private void load() {
        if (loading || getWidth() == 0 || pool.isShutdown()) return;
        loading = true;
        int w = getWidth(), h = getHeight();
        pool.execute(() -> {
            Shot got = null;
            for (int i = 0; i < 9 && got == null; i++) {
                if (deck.isEmpty()) deal();
                if (deck.isEmpty()) break;
                File f = deck.remove(0);
                try { got = make(f, w, h); } catch (Exception | OutOfMemoryError e) { Log.w("YJAlbum", "屏保跳过 " + f.getName() + " " + e); }
            }
            Shot s = got;
            post(() -> {
                loading = false;
                if (s == null) { if (on) postDelayed(this::load, 30000); return; } // 没照片：只有时钟和花瓣，过会儿再看
                if (now == null) { now = s; now.since = SystemClock.uptimeMillis(); load(); } else next = s;
            });
        });
    }

    private void deal() {
        File[] fs = DIR.listFiles((d, n) -> n.matches("[^.].*\\.(jpe?g|png|webp)"));
        if (fs != null) deck.addAll(Arrays.asList(fs));
        Collections.shuffle(deck, rnd);
    }

    private Shot make(File f, int w, int h) throws Exception {
        Bitmap b = AlbumView.load(f, (int) (w * 0.66f), (int) (h * 0.72f), true);
        if (b == null) throw new Exception("打不开");
        if (Math.max(b.getWidth(), b.getHeight()) > 2.4f * Math.min(b.getWidth(), b.getHeight())) throw new Exception("长截图，不放");
        Shot s = new Shot();
        // 小图放大到七成高也行，太小的照片不至于缩在中间
        float k = Math.min(w * 0.66f / b.getWidth(), h * 0.72f / b.getHeight());
        float pw = b.getWidth() * k, ph = b.getHeight() * k, e = h * 0.022f, foot = h * 0.075f, air = h * 0.03f;
        s.card = Bitmap.createBitmap((int) (pw + 2 * e + 2 * air), (int) (ph + e + foot + 2 * air), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(s.card);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        for (int i = 8; i > 0; i--) { // 一圈圈淡下去就是柔和的影子
            q.setColor(0x0D000000);
            float g = air * i / 9;
            c.drawRoundRect(air - g, air - g * 0.6f, s.card.getWidth() - air + g, s.card.getHeight() - air + g, g + 6, g + 6, q);
        }
        q.setColor(0xFFFFFBF3);
        c.drawRoundRect(air, air, s.card.getWidth() - air, s.card.getHeight() - air, h * 0.006f, h * 0.006f, q);
        s.photo = new RectF(air + e, air + e, air + e + pw, air + e + ph);
        c.drawBitmap(b, null, s.photo, q);
        Bitmap hb = heart((int) (h * 0.032f));
        c.drawBitmap(hb, s.card.getWidth() / 2f - hb.getWidth() / 2f, s.photo.bottom + foot / 2 - hb.getHeight() / 2f, q);
        // 背景：缩到很小再放大就是虚化，压暗一点、偏暖
        Bitmap tiny = Bitmap.createScaledBitmap(b, 24, Math.max(1, 24 * b.getHeight() / b.getWidth()), true);
        s.back = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888);
        c = new Canvas(s.back);
        float z = Math.max(160f / tiny.getWidth(), 90f / tiny.getHeight());
        c.drawBitmap(tiny, null, new RectF(80 - tiny.getWidth() * z / 2, 45 - tiny.getHeight() * z / 2, 80 + tiny.getWidth() * z / 2, 45 + tiny.getHeight() * z / 2), q);
        soften(s.back);
        c.drawColor(0x8C2A130E);
        tiny.recycle();
        b.recycle();
        s.tilt = (rnd.nextBoolean() ? 1 : -1) * (0.8f + rnd.nextFloat() * 1.8f);
        return s;
    }

    /** 横竖各抹三遍，去掉小图放大后的格子感 */
    private static void soften(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight(), d = 6;
        int[] a = new int[w * h], o = new int[w * h];
        b.getPixels(a, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < 6; pass++) {
            boolean flat = pass % 2 == 0;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int rr = 0, g = 0, bb = 0;
                for (int i = -d; i <= d; i++) {
                    int v = flat ? a[y * w + Math.max(0, Math.min(w - 1, x + i))] : a[Math.max(0, Math.min(h - 1, y + i)) * w + x];
                    rr += v >> 16 & 255; g += v >> 8 & 255; bb += v & 255;
                }
                int n = 2 * d + 1;
                o[y * w + x] = 0xFF000000 | rr / n << 16 | g / n << 8 | bb / n;
            }
            int[] z = a; a = o; o = z;
        }
        b.setPixels(a, 0, w, 0, 0, w, h);
    }

    private static Bitmap petal(int n) {
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Path a = new Path();
        a.moveTo(n * 0.5f, n * 0.98f);
        a.cubicTo(n * -0.05f, n * 0.62f, n * 0.14f, n * 0.08f, n * 0.42f, n * 0.04f);
        a.lineTo(n * 0.5f, n * 0.16f);
        a.lineTo(n * 0.58f, n * 0.04f);
        a.cubicTo(n * 0.86f, n * 0.08f, n * 1.05f, n * 0.62f, n * 0.5f, n * 0.98f);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new LinearGradient(0, 0, 0, n, 0xFFFFE3EA, 0xFFFF9DB8, Shader.TileMode.CLAMP));
        new Canvas(b).drawPath(a, q);
        return b;
    }

    private static Bitmap heart(int n) {
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Path a = new Path();
        shape(a, n / 2f, n / 2f, n / 2f);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setColor(0xFFF4789A);
        new Canvas(b).drawPath(a, q);
        return b;
    }

    /** 爱心，z 是半宽 */
    private static void shape(Path a, float x, float y, float z) {
        a.rewind();
        a.moveTo(x, y + z * 0.88f);
        a.cubicTo(x - z * 1.35f, y + z * 0.05f, x - z * 0.92f, y - z * 0.98f, x, y - z * 0.38f);
        a.cubicTo(x + z * 0.92f, y - z * 0.98f, x + z * 1.35f, y + z * 0.05f, x, y + z * 0.88f);
        a.close();
    }

    private static Bitmap glow(int n) {
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new RadialGradient(n / 2f, n / 2f, n / 2f, new int[] {0xFFFFF0C8, 0xC8FFD79A, 0x00FFC070}, new float[] {0, 0.45f, 1}, Shader.TileMode.CLAMP));
        new Canvas(b).drawCircle(n / 2f, n / 2f, n / 2f, q);
        return b;
    }

    // ---------- 画 ----------

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        long t = SystemClock.uptimeMillis();
        float dt = last == 0 ? 0 : Math.min(0.1f, (t - last) / 1000f);
        last = t;
        if (way < 0 && now != null && next != null && t - now.since > HOLD) {
            if (ways.isEmpty()) { for (int i = 0; i < WAYS; i++) ways.add(i); Collections.shuffle(ways, rnd); }
            way = ways.remove(0);
            turn = t;
            next.since = t;
        }
        float a = way < 0 ? 0 : Math.min(1, (t - turn) / (float) SPAN[way]);
        if (a >= 1) { now = next; next = null; way = -1; load(); }
        if (now != null) {
            if (way < 0) scene(c, now, t, w, h);
            else if (way == HEART) open(c, a, t, w, h);
            else if (way == WIND) wind(c, a, t, w, h);
            else if (way == DEVELOP) develop(c, a, t, w, h);
            else if (way == FLIP) flip(c, a, t, w, h);
            else bloom(c, a, t, w, h);
        }
        bits(c, t, dt, w, h);
        clock(c, h);
        float in = Math.min(1, (t - born) / 1500f);
        if (in < 1) c.drawColor((int) (255 * (1 - in)) << 24); // 刚进屏保从黑里慢慢亮起来
        if (!on) return;
        if (way >= 0) postInvalidateOnAnimation(); else postInvalidateDelayed(50); // 静止时 20 帧够了，换照片时跟屏幕刷新走
    }

    private void back(Canvas c, Shot s, int alpha, int w, int h) {
        p.setAlpha(alpha);
        r.set(0, 0, w, h);
        c.drawBitmap(s.back, null, r, p);
        p.setAlpha(255);
    }

    private void card(Canvas c, Shot s, long t, int w, int h) {
        float live = (t - s.since) / 1000f, z = 1 + 0.0035f * Math.min(live, 14); // 很慢地推近，轻轻晃
        c.save();
        c.translate(w / 2f, h * 0.49f);
        c.rotate(s.tilt + (float) Math.sin(live * 0.5f) * 0.35f);
        c.scale(z, z);
        c.drawBitmap(s.card, -s.card.getWidth() / 2f, -s.card.getHeight() / 2f, p);
        c.restore();
    }

    private void scene(Canvas c, Shot s, long t, int w, int h) { back(c, s, 255, w, h); card(c, s, t, w, h); }

    private static float ease(float x) { x = Math.max(0, Math.min(1, x)); return x * x * (3 - 2 * x); }

    /** 爱心在中间跳两下，然后打开，里面是下一张 */
    private void open(Canvas c, float a, long t, int w, int h) {
        scene(c, now, t, w, h);
        float beat = 0.45f, z;
        if (a < beat) {
            float q = a / beat * 2 % 1, grow = ease(Math.min(1, a / 0.1f));
            z = h * 0.1f * grow * (1 + 0.32f * (float) Math.exp(-q * 5) * (float) Math.sin(Math.min(1, q * 3) * Math.PI));
        } else {
            float q = (a - beat) / (1 - beat);
            z = h * 0.1f + q * q * q * w * 1.5f;
        }
        shape(path, w / 2f, h * 0.49f, z);
        c.save();
        c.clipPath(path);
        scene(c, next, t, w, h);
        float veil = Math.max(0, 1 - a / 0.75f); // 刚开始是一颗粉色的心，张开时才透出照片
        c.drawColor((int) (235 * Math.min(1, veil * 1.8f)) << 24 | 0xF4789A);
        c.restore();
        p.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < 3; i++) {
            p.setStrokeWidth(h * (0.005f + i * 0.009f));
            p.setColor((i == 0 ? 0xE6 : 0x40) << 24 | 0xFFE3EA);
            c.drawPath(path, p);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
    }

    /** 一阵风带着花瓣从左到右卷过去，花瓣后面就是下一张 */
    private void wind(Canvas c, float a, long t, int w, int h) {
        scene(c, now, t, w, h);
        float x = -0.25f * w + ease(a) * w * 1.55f;
        path.rewind();
        path.moveTo(-10, -10);
        for (int i = 0; i <= 12; i++) path.lineTo(x + edge(i / 12f, t) * h, h * i / 12f);
        path.lineTo(-10, h + 10);
        path.close();
        c.save();
        c.clipPath(path);
        scene(c, next, t, w, h);
        c.restore();
        for (int i = 0; i < SWARM; i++) {
            float y = (sy[i] + a * 0.35f * sz[i]) % 1.1f - 0.05f;
            float px = x + edge(y, t) * h + (sx[i] - 0.5f) * h * 0.34f * sz[i];
            stamp(c, i % 6 == 0 ? heart : petal, px, y * h, 1.1f + sz[i], (sx[i] * 360 + t * 0.12f * (i % 2 == 0 ? 1 : -1)) % 360, 255);
        }
    }

    private static float edge(float y, long t) { return 0.09f * (float) Math.sin(y * 7 + t / 420.0) + 0.12f * (0.5f - y); }

    /** 旧的滑下去，新拍立得从上面落下来，先是一片奶白，再慢慢显出照片 */
    private void develop(Canvas c, float a, long t, int w, int h) {
        back(c, now, 255, w, h);
        back(c, next, (int) (255 * ease(a / 0.5f)), w, h);
        float out = ease(a / 0.24f), in = Math.max(0, Math.min(1, (a - 0.14f) / 0.26f));
        if (out < 1) {
            c.save();
            c.translate(-w * 0.05f * out, h * 1.15f * out * out);
            c.rotate(-14 * out, w / 2f, h / 2f);
            card(c, now, t, w, h);
            c.restore();
        }
        if (in <= 0) return;
        float land = 1 - (1 - in) * (1 - in) * (1 - in), bounce = in > 0.7f ? (float) Math.sin((in - 0.7f) / 0.3f * Math.PI) * 0.012f : 0;
        float show = ease((a - 0.4f) / 0.6f);
        c.save();
        c.translate(0, -h * 1.1f * (1 - land) - h * bounce);
        c.rotate(11 * (1 - land), w / 2f, h / 2f);
        card(c, next, t, w, h);
        if (show < 1) {
            float live = (t - next.since) / 1000f, z = 1 + 0.0035f * Math.min(live, 14);
            c.translate(w / 2f, h * 0.49f);
            c.rotate(next.tilt + (float) Math.sin(live * 0.5f) * 0.35f);
            c.scale(z, z);
            r.set(next.photo);
            r.offset(-next.card.getWidth() / 2f, -next.card.getHeight() / 2f);
            p.setColor(0xFF3B2A24); // 先褪掉一层深褐，再褪掉奶白，跟真的显影一样
            p.setAlpha((int) (150 * (1 - show)));
            c.drawRect(r, p);
            p.setColor(0xFFF3E6D0);
            p.setAlpha((int) (255 * Math.pow(1 - show, 1.5)));
            c.drawRect(r, p);
            p.setColor(0xFFFFFFFF);
        }
        c.restore();
    }

    /** 明信片翻面：转到侧面时换成下一张 */
    private void flip(Canvas c, float a, long t, int w, int h) {
        back(c, now, 255, w, h);
        back(c, next, (int) (255 * ease(a)), w, h);
        float deg = ease(a) * 180, lift = 1 - 0.1f * (float) Math.sin(a * Math.PI);
        boolean half = deg > 90;
        cam.save();
        cam.setLocation(0, 0, -22);
        cam.rotateY(half ? deg - 180 : deg);
        cam.getMatrix(m);
        cam.restore();
        m.preTranslate(-w / 2f, -h * 0.49f);
        m.postScale(lift, lift);
        m.postTranslate(w / 2f, h * 0.49f);
        c.save();
        c.concat(m);
        card(c, half ? next : now, t, w, h);
        c.restore();
    }

    /** 金色光斑一颗颗亮起来，最满的时候换成下一张，再慢慢散开 */
    private void bloom(Canvas c, float a, long t, int w, int h) {
        float full = a < 0.5f ? ease(a / 0.5f) : 1 - ease((a - 0.5f) / 0.5f);
        scene(c, a < 0.5f ? now : next, t, w, h);
        c.drawColor((int) (255 * Math.min(1, full * full * 1.1f)) << 24 | 0x9A5630); // 底是暖铜色，光斑才显得出来，夜里也不刺眼
        for (int i = 0; i < 22; i++) {
            float late = sx[i] * 0.45f, q = Math.max(0, Math.min(1, (full - late) / (1 - late)));
            if (q <= 0) continue;
            float z = h * (0.12f + 0.3f * sz[i]) * q, x = (i * 0.618f % 1) * w, y = sy[i] * h - a * h * 0.12f;
            p.setAlpha((int) (170 * q));
            r.set(x - z, y - z, x + z, y + z);
            c.drawBitmap(glow, null, r, p);
        }
        p.setAlpha(255);
    }

    private void stamp(Canvas c, Bitmap b, float x, float y, float z, float deg, int alpha) {
        c.save();
        c.translate(x, y);
        c.rotate(deg);
        c.scale(z, z);
        p.setAlpha(alpha);
        c.drawBitmap(b, -b.getWidth() / 2f, -b.getHeight() / 2f, p);
        p.setAlpha(255);
        c.restore();
    }

    /** 一直飘着的：光点、花瓣、几颗爱心 */
    private void bits(Canvas c, long t, float dt, int w, int h) {
        for (int i = 0; i < BITS; i++) {
            boolean light = i % 3 == 0;
            by[i] += dt * (light ? -0.012f : 0.035f + 0.03f * bz[i]); // 光点往上浮，花瓣往下落
            if (by[i] > 1.06f) { by[i] = -0.06f; bx[i] = rnd.nextFloat(); }
            if (by[i] < -0.08f) { by[i] = 1.06f; bx[i] = rnd.nextFloat(); }
            float x = (bx[i] + 0.03f * (float) Math.sin(t / 2600.0 + bp[i])) * w, y = by[i] * h;
            if (light) {
                float z = h * 0.05f * bz[i];
                p.setAlpha((int) (70 + 60 * Math.sin(t / 1500.0 + bp[i])));
                r.set(x - z, y - z, x + z, y + z);
                c.drawBitmap(glow, null, r, p);
                p.setAlpha(255);
            } else stamp(c, i % 5 == 1 ? heart : petal, x, y, bz[i], (float) Math.sin(t / 1900.0 + bp[i]) * 70 + i * 40, 205);
        }
    }

    /**
     * 左下角的时钟、日期和纪念日。一分钟才变一次，所以画成一张小图存着，每帧只贴图；
     * 以前每帧都新建字体和日期格式、给字加阴影，光这一块就占了屏保一大半的处理器
     */
    private void clock(Canvas c, int h) {
        long minute = System.currentTimeMillis() / 60000;
        if (face == null || minute != faceAt) { faceAt = minute; face = face(h, face); }
        c.drawBitmap(face, h * 0.04f, h * 0.98f - face.getHeight(), null);
    }

    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final SimpleDateFormat hm = new SimpleDateFormat("H:mm", Locale.US);
    private Bitmap face;
    private long faceAt = -1;

    private Bitmap face(int h, Bitmap old) {
        boolean ko = "ko".equals(Locale.getDefault().getLanguage());
        Date d = new Date();
        int bw = (int) (h * 0.62f), bh = (int) (h * 0.2f);
        Bitmap b = old != null && old.getWidth() == bw && old.getHeight() == bh ? old : Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        b.eraseColor(0);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setTypeface(light);
        q.setColor(0xE6FFF6EC);
        q.setShadowLayer(h * 0.008f, 0, h * 0.002f, 0x80000000);
        float x = h * 0.02f, base = bh - h * 0.03f;
        q.setTextSize(h * 0.024f);
        c.drawText(new SimpleDateFormat(ko ? "M월 d일 EEEE" : "M月d日 EEEE", Locale.getDefault()).format(d), x + h * 0.002f, base, q);
        q.setTextSize(h * 0.062f);
        String t = hm.format(d);
        c.drawText(t, x, base - h * 0.035f, q);
        // 时钟右边：在一起第几天，下面一行小字倒数下一个节点
        if (site.leolee.shared.Love.day() > 0) {
            float lx = x + q.measureText(t) + h * 0.035f;
            q.setColor(0xFFFFB3C6);
            q.setTextSize(h * 0.028f);
            c.drawText("♥ " + site.leolee.shared.Love.days(ko), lx, base - h * 0.067f, q);
            q.setColor(0xCCFFF6EC);
            q.setTextSize(h * 0.022f);
            c.drawText(site.leolee.shared.Love.countdown(ko), lx + h * 0.003f, base - h * 0.035f, q);
        }
        return b;
    }
}
