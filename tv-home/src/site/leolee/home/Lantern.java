package site.leolee.home;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;

/** 元旦主题的像素红灯笼：一格一格算出来，中间亮、两边暗，带竹骨、金口和流苏。挂点在图的顶边正中 */
final class Lantern {
    static final int W = 23, H = 31; // 多少格

    private Lantern() { }

    /** u 是一格多大；word 写在肚子上，可以不写 */
    static Bitmap make(int u, String word) {
        Bitmap b = Bitmap.createBitmap(W * u, H * u, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        int gold = 0xFFF6C65C, m = W / 2;
        Sleigh.blocks(c, u, m, 0, 1, 3, gold);
        for (int j = 0; j < 17; j++) {
            double w = 11 * Math.sqrt(Math.max(0, 1 - Math.pow((j - 8) / 9.3, 2)));
            for (int i = -11; i <= 11; i++) {
                double n = Math.abs(i) / Math.max(w, 1);
                if (n > 1) continue;
                boolean rib = Math.abs(n - 0.4) < 0.05 || Math.abs(n - 0.76) < 0.05;
                Sleigh.blocks(c, u, m + i, j + 3, 1, 1, rib ? 0xFFAA1822 : n < 0.3 ? 0xFFF8553A : n < 0.72 ? 0xFFE23A2E : 0xFFB41C28);
            }
        }
        Sleigh.blocks(c, u, m - 5, 2, 11, 2, gold, m - 5, 19, 11, 2, gold, m - 2, 21, 5, 1, gold);
        for (int i = -2; i <= 2; i += 2) Sleigh.blocks(c, u, m + i, 22, 1, i == 0 ? 9 : 7, 0xFFD8302F, m + i, 23, 1, 1, gold);
        if (word != null) {
            android.text.TextPaint t = UI.text(9.5f * u, 0xFFFFE08A, true);
            t.setTextAlign(Paint.Align.CENTER);
            t.setShadowLayer(u, 0, u * 0.4f, 0x99701010);
            c.drawText(word, (m + 0.5f) * u, 14.8f * u, t);
        }
        return b;
    }
}
