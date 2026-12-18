package site.leolee.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 壁纸从哪来：风景 · 照片用必应最近 8 天的图（存在本机，断网也有得换），别的主题用图库里的底图。
 * 每张先加工一次存起来：上下压暗好看清字（直接画进图里，显示时少叠一层），再糊一张小图当磨砂玻璃。
 * 之后每次回桌面只要解一张图。都在后台线程叫。
 */
final class Papers {
    /** 一张壁纸，从清楚到全糊四级。sharp 在显存里占 8MB，离开桌面就扔；soft 三张小图一张比一张糊，最糊的和 glass（做面板玻璃用）一直留着，下次回来先垫底 */
    static final class Paper {
        String id, place;
        Bitmap sharp, glass, tray; // tray 是应用托盘的玻璃，换壁纸时顺手在后台做好
        final Bitmap[] soft = new Bitmap[3];

        /** 大图占的显存马上还掉，不等垃圾回收。keep 是留下最糊的小图和玻璃，下次回来垫底 */
        void drop(boolean keep) {
            for (Bitmap b : new Bitmap[] {sharp, soft[0], soft[1], keep ? null : soft[2], keep ? null : tray}) if (b != null) b.recycle();
            sharp = soft[0] = soft[1] = null;
            if (!keep) soft[2] = tray = null;
        }
    }

    private static final int GW = 192, GH = 108;
    private static final Random rnd = new Random();

    private Papers() { }

    private static File raw(Context c, String id) {
        return id.startsWith("bing-") ? new File(Store.dir(c, "daily"), id.substring(5) + ".jpg") : new File(Store.dir(c, "stickers/theme"), id + ".jpg");
    }

    /** 挑一张：next = 换一张新的，否则接着用上次的。这套主题一张都没有时返回 null */
    static String pick(Context c, int theme, boolean next) {
        List<String> all = new ArrayList<>();
        if (theme == Theme.SCENE) for (String n : names(Store.dir(c, "daily"), "\\d{8}\\.jpg")) all.add("bing-" + n);
        else all.addAll(names(Store.dir(c, "stickers/theme"), "bg" + theme + "(-.+)?\\.jpg"));
        if (all.isEmpty()) return null;
        SharedPreferences sp = Store.sp(c);
        String key = "paper" + theme, now = sp.getString(key, "");
        if (!next && all.contains(now)) return now;
        // 像发牌：都看过一遍才重来
        String seen = sp.getString("seen_" + key, "");
        Collections.shuffle(all, rnd);
        String got = null;
        for (String s : all) if (!seen.contains(s + ",") && !s.equals(now)) { got = s; break; }
        if (got == null) { seen = ""; for (String s : all) if (!s.equals(now) || all.size() == 1) { got = s; break; } }
        sp.edit().putString(key, got).putString("seen_" + key, seen + got + ",").apply();
        return got;
    }

    private static List<String> names(File d, String re) {
        List<String> l = new ArrayList<>();
        String[] fs = d.list();
        if (fs != null) for (String f : fs) if (f.matches(re)) l.add(f.substring(0, f.lastIndexOf('.')));
        return l;
    }

    /** had 是正挂着的那张：同一张就只补清楚的和半糊的，垫底的小图、玻璃都还在 */
    static Paper load(Context c, String id, Paper had) throws Exception {
        File src = raw(c, id), dir = new File(c.getCacheDir(), "papers");
        String stem = id + "-" + src.length() + "-v3";
        File big = new File(dir, stem + ".jpg");
        File[] small = new File[4]; // 三级虚化，第四张是做玻璃用的（没压暗过的底）
        for (int i = 0; i < 4; i++) small[i] = new File(dir, stem + "." + i + ".png");
        dir.mkdirs();
        if (!big.exists() || !small[3].exists()) prepare(src, big, small);
        Paper p = new Paper();
        p.id = id;
        boolean same = had != null && had.id.equals(id) && had.soft[2] != null && had.tray != null;
        for (int i = 0; i < 2; i++) p.soft[i] = UI.vram(BitmapFactory.decodeFile(small[i].getPath()));
        p.sharp = UI.vram(BitmapFactory.decodeFile(big.getPath()));
        if (p.sharp == null || p.soft[1] == null) { big.delete(); small[3].delete(); throw new Exception("壁纸解不开 " + id); }
        if (same) { p.soft[2] = had.soft[2]; p.glass = had.glass; p.tray = had.tray; p.place = had.place; return p; }
        p.soft[2] = UI.vram(BitmapFactory.decodeFile(small[2].getPath()));
        Bitmap frost = BitmapFactory.decodeFile(small[3].getPath());
        p.glass = tone(frost, 1.05f, 0.74f, 30);
        p.tray = Shelf.plate(p.glass);
        // 相册 App 拿这张小图铺满当背景
        File bg = new File(c.getExternalFilesDir(null), "theme-bg.jpg");
        if (!id.equals(Store.sp(c).getString("bg", "")) || !bg.exists()) {
            save(frost, bg, Bitmap.CompressFormat.JPEG, 90);
            Store.sp(c).edit().putString("bg", id).apply();
        } else frost.recycle();
        if (id.startsWith("bing-")) p.place = place(c, id.substring(5));
        return p;
    }

    private static void prepare(File src, File big, File[] small) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inMutable = true;
        Bitmap b = BitmapFactory.decodeFile(src.getPath(), o);
        if (b == null) throw new Exception("壁纸打不开 " + src.getName());
        if (b.getWidth() != UI.W || b.getHeight() != UI.H) {
            // 铺满裁中间
            Bitmap t = Bitmap.createBitmap(UI.W, UI.H, Bitmap.Config.ARGB_8888);
            float k = Math.max((float) UI.W / b.getWidth(), (float) UI.H / b.getHeight());
            int w = Math.round(UI.W / k), h = Math.round(UI.H / k), x = (b.getWidth() - w) / 2, y = (b.getHeight() - h) / 2;
            new Canvas(t).drawBitmap(b, new Rect(x, y, x + w, y + h), new Rect(0, 0, UI.W, UI.H), UI.paint());
            b.recycle();
            b = t;
        }
        Bitmap glass = frost(b);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.DITHER_FLAG);
        int top = Math.round(UI.lerp(0x80, 0xB8, Math.max(0, Math.min(1, (sky(glass) - 90) / 90f)))); // 顶上本来就亮的压得重一点，白字才看得清
        p.setShader(new LinearGradient(0, 0, 0, 300, new int[] {top << 24, top * 5 / 8 << 24, 0}, new float[] {0, 0.5f, 1}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, UI.W, 300, p);
        p.setShader(new LinearGradient(0, 620, 0, UI.H, 0, 0x73000000, Shader.TileMode.CLAMP));
        c.drawRect(0, 620, UI.W, UI.H, p);
        Bitmap s = Bitmap.createScaledBitmap(b, 640, 360, true);
        save(soft(s, 480, 270, 2, 2), small[0], Bitmap.CompressFormat.PNG, 100);
        save(soft(s, 288, 162, 4, 2), small[1], Bitmap.CompressFormat.PNG, 100);
        save(soft(s, GW, GH, 5, 3), small[2], Bitmap.CompressFormat.PNG, 100);
        s.recycle();
        save(b, big, Bitmap.CompressFormat.JPEG, 92);
        save(glass, small[3], Bitmap.CompressFormat.PNG, 100); // 最后存，它在就说明前面都齐了
    }

    /** 最上面一条有多亮，0 到 255 */
    private static int sky(Bitmap s) {
        long n = 0;
        int rows = GH / 7;
        for (int y = 0; y < rows; y++) for (int x = 0; x < GW; x++) { int v = s.getPixel(x, y); n += ((v >> 16 & 255) * 3 + (v >> 8 & 255) * 6 + (v & 255)) / 10; }
        return (int) (n / (rows * GW));
    }

    private static void save(Bitmap b, File to, Bitmap.CompressFormat f, int q) throws Exception {
        File part = new File(to.getPath() + ".part");
        try (OutputStream o = new FileOutputStream(part)) { b.compress(f, q, o); }
        b.recycle();
        if (!part.renameTo(to)) throw new Exception("存不下 " + to.getName());
    }

    /** 缩成 192×108 再糊三遍，拉大铺开就是磨砂玻璃 */
    static Bitmap frost(Bitmap b) {
        Bitmap half = Bitmap.createScaledBitmap(b, GW * 3, GH * 3, true), s = soft(half, GW, GH, 5, 3);
        half.recycle();
        return s;
    }

    /** 缩到 w×h，半径 r 糊 n 遍 */
    private static Bitmap soft(Bitmap b, int w, int h, int r, int n) {
        Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
        int[] px = new int[w * h], t = new int[w * h];
        s.getPixels(px, 0, w, 0, 0, w, h);
        if (s != b) s.recycle();
        for (int i = 0; i < n; i++) { box(px, t, w, h, r); box(t, px, h, w, r); }
        Bitmap out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        out.setHasAlpha(false);
        return out;
    }

    /** 横着糊一遍顺便转置，连做两次就是横竖都糊了 */
    private static void box(int[] in, int[] out, int w, int h, int r) {
        int n = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            int a = 0, g = 0, b = 0, row = y * w;
            for (int i = -r; i <= r; i++) { int v = in[row + Math.max(0, Math.min(w - 1, i))]; a += v >> 16 & 255; g += v >> 8 & 255; b += v & 255; }
            for (int x = 0; x < w; x++) {
                out[x * h + y] = 0xFF000000 | a / n << 16 | g / n << 8 | b / n;
                int v = in[row + Math.min(w - 1, x + r + 1)], u = in[row + Math.max(0, x - r)];
                a += (v >> 16 & 255) - (u >> 16 & 255); g += (v >> 8 & 255) - (u >> 8 & 255); b += (v & 255) - (u & 255);
            }
        }
    }

    /** 调饱和度、明暗，再整体提亮一点 */
    private static Bitmap tone(Bitmap s, float sat, float light, float add) {
        ColorMatrix m = new ColorMatrix(), k = new ColorMatrix(new float[] {light, 0, 0, 0, add, 0, light, 0, 0, add, 0, 0, light, 0, add, 0, 0, 0, 1, 0});
        m.setSaturation(sat);
        m.postConcat(k);
        Bitmap b = Bitmap.createBitmap(s.getWidth(), s.getHeight(), Bitmap.Config.ARGB_8888);
        Paint p = new Paint();
        p.setColorFilter(new ColorMatrixColorFilter(m));
        new Canvas(b).drawBitmap(s, 0, 0, p);
        return b;
    }

    // ---------- 必应最近 8 天 ----------

    private static File index(Context c) { return new File(Store.dir(c, "daily"), "index.json"); }

    /** 照片在哪拍的，例：韦内雷港，拉斯佩齐亚，意大利 */
    private static String place(Context c, String day) {
        try {
            JSONArray a = new JSONArray(Http.read(index(c)));
            for (int i = 0; i < a.length(); i++) if (day.equals(a.getJSONObject(i).optString("date"))) return a.getJSONObject(i).optString("caption").replaceAll("\\s*[(（]©.*", "").trim();
        } catch (Exception ignored) { }
        return null;
    }

    /** 看看有没有新的一天，把没有的下下来，只留最近 8 张。三小时最多问一次。返回有没有新的 */
    static boolean refresh(Context c) {
        SharedPreferences sp = Store.sp(c);
        long now = System.currentTimeMillis(), at = sp.getLong("bingAt", 0);
        if (now - at < 3 * 3600000L && now >= at) return false;
        File dir = Store.dir(c, "daily");
        boolean fresh = false;
        try {
            JSONArray a = new JSONObject(Http.text("https://cn.bing.com/HPImageArchive.aspx?format=js&idx=0&n=8&mkt=zh-CN", null)).getJSONArray("images"), idx = new JSONArray();
            List<String> keep = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String day = o.getString("startdate");
                if (!day.matches("\\d{8}")) continue;
                File f = new File(dir, day + ".jpg");
                if (!f.exists()) { Http.save("https://cn.bing.com" + o.getString("urlbase") + "_1920x1080.jpg", null, f, -1); fresh = true; }
                keep.add(f.getName());
                idx.put(new JSONObject().put("date", day).put("title", o.optString("title")).put("caption", o.optString("copyright")));
            }
            if (keep.isEmpty()) return false;
            // 以前存的地名也留着，直到图被清掉
            try {
                JSONArray old = new JSONArray(Http.read(index(c)));
                for (int i = 0; i < old.length(); i++) if (!keep.contains(old.getJSONObject(i).optString("date") + ".jpg")) idx.put(old.getJSONObject(i));
            } catch (Exception ignored) { }
            Http.write(index(c), idx.toString());
            sp.edit().putLong("bingAt", now).apply();
            String[] fs = dir.list((d, n) -> n.endsWith(".jpg"));
            if (fs != null) {
                Arrays.sort(fs);
                for (int i = 0; i < fs.length - 8; i++) if (!keep.contains(fs[i])) new File(dir, fs[i]).delete();
            }
            prune(c);
        } catch (Exception e) { Log.w(UI.TAG, "必应壁纸这次没更新成：" + e); }
        return fresh;
    }

    /** 加工过的图，原图没了就一起删 */
    private static void prune(Context c) {
        File[] fs = new File(c.getCacheDir(), "papers").listFiles();
        if (fs != null) for (File f : fs) {
            String n = f.getName().replaceFirst("-\\d+(-v\\d)?(\\.\\d)?\\.(jpg|png)$", "");
            if (!raw(c, n).exists() || !f.getName().contains("-v3.")) f.delete();
        }
    }
}
