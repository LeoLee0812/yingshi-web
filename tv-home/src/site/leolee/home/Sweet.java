package site.leolee.home;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import java.util.Random;
import site.leolee.shared.Love;

/**
 * 甜的那几样，都是临时挂上去、放完自己撤掉的盖层：
 * - 比心：满屏往上飘爱心，中间写谁比的，点得越多飘得越多（Hearts）
 * - 有人往群里发照片：右下角像灵动岛一样，从一个小黑点弹开成胶囊，露出照片和名字，停几秒再缩回去（Island）
 * - 圣诞和元旦零点：倒数、烟花和想说的话（Midnight）
 * - 节点那天第一次回桌面：撒一阵彩纸（Hearts 的彩纸模式）
 */
class Sweet {
    private final AccessibilityService ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private View hearts, island, midnight;
    private int queued; // 看片时来的心先攒着，回桌面再放
    private String queuedFrom = "";

    Sweet(AccessibilityService c) { ctx = c; ui.post(watch); }

    // ---------- 圣诞和元旦零点 ----------

    /** 盯着钟：最多一分钟看一次，快到了就掐准。待机时计时会停，所以不能一次睡到底 */
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            long left = Midnight.left(), lead = Midnight.COUNT * 1000;
            if (left > 2000 && left <= lead + 50 && !Midnight.seen(ctx) && lit()) { Midnight.mark(ctx); midnight(left); }
            ui.postDelayed(this, left > lead + 50 ? Math.min(60000, left - lead) : 60000);
        }
    };

    private boolean lit() { return ((android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).isInteractive() && !Lamp.get(ctx).dark(); }

    /** 零点那会儿没开机：当天第一次回桌面补放。等几秒，开机的语言页会先盖上来，那就留到下次 */
    private final Runnable late = this::late;

    private void late() {
        long left = Midnight.left();
        if (left > 0 || left < -86400000L || Midnight.seen(ctx) || !HomeActivity.resumed || !lit()) return;
        Midnight.mark(ctx);
        midnight(0);
    }

    void midnight(long lead) {
        if (midnight != null) Overlay.remove(ctx, midnight);
        Midnight v = new Midnight(ctx, lead);
        midnight = v;
        android.util.Log.i(UI.TAG, "零点开演，倒数 " + lead + " 毫秒");
        if (Overlay.add(ctx, v)) ui.postDelayed(() -> { if (midnight == v) { Overlay.remove(ctx, v); midnight = null; } }, v.life());
    }

    // ---------- 比心 ----------

    /** busy = 正在看片或别的 App，先攒着 */
    void hearts(String from, int n, boolean busy) {
        android.util.Log.i(UI.TAG, "飘爱心 " + n + (busy ? "，在看片先攒着" : ""));
        if (busy) { queued += n; queuedFrom = from; return; }
        burst(new Hearts(ctx, from + " ♥", Math.min(70, 14 + n * 6), false));
    }

    /** 回到桌面：攒着的心放出来；节点那天第一次回桌面撒彩纸 */
    void home() {
        ui.removeCallbacks(late);
        ui.postDelayed(late, 5000);
        if (queued > 0) { int n = queued; queued = 0; hearts(queuedFrom, n, false); return; }
        String day = String.valueOf(Love.day());
        if (Love.big() && !day.equals(Store.sp(ctx).getString("confetti", ""))) {
            Store.sp(ctx).edit().putString("confetti", day).apply();
            burst(new Hearts(ctx, Love.countdown(Lang.korean()), 60, true));
        }
    }

    private void burst(View v) {
        if (hearts != null) Overlay.remove(ctx, hearts);
        if (!Overlay.add(ctx, v)) return;
        hearts = v;
        ui.postDelayed(() -> { if (hearts == v) { Overlay.remove(ctx, v); hearts = null; } }, Hearts.LIFE);
    }

    // ---------- 新照片 ----------

    void photo(String from, int n, Bitmap thumb, boolean small, boolean video) {
        if (island != null) Overlay.remove(ctx, island);
        float k = small ? 0.75f : 1f;
        Island v = new Island(ctx, from, n, thumb, k, video);
        if (!Overlay.add(ctx, v, (int) (Island.W * k), (int) (Island.H * k), Gravity.BOTTOM | Gravity.RIGHT, (int) (56 * k), (int) (56 * k))) return;
        island = v;
        ui.postDelayed(() -> { if (island == v) { Overlay.remove(ctx, v); island = null; } }, Island.LIFE);
    }

    void destroy() { ui.removeCallbacksAndMessages(null); Overlay.remove(ctx, hearts); Overlay.remove(ctx, island); Overlay.remove(ctx, midnight); hearts = island = midnight = null; }

    static Path heart(Path a, float x, float y, float z) {
        a.rewind();
        a.moveTo(x, y + z * 0.88f);
        a.cubicTo(x - z * 1.35f, y + z * 0.05f, x - z * 0.92f, y - z * 0.98f, x, y - z * 0.38f);
        a.cubicTo(x + z * 0.92f, y - z * 0.98f, x + z * 1.35f, y + z * 0.05f, x, y + z * 0.88f);
        a.close();
        return a;
    }

    static Bitmap heartBitmap(int n, int top, int bottom) {
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new LinearGradient(0, 0, 0, n, top, bottom, Shader.TileMode.CLAMP));
        new Canvas(b).drawPath(heart(new Path(), n / 2f, n / 2f, n / 2.1f), q);
        return b;
    }

    /** 满屏往上飘的爱心（或者往下落的彩纸），中间一行字，6 秒后撤掉 */
    private static class Hearts extends View {
        static final long LIFE = 6500;
        private static final int[] PAPER = {0xFFFF6B8B, 0xFFFFC94D, 0xFF7CB8DC, 0xFF8BD17C, 0xFFFFFFFF, 0xFFC39BFF};
        private final int n;
        private final boolean confetti;
        private final String text;
        private final float[] x, y, v, z, ph, at;
        private final Bitmap[] pics = new Bitmap[3];
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), t = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final long born = SystemClock.uptimeMillis();

        Hearts(Context c, String text, int n, boolean confetti) {
            super(c);
            this.text = text;
            this.n = n;
            this.confetti = confetti;
            Random r = new Random();
            x = new float[n]; y = new float[n]; v = new float[n]; z = new float[n]; ph = new float[n]; at = new float[n];
            for (int i = 0; i < n; i++) {
                x[i] = r.nextFloat(); v[i] = 0.16f + r.nextFloat() * 0.14f; z[i] = 0.5f + r.nextFloat() * 0.9f;
                ph[i] = r.nextFloat() * 6.28f; at[i] = r.nextFloat() * 2.6f; // 不是一起冒出来，前两秒半陆续出
            }
            pics[0] = heartBitmap(72, 0xFFFF9DB8, 0xFFF4547A);
            pics[1] = heartBitmap(72, 0xFFFFD0DC, 0xFFFF8FAB);
            pics[2] = heartBitmap(72, 0xFFFF7A8A, 0xFFD62F5A);
            t.setTextAlign(Paint.Align.CENTER);
            t.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            t.setColor(0xFFFFFFFF);
            t.setShadowLayer(18, 0, 4, 0xB0C2405F);
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            float s = (SystemClock.uptimeMillis() - born) / 1000f, end = LIFE / 1000f;
            for (int i = 0; i < n; i++) {
                float a = s - at[i];
                if (a < 0) continue;
                float py = confetti ? -0.08f + a * v[i] * 1.3f : 1.08f - a * v[i]; // 心往上飘，彩纸往下落
                if (py < -0.1f || py > 1.1f) continue;
                float px = (x[i] + 0.04f * (float) Math.sin(a * 1.8f + ph[i])) * w;
                float fade = Math.min(1, Math.min(a / 0.4f, (end - s) / 0.8f));
                c.save();
                c.translate(px, py * h);
                if (confetti) {
                    c.rotate(a * 160 * (i % 2 == 0 ? 1 : -1) + ph[i] * 57);
                    p.setColor(PAPER[i % PAPER.length]);
                    p.setAlpha((int) (240 * Math.max(0, fade)));
                    float cw = 14 * z[i], ch = 26 * z[i] * (0.4f + 0.6f * Math.abs((float) Math.cos(a * 5 + ph[i]))); // 翻着落
                    c.drawRect(-cw, -ch / 2, cw, ch / 2, p);
                } else {
                    c.rotate((float) Math.sin(a * 2 + ph[i]) * 14);
                    float k = z[i] * (1 + 0.08f * (float) Math.sin(a * 6 + ph[i])); // 一边飘一边轻轻跳
                    c.scale(k, k);
                    p.setAlpha((int) (235 * Math.max(0, fade)));
                    c.drawBitmap(pics[i % 3], -36, -36, p);
                }
                c.restore();
            }
            // 中间的字：弹一下出来，最后一秒淡掉
            if (s > 0.3f) {
                float a = s - 0.3f, pop = 1 + 0.25f * (float) Math.exp(-a * 5) * (float) Math.sin(a * 14);
                t.setTextSize(h * 0.085f * Math.min(1, a / 0.25f) * pop);
                t.setAlpha((int) (255 * Math.max(0, Math.min(1, (end - s) / 1.0f))));
                c.drawText(text, w / 2f, h * 0.47f, t);
            }
            if (s < end) postInvalidateOnAnimation();
        }
    }

    /** 右下角的黑色胶囊：小点弹开 → 照片缩略图 + 「谁 发来一张照片」 → 停一会儿 → 缩回小点消失 */
    private static class Island extends View {
        static final int W = 620, H = 132;
        static final long LIFE = 5600;
        private final String who, what;
        private final Bitmap thumb;
        private final float k;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), t = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path heart = new Path();
        private final Matrix m = new Matrix();
        private final long born = SystemClock.uptimeMillis();

        Island(Context c, String from, int n, Bitmap thumb, float k, boolean video) {
            super(c);
            this.k = k;
            this.thumb = thumb;
            boolean ko = Lang.korean();
            who = from == null || from.isEmpty() ? "♥" : from;
            what = video && n == 1 ? Lang.t("发来一段视频", "영상을 보냈어요") : ko ? (n > 1 ? "사진 " + n + "장을 보냈어요" : "사진을 보냈어요") : (n > 1 ? "发来 " + n + " 张照片" : "发来一张照片");
            t.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        }

        /** 带一点回弹的弹簧：0 → 1，会冲过头一点再回来 */
        private static float spring(float s) { return s <= 0 ? 0 : 1 - (float) (Math.exp(-s * 7) * Math.cos(s * 13)); }

        @Override
        protected void onDraw(Canvas c) {
            float s = (SystemClock.uptimeMillis() - born) / 1000f, end = LIFE / 1000f;
            c.scale(k, k);
            float out = Math.max(0, s - (end - 0.55f)) / 0.55f; // 最后半秒多缩回去
            float grow = out > 0 ? 1 - out * out : spring(s - 0.18f);           // 胶囊从圆点拉长
            float dot = out > 0 ? Math.max(0, 1 - Math.max(0, out - 0.6f) / 0.4f) : spring(s * 1.6f); // 先冒出一个小黑点
            float h = H * Math.min(1.04f, dot), w = h + (W - H) * Math.max(0, grow);
            r.set(W - w, (H - h) / 2, W, (H + h) / 2);
            p.setColor(0xF5121216);
            c.drawRoundRect(r, h / 2, h / 2, p);
            p.setStyle(Paint.Style.STROKE); // 一圈很淡的亮边，投在浅色画面上也分得清
            p.setStrokeWidth(2);
            p.setColor(0x33FFFFFF);
            c.drawRoundRect(r, h / 2, h / 2, p);
            p.setStyle(Paint.Style.FILL);
            float show = out > 0 ? Math.max(0, 1 - out * 2.2f) : Math.max(0, Math.min(1, (s - 0.38f) / 0.3f)); // 里面的东西等胶囊张开再淡入
            if (show <= 0) { if (s < end) postInvalidateOnAnimation(); return; }
            c.save();
            c.clipRect(r);
            int alpha = (int) (255 * show);
            float pad = 14, side = H - pad * 2, left = W - w + pad;
            if (thumb != null) {
                // 照片裁成圆角方块
                float z = Math.max(side / thumb.getWidth(), side / thumb.getHeight());
                BitmapShader sh = new BitmapShader(thumb, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                m.setScale(z, z);
                m.postTranslate(left - (thumb.getWidth() * z - side) / 2, pad - (thumb.getHeight() * z - side) / 2);
                sh.setLocalMatrix(m);
                p.setShader(sh);
                p.setAlpha(alpha);
                c.drawRoundRect(left, pad, left + side, pad + side, side * 0.32f, side * 0.32f, p);
                p.setShader(null);
            } else {
                p.setColor(0xFFF46E8C);
                p.setAlpha(alpha);
                c.drawPath(heart(heart, left + side / 2, pad + side / 2, side * 0.32f), p);
            }
            float tx = left + side + 22 + (1 - show) * 18; // 字从右边轻轻滑进来
            t.setColor(0xFFFFFFFF);
            t.setAlpha(alpha);
            t.setTextSize(36);
            c.drawText(who, tx, H / 2f - 6, t);
            t.setColor(0xFFB9B9C4);
            t.setAlpha(alpha);
            t.setTextSize(27);
            c.drawText(what, tx, H / 2f + 32, t);
            // 最右边一颗会跳的粉色小心
            float beat = 1 + 0.18f * (float) Math.max(0, Math.sin(s * 7)) * (float) Math.exp(-Math.max(0, s - 1.5f));
            p.setColor(0xFFF46E8C);
            p.setAlpha(alpha);
            c.drawPath(heart(heart, W - 52, H / 2f, 17 * beat), p);
            c.restore();
            if (s < end) postInvalidateOnAnimation();
        }
    }
}
