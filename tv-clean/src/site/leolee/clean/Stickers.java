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
 * 给桌面换带贴图的壁纸：底图和贴纸跟着主题走，上面贴 4 张照片（先放今天的 2 张，其余从以前的随机抽）+ 2 张主题贴纸，半小时换一轮，位置角度也随机。
 * 控制中心正下方画一个「换一批」按钮，选中和按下由按键守护（tv-ime 的 PhotoPicker）接着画。
 * 图库在 App 自己的外部目录 stickers/，由电脑上的 tv-stickers/sync.py 做好贴纸推过来。
 * 换壁纸走 Aerial 自带的手机设置接口（只有桌面在前台时才开着）。
 */
class Stickers {
    private static final int W = 1920, H = 1080, MARGIN = 30;
    private static final long ROUND = 30 * 60 * 1000;
    /** 「换一批」按钮，画在控制中心正下方 */
    private static final RectF BUTTON = new RectF(1646, 138, 1810, 192);
    /** 「主题」按钮，控制中心左边 */
    private static final RectF THEME = new RectF(1440, 64, 1582, 118);
    /** 每套主题用哪些贴纸：0 像素小家伙 1 吉伊卡哇 2 噜噜噜妹 3 圣诞 4 风景 · 照片（不贴角色，全是照片）。跟影视里的编号一致；0 和 2 已经不给选了 */
    private static final String[][] KINDS = {{"pixel"}, {"chiikawa"}, {"lulu"}, {"xmas", "chiikawa"}, {}};
    private static final int SCENE = 4;
    /** 别挡住：时钟、控制中心和它下面的按钮、图标栏 */
    private static final RectF[] KEEP_OUT = {new RectF(0, 0, 800, 130), new RectF(1410, 0, W, 130), new RectF(1616, 0, W, 212), new RectF(0, 715, W, H)};
    private final Context ctx;
    private final File dir;
    private final SharedPreferences sp;
    private final Random rnd = new Random();
    private String base;
    private float size; // 这一轮照片缩到了几成

    Stickers(Context c) {
        ctx = c;
        dir = new File(c.getExternalFilesDir(null), "stickers");
        sp = c.getSharedPreferences("stickers", Context.MODE_PRIVATE);
    }

    void run(boolean now) throws Exception {
        String today = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        // 电脑同步了新图库但当时桌面没开着：记下来，回桌面再换
        if (now || gone()) sp.edit().putBoolean("pending", true).apply();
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
        // 贴纸插在照片中间，从左到右：照 贴 照 照 贴 照，或者 贴 照 照 贴 照 照
        boolean scene = cover == SCENE;
        List<File> ph = pick("photo", scene ? 6 : 4), ch = scene ? new ArrayList<>() : pick(KINDS[cover][rnd.nextInt(KINDS[cover].length)], 2), picks = new ArrayList<>();
        String order = scene ? "PPPPPP" : rnd.nextBoolean() ? "PCPPCP" : rnd.nextBoolean() ? "CPPCPP" : "PPCPPC";
        for (char k : order.toCharArray()) { List<File> from = k == 'P' ? ph : ch; if (!from.isEmpty()) picks.add(from.remove(0)); }
        if (!scene && ch.isEmpty() && picks.size() < 6) for (File f : pick("chiikawa", 2)) picks.add(f); // 这套的贴纸还没同步过来
        if (picks.isEmpty()) return;
        String old = sp.getString("id", "");
        // 在「个性化」里另选了别的壁纸：不跟人抢
        if (!force && !old.isEmpty() && !old.equals(st.optString("selected"))) return;

        Bitmap bg = daily(cover);
        JSONArray spots = new JSONArray();
        byte[] jpg = compose(bg, picks, spots);
        List<String> had = photos(st);
        JSONObject next = new JSONObject(get(base + "api/upload", "multipart/form-data; boundary=lvlvlv", form(jpg)));
        for (String id : photos(next)) if (!had.contains(id)) {
            if (!id.equals(next.optString("selected"))) post("api/wallpaper", id);
            sp.edit().putString("id", id).putString("day", today).putLong("at", now0).putBoolean("pending", false).apply();
            spots(id, spots);
            if (had.contains(old)) post("api/delete", old);
            Log.i("YJSticker", today + " 换好了，照片大小 " + Math.round(size * 100) + "% " + picks);
            return;
        }
        throw new Exception("上传后没看到新壁纸");
    }

    /** 现在桌面上有没有已经删掉的照片。有就马上换一批，别再挂着 */
    private boolean gone() {
        try {
            JSONArray a = new JSONObject(text(new FileInputStream(new File(dir.getParentFile(), "spots.json")))).getJSONArray("items");
            for (int i = 0; i < a.length(); i++) if (!new File(a.getJSONObject(i).getString("file")).exists()) return true;
        } catch (Exception ignored) { }
        return false;
    }

    /** 照片贴在哪、大图是哪张，写给按键守护：桌面上按「上」能选中照片放大看 */
    private void spots(String id, JSONArray items) {
        try {
            File f = new File(dir.getParentFile(), "spots.json"), part = new File(f.getPath() + ".part");
            try (OutputStream o = new java.io.FileOutputStream(part)) { o.write(new JSONObject().put("id", id).put("items", items).put("button", rect(BUTTON)).put("theme", rect(THEME)).toString().getBytes("UTF-8")); }
            if (!part.renameTo(f)) throw new Exception("改名失败");
        } catch (Exception e) { Log.w("YJSticker", "照片位置没记下来，这一轮桌面上选不了照片", e); }
    }

    private static JSONArray rect(RectF r) throws Exception { return new JSONArray().put(r.left).put(r.top).put(r.right).put(r.bottom); }

    /** 贴纸对应的大图；没有就只好放大贴纸本身 */
    private File full(File f) {
        String stem = f.getName().substring(0, f.getName().lastIndexOf('.'));
        File d = f.getParentFile().getParentFile();
        File[] fs = (d.getName().equals("cloud") ? new File(d.getParentFile(), "album") : new File(d, f.getParentFile().getName().equals("photo") ? "full" : "full-" + f.getParentFile().getName())).listFiles((x, n) -> n.startsWith(stem + ".") && !n.endsWith(".part"));
        return fs != null && fs.length > 0 ? fs[0] : f;
    }

    private static long day() {
        long ms = System.currentTimeMillis();
        return (ms + java.util.TimeZone.getDefault().getOffset(ms)) / 86400000L;
    }

    /** 桌面或影视里选了主题：一直用到下次再选；-1 是每天轮换 */
    static void theme(Context c, int n) {
        c.getSharedPreferences("stickers", Context.MODE_PRIVATE).edit().putString("pick", String.valueOf(n)).putBoolean("pending", true).apply();
    }

    /** 现在是哪套主题：手动选过就用选的（只认吉伊卡哇、圣诞季的圣诞、风景 · 照片），否则圣诞季用圣诞、平时风景 · 照片。跟按键守护的 Theme.java 一致 */
    private int cover() {
        String p = sp.getString("pick", "");
        if (p.matches("[14]") || p.equals("3") && christmas()) return Integer.parseInt(p);
        return christmas() ? 3 : SCENE;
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
        if (kind.equals("photo")) { // 后来传的照片由 Cloud 做好贴纸，跟电脑裁好的放一起
            File[] cs = new File(dir.getParentFile(), "cloud/photo").listFiles((d, f) -> f.endsWith(".png"));
            if (cs != null) Collections.addAll(all, cs);
            Collections.shuffle(all, rnd);
            // 今天的先放 2 张（刚拉到的优先），多出来的今天的这一轮不放，剩下的位置留给以前的
            List<File> today = new ArrayList<>();
            for (File f : all) if (recent(f.getName())) today.add(f);
            long hot = System.currentTimeMillis() - 10 * 60 * 1000;
            Collections.sort(today, (a, b) -> Boolean.compare(b.lastModified() > hot, a.lastModified() > hot));
            if (all.size() - today.size() >= n - 2) all.removeAll(today);
            for (File f : today) if (out.size() < 2) out.add(f);
            all.removeAll(out);
        }
        int fixed = out.size();
        String seen = sp.getString("seen_" + kind, "");
        for (File f : all) if (out.size() < n && !seen.contains(f.getName())) out.add(f);
        if (out.size() < n) { // 这一副发完了，重新洗，但别跟刚补进来的重复
            seen = "";
            for (File f : all) if (out.size() < n && !out.contains(f)) out.add(f);
        }
        StringBuilder s = new StringBuilder(seen);
        for (File f : out.subList(fixed, out.size())) s.append(f.getName()).append(',');
        sp.edit().putString("seen_" + kind, s.toString()).apply();
        Collections.shuffle(out, rnd); // 今天的别老在最左边
        return out;
    }

    /** 算不算「今天」的照片：名字里带着拍进群的时间（tg-年月日-时分秒-编号），24 小时内都算，免得一过零点就全没了 */
    private static boolean recent(String name) {
        if (!name.matches("tg-\\d{8}-\\d{6}.*")) return false;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("GMT+8")); // 云端按北京时间起名
            return System.currentTimeMillis() - f.parse(name.substring(3, 18)).getTime() < 24 * 3600 * 1000L;
        } catch (java.text.ParseException e) { return false; }
    }

    /** 12 月 1 日到 26 日是圣诞季 */
    static boolean christmas() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        return c.get(java.util.Calendar.MONTH) == java.util.Calendar.DECEMBER && c.get(java.util.Calendar.DAY_OF_MONTH) <= 26;
    }

    /** 主题的底图；风景 · 照片和图库里没底图的，用必应最近 8 天的壁纸随机一张（半小时一轮就换一张），拿不到就抛异常，下次回桌面再试 */
    private Bitmap daily(int theme) throws Exception {
        Bitmap own = theme == SCENE ? null : BitmapFactory.decodeFile(new File(dir, "theme/bg" + theme + ".jpg").getPath());
        if (own != null) return own;
        JSONObject o = new JSONObject(get("https://cn.bing.com/HPImageArchive.aspx?format=js&idx=" + rnd.nextInt(8) + "&n=1&mkt=zh-CN", null, null));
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
        // 给相册 App 当背景：这套主题的底图（不带照片）存一张 320×180 小图，它放大铺满就是虚化
        try {
            Bitmap small = Bitmap.createScaledBitmap(src, 320, 180, true);
            File f = new File(dir.getParentFile(), "theme-bg.jpg"), part = new File(f.getPath() + ".part");
            try (OutputStream o = new java.io.FileOutputStream(part)) { small.compress(Bitmap.CompressFormat.JPEG, 85, o); }
            small.recycle();
            if (!part.renameTo(f)) part.delete();
        } catch (Exception e) { Log.w("YJSticker", "相册背景没存上", e); }
        src.recycle();
        long[][] busy = busy(out);
        List<Bitmap> ims = new ArrayList<>();
        List<File> from0 = new ArrayList<>();
        for (File f : picks) { Bitmap b = BitmapFactory.decodeFile(f.getPath()); if (b != null) { ims.add(b); from0.add(f); } }
        // 照片尽量大：每个尺寸多试几种摆法，实在摆不下才一起缩小一点。贴纸小一号，给照片让地方
        float k = 1.1f;
        for (int round = 1; k > 0.4f; round++) {
            List<Matrix> ms = new ArrayList<>();
            List<RectF> used = new ArrayList<>();
            for (int n = 0; n < ims.size(); n++) {
                Bitmap b = ims.get(n);
                float z = from0.get(n).getParentFile().getName().equals("photo") ? k : k * 0.75f;
                Matrix m = new Matrix();
                m.postScale(z, z);
                m.postRotate(rnd.nextInt(17) - 8);
                RectF r = new RectF(MARGIN, MARGIN, b.getWidth() - MARGIN, b.getHeight() - MARGIN);
                m.mapRect(r);
                float w = r.width(), h = r.height(), bx = -1, by = 0;
                double best = 1e9;
                // 大致从左到右一张一格，左右可以出格
                float cell = (W - 60f) / ims.size(), from = Math.max(30, 30 + n * cell - 240), to = Math.min(W - 30, 30 + (n + 1) * cell + 240);
                if (to - from < w) break;
                for (int i = 0; i < 60; i++) {
                    float x = from + rnd.nextFloat() * (to - from - w), y = 20 + rnd.nextFloat() * Math.max(1, 692 - h);
                    RectF box = new RectF(x, y, x + w, y + h);
                    // 转了角度的外框四角是空的，框叠一点点，照片本身基本碰不着
                    if (hit(box, used, -24) || hit(box, java.util.Arrays.asList(KEEP_OUT), 0)) continue;
                    double s = busyness(busy, box) + rnd.nextFloat() * 9; // 越空的地方越好，留点随机
                    if (s < best) { best = s; bx = x; by = y; }
                }
                if (bx < 0) break;
                m.postTranslate(bx - r.left, by - r.top);
                ms.add(m);
                used.add(new RectF(bx, by, bx + w, by + h));
            }
            if (ms.size() < ims.size()) { if (round % 60 == 0) k *= 0.97f; continue; }
            for (int i = 0; i < ims.size(); i++) {
                cv.drawBitmap(ims.get(i), ms.get(i), p);
                File f = from0.get(i);
                float[] v = new float[9];
                ms.get(i).getValues(v);
                JSONArray m = new JSONArray();
                for (float x : v) m.put(x);
                spots.put(new JSONObject().put("file", f.getPath()).put("size", f.length()).put("full", full(f).getPath()).put("egg", !f.getParentFile().getName().equals("photo")).put("m", m));
            }
            size = k;
            break;
        }
        boolean ko = "ko".equals(Locale.getDefault().getLanguage());
        button(cv, BUTTON, ko ? "바꾸기" : "换一批", false);
        button(cv, THEME, ko ? "테마" : "主题", true);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        out.compress(Bitmap.CompressFormat.JPEG, 93, o);
        out.recycle();
        for (Bitmap b : ims) b.recycle();
        return o.toByteArray();
    }

    /** 没选中时的样子：半透明深色胶囊，图标加字，「换一批」是转圈箭头，「主题」是爱心。选中的样子在 PhotoPicker.button()，改大小两边一起改 */
    private static void button(Canvas c, RectF at, String t, boolean heart) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = at.height() / 2, y = at.centerY();
        p.setColor(0x80000000);
        c.drawRoundRect(at, r, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setColor(0x66FFFFFF);
        c.drawRoundRect(at, r, r, p);
        p.setTextSize(27);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        float x = at.centerX() - (p.measureText(t) + 36) / 2;
        p.setColor(0xFFFFFFFF);
        p.setStrokeWidth(3.2f);
        android.graphics.Path a = new android.graphics.Path();
        if (heart) {
            a.moveTo(x + 12, y + 12);
            a.cubicTo(x - 8, y - 1, x - 1, y - 15, x + 12, y - 6);
            a.cubicTo(x + 25, y - 15, x + 32, y - 1, x + 12, y + 12);
        } else {
            c.drawArc(new RectF(x, y - 12, x + 24, y + 12), -40, 290, false, p);
            a.moveTo(x + 24, y - 15); // 箭头接在圆弧开口的地方
            a.lineTo(x + 24, y - 3);
            a.lineTo(x + 12.5f, y - 5);
        }
        a.close();
        p.setStyle(Paint.Style.FILL);
        c.drawPath(a, p);
        c.drawText(t, x + 36, y + 10, p);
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
