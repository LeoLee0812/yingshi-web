package site.leolee.clean;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;

/** 照片相框，五种轮着用，样子和尺寸照电脑上 sync.py 的 polaroid()：经典拍立得、和纸胶带、粉色相框、胶片、邮票 */
class Frame {
    private static final int M = 30, PINK = 0xFFF46E8C, CREAM = 0xFFFFFCF6;

    static Bitmap make(Bitmap src, int style) {
        float s = 330f / Math.max(src.getWidth(), src.getHeight());
        int w = Math.round(src.getWidth() * s), h = Math.round(src.getHeight() * s);
        Matrix fit = new Matrix();
        fit.postScale((float) w / src.getWidth(), (float) h / src.getHeight());
        Bitmap im = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), fit, true);
        int[][] size = {{34, 78}, {34, 96}, {44, 44}, {20, 68}, {44, 44}};
        int W = w + size[style][0], H = h + size[style][1];
        Bitmap fr = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(fr);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        if (style == 2) {
            p.setColor(0xFFFFBED0);
            c.drawRoundRect(new RectF(0, 0, W, H), 26, 26, p);
            int l = c.save();
            Path r = new Path();
            r.addRoundRect(new RectF(22, 22, 22 + w, 22 + h), 14, 14, Path.Direction.CW);
            c.clipPath(r);
            c.drawBitmap(im, 22, 22, p);
            c.restoreToCount(l);
            heart(c, w + 2, h + 2, 38, 0xFFFFFFFF);
            heart(c, 4, 4, 26, 0xFFFFFFFF);
        } else if (style == 3) {
            c.drawColor(0xFF1C1818);
            c.drawBitmap(im, 10, 34, p);
            p.setColor(0xFFFAF0DE);
            for (int x = 12; x < W - 18; x += 27) for (int y : new int[]{9, H - 25}) c.drawRoundRect(new RectF(x, y, x + 14, y + 16), 4, 4, p);
        } else if (style == 4) {
            c.drawColor(CREAM);
            c.drawBitmap(im, 22, 22, p);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR)); // 一圈齿边
            int nx = Math.round(W / 22f), ny = Math.round(H / 22f);
            for (int i = 0; i <= nx; i++) for (int y : new int[]{0, H}) c.drawCircle(i * (float) W / nx, y, 7, p);
            for (int i = 0; i <= ny; i++) for (int x : new int[]{0, W}) c.drawCircle(x, i * (float) H / ny, 7, p);
            p.setXfermode(null);
            heart(c, W - 64, H - 64, 34, PINK);
        } else {
            int top = style == 1 ? 18 : 0;
            p.setColor(CREAM);
            c.drawRect(0, top, W, H, p);
            c.drawBitmap(im, 17, top + 17, p);
            if (style == 0) heart(c, W / 2 - 18, h + 29, 36, PINK);
            else {
                heart(c, W - 52, top + h + 30, 34, PINK);
                int l = c.save();
                c.rotate(4, W / 2f, 21);
                RectF t = new RectF(W / 2f - 64, 4, W / 2f + 64, 38);
                c.clipRect(t);
                // 直接换掉底下的颜色，免得胶带搭在外面的半截透出黑边
                p.setColor(0xD7FFCE78);
                c.drawRect(t, p);
                p.setColor(0x78FFFFFF);
                p.setStrokeWidth(6);
                for (float x = t.left - 34; x < t.right; x += 18) c.drawLine(x, t.bottom, x + 34, t.top, p);
                c.restoreToCount(l);
            }
        }
        return shadow(fr);
    }

    /** 四周留 30 并带上投影，Stickers 只管转角度和摆放 */
    private static Bitmap shadow(Bitmap fr) {
        Bitmap out = Bitmap.createBitmap(fr.getWidth() + 2 * M, fr.getHeight() + 2 * M, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setMaskFilter(new android.graphics.BlurMaskFilter(22, android.graphics.BlurMaskFilter.Blur.NORMAL));
        int[] off = new int[2];
        Bitmap a = fr.extractAlpha(p, off);
        Paint k = new Paint();
        k.setColor(0x80000000);
        c.drawBitmap(a, M + off[0], M + 7 + off[1], k);
        c.drawBitmap(fr, M, M, null);
        return out;
    }

    /** 左上角 (x, y)，边长 d。形状跟电脑上画的一样：两个圆加一个三角 */
    private static void heart(Canvas c, float x, float y, float d, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        int l = c.save();
        c.translate(x, y);
        c.scale(d / 160, d / 160);
        c.drawOval(new RectF(20, 21, 80, 81), p);
        c.drawOval(new RectF(80, 21, 140, 81), p);
        Path t = new Path();
        t.moveTo(24, 66);
        t.lineTo(136, 66);
        t.lineTo(80, 135);
        t.close();
        c.drawPath(t, p);
        c.drawRect(66, 52, 94, 80, p);
        c.restoreToCount(l);
    }
}
