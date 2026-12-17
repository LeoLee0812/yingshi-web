package site.leolee.hangul;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.function.IntConsumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** 选主题：一排封面，左右挑，确认换上，返回取消。封面和名字由 tv-stickers/sync.py 放在图库的 theme/ 里 */
class ThemePicker {
    private static final File DIR = new File(android.os.Environment.getExternalStorageDirectory(), "Android/data/site.leolee.clean/files/stickers/theme");
    private final AccessibilityService ctx;
    private final IntConsumer done;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable idle = this::hide;
    private int[] ids;
    private Bitmap[] pics;
    private JSONArray names;
    private Row view;
    private int at;

    ThemePicker(AccessibilityService c, IntConsumer done) { ctx = c; this.done = done; }

    boolean on() { return view != null; }

    void show() {
        if (view != null) return;
        ids = Theme.christmas() ? new int[] {Theme.XMAS, Theme.CHII, Theme.SCENE} : new int[] {Theme.SCENE, Theme.CHII};
        pics = new Bitmap[ids.length];
        names = null;
        at = 0;
        for (int i = 0; i < ids.length; i++) if (ids[i] == Theme.now(ctx)) at = i;
        Row v = new Row();
        if (!Overlay.add(ctx, v)) return;
        view = v;
        v.setAlpha(0);
        v.animate().alpha(1).setDuration(180);
        rest();
        Bitmap[] into = pics;
        new Thread(() -> {
            try {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                try (InputStream in = new FileInputStream(new File(DIR, "names.json"))) { for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); }
                names = new JSONObject(o.toString("UTF-8")).getJSONArray(Lang.korean() ? "ko" : "zh");
            } catch (Exception e) { Log.w("HangulGuard", "主题名字没读到", e); }
            BitmapFactory.Options op = new BitmapFactory.Options();
            op.inPreferredConfig = Bitmap.Config.RGB_565;
            for (int i = 0; i < into.length; i++) {
                into[i] = BitmapFactory.decodeFile(new File(DIR, "p" + (ids[i] < 0 ? 4 : ids[i]) + ".jpg").getPath(), op);
                v.postInvalidate();
            }
        }, "themes").start();
    }

    void hide() {
        ui.removeCallbacks(idle);
        Overlay.remove(ctx, view);
        view = null;
        pics = null;
    }

    private void rest() { ui.removeCallbacks(idle); ui.postDelayed(idle, 60000); }

    /** 开着的时候方向键、确认、返回都归它 */
    boolean key(int k) {
        rest();
        if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) {
            at = (at + (k == KeyEvent.KEYCODE_DPAD_LEFT ? ids.length - 1 : 1)) % ids.length;
            view.invalidate();
        } else if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            int n = ids[at];
            hide();
            done.accept(n);
        } else if (k == KeyEvent.KEYCODE_BACK) hide();
        else return k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN;
        return true;
    }

    private class Row extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF r = new RectF();
        private final Matrix m = new Matrix();
        private final Path heart = new Path();

        Row() { super(ctx); }

        @Override
        protected void onDraw(Canvas c) {
            c.drawColor(0xD9140C12);
            float k = getWidth() / 1920f;
            c.scale(k, k);
            int n = ids.length, inUse = Theme.now(ctx);
            float gap = 34, w = Math.min(330, (1920 - 150 - gap * (n - 1)) / n), h = w * 9 / 16, left = 960 - (n * w + (n - 1) * gap) / 2;
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.CENTER);
            for (int j = 0; j <= n; j++) { // 选中的最后画，压在两边上面
                int i = j < n ? j : at;
                if (j < n && j == at) continue;
                boolean me = i == at;
                float z = me ? 1.22f : 1, x = left + i * (w + gap) + w / 2, y = 500, rw = w * z / 2, rh = h * z / 2;
                r.set(x - rw, y - rh, x + rw, y + rh);
                if (me) {
                    p.setColor(0xFFFFFFFF);
                    c.drawRoundRect(r.left - 8, r.top - 8, r.right + 8, r.bottom + 8, 32, 32, p);
                }
                Bitmap b = pics == null ? null : pics[i];
                p.setColor(0xFF3A2C36);
                if (b != null) {
                    BitmapShader s = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    m.setRectToRect(new RectF(0, 0, b.getWidth(), b.getHeight()), r, Matrix.ScaleToFit.FILL);
                    s.setLocalMatrix(m);
                    p.setShader(s);
                    p.setColor(me ? 0xFFFFFFFF : 0xB3FFFFFF);
                }
                c.drawRoundRect(r, 26, 26, p);
                p.setShader(null);
                String t = names == null ? "" : names.optString(ids[i] < 0 ? 4 : ids[i]);
                p.setColor(me ? 0xFFFFFFFF : 0xB3FFFFFF);
                p.setTextSize(me ? 40 : 32);
                float ty = y + h * 0.61f + 62;
                c.drawText(t, x, ty, p);
                if (ids[i] == inUse) { // 正在用的这套下面有颗心
                    float s = 13, hy = ty + 40;
                    heart.rewind();
                    heart.moveTo(x, hy + s);
                    heart.cubicTo(x - s * 1.7f, hy - s * 0.1f, x - s * 0.9f, hy - s * 1.3f, x, hy - s * 0.4f);
                    heart.cubicTo(x + s * 0.9f, hy - s * 1.3f, x + s * 1.7f, hy - s * 0.1f, x, hy + s);
                    p.setColor(0xFFFF7FA1);
                    c.drawPath(heart, p);
                }
            }
        }
    }
}
