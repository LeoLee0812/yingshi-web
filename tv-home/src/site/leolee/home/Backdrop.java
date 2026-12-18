package site.leolee.home;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

/**
 * 最底下一层：壁纸。动起来像镜头拉焦：换图是失焦、换成新的、再对上焦；往下翻应用时一路虚下去、暗下去；
 * 刚回桌面时先垫着糊的，清楚的解好了再对上。
 * 每一帧只铺一张图（从清楚到全糊四级里挑一级，暗多少让显卡顺手乘上）：这台机器的显卡只有一个核，
 * 又因为开着梯形校正，系统合成还要再铺一遍，整屏叠两层就跟不上 60 帧。
 */
final class Backdrop extends View {
    private static final float DARK = 0.46f; // 全磨砂时暗到几成
    private final RectF full = new RectF(0, 0, UI.W, UI.H);
    private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
    private Papers.Paper now, old;
    private float pull = 1, frost; // pull：换图走到哪了，前半段是旧图失焦，后半段是新图对焦
    private ValueAnimator anim;

    Backdrop(Context c) { super(c); }

    Papers.Paper paper() { return now; }

    void show(Papers.Paper next) {
        if (anim != null) anim.cancel();
        if (old != null) old.drop(false);
        old = now;
        now = next;
        if (old != null && (old.id.equals(next.id) || old.sharp == null)) { // 同一张，或者刚回来：直接对焦。垫底的小图和玻璃新旧共用，别一起扔了
            old.drop(old.soft[2] == next.soft[2]);
            old = null;
        }
        pull = old == null ? 0.62f : 0;
        anim = ValueAnimator.ofFloat(pull, 1);
        anim.setDuration(old == null ? 360 : 900);
        anim.setInterpolator(new AccelerateDecelerateInterpolator());
        anim.addUpdateListener(a -> {
            pull = (float) a.getAnimatedValue();
            if (pull > 0.62f && old != null) { old.drop(false); old = null; }
            invalidate();
        });
        anim.start();
        invalidate();
    }

    /** 0 清楚，1 全磨砂 */
    void frost(float f) {
        if (f == frost) return;
        frost = f;
        int v = Math.round(255 * UI.lerp(1, DARK, f));
        p.setColorFilter(f == 0 ? null : new LightingColorFilter(v << 16 | v << 8 | v, 0));
        invalidate();
    }

    /** 离开桌面：清楚的图扔掉，最糊的小图留着 */
    void release() {
        if (anim != null) anim.cancel();
        if (old != null) old.drop(false);
        old = null;
        pull = 1;
        if (now != null) now.drop(true);
        invalidate();
    }

    boolean empty() { return now == null || now.sharp == null; }

    /** 糊到 t 该用哪一级 */
    private static Bitmap level(Papers.Paper w, float t) {
        Bitmap b = t < 0.06f ? w.sharp : t < 0.34f ? w.soft[0] : t < 0.66f ? w.soft[1] : w.soft[2];
        return b != null ? b : w.soft[2];
    }

    @Override
    protected void onDraw(Canvas c) {
        if (now == null) { c.drawColor(0xFF10131A); return; }
        p.setAlpha(255);
        if (old != null) {
            c.drawBitmap(level(old, Math.max(frost, pull / 0.38f)), null, full, p);
            if (pull <= 0.38f) return;
            p.setAlpha(Math.round(255 * Math.min(1, (pull - 0.38f) / 0.24f))); // 中间这一小段，两张都是糊的，淡过去
            c.drawBitmap(now.soft[2], null, full, p);
        } else c.drawBitmap(level(now, Math.max(frost, (1 - pull) / 0.38f)), null, full, p);
    }

    @Override public boolean hasOverlappingRendering() { return false; }
}
