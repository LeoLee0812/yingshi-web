package site.leolee.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONObject;
import site.leolee.shared.Love;

/**
 * 圣诞和元旦零点：倒数十秒，然后放烟花、飘爱心，中间一行行浮出想说的话，放完自己撤掉。
 * 话写在投影仪的 files/xmas.json（元旦是 newyear.json，没有就只放祝福）里，不进仓库：{"lines":[{"t":"文字","size":58,"pink":true}]}。
 * 显卡弱：火花全是同几张小图，字先画成图；火花位置按时间直接算，掉帧也不会乱。
 */
final class Midnight extends View {
    static final int COUNT = 10; // 倒数几秒
    private static final float SHOW = 24;
    private static final int[] COLOR = {0xFFFF5A6E, 0xFFFFC94D, 0xFF6FE08C, 0xFF6CBCFF, 0xFFFF8AC4, 0xFFFFF1C9};
    private static final int SHOTS = 25, SPARKS = 36, HEARTS = 22;

    private final float[] at = new float[SHOTS], sx = new float[SHOTS], sy = new float[SHOTS], size = new float[SHOTS];
    private final int[] tint = new int[SHOTS];
    private final float[][] dx = new float[SHOTS][SPARKS], dy = new float[SHOTS][SPARKS];
    private final float[] hx = new float[HEARTS], hv = new float[HEARTS], hz = new float[HEARTS], hp = new float[HEARTS], ht = new float[HEARTS];
    private final Bitmap[] glow = new Bitmap[COLOR.length], digits = new Bitmap[COUNT + 1];
    private final Bitmap heart, caption;
    private final List<Bitmap> lines = new ArrayList<>();
    private final Paint p = UI.paint();
    private final long zero; // 零点对应的 uptimeMillis
    private MediaPlayer music;
    private boolean counted;
    private final boolean year = !xmas(); // 元旦那场

    /** lead 是离零点还有几毫秒，0 就跳过倒数 */
    Midnight(Context c, long lead) {
        super(c);
        zero = SystemClock.uptimeMillis() + lead;
        String y = key(c).replace("ny", "");
        for (int i = 0; i < glow.length; i++) glow[i] = dot(COLOR[i]);
        heart = Sweet.heartBitmap(72, 0xFFFF9DB8, 0xFFF4547A);
        Random r = new Random();
        for (int i = 0; i < SHOTS; i++) {
            at[i] = i < 3 ? i * 0.25f : 0.4f + i * 0.8f + r.nextFloat() * 0.4f;
            sx[i] = i < 3 ? 480 + i * 480 : (i % 2 == 0 ? 200 + r.nextFloat() * 600 : 1120 + r.nextFloat() * 600);
            sy[i] = i == 1 ? 260 : 170 + r.nextFloat() * 260;
            boolean love = i % 3 == 1; // 每三发有一发是爱心形状的
            size[i] = love ? 270 : 270 + r.nextFloat() * 130;
            tint[i] = love ? (i % 2 == 0 ? 0 : 4) : i % COLOR.length;
            for (int k = 0; k < SPARKS; k++) {
                double a = 2 * Math.PI * k / SPARKS;
                if (love) {
                    dx[i][k] = (float) Math.pow(Math.sin(a), 3);
                    dy[i][k] = (float) -(13 * Math.cos(a) - 5 * Math.cos(2 * a) - 2 * Math.cos(3 * a) - Math.cos(4 * a)) / 16;
                } else {
                    float far = k % 3 == 0 ? 0.55f : 0.9f + r.nextFloat() * 0.15f;
                    dx[i][k] = far * (float) Math.cos(a);
                    dy[i][k] = far * (float) Math.sin(a);
                }
            }
        }
        for (int i = 0; i < HEARTS; i++) { hx[i] = r.nextFloat() * UI.W; hv[i] = 130 + r.nextFloat() * 110; hz[i] = 0.5f + r.nextFloat() * 0.8f; hp[i] = r.nextFloat() * 6.28f; ht[i] = r.nextFloat() * 14; }
        if (lead > 0) for (int i = 1; i <= COUNT; i++) digits[i] = UI.label(String.valueOf(i), 360, 0xFFFFFFFF, true, UI.W);
        caption = lead > 0 ? UI.label(year ? y + "년까지  ·  离 " + y + " 还有" : "크리스마스까지  ·  离圣诞节还有", 50, 0xFFFFE3A8, false, UI.W) : null;
        if (year) lines.add(UI.label(y, 210, 0xFFFFD36B, true, 1800));
        lines.add(UI.label(year ? "새해 복 많이 받아 ♥ 新年快乐" : "메리 크리스마스 ♥ 圣诞快乐", 96, 0xFFFFE3A8, true, 1800));
        File words = new File(Store.dir(c, "."), year ? "newyear.json" : "xmas.json");
        if (!year || words.exists()) try {
            JSONArray a = new JSONObject(new String(Files.readAllBytes(words.toPath()), StandardCharsets.UTF_8)).getJSONArray("lines");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                lines.add(UI.label(o.getString("t"), o.optInt("size", 54), o.optBoolean("pink") ? 0xFFFFA9C0 : 0xFFFFFFFF, true, 1840));
            }
        } catch (Exception e) { Log.w(UI.TAG, "零点的话没读到，只放祝福", e); }
    }

    /** 从现在起一共要在屏幕上待多久 */
    long life() { return zero - SystemClock.uptimeMillis() + (long) (SHOW * 1000); }

    private static Bitmap dot(int color) {
        Bitmap b = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new RadialGradient(24, 24, 24, new int[] {0xFFFFFFFF, color, color & 0xFFFFFF | 0x66000000, color & 0xFFFFFF}, new float[] {0, 0.22f, 0.5f, 1}, Shader.TileMode.CLAMP));
        new Canvas(b).drawCircle(24, 24, 24, q);
        return b;
    }

    private static float clamp(float v) { return Math.max(0, Math.min(1, v)); }

    private void stamp(Canvas c, Bitmap b, float x, float y, float k, float a) {
        if (a <= 0 || k <= 0) return;
        p.setAlpha(Math.round(255 * clamp(a)));
        c.save();
        c.translate(x, y);
        c.scale(k, k);
        c.drawBitmap(b, -b.getWidth() / 2f, -b.getHeight() / 2f, p);
        c.restore();
    }

    @Override
    protected void onDraw(Canvas c) {
        float s = (SystemClock.uptimeMillis() - zero) / 1000f, out = clamp((SHOW - s) / 1.2f);
        c.scale(getWidth() / (float) UI.W, getHeight() / (float) UI.H);
        c.drawColor(UI.fade(year ? 0xFF24060C : 0xFF070B1E, 0.95f * out * (caption != null ? clamp((s + COUNT) / 1.2f) : clamp(s / 0.8f))));
        if (s < 0) {
            int n = (int) Math.ceil(-s);
            float a = 1 - (-s - (n - 1)); // 这一秒里走了多少
            if (n >= 1 && n <= COUNT && digits[n] != null) {
                stamp(c, caption, UI.W / 2f, 300, 1, clamp((s + COUNT) / 0.8f));
                stamp(c, digits[n], UI.W / 2f, 570, 1 + 0.35f * (float) Math.exp(-a * 9), Math.min(clamp(a / 0.1f), clamp((1 - a) / 0.2f)));
            }
        } else {
            // 第几天要过了零点再算，倒数时算出来的还是昨天
            if (!counted && s > 0.5f) { counted = true; if (Love.day() > 0) lines.add(UI.label(Love.days(true) + "  ·  " + Love.days(false), 38, 0xFFFFE3A8, false, 1800)); }
            for (int i = 0; i < SHOTS; i++) shot(c, i, s - at[i], out);
            for (int i = 0; i < HEARTS; i++) {
                float a = s - ht[i], y = 1130 - a * hv[i];
                if (a > 0 && y > -60) stamp(c, heart, hx[i] + 40 * (float) Math.sin(a * 1.6f + hp[i]), y, hz[i], 0.85f * out);
            }
            float y = year ? 300 : 430;
            for (int i = 0; i < lines.size(); i++) {
                Bitmap b = lines.get(i);
                float a = s - (i == 0 ? 0.3f : 1.4f + i * 1.3f), in = clamp(a / 0.8f), e = 1 - (1 - in) * (1 - in);
                float h = b.getHeight() - 2 * UI.PAD;
                stamp(c, b, UI.W / 2f, y + h / 2 + 26 * (1 - e), i == 0 && a > 0 ? 1 + 0.2f * (float) (Math.exp(-a * 5) * Math.sin(a * 13)) : 1, in * out);
                y += h + (i == 0 ? 34 : 18);
            }
        }
        if (s < SHOW) postInvalidateOnAnimation();
    }

    /** 一发烟花：先升上去，炸开，再慢慢往下掉着熄 */
    private void shot(Canvas c, int i, float a, float out) {
        Bitmap g = glow[tint[i]];
        if (a < 0) {
            if (a > -0.6f && at[i] > 0.6f) { float u = -a / 0.6f; stamp(c, glow[5], sx[i], UI.lerp(sy[i], UI.H, u * u), 0.6f, 0.9f * out); }
            return;
        }
        if (a > 2.1f) return;
        if (a < 0.25f) stamp(c, g, sx[i], sy[i], 4 + 26 * a, (1 - a / 0.25f) * out);
        float r = size[i] * (1 - (float) Math.exp(-3.4f * a)), tail = r * 0.8f, drop = 34 * a * a, die = clamp((2.1f - a) / 1.1f);
        for (int k = 0; k < SPARKS; k++) {
            float tw = a > 0.9f ? 0.65f + 0.35f * (float) Math.sin(a * 24 + k * 2.1f) : 1; // 快灭时一闪一闪
            stamp(c, g, sx[i] + dx[i][k] * r, sy[i] + dy[i][k] * r + drop, 0.5f + 0.55f * die, die * tw * out);
            if (k % 2 == 0) stamp(c, g, sx[i] + dx[i][k] * tail, sy[i] + dy[i][k] * tail + drop * 0.7f, 0.3f + 0.3f * die, die * 0.55f * out); // 拖一点尾巴
        }
    }

    /** 没有别的声音时放那段节日音乐，跟着画面一起收 */
    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        if (am.isMusicActive()) return;
        try {
            music = MediaPlayer.create(getContext(), year ? R.raw.newyear : R.raw.christmas, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(), am.generateAudioSessionId());
            if (music != null) { music.setVolume(0.6f, 0.6f); music.start(); }
        } catch (RuntimeException e) { Log.w(UI.TAG, "零点的音乐放不了", e); }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (music != null) { music.release(); music = null; }
    }

    // ---------- 什么时候放 ----------

    /** 该轮到圣诞那场了，不然就是元旦 */
    private static boolean xmas() { Calendar c = Calendar.getInstance(); return c.get(Calendar.MONTH) == Calendar.DECEMBER && c.get(Calendar.DAY_OF_MONTH) <= 26; }

    /** 离零点还有几毫秒，过了就是负的 */
    static long left() {
        Calendar c = Calendar.getInstance();
        long now = c.getTimeInMillis();
        if (xmas()) c.set(c.get(Calendar.YEAR), Calendar.DECEMBER, 25, 0, 0, 0);
        else c.set(c.get(Calendar.YEAR) + (c.get(Calendar.MONTH) == Calendar.DECEMBER ? 1 : 0), Calendar.JANUARY, 1, 0, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis() - now;
    }

    /** 哪一场：圣诞是年份，元旦是 ny 加新的那一年 */
    private static String key(Context c) {
        Calendar t = Calendar.getInstance();
        int y = t.get(Calendar.YEAR);
        return xmas() ? String.valueOf(y) : "ny" + (t.get(Calendar.MONTH) == Calendar.DECEMBER ? y + 1 : y);
    }
    static boolean seen(Context c) { return key(c).equals(Store.sp(c).getString("midnight", "")); }
    static void mark(Context c) { Store.sp(c).edit().putString("midnight", key(c)).apply(); }
}
