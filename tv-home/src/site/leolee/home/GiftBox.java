package site.leolee.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextPaint;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 照片墙上的礼物盒：按确认打开，蹦出一张券，旁边配一张合照。可以先留着放回盒子，也可以当场用掉；
 * 用掉要按两次，盖上章以后不再抽到。券写在本机 files/coupons.json 里，不进仓库，没有这个文件就没有礼物盒。
 * 券先画成一张图，动的时候只是贴图。
 */
final class GiftBox extends View implements Sheet {
    private static final int BOX = 0, OPENING = 1, TICKET = 2, USED = 3, TW = 1180, TH = 500;

    private static final class Coupon { String id, who, ko, zh, icon; boolean pink; }

    private final Host host;
    private final List<Coupon> all;
    private final SharedPreferences sp;
    private final Random rnd = new Random();
    private final Paint p = UI.paint();
    private final RectF r = new RectF();
    private final Path path = new Path();
    private final Bitmap star = Sleigh.star(), glow = glow(), crate = UI.vram(crate(9, false)), lid = UI.vram(crate(9, true));
    private final float[] ang = new float[44], far = new float[44];
    private Coupon now;
    private Bitmap ticket;
    private int state = BOX, pick;
    private boolean sure, closing;
    private long at = SystemClock.uptimeMillis(), gone;
    private final long born = at;

    GiftBox(Context c, Host h) {
        super(c);
        host = h;
        sp = Store.sp(c);
        all = load(c);
        for (int i = 0; i < ang.length; i++) { ang[i] = rnd.nextFloat() * 6.28f; far[i] = 0.35f + rnd.nextFloat() * 0.65f; }
        host.shade(0, 300); // 桌面整个不画：雪一直在飘，留着它每帧都要陪着重画，会卡
    }

    static boolean ready(Context c) { return file(c).exists(); }

    private static File file(Context c) { return new File(Store.dir(c, "."), "coupons.json"); }

    private static List<Coupon> load(Context c) {
        List<Coupon> l = new ArrayList<>();
        try {
            JSONArray a = new JSONObject(new String(Files.readAllBytes(file(c).toPath()), StandardCharsets.UTF_8)).getJSONArray("coupons");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Coupon k = new Coupon();
                k.id = o.getString("id"); k.who = o.optString("who"); k.ko = o.optString("ko"); k.zh = o.optString("zh"); k.icon = o.optString("icon"); k.pink = "pink".equals(o.optString("side"));
                l.add(k);
            }
        } catch (Exception e) { Log.w(UI.TAG, "券没读出来", e); }
        return l;
    }

    private boolean has(String key, Coupon k) { return sp.getString(key, ",").contains("," + k.id + ","); }

    private void put(String key, Coupon k) { sp.edit().putString(key, sp.getString(key, ",") + k.id + ",").apply(); }

    private List<Coupon> left() { List<Coupon> l = new ArrayList<>(); for (Coupon k : all) if (!has("coupon_used", k)) l.add(k); return l; }

    // ---------- 遥控器 ----------

    @Override
    public void click() {
        if (closing) return;
        if (state == BOX) open();
        else if (state == TICKET) {
            if (pick == 0) again();
            else if (!sure) sure = true;
            else { put("coupon_used", now); Log.i(UI.TAG, "用了一张券 " + now.id); go(USED); }
        } else if (state == USED && since() > 0.8f) again();
    }

    @Override
    public void move(int k, long held) {
        if (state != TICKET || held > 0) return;
        if (k == KeyEvent.KEYCODE_DPAD_LEFT) pick = 0; else if (k == KeyEvent.KEYCODE_DPAD_RIGHT) pick = 1; else return;
        sure = false;
    }

    @Override public void hold() { }
    @Override public void back() { close(); }
    @Override public View view() { return this; }

    private void go(int s) { state = s; at = SystemClock.uptimeMillis(); invalidate(); }

    private float since() { return (SystemClock.uptimeMillis() - at) / 1000f; }

    /** 抽一张：没见过的先出，都见过了重新来 */
    private void open() {
        List<Coupon> l = left(), fresh = new ArrayList<>();
        if (l.isEmpty()) { close(); return; }
        for (Coupon k : l) if (!has("coupon_seen", k)) fresh.add(k);
        if (fresh.isEmpty()) { sp.edit().remove("coupon_seen").apply(); for (Coupon k : l) if (k != now || l.size() == 1) fresh.add(k); }
        Coupon k = now = fresh.get(rnd.nextInt(fresh.size()));
        put("coupon_seen", k);
        go(OPENING);
        pick = 0;
        sure = false;
        UI.work(() -> {
            Bitmap b = UI.vram(draw(k, Prints.any(getContext())));
            UI.main.post(() -> { if (closing || now != k || ticket != null) b.recycle(); else { ticket = b; if (state == OPENING) go(TICKET); } });
        });
    }

    private void again() { drop(); go(BOX); }

    private void drop() { if (ticket != null) ticket.recycle(); ticket = null; }

    @Override
    public void close() {
        if (closing) return;
        closing = true;
        gone = SystemClock.uptimeMillis();
        host.shade(1, 240);
        invalidate();
        UI.main.postDelayed(() -> { host.drop(this); drop(); crate.recycle(); lid.recycle(); }, 260);
    }

    // ---------- 每一帧 ----------

    private static float clamp(float v) { return Math.max(0, Math.min(1, v)); }

    private void stamp(Canvas c, Bitmap b, float x, float y, float k, float rot, float a) {
        if (a <= 0 || k <= 0) return;
        p.setColor(0xFFFFFFFF);
        p.setAlpha(Math.round(255 * clamp(a)));
        c.save();
        c.translate(x, y);
        c.rotate(rot);
        c.scale(k, k);
        c.drawBitmap(b, -b.getWidth() / 2f, -b.getHeight() / 2f, p);
        c.restore();
    }

    private void line(Canvas c, String s, float y, float size, int color, float a) {
        TextPaint t = UI.text(size, UI.fade(color, a), true);
        t.setTextAlign(Paint.Align.CENTER);
        c.drawText(s, UI.W / 2f, y, t);
    }

    @Override
    protected void onDraw(Canvas c) {
        long clock = SystemClock.uptimeMillis();
        if (crate.isRecycled()) return;
        float s = since(), in = clamp((clock - born) / 260f), show = closing ? 1 - clamp((clock - gone) / 220f) : in, w = (clock - born) / 1000f;
        float mid = UI.W / 2f;
        c.drawColor(UI.fade(0xFF0A1230, show));
        for (int i = 0; i < ang.length; i++) stamp(c, star, ang[i] / 6.28f * UI.W, (i * 37 % 44) / 44f * UI.H, 0.18f + 0.2f * far[i], 0, show * (0.25f + 0.25f * (float) Math.sin(w * 1.7f + i))); // 远处的星星
        if (state == BOX || state == OPENING) {
            boolean none = state == BOX && left().isEmpty();
            float pop = state == OPENING ? clamp(s / 0.35f) : 0, jig = state == BOX && w % 2.2f < 0.6f ? (float) Math.sin(w * 34) * 4 : 0; // 隔一会儿自己抖两下
            stamp(c, glow, mid, 520, 2.4f + 1.4f * pop + 0.1f * (float) Math.sin(w * 2), 0, show * (0.55f + 0.45f * pop));
            stamp(c, crate, mid, 540, 0.8f + 0.2f * in, jig, show);
            stamp(c, lid, mid + 190 * pop, 540 - 330 * pop + 120 * pop * pop, 0.8f + 0.2f * in, jig + 70 * pop, show * (1 - 0.5f * pop));
            if (state == BOX) {
                line(c, none ? "쿠폰을 전부 썼어요! 사랑해 ♥ 券都用完啦" : "어떤 선물이 나올까?  ·  会拆出什么呢？", 200, 58, 0xFFFFE3A8, show);
                line(c, none ? "확인을 누르면 닫혀요  ·  按确认关闭" : "확인 버튼으로 열기  ·  按确认打开", 890, 40, 0xFFFFFFFF, show * (0.7f + 0.3f * (float) Math.sin(w * 3)));
                if (!none) line(c, "남은 쿠폰 " + left().size() + "장  ·  还剩 " + left().size() + " 张", 950, 30, 0xFFD5D9E6, show);
            }
        } else {
            float up = clamp(s / 0.55f), e = 1 - (1 - up) * (1 - up) * (1 - up), y = 430, k = state == TICKET ? 0.25f + 0.75f * e : 1;
            if (state == TICKET) {
                stamp(c, glow, mid, y, 5.2f, 0, show * (0.35f + 0.65f * (1 - up)));
                stamp(c, crate, mid, 540 + 500 * up, 1, 0, show * (1 - up));
                for (int i = 0; i < ang.length; i++) {
                    float a = s / 1.5f, d = 860 * far[i] * (1 - (float) Math.exp(-3 * a));
                    if (a < 1) stamp(c, star, mid + d * (float) Math.cos(ang[i]), y + 0.62f * d * (float) Math.sin(ang[i]) + 170 * a * a, 0.6f + far[i] * 0.7f, a * 200 + i * 30, show * (1 - a));
                }
                y += 150 * (1 - e);
            } else stamp(c, glow, mid, y, 5.2f, 0, show * 0.35f);
            if (ticket != null) stamp(c, ticket, mid, y, k * (1 + 0.012f * (float) Math.sin(w * 2)), 8 * (1 - e) * (state == TICKET ? 1 : 0) + 0.8f * (float) Math.sin(w * 1.4f), show);
            if (state == TICKET) {
                float a = show * clamp((s - 0.45f) / 0.3f);
                button(c, mid - 300, 830, "다음에 쓸래  ·  先留着", pick == 0, a);
                button(c, mid + 300, 830, sure ? "정말? 한 번 더!  ·  真的用？" : "지금 쓸래  ·  现在用", pick == 1, a);
            } else {
                float a = clamp(s / 0.22f), z = 1 + 1.6f * (1 - a) * (1 - a); // 章从上面砸下来
                c.save();
                c.translate(mid + 385, y - 108);
                c.rotate(-13);
                c.scale(z, z);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(9);
                p.setColor(UI.fade(0xFFD81F3A, a * show));
                r.set(-190, -78, 190, 78);
                c.drawRoundRect(r, 18, 18, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(UI.fade(0xFFFFF8EC, 0.82f * a * show));
                c.drawRoundRect(r, 18, 18, p);
                TextPaint t = UI.text(56, UI.fade(0xFFD81F3A, a * show), true);
                t.setTextAlign(Paint.Align.CENTER);
                c.drawText("사용 완료", 0, -4, t);
                t.setTextSize(42);
                c.drawText("已使用", 0, 54, t);
                c.restore();
                for (int i = 0; i < ang.length; i++) { // 盖完章飘一阵爱心
                    float b = s - 0.2f - far[i] * 0.8f, hy = 1100 - b * 420;
                    if (b < 0 || hy < -60) continue;
                    p.setColor(UI.fade(i % 2 == 0 ? 0xFFFF7FA1 : 0xFFFFC2D1, 0.9f * show));
                    c.drawPath(Sweet.heart(path, ang[i] / 6.28f * UI.W + 30 * (float) Math.sin(b * 2 + i), hy, 14 + i * 7 % 16), p);
                }
                line(c, "약속은 꼭 지키기!  ·  说到做到哦！", 850, 46, 0xFFFFE3A8, show * a);
                line(c, "확인을 누르면 상자로 돌아가요  ·  按确认回到礼物盒", 920, 32, 0xFFD5D9E6, show * a);
            }
        }
        p.setAlpha(255);
        postInvalidateOnAnimation();
    }

    private void button(Canvas c, float x, float y, String s, boolean on, float a) {
        r.set(x - 280, y - 46, x + 280, y + 46);
        p.setColor(UI.fade(on ? 0xFFFFFFFF : 0x40FFFFFF, a));
        c.drawRoundRect(r, 46, 46, p);
        TextPaint t = UI.text(34, UI.fade(on ? sure ? 0xFFD81F3A : 0xFF1C1A20 : 0xFFFFFFFF, a), true);
        t.setTextAlign(Paint.Align.CENTER);
        c.drawText(s, x, y + 12, t);
    }

    // ---------- 画好存着的图 ----------

    private static Bitmap glow() {
        Bitmap b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        Paint q = UI.paint();
        q.setShader(new RadialGradient(128, 128, 128, new int[] {0xC0FFE9A8, 0x55FFC46B, 0x00FFC46B}, new float[] {0, 0.45f, 1}, Shader.TileMode.CLAMP));
        new Canvas(b).drawCircle(128, 128, 128, q);
        return b;
    }

    /** 墙上那只，跟贴纸一样四周留 M 的边 */
    static Bitmap icon() {
        Bitmap a = crate(7, false), b = crate(7, true), out = Bitmap.createBitmap(a.getWidth() + 2 * Prints.M, a.getHeight() + 2 * Prints.M, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint q = UI.paint();
        c.drawBitmap(a, Prints.M, Prints.M, q);
        c.drawBitmap(b, Prints.M, Prints.M, q);
        a.recycle();
        b.recycle();
        return out;
    }

    /** 像素礼物盒，跟两只小人一个画风，盒身和盖子分开画，叠起来正好 */
    private static Bitmap crate(int u, boolean top) {
        Bitmap b = Bitmap.createBitmap(32 * u, 32 * u, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        int white = 0xFFFFFFFF, red = 0xFFD9343F, dark = 0xFFAE2233, gold = 0xFFF7CC58, deep = 0xFFD79E35, light = 0xFFE9505A;
        if (top) Sleigh.blocks(c, u, 0, 9, 32, 8, white, 5, 1, 10, 9, white, 17, 1, 10, 9, white, 12, 3, 8, 7, white,
                6, 2, 8, 7, gold, 8, 4, 4, 3, dark, 18, 2, 8, 7, gold, 20, 4, 4, 3, dark, 13, 4, 6, 6, deep, 14, 5, 4, 4, gold,
                1, 10, 30, 6, light, 1, 15, 30, 1, dark, 13, 10, 6, 6, gold);
        else Sleigh.blocks(c, u, 2, 15, 28, 17, white, 3, 16, 26, 15, red, 26, 16, 3, 15, dark, 3, 16, 26, 2, dark, 13, 16, 6, 15, gold, 18, 16, 1, 15, deep, 3, 29, 26, 2, dark, 13, 29, 6, 2, deep);
        return b;
    }

    /** 一张券：左边合照，右边写给谁用、能干什么 */
    private static Bitmap draw(Coupon k, Bitmap photo) {
        Bitmap b = Bitmap.createBitmap(TW, TH, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = UI.paint();
        float cut = 390;
        Path a = new Path(), hole = new Path();
        a.addRoundRect(new RectF(0, 0, TW, TH), 34, 34, Path.Direction.CW);
        hole.addCircle(cut, 0, 24, Path.Direction.CW);
        hole.addCircle(cut, TH, 24, Path.Direction.CW);
        a.op(hole, Path.Op.DIFFERENCE);
        q.setColor(0xFFFFF8EC);
        c.drawPath(a, q);
        int top = k.pink ? 0xFFFF7C9C : 0xFF3FA66C, low = k.pink ? 0xFFE84A74 : 0xFF23784A;
        c.save();
        c.clipPath(a);
        q.setShader(new LinearGradient(cut, 0, TW, 0, top, low, Shader.TileMode.CLAMP));
        c.drawRect(cut + 2, 0, TW, 92, q);
        q.setShader(null);
        c.restore();
        RectF f = new RectF(28, 28, cut - 34, TH - 28);
        if (photo != null) {
            q.setShader(UI.fill(photo, f, 0.35f));
            c.drawRoundRect(f, 22, 22, q);
            q.setShader(null);
            photo.recycle();
        } else { q.setColor(UI.fade(low, 0.2f)); c.drawRoundRect(f, 22, 22, q); }
        q.setStyle(Paint.Style.STROKE);
        q.setStrokeWidth(4);
        q.setColor(0xFFD9C7A8);
        q.setPathEffect(new DashPathEffect(new float[] {14, 12}, 0));
        c.drawLine(cut, 34, cut, TH - 34, q);
        float x = cut + 44, w = TW - x - 40;
        fit(c, k.who, x, 62, 40, 0xFFFFFFFF, w);
        fit(c, k.icon, x - 6, 212, 92, 0xFF000000, w);
        fit(c, k.ko, x, 306, 66, 0xFF3A2430, w);
        fit(c, k.zh, x, 376, 46, low, w);
        fit(c, "유효기간: 평생  ·  有效期：一辈子", x, 452, 28, 0xFFA08C78, w);
        return b;
    }

    private static void fit(Canvas c, String s, float x, float y, float size, int color, float w) {
        TextPaint t = UI.text(size, color, true);
        while (t.measureText(s) > w && t.getTextSize() > 16) t.setTextSize(t.getTextSize() - 1);
        c.drawText(s, x, y, t);
    }
}
