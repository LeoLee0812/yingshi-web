package site.leolee.yingshi;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.util.Log;
import android.webkit.WebResourceResponse;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 私人主题的封面和背景图存在投影仪本机：打开 App 立刻整张显示，不等网络。
 * 有哪些图、哪天用哪张由网页告诉（YS.covers），图在后台跟 Mac 对一遍，改过的才重新下。
 */
class Covers {
    private final File dir;
    private final SharedPreferences sp;

    Covers(Context c) {
        dir = new File(c.getFilesDir(), "love");
        sp = c.getSharedPreferences("covers", Context.MODE_PRIVATE);
    }

    private static long day() {
        long ms = System.currentTimeMillis();
        return (ms + java.util.TimeZone.getDefault().getOffset(ms)) / 86400000L;
    }

    /** 今天该用的封面：图加上文字，位置和网页里那张一样。本机还没有就返回 null */
    FrameLayout today(Context c, boolean ko) {
        try {
            JSONObject p = new JSONObject(sp.getString(ko ? "plan_ko" : "plan_zh", sp.getString(ko ? "plan_zh" : "plan_ko", "{}")));
            String n = p.getJSONObject("days").optString(String.valueOf(day()));
            int desk = DeskTheme.get(c);
            String own = desk < 0 || desk > 3 ? "" : new String[] {"cover", "chii-cover", "lulu-cover", "xmas-cover"}[desk];
            if (p.getJSONObject("titles").has(own)) n = own; // 跟桌面一套
            if (!n.matches("[\\w-]+")) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565; // 省一半内存，也快
            o.inDither = true;
            Bitmap b = BitmapFactory.decodeFile(new File(dir, n + ".jpg").getPath(), o);
            if (b == null) return null;
            FrameLayout f = new FrameLayout(c);
            ImageView im = new ImageView(c);
            im.setScaleType(ImageView.ScaleType.CENTER_CROP);
            im.setImageBitmap(b);
            f.addView(im, new FrameLayout.LayoutParams(-1, -1));
            int w = c.getResources().getDisplayMetrics().widthPixels, h = c.getResources().getDisplayMetrics().heightPixels;
            TextView t = text(c, p.getJSONObject("titles").optString(n), h * 0.084f, 0xFFFFF8F1, true);
            t.setLineSpacing(0, 1.07f);
            put(f, t, Gravity.TOP | Gravity.LEFT, (int) (w * 0.06f), (int) (h * 0.10f), 0);
            put(f, text(c, p.optString("by"), h * 0.03f, 0xFFFFE2C4, false), Gravity.TOP | Gravity.LEFT, (int) (w * 0.062f), (int) (h * 0.375f), 0);
            JSONArray sub = p.optJSONArray("sub");
            for (int i = 0; sub != null && i < sub.length(); i++) {
                TextView s = text(c, sub.getString(i), h * 0.034f, i == 0 ? 0xFFFFFFFF : 0xFFFFE08A, true);
                put(f, s, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0, (int) (h * (0.024f + (sub.length() - 1 - i) * 0.051f)));
                s.setAlpha(0);
                s.animate().alpha(1).setStartDelay(700 + i * 600).setDuration(600);
            }
            return f;
        } catch (Exception | OutOfMemoryError e) { return null; }
    }

    private static TextView text(Context c, String s, float px, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setShadowLayer(px * 0.22f, 0, px * 0.05f, 0xB01E0A3C);
        return t;
    }

    private static void put(FrameLayout f, TextView t, int gravity, int left, int top, int bottom) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, gravity);
        lp.setMargins(left, top, 0, bottom);
        f.addView(t, lp);
    }

    /** 网页要 /love/ 下的图时，本机有就直接给 */
    WebResourceResponse serve(String path) {
        if (path == null || !path.matches("/love/[\\w-]+\\.jpg")) return null;
        try { return new WebResourceResponse("image/jpeg", null, new FileInputStream(new File(dir, path.substring(6)))); }
        catch (java.io.IOException e) { return null; }
    }

    /** plan: {lang, names: [图片文件名], days: {天: 封面名}, titles: {封面名: 大标题}, by, sub: [底下两行]} */
    void update(String base, String plan) {
        try {
            JSONObject p = new JSONObject(plan);
            JSONArray names = p.getJSONArray("names");
            sp.edit().putString("ko".equals(p.optString("lang")) ? "plan_ko" : "plan_zh", plan).apply();
            dir.mkdirs();
            for (int i = 0; i < names.length(); i++) {
                String n = names.getString(i);
                if (n.matches("[\\w-]+\\.jpg")) fetch(base + "/love/" + n, new File(dir, n));
            }
        } catch (Exception e) { Log.w("YingshiTV", "封面没更新成，下次再试 " + e); }
    }

    private static void fetch(String url, File f) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(20000);
        c.setUseCaches(false);
        if (f.exists()) c.setIfModifiedSince(f.lastModified());
        try {
            if (c.getResponseCode() != 200) return; // 304 没变过
            File part = new File(f.getPath() + ".part");
            long n = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream o = new FileOutputStream(part)) {
                byte[] b = new byte[16384];
                for (int k; (k = in.read(b)) > 0; n += k) o.write(b, 0, k);
            }
            if (c.getContentLength() > 0 && n != c.getContentLength()) return; // 没下完整
            if (part.renameTo(f) && c.getLastModified() > 0) f.setLastModified(c.getLastModified());
        } finally { c.disconnect(); }
    }
}
