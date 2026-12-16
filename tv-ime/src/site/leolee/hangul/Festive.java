package site.leolee.hangul;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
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
import android.view.WindowManager;
import java.util.Calendar;
import java.util.Random;

/**
 * 圣诞装饰：只在桌面上盖一层飘雪和顶上一串彩灯，配一小段很轻的音乐。
 * 盖层不收焦点也不挡遥控器；离开桌面立刻撤掉，不占内存。12 月 1 日到 26 日有效，语言选择页可以关。
 */
class Festive {
    private static final long QUIET = 15 * 60 * 1000; // 整首放完后至少歇这么久再放
    private final AccessibilityService ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Snow snow;
    private MediaPlayer music;
    private float volume;
    private static long played = -QUIET; // 上次整首放完的时间
    private static int at; // 中途离开桌面时放到哪了，回来接着放，不算放过

    Festive(AccessibilityService c) { ctx = c; }

    static boolean season() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.MONTH) == Calendar.DECEMBER && c.get(Calendar.DAY_OF_MONTH) <= 26;
    }

    static boolean enabled(Context c) { return c.getSharedPreferences("guard", Context.MODE_PRIVATE).getBoolean("festive", true); }

    static void enable(Context c, boolean on) { c.getSharedPreferences("guard", Context.MODE_PRIVATE).edit().putBoolean("festive", on).apply(); }

    void show() {
        if (snow != null || !season() || !enabled(ctx)) return;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        try {
            Snow v = new Snow(ctx);
            ((WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE)).addView(v, lp);
            snow = v;
        } catch (RuntimeException e) { Log.w("HangulGuard", "圣诞装饰没挂上", e); return; }
        ui.postDelayed(start, 1200);
    }

    void hide() {
        ui.removeCallbacks(start);
        if (snow != null) {
            try { ((WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE)).removeViewImmediate(snow); } catch (RuntimeException ignored) { }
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
    private static class Snow extends View {
        private static final int N = 42, STEP = 40; // 每秒 25 帧，投影仪处理器弱，够顺滑就行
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
