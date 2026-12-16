package site.leolee.clean;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 给桌面换带贴图的壁纸：底图每天一张，上面贴图库里随机的 4 张照片 + 2 张吉伊卡哇，半小时换一轮，位置角度也随机。
 * 图库在 App 自己的外部目录 stickers/，由电脑上的 tv-stickers/sync.py 做好贴纸推过来。
 * 换壁纸走 Aerial 自带的手机设置接口（只有桌面在前台时才开着）。
 */
class Stickers {
    private static final int W = 1920, H = 1080, MARGIN = 30;
    private static final long ROUND = 30 * 60 * 1000;
    /** 别挡住：时钟、控制中心、图标栏 */
    private static final RectF[] KEEP_OUT = {new RectF(0, 0, 800, 130), new RectF(1520, 0, W, 125), new RectF(0, 715, W, H)};
    private final Context ctx;
    private final File dir;
    private final SharedPreferences sp;
    private final Random rnd = new Random();
    private String base;

    Stickers(Context c) {
        ctx = c;
        dir = new File(c.getExternalFilesDir(null), "stickers");
        sp = c.getSharedPreferences("stickers", Context.MODE_PRIVATE);
    }

    void run(boolean now) throws Exception {
        String today = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        // 电脑同步了新图库但当时桌面没开着：记下来，回桌面再换
        if (now) sp.edit().putBoolean("pending", true).apply();
        boolean force = sp.getBoolean("pending", false);
        long now0 = System.currentTimeMillis(), at = sp.getLong("at", 0);
        // 留一分钟余量，免得定时检查刚好差几秒又等下一轮；时钟往回拨了也当作到点
        boolean wall = force || !today.equals(sp.getString("day", "")) || now0 - at > ROUND - 60000 || now0 < at;
        int cover = cover();
        boolean tile = cover != sp.getInt("tile", -1);
        if (!wall && !tile) return;
        base = "http://127.0.0.1:8790/" + new JSONObject(text(new FileInputStream(new File(dir, "config.json")))).getString("token") + "/";
        JSONObject st = null;
        for (int i = 0; st == null; i++) {
            try { st = new JSONObject(get(base + "api/state", null, null)); }
            catch (java.net.ConnectException e) { if (i >= 3) return; Thread.sleep(2000); } // 不在桌面
        }
        if (tile) {
            try { tile(cover); sp.edit().putInt("tile", cover).apply(); } catch (Exception e) { Log.w("YJSticker", "影视封面没换成", e); }
        }
        if (!wall) return;
        // 吉伊卡哇插在照片中间，从左到右：照 吉 照 照 吉 照，或者 吉 照 照 吉 照 照
        List<File> ph = pick("photo", 4), ch = pick("chiikawa", 2), picks = new ArrayList<>();
        String order = rnd.nextBoolean() ? "PCPPCP" : rnd.nextBoolean() ? "CPPCPP" : "PPCPPC";
        for (char k : order.toCharArray()) { List<File> from = k == 'P' ? ph : ch; if (!from.isEmpty()) picks.add(from.remove(0)); }
        if (picks.isEmpty()) return;
        String old = sp.getString("id", "");
        // 在「个性化」里另选了别的壁纸：不跟人抢
        if (!force && !old.isEmpty() && !old.equals(st.optString("selected"))) return;

        Bitmap bg = daily();
        JSONArray spots = new JSONArray();
        byte[] jpg = compose(bg, picks, spots);
        List<String> had = photos(st);
        JSONObject next = new JSONObject(get(base + "api/upload", "multipart/form-data; boundary=lvlvlv", form(jpg)));
        for (String id : photos(next)) if (!had.contains(id)) {
            if (!id.equals(next.optString("selected"))) post("api/wallpaper", id);
            sp.edit().putString("id", id).putString("day", today).putLong("at", now0).putBoolean("pending", false).apply();
            spots(id, spots);
            if (had.contains(old)) post("api/delete", old);
            Log.i("YJSticker", today + " 换好了 " + picks);
            return;
        }
        throw new Exception("上传后没看到新壁纸");
    }

    /** 照片贴在哪、大图是哪张，写给按键守护：桌面上按「上」能选中照片放大看 */
    private void spots(String id, JSONArray items) {
        try {
            File f = new File(dir.getParentFile(), "spots.json"), part = new File(f.getPath() + ".part");
            try (OutputStream o = new java.io.FileOutputStream(part)) { o.write(new JSONObject().put("id", id).put("items", items).toString().getBytes("UTF-8")); }
            if (!part.renameTo(f)) throw new Exception("改名失败");
        } catch (Exception e) { Log.w("YJSticker", "照片位置没记下来，这一轮桌面上选不了照片", e); }
    }

    /** 贴纸对应的大图；没有就只好放大贴纸本身 */
    private File full(File f) {
        String stem = f.getName().substring(0, f.getName().lastIndexOf('.'));
        File d = f.getParentFile().getParentFile();
        File[] fs = (d.getName().equals("cloud") ? new File(d.getParentFile(), "album") : new File(d, f.getParentFile().getName().equals("photo") ? "full" : "full-chiikawa")).listFiles((x, n) -> n.startsWith(stem + ".") && !n.endsWith(".part"));
        return fs != null && fs.length > 0 ? fs[0] : f;
    }

    private static long day() {
        long ms = System.currentTimeMillis();
        return (ms + java.util.TimeZone.getDefault().getOffset(ms)) / 86400000L;
    }

    /** 影视里手动选了主题：当天有效，跟网页里一样 */
    static void theme(Context c, int n) {
        c.getSharedPreferences("stickers", Context.MODE_PRIVATE).edit().putString("pick", day() + ":" + n).apply();
    }

    /** 桌面上影视该用哪张封面：当天手动选过就用选的，否则圣诞季用圣诞、平时三套每天轮，算法和网页一致 */
    private int cover() {
        String[] p = sp.getString("pick", "").split(":");
        if (p.length == 2 && p[0].equals(String.valueOf(day()))) return Integer.parseInt(p[1]);
        return christmas() ? 3 : (int) (day() % 3);
    }

    private void tile(int which) throws Exception {
        File f = new File(new File(dir, "tile"), which + ".png");
        if (!f.exists()) return;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write("--lvlvlv\r\nContent-Disposition: form-data; name=\"app\"\r\n\r\nsite.leolee.yingshi\r\n--lvlvlv\r\nContent-Disposition: form-data; name=\"picture\"; filename=\"t.png\"\r\nContent-Type: image/png\r\n\r\n".getBytes("UTF-8"));
        byte[] b = new byte[8192];
        try (InputStream in = new FileInputStream(f)) { for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); }
        o.write("\r\n--lvlvlv--\r\n".getBytes("UTF-8"));
        get(base + "api/icon", "multipart/form-data; boundary=lvlvlv", o.toByteArray());
    }

    /** 像发牌一样抽：全抽过一遍再重新洗，半小时一轮也不会老看见那几张 */
    private List<File> pick(String kind, int n) {
        File[] fs = new File(dir, kind).listFiles((d, f) -> f.endsWith(".png"));
        List<File> all = new ArrayList<>(), out = new ArrayList<>();
        if (fs != null) Collections.addAll(all, fs);
        Collections.shuffle(all, rnd);
        if (kind.equals("photo")) { // 后来传的照片由 Cloud 做好贴纸，跟电脑裁好的混着抽；刚拉到的排最前面
            File[] cs = new File(dir.getParentFile(), "cloud/photo").listFiles((d, f) -> f.endsWith(".png"));
            if (cs != null) Collections.addAll(all, cs);
            Collections.shuffle(all, rnd);
            long hot = System.currentTimeMillis() - 10 * 60 * 1000;
            if (cs != null) for (File f : cs) if (f.lastModified() > hot) { all.remove(f); all.add(0, f); }
        }
        String seen = sp.getString("seen_" + kind, "");
        for (File f : all) if (out.size() < n && !seen.contains(f.getName())) out.add(f);
        if (out.size() < n) { // 这一副发完了，重新洗，但别跟刚补进来的重复
            seen = "";
            for (File f : all) if (out.size() < n && !out.contains(f)) out.add(f);
        }
        StringBuilder s = new StringBuilder(seen);
        for (File f : out) s.append(f.getName()).append(',');
        sp.edit().putString("seen_" + kind, s.toString()).apply();
        return out;
    }

    /** 12 月 1 日到 26 日是圣诞季 */
    static boolean christmas() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return c.get(java.util.Calendar.MONTH) == java.util.Calendar.DECEMBER && c.get(java.util.Calendar.DAY_OF_MONTH) <= 26;
    }

    /** 当天的壁纸：圣诞季用图库里的圣诞实拍，平时用必应；拿不到就抛异常，下次回桌面再试 */
    private Bitmap daily() throws Exception {
        if (christmas()) {
            int d = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH);
            if (d < 15) d += 12; // 图库是 15 到 26 号的 12 张，月初借用后面的
            Bitmap x = BitmapFactory.decodeFile(new File(dir, "xmas/" + Math.min(d, 26) + ".jpg").getPath());
            if (x != null) return x;
        }
        JSONObject o = new JSONObject(get("https://cn.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=zh-CN", null, null));
        String u = "https://cn.bing.com" + o.getJSONArray("images").getJSONObject(0).getString("urlbase") + "_1920x1080.jpg";
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(30000);
        try (InputStream in = c.getInputStream()) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b == null) throw new Exception("壁纸下载不完整");
            return b;
        } finally { c.disconnect(); }
    }

    private byte[] compose(Bitmap src, List<File> picks, JSONArray spots) throws Exception {
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        cv.drawBitmap(src, null, new RectF(0, 0, W, H), p);
        src.recycle();
        long[][] busy = busy(out);
        List<Bitmap> ims = new ArrayList<>();
        List<File> from0 = new ArrayList<>();
        for (File f : picks) { Bitmap b = BitmapFactory.decodeFile(f.getPath()); if (b != null) { ims.add(b); from0.add(f); } }
        // 摆不下就一起缩小再来
        for (float k = 1f; k > 0.4f; k *= 0.94f) {
            List<Matrix> ms = new ArrayList<>();
            List<RectF> used = new ArrayList<>();
            for (int n = 0; n < ims.size(); n++) {
                Bitmap b = ims.get(n);
                Matrix m = new Matrix();
                m.postScale(k, k);
                m.postRotate(rnd.nextInt(17) - 8);
                RectF r = new RectF(MARGIN, MARGIN, b.getWidth() - MARGIN, b.getHeight() - MARGIN);
                m.mapRect(r);
                float w = r.width(), h = r.height(), bx = -1, by = 0;
                double best = 1e9;
                // 从左到右分成几格，一张一格，左右可以略微出格
                float cell = (W - 60f) / ims.size(), from = Math.max(30, 30 + n * cell - 60), to = Math.min(W - 30, 30 + (n + 1) * cell + 60);
                if (to - from < w) break;
                for (int i = 0; i < 400; i++) {
                    float x = from + rnd.nextFloat() * (to - from - w), y = 20 + rnd.nextFloat() * Math.max(1, 692 - h);
                    RectF box = new RectF(x, y, x + w, y + h);
                    if (hit(box, used, 10) || hit(box, java.util.Arrays.asList(KEEP_OUT), 0)) continue;
                    double s = busyness(busy, box) + rnd.nextFloat() * 9; // 越空的地方越好，留点随机
                    if (s < best) { best = s; bx = x; by = y; }
                }
                if (bx < 0) break;
                m.postTranslate(bx - r.left, by - r.top);
                ms.add(m);
                used.add(new RectF(bx, by, bx + w, by + h));
            }
            if (ms.size() < ims.size()) continue;
            for (int i = 0; i < ims.size(); i++) {
                cv.drawBitmap(ims.get(i), ms.get(i), p);
                File f = from0.get(i);
                float[] v = new float[9];
                ms.get(i).getValues(v);
                JSONArray m = new JSONArray();
                for (float x : v) m.put(x);
                spots.put(new JSONObject().put("file", f.getPath()).put("size", f.length()).put("full", full(f).getPath()).put("egg", !f.getParentFile().getName().equals("photo")).put("m", m));
            }
            break;
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        out.compress(Bitmap.CompressFormat.JPEG, 93, o);
        out.recycle();
        for (Bitmap b : ims) b.recycle();
        return o.toByteArray();
    }

    private static boolean hit(RectF a, List<RectF> l, float gap) {
        for (RectF b : l) if (a.left < b.right + gap && b.left < a.right + gap && a.top < b.bottom + gap && b.top < a.bottom + gap) return true;
        return false;
    }

    /** 画面哪里热闹：缩成 240x135 算相邻像素差，存成累加表，查一块区域只要四次加减 */
    private static long[][] busy(Bitmap b) {
        int w = W / 8, h = H / 8;
        Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
        int[] px = new int[w * h];
        s.getPixels(px, 0, w, 0, 0, w, h);
        s.recycle();
        for (int i = 0; i < px.length; i++) px[i] = ((px[i] >> 16 & 255) * 3 + (px[i] >> 8 & 255) * 6 + (px[i] & 255)) / 10;
        long[][] t = new long[h + 1][w + 1];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int v = px[y * w + x], d = (x + 1 < w ? Math.abs(v - px[y * w + x + 1]) : 0) + (y + 1 < h ? Math.abs(v - px[(y + 1) * w + x]) : 0);
            t[y + 1][x + 1] = d + t[y][x + 1] + t[y + 1][x] - t[y][x];
        }
        return t;
    }

    private static double busyness(long[][] t, RectF r) {
        int x0 = (int) r.left / 8, y0 = (int) r.top / 8, x1 = Math.min(W / 8, (int) r.right / 8), y1 = Math.min(H / 8, (int) r.bottom / 8);
        return (t[y1][x1] - t[y0][x1] - t[y1][x0] + t[y0][x0]) / (double) Math.max(1, (x1 - x0) * (y1 - y0));
    }

    // ---------- 网络 ----------

    private static List<String> photos(JSONObject st) throws Exception {
        List<String> l = new ArrayList<>();
        JSONArray a = st.getJSONArray("wallpapers");
        for (int i = 0; i < a.length(); i++) { String id = a.getJSONObject(i).optString("id"); if (id.startsWith("photo:")) l.add(id); }
        return l;
    }

    private void post(String path, String id) throws Exception {
        get(base + path, "application/x-www-form-urlencoded", ("id=" + URLEncoder.encode(id, "UTF-8")).getBytes("UTF-8"));
    }

    private static byte[] form(byte[] jpg) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write("--lvlvlv\r\nContent-Disposition: form-data; name=\"photo0\"; filename=\"desk.jpg\"\r\nContent-Type: image/jpeg\r\n\r\n".getBytes("UTF-8"));
        o.write(jpg);
        o.write("\r\n--lvlvlv--\r\n".getBytes("UTF-8"));
        return o.toByteArray();
    }

    private static String get(String url, String type, byte[] body) throws Exception {
        URL u = new URL(url);
        HttpURLConnection c = (HttpURLConnection) (url.startsWith("http://127") ? u.openConnection(Proxy.NO_PROXY) : u.openConnection());
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        try {
            if (body != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", type);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream o = c.getOutputStream()) { o.write(body); }
            }
            return text(c.getInputStream());
        } finally { c.disconnect(); }
    }

    private static String text(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        try { for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); } finally { in.close(); }
        return o.toString("UTF-8");
    }
}
