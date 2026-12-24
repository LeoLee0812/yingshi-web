package site.leolee.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Random;
import org.json.JSONObject;

/**
 * 圣诞雪橇：两头像素驯鹿拉着两只小人，后面拖一条小横幅，隔几分钟从月亮前面飞过去，撒一路星星。
 * 整架雪橇先画成两张图（驯鹿两种迈腿姿势）轮着贴，飞完就扔。由 Festive 每帧来叫，横幅上的字在本机 files/xmas.json 的 banner 里。
 */
final class Sleigh {
    private static final float FLY = 11, K = 0.74f; // 飞几秒、整体缩放
    private static final int W = 1120, H = 270, STARS = 80;
    private static long next; // 下一趟什么时候，离开桌面再回来也接着算
    private final Context ctx;
    private final Random rnd = new Random();
    private final Paint p = UI.paint();
    private Bitmap[] run;
    private Bitmap star;
    private boolean making;
    private long born;

    Sleigh(Context c) { ctx = c; }

    /** 刚回桌面：先让人看清桌面，过几秒再来 */
    void wake() { next = Math.max(next, SystemClock.uptimeMillis() + 5000); }

    /** 正在飞就画一帧，返回 true 表示下一帧要赶紧来 */
    boolean draw(Canvas c, long now) {
        if (run == null) {
            if (!making && next > 0 && now >= next) make();
            return false;
        }
        float s = (now - born) / 1000f;
        if (s > FLY + 2.5f) { drop(); return false; }
        for (int i = 0; i < STARS; i++) {
            float e = (i + 0.5f) * FLY / STARS, a = s - e;
            if (a < 0 || a > 2.2f) continue;
            float x = x(e) - 40 + (i * 53 % 90) + (float) Math.sin(a * 3 + i) * 8, y = y(x(e)) + 40 + (i * 31 % 50) + 34 * a * a + 12 * a;
            float z = (0.45f + (i * 17 % 10) * 0.07f) * (1 - a / 2.6f);
            p.setAlpha(Math.round(255 * Math.min(1, (2.2f - a) / 1.2f) * (0.7f + 0.3f * (float) Math.sin(a * 13 + i))));
            c.save();
            c.translate(x, y);
            c.rotate(a * 60 + i * 20);
            c.scale(z, z);
            c.drawBitmap(star, -24, -24, p);
            c.restore();
        }
        if (s < FLY) {
            float x = x(s), y = y(x) + 7 * (float) Math.sin(s * 3.4f);
            p.setAlpha(255);
            c.save();
            c.translate(x, y);
            c.rotate((float) Math.toDegrees(Math.atan((y(x + 10) - y(x)) / 10)) * 0.7f + 1.2f * (float) Math.sin(s * 3.4f + 1));
            c.drawBitmap(run[(int) (s * 6) % 2], -W * K / 2, -H * K / 2, p);
            c.restore();
        }
        return true;
    }

    private static float x(float s) { return UI.lerp(-W * K / 2 - 20, UI.W + W * K / 2 + 20, s / FLY); }

    /** 从左下飞上来，正好擦过壁纸上的月亮（1347, 136），再往右飞远 */
    private static float y(float x) { float d = (x - 1347) / 1347; return 140 + 80 * d * d; }

    private void make() {
        making = true;
        UI.work(() -> {
            String banner = "";
            try { banner = new JSONObject(new String(Files.readAllBytes(new File(Store.dir(ctx, "."), "xmas.json").toPath()), StandardCharsets.UTF_8)).optString("banner"); }
            catch (Exception e) { Log.w(UI.TAG, "横幅上的字没读到", e); }
            Bitmap kids = BitmapFactory.decodeFile(new File(Store.dir(ctx, "stickers/xmas"), "x00.png").getPath());
            Bitmap[] b = {UI.vram(paint(kids, banner, 0)), UI.vram(paint(kids, banner, 1))};
            if (kids != null) kids.recycle();
            Bitmap st = star();
            UI.main.post(() -> { run = b; star = st; making = false; born = SystemClock.uptimeMillis(); next = born + 150000 + rnd.nextInt(120000); Log.i(UI.TAG, "雪橇起飞"); });
        });
    }

    private void drop() { for (Bitmap b : run) b.recycle(); run = null; star = null; }

    /** 四个角的小星星，拆礼物时也用 */
    static Bitmap star() {
        Bitmap b = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        Path a = new Path();
        a.moveTo(24, 0);
        a.quadTo(26, 22, 48, 24);
        a.quadTo(26, 26, 24, 48);
        a.quadTo(22, 26, 0, 24);
        a.quadTo(22, 22, 24, 0);
        Paint q = UI.paint();
        q.setColor(0xFFFFD766);
        Canvas c = new Canvas(b);
        c.drawPath(a, q);
        q.setColor(0xFFFFFBE8);
        c.drawCircle(24, 24, 5, q);
        return b;
    }

    // ---------- 画雪橇 ----------

    private static final int U = 5; // 一个像素格多大

    /** 一串方块：x, y, 宽, 高, 颜色 */
    static void blocks(Canvas c, float u, int... a) {
        Paint q = new Paint();
        for (int i = 0; i + 4 < a.length; i += 5) { q.setColor(a[i + 4]); c.drawRect(a[i] * u, a[i + 1] * u, (a[i] + a[i + 2]) * u, (a[i + 1] + a[i + 3]) * u, q); }
    }

    private static Bitmap paint(Bitmap kids, String banner, int step) {
        Bitmap b = Bitmap.createBitmap(Math.round(W * K), Math.round(H * K), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(K, K);
        Paint q = UI.paint();
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeWidth(4);
        q.setColor(0xFFE8B84A);
        c.drawLine(300, 168, 362, 168, q); // 拖横幅的绳子
        c.drawLine(690, 160, 1050, 142, q); // 缰绳
        c.drawLine(690, 172, 860, 160, q);
        if (!banner.isEmpty()) flag(c, banner, step);
        // 小人先画，雪橇盖住下半身
        if (kids != null) { c.save(); c.translate(362, 34); c.scale(0.66f, 0.66f); c.drawBitmap(kids, 0, 0, UI.paint()); c.restore(); }
        int red = 0xFFD32F3F, dark = 0xFFA01E30, gold = 0xFFF2C14E, deep = 0xFFC98F2B;
        c.save();
        c.translate(366, 138);
        blocks(c, U, -2, -5, 6, 17, red, -3, -6, 8, 2, gold, 0, 1, 62, 11, red, 0, 9, 62, 3, dark, 0, 0, 62, 2, gold, 60, -3, 4, 12, red, 62, -6, 5, 4, gold,
                12, 4, 2, 4, gold, 11, 5, 4, 2, gold, 30, 4, 2, 4, gold, 29, 5, 4, 2, gold, 48, 4, 2, 4, gold, 47, 5, 4, 2, gold,
                9, 12, 3, 4, deep, 49, 12, 3, 4, deep, -4, 16, 70, 2, gold, 66, 13, 2, 4, gold, 68, 10, 2, 4, gold);
        c.restore();
        deer(c, 776, 84, step, false);
        deer(c, 960, 68, 1 - step, true);
        return b;
    }

    private static void deer(Canvas c, float x, float y, int step, boolean red) {
        int br = 0xFF9A6240, dk = 0xFF74452A, lt = 0xFFD9AE85, horn = 0xFFE9CFA0;
        c.save();
        c.translate(x, y);
        if (step == 0) blocks(c, U, 2, 18, 3, 3, dk, 0, 20, 3, 3, dk, 7, 18, 3, 5, dk, 15, 18, 3, 3, dk, 18, 20, 4, 2, dk, 12, 18, 3, 5, dk);
        else blocks(c, U, 5, 18, 3, 5, dk, 8, 18, 3, 3, dk, 10, 20, 3, 3, dk, 13, 18, 3, 3, dk, 11, 20, 3, 3, dk, 17, 18, 3, 5, dk);
        blocks(c, U, 3, 11, 17, 7, br, 5, 17, 13, 2, lt, 1, 10, 3, 3, 0xFFFFFFFF, 17, 6, 5, 7, br, 18, 3, 8, 6, br, 24, 5, 4, 4, lt,
                27, 4, 3, 3, red ? 0xFFFF3B3B : 0xFF3A2418, 22, 4, 2, 2, 0xFF1C1210, 16, 3, 3, 2, dk,
                19, -4, 2, 7, horn, 16, -4, 3, 2, horn, 16, -6, 2, 2, horn, 23, -3, 2, 6, horn, 25, -3, 3, 2, horn, 27, -5, 2, 2, horn,
                16, 11, 6, 2, 0xFFD32F3F, 18, 13, 2, 2, 0xFFF2C14E);
        c.restore();
    }

    /** 小横幅，两张图里飘得不一样 */
    private static void flag(Canvas c, String s, int step) {
        float l = 8, r = 300, t = 138, h = 62, w = step == 0 ? 9 : -9;
        Path a = new Path();
        a.moveTo(r, t);
        a.cubicTo(r - 90, t + w, r - 190, t - w, l, t);
        a.lineTo(l + 24, t + h / 2);
        a.lineTo(l, t + h);
        a.cubicTo(r - 190, t + h - w, r - 90, t + h + w, r, t + h);
        a.close();
        Paint q = UI.paint();
        q.setColor(0xFFFFF6E6);
        c.drawPath(a, q);
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeWidth(5);
        q.setColor(0xFFD32F3F);
        c.drawPath(a, q);
        android.text.TextPaint x = UI.text(36, 0xFFB3202F, true);
        x.setTextAlign(Paint.Align.CENTER);
        while (x.measureText(s) > r - l - 62) x.setTextSize(x.getTextSize() - 1);
        c.drawText(s, (l + r) / 2 + 12, t + h / 2 + x.getTextSize() * 0.36f, x);
    }
}
