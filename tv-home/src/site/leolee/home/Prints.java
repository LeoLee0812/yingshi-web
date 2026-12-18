package site.leolee.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TimeZone;

/**
 * 桌面上贴哪几张照片、相纸长什么样。五列一列一张：风景主题全是照片，吉伊卡哇和圣诞夹几张贴纸。
 * 抽照片像发牌：今天新传的先放两张，其余的全看过一遍才重来。
 * 相纸是统一的细白边圆角卡片，带一层柔和的影子，做好存成小图，下次直接用。都在后台线程叫。
 */
final class Prints {
    /** 四周留给影子的边、白边、圆角 */
    static final int M = 36, EDGE = 11, R = 22;
    private static final float AREA = 138000, WIDE = 344, TALL = 400;

    static final class Print {
        File file, full; // full 是放大看的大图
        boolean egg;     // 贴纸：放大时演彩蛋
        Bitmap pic;
        int w, h;        // 卡片本身多大，不算影子
        String when;
    }

    private static final Random rnd = new Random();

    private Prints() { }

    /** 这一桌放哪些。next = 换一批；照片被删掉了也会自动换 */
    static List<Print> deal(Context c, int theme, boolean next) {
        SharedPreferences sp = Store.sp(c);
        List<File> got = new ArrayList<>();
        String saved = sp.getString("deal" + theme, "");
        if (!next && !saved.isEmpty()) for (String s : saved.split("\\|")) { File f = new File(s); if (f.exists()) got.add(f); else { got.clear(); break; } }
        if (got.isEmpty()) {
            String[] orders = theme == Theme.SCENE ? new String[] {"PPPPP"} : theme == Theme.XMAS ? new String[] {"PPSPP", "PSPPP", "PPPSP"} : new String[] {"PSPSP", "SPPSP", "PSPPS"};
            String order = orders[rnd.nextInt(orders.length)], kind = theme == Theme.XMAS && rnd.nextBoolean() ? "xmas" : "chiikawa";
            int n = 0;
            for (char k : order.toCharArray()) if (k == 'P') n++;
            List<File> ph = photos(c, n), st = n < order.length() ? draw(c, kind, stickers(c, kind), order.length() - n) : new ArrayList<>();
            for (char k : order.toCharArray()) { List<File> from = k == 'P' || st.isEmpty() ? ph : st; if (!from.isEmpty()) got.add(from.remove(0)); }
            StringBuilder b = new StringBuilder();
            for (File f : got) b.append(b.length() > 0 ? "|" : "").append(f.getPath());
            sp.edit().putString("deal" + theme, b.toString()).apply();
        }
        List<Print> out = new ArrayList<>();
        for (File f : got) {
            Print p = new Print();
            p.file = p.full = f;
            String d = f.getParentFile().getName();
            p.egg = !d.equals("full") && !d.equals("album");
            if (p.egg) { File big = new File(f.getParentFile().getParentFile(), "full-" + d + "/" + f.getName()); if (big.exists()) p.full = big; }
            else p.when = site.leolee.shared.When.of(f.getName(), Lang.korean());
            out.add(p);
        }
        return out;
    }

    /** 全部能上桌面的照片：精裁过的优先，其余用相册里的；长截图做成卡片是根细条，不放 */
    private static List<File> all(Context c) {
        Map<String, File> m = new HashMap<>();
        for (File d : new File[] {Store.dir(c, "album"), Store.dir(c, "stickers/full")}) {
            File[] fs = d.listFiles((x, n) -> n.endsWith(".jpg"));
            boolean own = d.getName().equals("full");
            if (fs != null) for (File f : fs) if (own || f.getName().startsWith("tg-") && !strip(f)) m.put(stem(f), f);
        }
        return new ArrayList<>(m.values());
    }

    private static List<File> stickers(Context c, String kind) {
        File[] fs = Store.dir(c, "stickers/" + kind).listFiles((d, n) -> n.endsWith(".png"));
        List<File> l = new ArrayList<>();
        if (fs != null) Collections.addAll(l, fs);
        return l;
    }

    private static List<File> photos(Context c, int n) {
        List<File> all = all(c), out = new ArrayList<>(), today = new ArrayList<>();
        Collections.shuffle(all, rnd);
        for (File f : all) if (recent(f.getName())) today.add(f);
        long hot = System.currentTimeMillis() - 10 * 60 * 1000;
        Collections.sort(today, (a, b) -> Boolean.compare(b.lastModified() > hot, a.lastModified() > hot)); // 刚收到的排最前
        if (all.size() - today.size() >= n - 2) all.removeAll(today);
        for (File f : today) if (out.size() < 2 && !twin(f, out)) out.add(f);
        all.removeAll(out);
        all.removeIf(f -> twin(f, out));
        out.addAll(draw(c, "photo", all, n - out.size()));
        Collections.shuffle(out, rnd); // 今天的别老在最左边
        return out;
    }

    /** 发牌：没看过的先发，一副发完重新洗 */
    private static List<File> draw(Context c, String kind, List<File> all, int n) {
        SharedPreferences sp = Store.sp(c);
        String seen = sp.getString("seen_" + kind, "");
        List<File> out = new ArrayList<>();
        Collections.shuffle(all, rnd);
        for (File f : all) if (out.size() < n && !seen.contains("," + stem(f) + ",") && !twin(f, out)) out.add(f);
        if (out.size() < n) {
            seen = ",";
            for (File f : all) if (out.size() < n && !out.contains(f) && !twin(f, out)) out.add(f);
            for (File f : all) if (out.size() < n && !out.contains(f)) out.add(f); // 实在不够就不挑了
        }
        StringBuilder s = new StringBuilder(seen.isEmpty() ? "," : seen);
        for (File f : out) s.append(stem(f)).append(',');
        sp.edit().putString("seen_" + kind, s.toString()).apply();
        return out;
    }

    private static String stem(File f) { return f.getName().substring(0, f.getName().lastIndexOf('.')); }

    /** 24 小时内传的算今天的，免得一过零点就全没了 */
    private static boolean recent(String name) { return System.currentTimeMillis() - sent(name) < 24 * 3600 * 1000L; }

    /** 名字里带的发送时间（北京时间），没有就是 0 */
    private static long sent(String name) {
        if (!name.matches("tg-\\d{8}-\\d{6}.*")) return 0;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("GMT+8"));
            return f.parse(name.substring(3, 18)).getTime();
        } catch (java.text.ParseException e) { return 0; }
    }

    /** 一口气连拍连发的（前后 5 分钟）多半长得差不多，一桌只放一张 */
    private static boolean twin(File f, List<File> out) {
        long t = sent(f.getName());
        for (File x : out) if (t != 0 && sent(x.getName()) != 0 && Math.abs(sent(x.getName()) - t) < 5 * 60000L) return true;
        return false;
    }

    private static BitmapFactory.Options size(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inJustDecodeBounds = false;
        return o;
    }

    static boolean strip(File f) {
        BitmapFactory.Options o = size(f);
        return o.outWidth <= 0 || Math.max(o.outWidth, o.outHeight) > 2.4f * Math.min(o.outWidth, o.outHeight);
    }

    // ---------- 相纸 ----------

    static boolean load(Context c, Print p) {
        try {
            if (p.egg) { p.pic = sticker(p.file); }
            else {
                File dir = new File(c.getCacheDir(), "prints"), f = new File(dir, stem(p.file) + "-" + p.file.length() + "-2.webp");
                p.pic = f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
                if (p.pic == null) {
                    p.pic = card(p.file);
                    dir.mkdirs();
                    File part = new File(f.getPath() + ".part");
                    try (OutputStream o = new FileOutputStream(part)) { p.pic.compress(Bitmap.CompressFormat.WEBP, 94, o); }
                    if (!part.renameTo(f)) part.delete();
                }
            }
            p.pic = UI.vram(p.pic);
            p.w = p.pic.getWidth() - 2 * M;
            p.h = p.pic.getHeight() - 2 * M;
            return true;
        } catch (Exception | OutOfMemoryError e) { Log.w(UI.TAG, "这张照片做不成卡片 " + p.file.getName(), e); return false; }
    }

    private static Bitmap card(File src) throws Exception {
        BitmapFactory.Options o = size(src);
        if (o.outWidth <= 0) throw new Exception("图解不开");
        float a = Math.max(0.76f, Math.min(1.32f, (float) o.outWidth / o.outHeight));
        int w = Math.round(Math.min(Math.min(WIDE, TALL * a), (float) Math.sqrt(AREA * a))), h = Math.round(w / a), iw = w - 2 * EDGE, ih = h - 2 * EDGE;
        for (o.inSampleSize = 1; Math.min((float) o.outWidth / iw, (float) o.outHeight / ih) >= o.inSampleSize * 2; ) o.inSampleSize *= 2;
        Bitmap b = BitmapFactory.decodeFile(src.getPath(), o);
        if (b == null) throw new Exception("图解不开");
        Bitmap out = Bitmap.createBitmap(w + 2 * M, h + 2 * M, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = UI.paint();
        RectF r = new RectF(M, M, M + w, M + h);
        p.setColor(0x80000000);
        p.setMaskFilter(new BlurMaskFilter(20, BlurMaskFilter.Blur.NORMAL));
        c.drawRoundRect(r.left + 3, r.top + 12, r.right - 3, r.bottom + 10, R, R, p);
        p.setMaskFilter(null);
        p.setColor(0xFFFDFBF8);
        c.drawRoundRect(r, R, R, p);
        r.inset(EDGE, EDGE);
        p.setShader(fill(b, r, 0.4f));
        p.setColor(0xFFFFFFFF);
        c.drawRoundRect(r, R - EDGE + 2, R - EDGE + 2, p);
        b.recycle();
        return out;
    }

    /** 图铺满 r，多出来的裁掉。top 是竖着裁时上面留多少：人脸多半偏上，所以少裁上面 */
    static BitmapShader fill(Bitmap b, RectF r, float top) {
        BitmapShader s = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        fill(m, b, r, top);
        s.setLocalMatrix(m);
        return s;
    }

    static void fill(Matrix m, Bitmap b, RectF r, float top) {
        float k = Math.max(r.width() / b.getWidth(), r.height() / b.getHeight());
        m.setScale(k, k);
        m.postTranslate(r.left - (b.getWidth() * k - r.width()) / 2, r.top - (b.getHeight() * k - r.height()) * top);
    }

    /** 主题贴纸电脑上已经抠好、带着 30 宽的影子边，缩到差不多大小，留边改成跟相纸一样 */
    private static Bitmap sticker(File f) throws Exception {
        Bitmap b = BitmapFactory.decodeFile(f.getPath());
        if (b == null) throw new Exception("贴纸解不开");
        int pad = 30, vw = b.getWidth() - 2 * pad, vh = b.getHeight() - 2 * pad;
        float k = Math.min(1, Math.min(300f / vw, 300f / vh));
        int w = Math.round(vw * k), h = Math.round(vh * k);
        Bitmap out = Bitmap.createBitmap(w + 2 * M, h + 2 * M, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.translate(M - pad * k, M - pad * k);
        c.scale(k, k);
        c.drawBitmap(b, 0, 0, UI.paint());
        b.recycle();
        return out;
    }

    /** 放大看用的大图，最长边不超过 2000 */
    static Bitmap big(File f) {
        BitmapFactory.Options o = size(f);
        for (o.inSampleSize = 1; Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 2000; ) o.inSampleSize *= 2;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }
}
