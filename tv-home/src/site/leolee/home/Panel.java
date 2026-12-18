package site.leolee.home;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;
import android.widget.FrameLayout;

/**
 * 面板的底子：后面压暗，前面一块内容。开合时内容存成图层，只动位置、大小和透明度，不重画，所以顺。
 * 内容在 paint() 里画，坐标就是整个屏幕的坐标。
 */
abstract class Panel extends FrameLayout implements Sheet {
    final Host host;
    private final View body;
    private final float light, rise; // rise：0 是从小变大，大于 0 是从下面升起来这么多
    private View dim; // 后面压不了暗时才用
    boolean closing;

    /** (x, y, w, h) 是内容占的地方，要把影子、光圈都包进去；(px, py) 是放大时的中心 */
    Panel(Context c, Host h0, float light, float x, float y, float w, float h, float px, float py, float rise) {
        super(c);
        host = h0;
        this.light = light;
        this.rise = rise;
        setClipChildren(false);
        body = new View(c) {
            @Override protected void onDraw(Canvas v) { v.translate(-x, -y); paint(v); }
            @Override public boolean hasOverlappingRendering() { return false; }
        };
        LayoutParams lp = new LayoutParams((int) w, (int) h);
        lp.leftMargin = (int) x;
        lp.topMargin = (int) y;
        addView(body, lp);
        body.setPivotX(px - x);
        body.setPivotY(py - y);
        body.setLayerType(LAYER_TYPE_HARDWARE, null);
        if (rise > 0) body.setTranslationY(rise); else { body.setAlpha(0); body.setScaleX(0.9f); body.setScaleY(0.9f); }
    }

    /** 子类都准备好了再叫 */
    void open() {
        if (light < 1 && !host.shade(light, 220)) {
            dim = new View(getContext()) { @Override public boolean hasOverlappingRendering() { return false; } };
            dim.setBackgroundColor(0xFF000000);
            addView(dim, 0, new LayoutParams(UI.W, UI.H));
            dim.setAlpha(0);
            dim.animate().alpha(1 - light).setDuration(220);
        }
        body.animate().alpha(1).scaleX(1).scaleY(1).translationY(0).setDuration(rise > 0 ? 320 : 240).setInterpolator(UI.EASE)
                .withEndAction(() -> { if (!closing) body.setLayerType(LAYER_TYPE_NONE, null); });
    }

    abstract void paint(Canvas c);

    void redraw() { body.invalidate(); }

    /** 关之前要收尾的活 */
    void closed() { }

    @Override public View view() { return this; }
    @Override public void hold() { }
    @Override public void back() { close(); }

    @Override
    public void close() {
        if (closing) return;
        closing = true;
        closed();
        body.setLayerType(LAYER_TYPE_HARDWARE, null);
        if (dim != null) dim.animate().alpha(0).setDuration(170); else if (light < 1) host.shade(1, 170);
        body.animate().setDuration(rise > 0 ? 220 : 160).setInterpolator(UI.EASE).withEndAction(this::gone);
        if (rise > 0) body.animate().translationY(rise); else body.animate().alpha(0).scaleX(0.94f).scaleY(0.94f);
    }

    /** 退场放完了 */
    void gone() { post(() -> host.drop(this)); }
}
