package site.leolee.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import java.util.Random;

/**
 * 节日主题的装饰。圣诞：飘雪、顶上一串彩灯、隔几分钟飞过的雪橇（Sleigh），和一小段很轻的音乐。雪落在照片前面、应用后面。
 * 元旦主题换成中国风：飘金箔和红纸屑，顶上一串小灯笼、两边各挂一只大的，隔一阵放一发烟花，音乐是《茉莉花》。
 * 雪下得慢，每秒画 15 帧看不出差别；离开桌面、翻到应用页就停下不画。
 */
final class Festive extends View {
    private static final int N = 40, STEP = 66;
    private static final long QUIET = 15 * 60 * 1000; // 整首放完后至少歇这么久再放
    private static final int[] BULB = {0xFFFF5A4F, 0xFFFFC94D, 0xFF5AD27A, 0xFF5AB4FF, 0xFFFF8AC4};
    private final float[] x = new float[N], y = new float[N], r = new float[N], vy = new float[N], ph = new float[N];
    private final Paint p = UI.paint(), wire = new Paint(Paint.ANTI_ALIAS_FLAG), cord = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path();
    private final Random rnd = new Random();
    private Bitmap flake;
    private final Bitmap[] glow = new Bitmap[BULB.length];
    private long last;
    private boolean on, hidden;
    private final Sleigh sleigh;
    private boolean year; // 现在是元旦那套
    private Bitmap big1, big2, small;
    private static final int[] SCRAP = {0xFFFFD36B, 0xFFE8413A, 0xFFFFE9A8};
    private long boom, gap = 9000; // 上一发烟花什么时候、隔多久再放
    private float bx, by;
    private int hue;

    Festive(Context c) {
        super(c);
        sleigh = new Sleigh(c);
        wire.setStyle(Paint.Style.STROKE);
        wire.setStrokeWidth(3);
        wire.setColor(0xFF1E3A2A);
        cord.setStrokeWidth(3);
        cord.setColor(0xFFC9973F);
        line.moveTo(0, 4);
        for (int i = 0; i < 8; i++) line.quadTo(UI.W * (i + 0.5f) / 8, 44, UI.W * (i + 1f) / 8, 4);
        setVisibility(GONE);
    }

    void run(boolean b) {
        if (on == b) return;
        on = b;
        if (b) kind(Theme.now(getContext()) == Theme.NEWYEAR);
        setVisibility(b ? VISIBLE : GONE);
        UI.main.removeCallbacks(sing);
        if (b) {
            if (flake == null) {
                flake = dot(0xFFFFFFFF);
                for (int i = 0; i < glow.length; i++) glow[i] = dot(BULB[i]);
            }
            for (int i = 0; i < N; i++) { reset(i); y[i] = rnd.nextFloat() * UI.H; }
            last = 0;
            sleigh.wake();
            invalidate();
            UI.main.postDelayed(sing, 1200);
        } else if (music != null) { UI.main.removeCallbacks(fade); target = 0; UI.main.post(fade); }
    }

    private void kind(boolean y) {
        if (y != year) { at = 0; played = -QUIET; }
        year = y;
        boom = SystemClock.uptimeMillis();
        gap = 9000;
        if (y && small == null) { big1 = Lantern.make(4, "元"); big2 = Lantern.make(4, "旦"); small = Lantern.make(2, null); }
    }

    /** 一只灯笼：绳子从顶上垂 rope 长，跟着风轻轻晃，光晕一明一暗 */
    private void hang(Canvas c, Bitmap b, float x, float rope, long now, int i) {
        float h = b.getHeight(), lit = 0.75f + 0.25f * (float) Math.sin(now / 900.0 + i * 1.9);
        c.save();
        c.rotate(3.2f * (float) Math.sin(now / 1500.0 + i * 1.1), x, 0);
        c.drawLine(x, 0, x, rope, cord);
        p.setColor(0xFFFFFFFF);
        p.setAlpha((int) (120 * lit));
        c.save();
        c.translate(x, rope + h * 0.37f);
        c.scale(h / 44, h / 44);
        c.drawBitmap(glow[0], -24, -24, p);
        c.restore();
        p.setAlpha(255);
        c.drawBitmap(b, x - b.getWidth() / 2f, rope, p);
        c.restore();
    }

    /** 元旦这一帧。返回 true 表示烟花正放着，下一帧要赶紧来 */
    private boolean newYear(Canvas c, long now, float dt) {
        for (int i = 0; i < N * 3 / 4; i++) {
            y[i] += vy[i] * dt;
            if (y[i] > UI.H + r[i]) reset(i);
            p.setColor(SCRAP[i % 3]);
            p.setAlpha(210);
            float z = 3 + r[i] * 0.45f, flip = (float) Math.sin(now / 420.0 + ph[i]); // 翻着面往下飘
            c.save();
            c.translate(x[i] + (float) Math.sin(ph[i] + now / 1400.0) * (14 + r[i] * 2), y[i]);
            c.rotate(ph[i] * 57 + now / 40f % 360);
            c.scale(1, 0.25f + 0.75f * Math.abs(flip));
            c.drawRect(-z, -z * 0.7f, z, z * 0.7f, p);
            c.restore();
        }
        hang(c, big1, 54, 46, now, 0);
        hang(c, big2, UI.W - 54, 46, now, 3);
        for (int i = 0; i < 7; i++) hang(c, small, 660 + i * 100, 14 + 26 * (float) Math.sin(Math.PI * i / 6), now, i + 5);
        float s = (now - boom - gap) / 1000f;
        if (s < 0) return false;
        if (s == 0 || bx == 0) { bx = 560 + rnd.nextInt(800); by = 170 + rnd.nextInt(130); hue = rnd.nextInt(2); }
        if (s > 2) { boom = now; gap = 25000 + rnd.nextInt(30000); bx = 0; return false; }
        float far = 190 * (1 - (float) Math.exp(-3.2f * s)), die = Math.min(1, (2 - s) / 1.1f);
        for (int k = 0; k < 40; k++) {
            float q = far * (k % 2 == 0 ? 1 : 0.62f), a = (float) (Math.PI * 2 * k / 40), z = 0.3f + 0.3f * die;
            p.setColor(0xFFFFFFFF);
            p.setAlpha((int) (255 * die));
            c.save();
            c.translate(bx + q * (float) Math.cos(a), by + q * (float) Math.sin(a) + 26 * s * s);
            c.scale(z, z);
            c.drawBitmap(glow[k % 2 == 0 ? 1 : hue == 0 ? 0 : 4], -24, -24, p);
            c.restore();
        }
        return true;
    }

    /** 翻到应用页时淡掉，淡没了就不画 */
    void scroll(float t) {
        if (!on) return;
        float a = Math.max(0, 1 - t * 2.6f);
        setAlpha(a);
        boolean h = a == 0;
        if (h != hidden) { hidden = h; setVisibility(h ? INVISIBLE : VISIBLE); last = 0; if (!h) invalidate(); }
    }

    /** 中间亮、边上化开的小圆点，雪花和灯光晕都用它 */
    private static Bitmap dot(int color) {
        Bitmap b = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new RadialGradient(24, 24, 24, new int[]{color, color & 0xFFFFFF | 0x99000000, color & 0xFFFFFF}, new float[]{0, 0.45f, 1}, Shader.TileMode.CLAMP));
        new Canvas(b).drawCircle(24, 24, 24, q);
        return b;
    }

    private void reset(int i) {
        x[i] = rnd.nextFloat() * UI.W;
        r[i] = 3 + rnd.nextFloat() * rnd.nextFloat() * 11; // 小的多、大的少
        y[i] = -r[i];
        vy[i] = 26 + r[i] * 7;
        ph[i] = rnd.nextFloat() * 6.28f;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!on || hidden) return;
        long now = SystemClock.uptimeMillis();
        float dt = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1000f);
        last = now;
        if (year) { if (newYear(c, now, dt)) postInvalidateOnAnimation(); else postInvalidateDelayed(STEP); return; }
        for (int i = 0; i < N; i++) {
            y[i] += vy[i] * dt;
            if (y[i] > UI.H + r[i]) reset(i);
            float sx = x[i] + (float) Math.sin(ph[i] + now / 1600.0) * (8 + r[i] * 2);
            p.setColor(0xFFFFFFFF);
            p.setAlpha((int) (120 + r[i] * 9));
            c.save();
            c.translate(sx, y[i]);
            c.scale(r[i] / 24, r[i] / 24);
            c.drawBitmap(flake, -24, -24, p);
            c.restore();
        }
        c.drawPath(line, wire);
        for (int i = 0; i < 40; i++) {
            float t = (i % 5 + 0.5f) / 5, bx = UI.W * (i / 5 + t) / 8, by = 4 + 80 * t * (1 - t) + 9, lit = 0.35f + 0.65f * (float) Math.max(0, Math.sin(now / 700.0 + i * 1.7));
            p.setColor(0xFFFFFFFF);
            p.setAlpha((int) (200 * lit));
            c.drawBitmap(glow[i % 5], bx - 24, by - 24, p);
            p.setColor(UI.fade(BULB[i % 5], 0.55f + 0.45f * lit));
            c.drawOval(bx - 5, by - 7, bx + 5, by + 8, p);
        }
        if (sleigh.draw(c, now)) postInvalidateOnAnimation(); else postInvalidateDelayed(STEP); // 雪橇飞着的时候画满帧
    }

    @Override public boolean hasOverlappingRendering() { return false; }

    // ---------- 音乐：淡入淡出，别的 App 在出声就不放；中途离开记住放到哪，回来接着 ----------

    private static long played = -QUIET;
    private static int at;
    private MediaPlayer music;
    private float volume, target;
    private final Runnable sing = this::sing;

    private void sing() {
        AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        if (music != null) { target = 0.5f; UI.main.post(fade); return; }
        if (am.isMusicActive() || SystemClock.elapsedRealtime() - played < QUIET) return;
        try {
            music = MediaPlayer.create(getContext(), year ? R.raw.newyear : R.raw.christmas, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(), am.generateAudioSessionId());
            if (music == null) return;
            volume = 0;
            target = 0.5f;
            music.setVolume(0, 0);
            music.setOnCompletionListener(m -> { stop(); at = 0; played = SystemClock.elapsedRealtime(); });
            if (at > 0) music.seekTo(at);
            music.start();
            UI.main.post(fade);
        } catch (RuntimeException e) { Log.w(UI.TAG, "节日音乐放不了", e); stop(); }
    }

    private final Runnable fade = new Runnable() {
        @Override public void run() {
            if (music == null) return;
            volume += target > volume ? 0.02f : -0.05f;
            if (target > 0 && volume >= target) volume = target;
            if (volume <= 0 && target == 0) { stop(); return; }
            music.setVolume(volume, volume);
            if (volume != target) UI.main.postDelayed(this, 80);
        }
    };

    private void stop() {
        UI.main.removeCallbacks(fade);
        if (music == null) return;
        try { at = music.getCurrentPosition(); } catch (IllegalStateException ignored) { }
        music.release();
        music = null;
    }
}
