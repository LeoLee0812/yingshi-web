package site.leolee.home;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import java.util.Random;

/**
 * 节日主题的相框，五列一列一种。圣诞是拐杖糖、松枝、红丝带、圣诞帽、小彩灯；元旦是回纹、灯笼、祥云、中国结、铜钱。
 * 直接画进相纸那张图里，显示时不多花一点力气。装饰只往外伸到影子边（Prints.M）以内，照片的位置不变，放大时才对得上。
 */
final class Trim {
    static final int KINDS = 5; // 每个节五种，元旦的接在后面，从 5 开始
    private static final int RED = 0xFFD8263C, DARK = 0xFF9E1527, GOLD = 0xFFF3C65A;
    private static final int[] BULB = {0xFFFF5A4F, 0xFFFFC94D, 0xFF5AD27A, 0xFF5AB4FF, 0xFFFF8AC4};

    private Trim() { }

    /** card 是相纸外框 */
    static void draw(Canvas c, RectF card, int kind) {
        switch (kind) {
            case 0: candy(c, card); bow(c, card.centerX(), card.top + 1, 1f); break;
            case 1: pine(c, card); break;
            case 2: ribbon(c, card); break;
            case 3: border(c, card, 0xFFC92A3E, 5); hat(c, card.left + 24, card.top + 20); break;
            case 4: lights(c, card); break;
            case 5: border(c, card, RED, 9); fret(c, card); break;
            case 6: border(c, card, RED, 7); inner(c, card, 7); hang(c, card.left + 14, card.top - 22); hang(c, card.right - 14, card.top - 22); break;
            case 7: border(c, card, GOLD, 5); cloud(c, card.left + 34, card.bottom - 4, 1); cloud(c, card.right - 34, card.bottom - 4, -1); cloud(c, card.right - 30, card.top + 14, -1); break;
            case 8: border(c, card, RED, 7); inner(c, card, 7); knot(c, card.centerX(), card.top - 2); break;
            default: border(c, card, RED, 9); coins(c, card);
        }
    }

    private static Paint fill(int color) { Paint p = UI.paint(); p.setColor(color); return p; }

    private static Paint stroke(int color, float w) {
        Paint p = fill(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w);
        p.setStrokeCap(Paint.Cap.ROUND);
        return p;
    }

    private static void border(Canvas c, RectF card, int color, float w) {
        RectF r = new RectF(card);
        r.inset(w / 2, w / 2);
        c.drawRoundRect(r, Prints.R - w / 2, Prints.R - w / 2, stroke(color, w));
    }

    // ---------- 元旦 ----------

    /** 红边里面那道细金线 */
    private static void inner(Canvas c, RectF card, float in) {
        RectF r = new RectF(card);
        r.inset(in, in);
        c.drawRoundRect(r, Prints.R - in, Prints.R - in, stroke(GOLD, 2.4f));
    }

    /** 四个角的回纹 */
    private static void fret(Canvas c, RectF card) {
        inner(c, card, 9);
        for (int i = 0; i < 4; i++) {
            c.save();
            c.translate(i % 2 == 0 ? card.left : card.right, i < 2 ? card.top : card.bottom);
            c.scale(i % 2 == 0 ? 1 : -1, i < 2 ? 1 : -1);
            Path in = new Path();
            in.addRoundRect(-2, -2, 60, 60, new float[] {Prints.R + 2, Prints.R + 2, 0, 0, 14, 14, 0, 0}, Path.Direction.CW);
            c.drawPath(in, fill(0xFFC4202F));
            Path a = new Path();
            a.moveTo(56, 12); a.lineTo(12, 12); a.lineTo(12, 48); a.lineTo(46, 48); a.lineTo(46, 24); a.lineTo(24, 24); a.lineTo(24, 37); a.lineTo(35, 37);
            Paint p = stroke(GOLD, 4.5f);
            p.setStrokeCap(Paint.Cap.SQUARE);
            p.setStrokeJoin(Paint.Join.MITER);
            c.drawPath(a, p);
            c.restore();
        }
    }

    /** 角上挂一只小灯笼，(x, y) 是挂点 */
    private static void hang(Canvas c, float x, float y) {
        android.graphics.Bitmap b = Lantern.make(3, null);
        Paint g = UI.paint();
        g.setShader(new RadialGradient(x, y + 34, 46, 0x80FF6A3A, 0x00FF6A3A, Shader.TileMode.CLAMP));
        c.drawCircle(x, y + 34, 46, g);
        c.drawBitmap(b, x - b.getWidth() / 2f, y, UI.paint());
        b.recycle();
    }

    /** 一朵祥云，红底金边，side 是朝哪边 */
    private static void cloud(Canvas c, float x, float y, int side) {
        c.save();
        c.translate(x, y);
        c.scale(side, 1);
        float[][] puff = {{-28, 0, 17}, {-6, -13, 22}, {20, -3, 18}, {42, 5, 11}};
        for (float[] o : puff) c.drawCircle(o[0], o[1], o[2] + 3, fill(GOLD));
        c.drawRoundRect(-48, 2, 64, 21, 10, 10, fill(GOLD));
        for (float[] o : puff) c.drawCircle(o[0], o[1], o[2], fill(0xFFD8303A));
        c.drawRoundRect(-45, 4, 61, 18, 7, 7, fill(0xFFD8303A));
        for (int i = 0; i < 3; i++) { // 卷进去的云纹
            float px = puff[i][0], py = puff[i][1], r = puff[i][2];
            Path a = new Path();
            for (int k = 0; k <= 36; k++) {
                double t = Math.PI + k * Math.PI / 12;
                float q = r * (0.78f - 0.64f * k / 36), ax = px + q * (float) Math.cos(t), ay = py + q * (float) Math.sin(t);
                if (k == 0) a.moveTo(ax, ay); else a.lineTo(ax, ay);
            }
            c.drawPath(a, stroke(0xFFFFDF92, 2.4f));
        }
        c.restore();
    }

    /** 中国结：斜着的方结，两边小耳朵，底下一把流苏 */
    private static void knot(Canvas c, float x, float y) {
        c.save();
        c.translate(x, y);
        Paint cord = stroke(RED, 5);
        c.drawLine(0, 26, 0, 40, cord);
        for (int i = -2; i <= 2; i++) c.drawLine(i * 1.5f, 44, i * 3.2f, 70, stroke(i % 2 == 0 ? RED : DARK, 3));
        c.drawRoundRect(-6, 37, 6, 46, 3, 3, fill(GOLD));
        c.rotate(45);
        for (int i = -1; i <= 1; i++) for (int s = -1; s <= 1; s += 2) {
            c.drawOval(i * 11 - 6, s * 21 - 8, i * 11 + 6, s * 21 + 8, stroke(RED, 4.5f));
            c.drawOval(s * 21 - 8, i * 11 - 6, s * 21 + 8, i * 11 + 6, stroke(RED, 4.5f));
        }
        c.drawRoundRect(-19, -19, 19, 19, 5, 5, fill(DARK));
        for (int i = -1; i <= 1; i++) { c.drawLine(-16, i * 11, 16, i * 11, stroke(0xFFEB4450, 6)); c.drawLine(i * 11, -16, i * 11, 16, stroke(RED, 6)); }
        c.drawRoundRect(-19, -19, 19, 19, 5, 5, stroke(GOLD, 2.4f));
        c.restore();
    }

    /** 沿边一圈铜钱 */
    private static void coins(Canvas c, RectF card) {
        PathMeasure m = new PathMeasure(edge(card, 5), true);
        float[] at = new float[2], dir = new float[2];
        float len = m.getLength();
        int n = Math.round(len / 74);
        for (int i = 0; i < n; i++) {
            m.getPosTan(len * (i + 0.5f) / n, at, dir);
            c.drawCircle(at[0], at[1], 13, fill(0xFF9A6414));
            c.drawCircle(at[0], at[1], 11.5f, fill(GOLD));
            c.drawCircle(at[0], at[1], 8.6f, stroke(0xFFB9811F, 1.6f));
            c.drawRect(at[0] - 3.4f, at[1] - 3.4f, at[0] + 3.4f, at[1] + 3.4f, fill(0xFFA81C2B));
        }
    }

    // ---------- 圣诞 ----------

    /** 红白斜条的边 */
    private static void candy(Canvas c, RectF card) {
        float w = Prints.EDGE + 5; // 往外多出 5
        RectF r = new RectF(card);
        r.inset(w / 2 - 5, w / 2 - 5);
        float round = Prints.R + 5 - w / 2;
        c.drawRoundRect(r, round, round, stroke(0xFFFFFBF7, w));
        Paint p = stroke(RED, w);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setShader(new LinearGradient(0, 0, 20, 20, new int[] {RED, RED, 0x00D8263C, 0x00D8263C}, new float[] {0, 0.5f, 0.5f, 1}, Shader.TileMode.REPEAT));
        c.drawRoundRect(r, round, round, p);
        r.inset(-w / 2 + 1, -w / 2 + 1);
        c.drawRoundRect(r, Prints.R + 4, Prints.R + 4, stroke(0x40FFFFFF, 2));
    }

    private static Path edge(RectF card, float in) {
        RectF r = new RectF(card);
        r.inset(in, in);
        Path p = new Path();
        p.addRoundRect(r, Prints.R - in, Prints.R - in, Path.Direction.CW);
        return p;
    }

    /** 一圈松针，点缀红果和金球 */
    private static void pine(Canvas c, RectF card) {
        PathMeasure m = new PathMeasure(edge(card, 4), true);
        Random rnd = new Random(7);
        int[] green = {0xFF1F5B35, 0xFF2C7A46, 0xFF3E9558, 0xFF174628};
        float[] at = new float[2], dir = new float[2];
        Paint p = stroke(0, 2.6f);
        float len = m.getLength();
        for (float d = 0; d < len; d += 2.2f) {
            m.getPosTan(d, at, dir);
            double a = Math.atan2(dir[1], dir[0]) + (rnd.nextFloat() - 0.5f) * 2.5f;
            float l = 9 + rnd.nextFloat() * 8;
            p.setColor(green[rnd.nextInt(4)]);
            c.drawLine(at[0], at[1], at[0] + l * (float) Math.cos(a), at[1] + l * (float) Math.sin(a), p);
        }
        int n = Math.round(len / 88);
        for (int i = 0; i < n; i++) {
            m.getPosTan(len * (i + 0.5f) / n, at, dir);
            if (i % 3 == 2) ball(c, at[0], at[1], 10, GOLD, 0xFFB27A1E);
            else { ball(c, at[0] - 5, at[1] + 2, 6, 0xFFE8384C, DARK); ball(c, at[0] + 5, at[1] + 3, 6, 0xFFE8384C, DARK); ball(c, at[0], at[1] - 5, 6, 0xFFE8384C, DARK); }
        }
        bow(c, card.centerX(), card.top + 2, 0.9f);
    }

    private static void ball(Canvas c, float x, float y, float r, int light, int dark) {
        Paint p = UI.paint();
        p.setShader(new RadialGradient(x - r * 0.35f, y - r * 0.4f, r * 1.5f, new int[] {0xFFFFFFFF, light, dark}, new float[] {0, 0.3f, 1}, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, p);
    }

    /** 金线镶边，左上角斜系一条红丝带 */
    private static void ribbon(Canvas c, RectF card) {
        border(c, card, GOLD, 4);
        c.save();
        Path in = new Path();
        in.addRoundRect(card, Prints.R, Prints.R, Path.Direction.CW);
        c.clipPath(in);
        float k = 84;
        c.drawLine(card.left - 20, card.top + k + 20, card.left + k + 20, card.top - 20, stroke(DARK, 24));
        c.drawLine(card.left - 20, card.top + k + 20, card.left + k + 20, card.top - 20, stroke(RED, 20));
        c.drawLine(card.left - 20, card.top + k + 20, card.left + k + 20, card.top - 20, stroke(0x66FFD9A0, 2));
        c.restore();
        c.save();
        c.rotate(-45, card.left + k / 2, card.top + k / 2);
        bow(c, card.left + k / 2, card.top + k / 2, 1.05f);
        c.restore();
    }

    /** 蝴蝶结，中心在 (x, y)，k = 1 时大约 96 宽、64 高 */
    private static void bow(Canvas c, float x, float y, float k) {
        c.save();
        c.translate(x, y);
        c.scale(k, k);
        Paint line = stroke(DARK, 2);
        for (int s = -1; s <= 1; s += 2) {
            Path tail = new Path();
            tail.moveTo(0, 2);
            tail.quadTo(s * 12, 16, s * 18, 36);
            tail.lineTo(s * 25, 29);
            tail.lineTo(s * 34, 31);
            tail.quadTo(s * 24, 12, s * 4, -2);
            tail.close();
            c.drawPath(tail, fill(0xFFBC1D32));
            c.drawPath(tail, line);
        }
        for (int s = -1; s <= 1; s += 2) {
            Path loop = new Path();
            loop.moveTo(0, 0);
            loop.cubicTo(s * 16, -30, s * 46, -34, s * 48, -12);
            loop.cubicTo(s * 50, 14, s * 22, 18, 0, 0);
            loop.close();
            Paint p = UI.paint();
            p.setShader(new LinearGradient(0, -28, 0, 16, 0xFFF0495C, 0xFFC01C33, Shader.TileMode.CLAMP));
            c.drawPath(loop, p);
            c.drawPath(loop, line);
            Path fold = new Path();
            fold.moveTo(s * 9, -3);
            fold.quadTo(s * 24, -14, s * 37, -13);
            c.drawPath(fold, line);
        }
        c.drawRoundRect(-9, -10, 9, 9, 7, 7, fill(0xFFE0304A));
        c.drawRoundRect(-9, -10, 9, 9, 7, 7, line);
        c.restore();
    }

    /** 歪戴在角上的圣诞帽，(x, y) 是帽檐中间 */
    private static void hat(Canvas c, float x, float y) {
        c.save();
        c.translate(x, y);
        c.rotate(-40);
        Path b = new Path();
        b.moveTo(-40, 0);
        b.cubicTo(-34, -30, -14, -48, 8, -46);
        b.cubicTo(30, -44, 46, -30, 52, -8);
        b.cubicTo(42, -20, 34, -22, 32, -20);
        b.quadTo(38, -10, 40, 0);
        b.close();
        Paint p = UI.paint();
        p.setShader(new LinearGradient(-20, -46, 20, 4, 0xFFF0495C, 0xFFB5182E, Shader.TileMode.CLAMP));
        c.drawPath(b, p);
        c.drawPath(b, stroke(DARK, 2));
        c.drawCircle(53, -4, 11, fill(0xFFD9DDE6));
        c.drawCircle(52, -5, 10, fill(0xFFFFFFFF));
        c.drawRoundRect(-49, -9, 47, 15, 12, 12, fill(0xFFD3D8E2));
        c.drawRoundRect(-49, -11, 47, 12, 12, 12, fill(0xFFFFFFFF));
        c.restore();
    }

    /** 绕一圈的小彩灯 */
    private static void lights(Canvas c, RectF card) {
        PathMeasure m = new PathMeasure(edge(card, 5), true);
        float len = m.getLength();
        float[] at = new float[2], dir = new float[2];
        Path wire = new Path();
        for (float d = 0; d <= len; d += 3) {
            m.getPosTan(Math.min(d, len - 0.1f), at, dir);
            float o = 4 * (float) Math.sin(d / len * 2 * Math.PI * Math.round(len / 46));
            if (d == 0) wire.moveTo(at[0] + dir[1] * o, at[1] - dir[0] * o); else wire.lineTo(at[0] + dir[1] * o, at[1] - dir[0] * o);
        }
        wire.close();
        c.drawPath(wire, stroke(0xFF1E5133, 3.5f));
        int n = Math.round(len / 46);
        for (int i = 0; i < n; i++) {
            m.getPosTan(len * (i + 0.5f) / n, at, dir);
            int col = BULB[i % BULB.length];
            Paint g = UI.paint();
            g.setShader(new RadialGradient(at[0], at[1], 25, col & 0xFFFFFF | 0xB0000000, col & 0xFFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(at[0], at[1], 25, g);
            c.save();
            c.translate(at[0], at[1]);
            c.rotate((float) Math.toDegrees(Math.atan2(dir[1], dir[0])));
            c.drawRoundRect(-4, -3, 4, 5, 2, 2, fill(0xFF1E5133));
            c.drawOval(-7, -17, 7, 1, fill(col));
            c.drawOval(-4, -14, 0, -6, fill(0xB3FFFFFF));
            c.restore();
        }
    }
}
