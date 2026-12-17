package site.leolee.hangul;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import java.util.Calendar;
import java.util.Random;

/**
 * 桌面上飘的装饰，跟着主题走：圣诞是飘雪、顶上一串彩灯和一小段很轻的音乐；
 * 像素小家伙是往上浮的爱心，吉伊卡哇是花瓣，噜噜噜妹是小橘子，这三样飘一分钟就停，省得一直耗着。
 * 盖层不收焦点也不挡遥控器；离开桌面立刻撤掉，不占内存。语言选择页可以关。
 */
class Festive {
    private static final long QUIET = 15 * 60 * 1000; // 整首放完后至少歇这么久再放
    private final AccessibilityService ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private View snow;
    private MediaPlayer music;
    private float volume;
    private static long played = -QUIET; // 上次整首放完的时间
    private static int at; // 中途离开桌面时放到哪了，回来接着放，不算放过

    Festive(AccessibilityService c) { ctx = c; }

    static boolean enabled(Context c) { return c.getSharedPreferences("guard", Context.MODE_PRIVATE).getBoolean("festive", true); }

    static void enable(Context c, boolean on) { c.getSharedPreferences("guard", Context.MODE_PRIVATE).edit().putBoolean("festive", on).apply(); }

    void show() {
        if (snow != null || !enabled(ctx)) return;
        int theme = Theme.now(ctx);
        if (theme == Theme.SCENE) return; // 风景 · 照片：干干净净，什么都不飘
        View v = theme == Theme.XMAS ? new Snow(ctx) : new Drift(ctx, theme);
        if (!Overlay.add(ctx, v)) return;
        snow = v;
        if (theme == Theme.XMAS) ui.postDelayed(start, 1200);
    }

    /** 纪念日牌摆在哪：圣诞倒数牌挂着就排在它右边 */
    int badgeX() {
        if (!(snow instanceof Snow) || ((Snow) snow).tip == null) return 500;
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setTextSize(30);
        q.setFakeBoldText(true);
        return (int) (500 + q.measureText(((Snow) snow).tip) + 48 + 16);
    }

    void hide() {
        ui.removeCallbacks(start);
        if (snow != null) {
            Overlay.remove(ctx, snow);
            snow = null;
        }
        if (music != null) { ui.removeCallbacks(fade); target = 0; ui.post(fade); }
    }

    // ---------- 音乐：淡入淡出，别的 App 在出声就不放 ----------
    private float target;
    private final Runnable start = new Runnable() { @Override public void run() { music(); } };

    private void music() {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (music != null) { target = 0.5f; ui.post(fade); return; }
        if (am.isMusicActive() || SystemClock.elapsedRealtime() - played < QUIET) return;
        try {
            music = MediaPlayer.create(ctx, R.raw.christmas, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(), am.generateAudioSessionId());
            if (music == null) return;
            volume = 0;
            target = 0.5f;
            music.setVolume(0, 0);
            music.setOnCompletionListener(m -> { stop(); at = 0; played = SystemClock.elapsedRealtime(); });
            if (at > 0) music.seekTo(at);
            music.start();
            ui.post(fade);
        } catch (RuntimeException e) { Log.w("HangulGuard", "圣诞音乐放不了", e); stop(); }
    }

    private final Runnable fade = new Runnable() {
        @Override public void run() {
            if (music == null) return;
            volume += target > volume ? 0.02f : -0.05f;
            if (target > 0 && volume >= target) volume = target;
            if (volume <= 0 && target == 0) { stop(); return; }
            music.setVolume(volume, volume);
            if (volume != target) ui.postDelayed(this, 80);
        }
    };

    private void stop() {
        ui.removeCallbacks(fade);
        if (music == null) return;
        try { at = music.getCurrentPosition(); } catch (IllegalStateException ignored) { }
        music.release();
        music = null;
    }

    void destroy() { hide(); stop(); }

    // ---------- 画面 ----------

    /** 平时几套主题飘的东西，十几个，一分钟后不再补新的 */
    private static class Drift extends View {
        private static final int N = 14;
        private final float[] x = new float[N], y = new float[N], z = new float[N], ph = new float[N];
        private final boolean[] gone = new boolean[N];
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Random rnd = new Random();
        private final Bitmap pic;
        private final boolean up;
        private final long born = SystemClock.uptimeMillis();
        private long last;

        Drift(Context c, int theme) {
            super(c);
            up = theme == 0;
            pic = theme == 0 ? heart() : theme == 1 ? petal() : orange();
            for (int i = 0; i < N; i++) { x[i] = rnd.nextFloat(); y[i] = rnd.nextFloat(); z[i] = 0.5f + rnd.nextFloat() * 0.5f; ph[i] = rnd.nextFloat() * 6.28f; }
        }

        /** 像素爱心，跟小家伙一个画风 */
        private static Bitmap heart() {
            Bitmap b = Bitmap.createBitmap(42, 36, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            Paint q = new Paint();
            q.setColor(0xFFFF8FAB);
            int[][] r = {{1, 0, 2, 1}, {4, 0, 2, 1}, {0, 1, 7, 2}, {1, 3, 5, 1}, {2, 4, 3, 1}, {3, 5, 1, 1}};
            for (int[] a : r) c.drawRect(a[0] * 6, a[1] * 6, (a[0] + a[2]) * 6, (a[1] + a[3]) * 6, q);
            q.setColor(0xFFFFD3DF);
            c.drawRect(6, 6, 12, 12, q);
            return b;
        }

        private static Bitmap petal() {
            Bitmap b = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888);
            Path a = new Path();
            a.moveTo(20, 39);
            a.cubicTo(-2, 25, 6, 3, 17, 2);
            a.lineTo(20, 7);
            a.lineTo(23, 2);
            a.cubicTo(34, 3, 42, 25, 20, 39);
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            q.setColor(0xFFFFC1D3);
            new Canvas(b).drawPath(a, q);
            return b;
        }

        private static Bitmap orange() {
            Bitmap b = Bitmap.createBitmap(44, 48, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            q.setShader(new RadialGradient(16, 22, 30, 0xFFFFB347, 0xFFF07A13, Shader.TileMode.CLAMP));
            c.drawCircle(22, 29, 18, q);
            q.setShader(null);
            q.setColor(0xFF6FA03A);
            Path a = new Path();
            a.moveTo(22, 12);
            a.quadTo(26, 0, 40, 3);
            a.quadTo(36, 14, 22, 12);
            c.drawPath(a, q);
            return b;
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight(), left = 0;
            long now = SystemClock.uptimeMillis();
            float dt = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1000f), in = Math.min(1, (now - born) / 1200f);
            last = now;
            for (int i = 0; i < N; i++) {
                if (gone[i]) continue;
                left++;
                y[i] += dt * (0.035f + 0.04f * z[i]) * (up ? -1 : 1);
                if (y[i] > 1.06f || y[i] < -0.06f) {
                    if (now - born > 60000) { gone[i] = true; continue; }
                    y[i] = up ? 1.05f : -0.05f;
                    x[i] = rnd.nextFloat();
                }
                c.save();
                c.translate((x[i] + 0.018f * (float) Math.sin(now / 1700.0 + ph[i])) * w, y[i] * h);
                if (!up) c.rotate((float) Math.sin(now / 1500.0 + ph[i]) * 50 + i * 30);
                c.scale(z[i] * w / 1920f, z[i] * w / 1920f);
                p.setAlpha((int) (215 * in));
                c.drawBitmap(pic, -pic.getWidth() / 2f, -pic.getHeight() / 2f, p);
                c.restore();
            }
            if (left > 0) postInvalidateDelayed(40);
        }
    }

    private static class Snow extends View {
        private static final int N = 42, STEP = 66; // 每秒 15 帧：雪下得慢看不出差别，桌面闲着时处理器能省一半
        private static final int[] BULB = {0xFFFF5A4F, 0xFFFFC94D, 0xFF5AD27A, 0xFF5AB4FF, 0xFFFF8AC4};
        private final float[] x = new float[N], y = new float[N], r = new float[N], vy = new float[N], ph = new float[N];
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), wire = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path line = new Path();
        private final Random rnd = new Random();
        private final Bitmap flake = dot(0xFFFFFFFF), glow[] = new Bitmap[BULB.length];
        private final String tip;
        private long last;

        Snow(Context c) {
            super(c);
            int left = 25 - Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
            tip = left < 0 ? null : left == 0 ? "Merry Christmas" : (Lang.korean() ? "크리스마스 D-" : "圣诞节 D-") + left;
            for (int i = 0; i < glow.length; i++) glow[i] = dot(BULB[i]);
            wire.setStyle(Paint.Style.STROKE);
            wire.setStrokeWidth(3);
            wire.setColor(0xFF1E3A2A);
        }

        /** 中间亮、边上化开的小圆点，雪花和灯光晕都用它 */
        private static Bitmap dot(int color) {
            Bitmap b = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
            Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
            q.setShader(new RadialGradient(24, 24, 24, new int[]{color, color & 0xFFFFFF | 0x99000000, color & 0xFFFFFF}, new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP));
            new Canvas(b).drawCircle(24, 24, 24, q);
            return b;
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            for (int i = 0; i < N; i++) { reset(i, w); y[i] = rnd.nextFloat() * h; }
            line.reset();
            line.moveTo(0, 4);
            for (int i = 0; i < 8; i++) line.quadTo(w * (i + 0.5f) / 8, 44, w * (i + 1f) / 8, 4);
        }

        private void reset(int i, int w) {
            x[i] = rnd.nextFloat() * w;
            r[i] = 3 + rnd.nextFloat() * rnd.nextFloat() * 11; // 小的多、大的少
            y[i] = -r[i];
            vy[i] = 26 + r[i] * 7;
            ph[i] = rnd.nextFloat() * 6.28f;
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            long now = SystemClock.uptimeMillis();
            float dt = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1000f);
            last = now;
            for (int i = 0; i < N; i++) {
                y[i] += vy[i] * dt;
                if (y[i] > h + r[i]) reset(i, w);
                float sx = x[i] + (float) Math.sin(ph[i] + now / 1600.0) * (8 + r[i] * 2);
                p.setAlpha((int) (120 + r[i] * 9));
                c.save();
                c.translate(sx, y[i]);
                c.scale(r[i] / 24, r[i] / 24);
                c.drawBitmap(flake, -24, -24, p);
                c.restore();
            }
            c.drawPath(line, wire);
            for (int i = 0; i < 40; i++) {
                float t = (i % 5 + 0.5f) / 5, bx = w * (i / 5 + t) / 8, by = 4 + 80 * t * (1 - t) + 9;
                // 五个颜色轮流明灭
                float on = 0.35f + 0.65f * (float) Math.max(0, Math.sin(now / 700.0 + i * 1.7));
                p.setAlpha((int) (200 * on));
                c.save();
                c.translate(bx, by);
                c.drawBitmap(glow[i % 5], -24, -24, p);
                c.restore();
                p.setAlpha((int) (140 + 115 * on));
                p.setColor(BULB[i % 5] & 0xFFFFFF | p.getAlpha() << 24);
                c.drawOval(bx - 5, by - 7, bx + 5, by + 8, p);
                p.setColor(Color.WHITE);
            }
            // 时钟和天气右边：圣诞倒数
            if (tip != null) {
                p.setTextSize(30);
                p.setFakeBoldText(true);
                float tw = p.measureText(tip), tx = 500;
                p.setColor(0xFFC8323C);
                c.drawRoundRect(tx, 66, tx + tw + 48, 116, 25, 25, p);
                p.setColor(Color.WHITE);
                c.drawText(tip, tx + 24, 102, p);
            }
            postInvalidateDelayed(STEP);
        }
    }
}
