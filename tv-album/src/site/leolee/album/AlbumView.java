package site.leolee.album;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.ExifInterface;
import android.os.Environment;
import android.util.Log;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 一页 10 张拍立得。图在后台线程解码，缓存有上限，投影仪只有 1GB 内存 */
class AlbumView extends View {
    private static final int COLS = 5, SIZE = 10;
    private static final long NEXT = 6000;

    /** album = 电脑同步来的；tg/orig = 投影仪自己从群里收到、电脑还没搬走的 */
    private static final File HOME = new File(Environment.getExternalStorageDirectory(), "Android/data/site.leolee.home/files");
    private static final File[] DIRS = {new File(HOME, "album"), new File(HOME, "tg/orig")};

    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final Set<String> loading = new HashSet<>(), bad = new HashSet<>();
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(36 * 1024 * 1024) {
        @Override
        protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), bg = new Paint();
    private final RectF r = new RectF();
    private final Matrix fit = new Matrix();
    private final Runnable next = new Runnable() { public void run() { show(at + 1); } };
    private List<File> list = new ArrayList<>();
    private Bitmap last; // 下一张还没解好时先留着上一张，轮播不闪黑
    private int at;
    private boolean full, shown;
    private int del; // 大图底下的删除按钮：0 没选中，1 选中了，2 再按一次就真删
    private final Set<String> gone = new HashSet<>(); // 刚删的，文件还没清掉之前先别显示

    AlbumView(Context c) { super(c); setFocusable(true); setLayerType(LAYER_TYPE_HARDWARE, null); }

    // ---------- 主题：背景用桌面现在那套的底图（tv-home 换壁纸时存的小图），虚化压暗；颜色跟主题走 ----------
    private static final File BACK = new File(HOME, "theme-bg.jpg");
    private Bitmap back;
    private long backAt;
    private int accent = 0xFFFF8FAB; // 选中框、页码点、日期的颜色
    private String deco = "";

    /** 跟桌面（tv-home）要现在是哪套主题：1 吉伊卡哇 3 圣诞 4 风景 · 照片，没装就用默认 */
    private void theme() {
        int n = -1;
        try {
            android.os.Bundle b = getContext().getContentResolver().call(android.net.Uri.parse("content://site.leolee.hangul.theme"), "theme", null, null);
            if (b != null) n = b.getInt("n", -1);
        } catch (RuntimeException e) { Log.w("YJAlbum", "问不到主题", e); }
        accent = n == 3 ? 0xFFFF6B6B : n == 1 ? 0xFFFFA7C4 : 0xFFFFC56B;
        deco = n == 3 ? "❄" : n == 1 ? "♡" : "";
        if (BACK.lastModified() != backAt) {
            backAt = BACK.lastModified();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            back = BitmapFactory.decodeFile(BACK.getPath(), o); // 只有 320×180，放大铺满就是虚化
        }
    }

    // ---------- 视频：封面混在照片里，桌面下载时在 clips.json 记了名字和秒数，播放也交给桌面 ----------
    private org.json.JSONObject clips = new org.json.JSONObject();

    private void clips() {
        File f = new File(HOME, "clips.json");
        try { clips = f.exists() ? new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8")) : new org.json.JSONObject(); }
        catch (Exception e) { Log.w("YJAlbum", "视频名单没读到", e); }
    }

    private int clip(int i) { return clips.optInt(stem(list.get(i))); }

    private void badge(Canvas c, int s, float h, float k) {
        float x = r.centerX(), y = r.centerY(), z = h * 0.035f * k;
        p.setColor(0x80000000);
        c.drawCircle(x, y, z, p);
        android.graphics.Path a = new android.graphics.Path();
        a.moveTo(x - z * 0.32f, y - z * 0.5f);
        a.lineTo(x + z * 0.55f, y);
        a.lineTo(x - z * 0.32f, y + z * 0.5f);
        a.close();
        p.setColor(0xFFFFFFFF);
        c.drawPath(a, p);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(h * 0.02f * k);
        p.setShadowLayer(6, 0, 1, 0xCC000000);
        c.drawText(s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60, x, y + z + h * 0.028f * k, p);
        p.clearShadowLayer();
    }

    /** 回到前台：重新看一遍有哪些照片，停在原来那张上 */
    void start() {
        theme();
        scan();
        shown = true;
        if (full) show(at);
        invalidate();
    }

    void stop() { shown = false; removeCallbacks(next); }

    void close() { stop(); pool.shutdownNow(); cache.evictAll(); last = null; }

    private void scan() {
        clips();
        String now = list.isEmpty() ? null : stem(list.get(at));
        TreeMap<String, File> m = new TreeMap<>(Collections.reverseOrder()); // 文件名倒序，新的在前；同名只留一份
        for (File d : DIRS) {
            File[] fs = d.listFiles();
            if (fs == null) continue;
            for (File f : fs)
                if (!bad.contains(key(f)) && !gone.contains(stem(f)) && f.getName().toLowerCase(Locale.US).matches("[^.].*\\.(jpe?g|png|webp|heic)") && !m.containsKey(stem(f))) m.put(stem(f), f);
        }
        list = new ArrayList<>(m.values());
        at = Math.max(0, Math.min(at, list.size() - 1));
        for (int i = 0; i < list.size(); i++) if (stem(list.get(i)).equals(now)) at = i;
    }

    private static boolean ko() { return "ko".equals(Locale.getDefault().getLanguage()); }

    private static String stem(File f) { String n = f.getName(); return n.substring(0, n.lastIndexOf('.')); }

    private static String key(File f) { return f.getPath() + f.lastModified(); }

    boolean key(int k) {
        boolean ok = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (full && del > 0 && delKey(k, ok)) return true;
        if (full && k == KeyEvent.KEYCODE_DPAD_DOWN && !list.isEmpty()) { removeCallbacks(next); del = 1; invalidate(); return true; } // 停住轮播，免得删错
        if (ok && !list.isEmpty() && clip(at) > 0) { removeCallbacks(next); ((AlbumActivity) getContext()).play(stem(list.get(at))); return true; }
        if (full && (ok || k == KeyEvent.KEYCODE_BACK)) { zoom(false); return true; }
        boolean arrow = k >= KeyEvent.KEYCODE_DPAD_UP && k <= KeyEvent.KEYCODE_DPAD_RIGHT;
        if (list.isEmpty()) return ok || arrow;
        if (ok) { zoom(true); return true; }
        if (!arrow) return false;
        int step = k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : k == KeyEvent.KEYCODE_DPAD_UP ? -COLS : COLS;
        if (full) { if (Math.abs(step) == 1) show(at + step); return true; }
        if (at + step >= 0) at = Math.min(at + step, list.size() - 1);
        invalidate();
        return true;
    }

    private boolean delKey(int k, boolean ok) {
        if (ok && del == 1) del = 2;
        else if (ok) remove();
        else if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_DPAD_UP) { del = 0; show(at); }
        else if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) { del = 1; show(at + (k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1)); }
        else return k == KeyEvent.KEYCODE_DPAD_DOWN;
        invalidate();
        return true;
    }

    /** 交给桌面去删本机和云端的，这边先不显示。删完停在下一张，按钮还选着，接着删也要再按两次 */
    private void remove() {
        File f = list.get(at);
        if (!((AlbumActivity) getContext()).delete(stem(f))) { del = 1; return; }
        gone.add(stem(f));
        last = null;
        list.remove(at);
        if (at >= list.size()) at = 0;
        del = 1;
        if (list.isEmpty()) { full = false; del = 0; }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_UP || list.isEmpty()) return true;
        if (full) { zoom(false); return true; }
        int page = at / SIZE * SIZE;
        for (int i = page; i < Math.min(list.size(), page + SIZE); i++) {
            place(i);
            if (r.contains(e.getX(), e.getY())) { at = i; zoom(true); break; }
        }
        return true;
    }

    private void zoom(boolean on) {
        full = on;
        del = 0;
        last = null;
        removeCallbacks(next);
        if (on) show(at); else invalidate();
    }

    private void show(int n) {
        removeCallbacks(next);
        if (n >= list.size()) scan(); // 放完一圈，顺便看看有没有新照片
        if (list.isEmpty()) { full = false; invalidate(); return; }
        at = (n % list.size() + list.size()) % list.size();
        if (shown && del == 0) postDelayed(next, NEXT);
        invalidate();
    }

    /** 第 i 张相框的位置 */
    private void place(int i) {
        float w = getWidth(), h = getHeight(), fw = w * 0.164f, fh = h * 0.35f, gx = w * 0.016f;
        int c = i % SIZE % COLS, row = i % SIZE / COLS;
        float x = (w - COLS * fw - (COLS - 1) * gx) / 2 + c * (fw + gx), y = h * 0.145f + row * (fh + h * 0.04f);
        r.set(x, y, x + fw, y + fh);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        bg.setShader(new LinearGradient(0, 0, w * 0.4f, h, 0xFF5B3A28, 0xFF2C1A12, Shader.TileMode.CLAMP));
        cache.evictAll();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (full && !list.isEmpty()) { drawFull(c, w, h); return; }
        if (back != null) {
            r.set(0, 0, w, h);
            p.setColor(0xFFFFFFFF);
            c.drawBitmap(back, null, r, p);
            c.drawColor(0x8C140C0A); // 压暗，拍立得和字才看得清
        } else c.drawRect(0, 0, w, h, bg);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(0xFFFFF3E4);
        p.setTextSize(h * 0.046f);
        String title = getResources().getString(R.string.app_name);
        c.drawText(deco.isEmpty() ? title : deco + "  " + title + "  " + deco, w / 2, h * 0.085f, p);
        if (list.isEmpty()) { p.setTextSize(h * 0.034f); c.drawText(getResources().getString(R.string.empty), w / 2, h / 2, p); return; }
        int page = at / SIZE * SIZE, end = Math.min(list.size(), page + SIZE);
        for (int i = page; i < end; i++) if (i != at) card(c, i, h);
        card(c, at, h); // 选中的最后画，压在旁边的上面
        int pages = (list.size() + SIZE - 1) / SIZE;
        for (int i = 0; i < pages; i++) {
            p.setColor(i == page / SIZE ? accent : 0x59FFF3E4);
            c.drawCircle(w / 2 + (i - (pages - 1) / 2f) * h * 0.026f, h * 0.955f, h * 0.006f, p);
        }
    }

    private void card(Canvas c, int i, float h) {
        place(i);
        c.save();
        if (i == at) c.scale(1.1f, 1.1f, r.centerX(), r.centerY());
        else c.rotate(i * 7 % 5 - 2, r.centerX(), r.centerY());
        float round = h * 0.006f;
        if (i == at) {
            float e = h * 0.007f;
            p.setColor(accent);
            c.drawRoundRect(r.left - e, r.top - e, r.right + e, r.bottom + e, round + e, round + e, p);
        } else {
            p.setColor(0x40000000);
            c.drawRoundRect(r.left, r.top + h * 0.008f, r.right, r.bottom + h * 0.008f, round, round, p);
        }
        p.setColor(0xFFFFFCF6);
        c.drawRoundRect(r, round, round, p);
        // 底下白边写哪天几点发的（周几）；早期没时间的照片就空着
        String when = site.leolee.shared.When.of(stem(list.get(i)), ko());
        if (when != null) {
            p.setTypeface(Typeface.DEFAULT);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(h * 0.02f);
            p.setColor(0xFF8A7466);
            c.drawText(when, r.centerX(), r.bottom - h * 0.017f, p);
        }
        r.set(r.left + h * 0.012f, r.top + h * 0.012f, r.right - h * 0.012f, r.bottom - h * 0.05f);
        Bitmap b = get(list.get(i), (int) r.width(), (int) r.height(), false);
        if (b == null) { p.setColor(0xFFE9DFD2); c.drawRect(r, p); }
        else {
            // 铺满相框，竖图多留上半截，免得切到脸
            float s = Math.max(r.width() / b.getWidth(), r.height() / b.getHeight());
            // 用着色器画，斜着放的照片边缘才没有锯齿
            fit.setScale(s, s);
            fit.postTranslate(r.centerX() - b.getWidth() * s / 2, r.top - (b.getHeight() * s - r.height()) * 0.3f);
            BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            sh.setLocalMatrix(fit);
            p.setColor(0xFFFFFFFF);
            p.setShader(sh);
            c.drawRect(r, p);
            p.setShader(null);
        }
        if (clip(i) > 0) badge(c, clip(i), h, 1);
        c.restore();
    }

    private Bitmap blur; // 大图背后铺的虚化版：同一张照片缩到 48 宽再放大
    private Bitmap blurOf;

    private void drawFull(Canvas c, float w, float h) {
        c.drawColor(0xFF120B08);
        Bitmap b = get(list.get(at), (int) (w - h * 0.12f), (int) (h * 0.86f), true);
        if (b != null) last = b; else b = last;
        if (b != null) {
            if (blurOf != b) { blurOf = b; blur = Bitmap.createScaledBitmap(b, 48, Math.max(1, 48 * b.getHeight() / b.getWidth()), true); }
            // 背景：同一张照片虚化铺满，压暗一点
            float z = Math.max(w / blur.getWidth(), h / blur.getHeight());
            r.set(w / 2 - blur.getWidth() * z / 2, h / 2 - blur.getHeight() * z / 2, w / 2 + blur.getWidth() * z / 2, h / 2 + blur.getHeight() * z / 2);
            p.setColor(0xFFFFFFFF);
            c.drawBitmap(blur, null, r, p);
            c.drawColor(0x8C0E0806);
            // 照片：留出边，圆角加一圈柔和的影子，像放在桌上
            float s = Math.min((w - h * 0.12f) / b.getWidth(), h * 0.86f / b.getHeight()), bw = b.getWidth() * s, bh = b.getHeight() * s;
            r.set((w - bw) / 2, (h - bh) / 2 - h * 0.015f, (w + bw) / 2, (h + bh) / 2 - h * 0.015f);
            float round = h * 0.014f;
            for (int i = 6; i > 0; i--) {
                float g = h * 0.006f * i;
                p.setColor(0x10000000);
                c.drawRoundRect(r.left - g, r.top - g + h * 0.008f, r.right + g, r.bottom + g + h * 0.008f, round + g, round + g, p);
            }
            BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            fit.setScale(bw / b.getWidth(), bh / b.getHeight());
            fit.postTranslate(r.left, r.top);
            sh.setLocalMatrix(fit);
            p.setColor(0xFFFFFFFF);
            p.setShader(sh);
            c.drawRoundRect(r, round, round, p);
            p.setShader(null);
            if (clip(at) > 0) badge(c, clip(at), h, 1.8f);
        }
        String when = site.leolee.shared.When.of(stem(list.get(at)), ko());
        if (when != null) { // 左上角一个半透明小胶囊
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextAlign(Paint.Align.LEFT);
            p.setTextSize(h * 0.026f);
            float tw = p.measureText(when), x = h * 0.04f, top = h * 0.035f, ph = h * 0.056f;
            p.setColor(0x66000000);
            c.drawRoundRect(x, top, x + tw + h * 0.05f, top + ph, ph / 2, ph / 2, p);
            p.setColor(accent);
            c.drawCircle(x + h * 0.024f, top + ph / 2, h * 0.006f, p);
            p.setColor(0xF2FFFFFF);
            c.drawText(when, x + h * 0.038f, top + ph / 2 + h * 0.009f, p);
        }
        String s = getResources().getString(del == 2 ? R.string.sure : R.string.delete);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(h * 0.034f);
        if (del == 0) s = "▼ " + s;
        float half = p.measureText(s) / 2 + h * 0.032f, y = h * 0.93f, t = h * (del > 0 ? 0.038f : 0.032f);
        p.setColor(del == 2 ? 0xFFE5484D : del == 1 ? 0xFFFFFFFF : 0x73000000);
        c.drawRoundRect(w / 2 - half, y - t, w / 2 + half, y + t, t, t, p);
        p.setColor(del == 1 ? 0xFF33261F : del == 2 ? 0xFFFFFFFF : 0xCCFFFFFF);
        c.drawText(s, w / 2, y + h * 0.012f, p);
        if (list.size() > 1) get(list.get((at + 1) % list.size()), (int) (w - h * 0.04f), (int) (h * 0.96f), true); // 先备好下一张
    }

    /** 缓存里有就给，没有就排队去解，解好了重画 */
    private Bitmap get(File f, int w, int h, boolean fit) {
        String k = key(f) + fit;
        Bitmap b = cache.get(k);
        if (b != null || pool.isShutdown() || !loading.add(k)) return b;
        pool.execute(() -> {
            Bitmap got = null;
            try { got = load(f, w, h, fit); } catch (Exception | OutOfMemoryError e) { Log.w("YJAlbum", "这张打不开 " + f.getName() + " " + e); }
            Bitmap done = got;
            post(() -> {
                loading.remove(k);
                if (done != null) cache.put(k, done);
                else { // 解不开，或者刚被电脑搬走
                    if (f.exists()) bad.add(key(f));
                    scan();
                    if (list.isEmpty()) full = false;
                }
                invalidate();
            });
        });
        return null;
    }

    static Bitmap load(File f, int w, int h, boolean fit) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0) return null;
        int turn = 0;
        try { turn = new ExifInterface(f.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1); } catch (Exception ignored) { }
        turn = turn == 3 ? 180 : turn == 6 ? 90 : turn == 8 ? 270 : 0;
        float iw = turn % 180 == 0 ? o.outWidth : o.outHeight, ih = turn % 180 == 0 ? o.outHeight : o.outWidth;
        float s = Math.min(1, fit ? Math.min(w / iw, h / ih) : Math.max(w / iw, h / ih));
        o.inJustDecodeBounds = false;
        for (o.inSampleSize = 1; s * o.inSampleSize * 2 <= 1; ) o.inSampleSize *= 2;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
        if (b == null) return null;
        Matrix m = new Matrix();
        m.postRotate(turn);
        float t = Math.min(1, s * o.inSampleSize);
        m.postScale(t, t);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }
}
