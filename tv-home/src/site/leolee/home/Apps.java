package site.leolee.home;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 有哪些应用、按什么顺序、用什么封面。封面优先用 covers/ 里自己配的，其次应用自带的电视横幅，都没有就拿图标配个底色。
 * 圆角直接做进图里存成小图，画的时候就是贴一张图。
 */
final class Apps {
    /** 封面按选中放大后的尺寸做，放大了也不糊 */
    static final int AW = Math.round(UI.TW * 1.12f), AH = Math.round(UI.TH * 1.12f);
    static final String CLEAN = "site.leolee.home/clean", SHOW = "site.leolee.yingshi";

    static final class App {
        String pkg, cls, label;
        Bitmap art;
        boolean system, hdmi;

        boolean clean() { return CLEAN.equals(pkg); }
    }

    /** 固件和旧桌面自带、不该出现在桌面上的 */
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList("app.orchard.tv", "site.leolee.clean"));

    private Apps() { }

    private static List<String> list(SharedPreferences sp, String k) {
        String s = sp.getString(k, "");
        return s.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(s.split(",")));
    }

    static List<String> hidden(Context c) { return list(Store.sp(c), "hidden"); }

    /** 藏起来的里面有几个是真的还装着、能打开的 */
    static int buried(Context c) { return load(c, true).size() - load(c, false).size(); }

    static void hide(Context c, String pkg, boolean on) {
        List<String> l = hidden(c);
        l.remove(pkg);
        if (on) l.add(pkg);
        Store.sp(c).edit().putString("hidden", String.join(",", l)).apply();
    }

    static void order(Context c, List<App> l) {
        List<String> had = list(Store.sp(c), "order"), now = new ArrayList<>();
        for (App a : l) now.add(a.pkg);
        for (String s : had) if (!now.contains(s)) now.add(s); // 隐藏着的、暂时停用的也记着原来的先后
        Store.sp(c).edit().putString("order", String.join(",", now)).apply();
    }

    /** 列出应用，不带封面，很快。all = 连隐藏的一起 */
    static List<App> load(Context c, boolean all) {
        PackageManager pm = c.getPackageManager();
        SharedPreferences sp = Store.sp(c);
        List<String> order = list(sp, "order"), hidden = hidden(c);
        Set<String> seen = new HashSet<>(SKIP);
        if (!Edition.FAMILY) seen.add(c.getPackageName()); // 家庭版的 HDMI 入口就在桌面自己的包里
        List<App> out = new ArrayList<>();
        for (String cat : new String[] {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                ActivityInfo i = r.activityInfo;
                if (!seen.add(i.packageName) || !all && hidden.contains(i.packageName)) continue;
                App a = new App();
                a.pkg = i.packageName;
                a.cls = i.name;
                a.system = (i.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                a.hdmi = a.pkg.equals(c.getPackageName());
                a.label = sp.getString("name." + a.pkg, null);
                if (a.label == null) a.label = r.loadLabel(pm).toString();
                out.add(a);
            }
        }
        if (all || !hidden.contains(CLEAN)) {
            App a = new App();
            a.pkg = CLEAN;
            a.label = Lang.t("一键清理", "메모리 정리");
            a.system = true;
            out.add(a);
        }
        out.sort((x, y) -> {
            int i = order.indexOf(x.pkg), j = order.indexOf(y.pkg);
            if (i < 0 && j < 0) return x.label.compareToIgnoreCase(y.label);
            return Integer.compare(i < 0 ? 999 : i, j < 0 ? 999 : j); // 新装的排最后
        });
        return out;
    }

    static Intent intent(App a) {
        return new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(a.pkg, a.cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }

    // ---------- 封面 ----------

    static void art(Context c, App a) {
        File own = null;
        if (SHOW.equals(a.pkg)) own = new File(Store.dir(c, "stickers/tile"), Theme.now(c) + ".png"); // 影视的封面跟着主题走
        if (own == null || !own.exists()) own = new File(Store.dir(c, "covers"), a.pkg.replace('/', '_') + ".png");
        long stamp = 0;
        try { PackageInfo i = c.getPackageManager().getPackageInfo(a.clean() ? c.getPackageName() : a.pkg, 0); stamp = i.lastUpdateTime; } catch (PackageManager.NameNotFoundException ignored) { }
        File dir = new File(c.getCacheDir(), "art");
        String key = a.pkg.replace('/', '_') + "-", tag = Long.toHexString(own.exists() ? own.length() * 31 + own.lastModified() : stamp) + (Lang.korean() ? "k" : "z");
        File f = new File(dir, key + tag + ".png");
        a.art = f.exists() ? UI.vram(BitmapFactory.decodeFile(f.getPath())) : null;
        if (a.art != null) return;
        Bitmap raw = own.exists() ? BitmapFactory.decodeFile(own.getPath()) : null;
        a.art = round(raw != null ? raw : draw(c, a));
        dir.mkdirs();
        File[] old = dir.listFiles((d, n) -> n.startsWith(key));
        if (old != null) for (File x : old) x.delete();
        try (OutputStream o = new FileOutputStream(f)) { a.art.compress(Bitmap.CompressFormat.PNG, 100, o); } catch (Exception e) { f.delete(); }
        a.art = UI.vram(a.art);
    }

    private static Bitmap draw(Context c, App a) {
        PackageManager pm = c.getPackageManager();
        Bitmap b = Bitmap.createBitmap(AW, AH, Bitmap.Config.ARGB_8888);
        Canvas v = new Canvas(b);
        if (a.hdmi) { own(c, v, R.drawable.ic_hdmi_port, a.label, 0xFF2FB8A6, 0xFF14766F); return b; }
        switch (a.pkg) { // 自家的工具用同一套封面，比它们自带的白底横幅好看
            case CLEAN: own(c, v, R.drawable.ic_brush_cleaning, a.label, 0xFF4FB3FF, 0xFF2D62F0); return b;
            case "site.leolee.hangul": own(c, v, R.drawable.ic_languages, a.label, 0xFFB28DFF, 0xFF6F4FE0); return b;
            case "com.follow.clash": own(c, v, R.drawable.ic_shield_check, a.label, 0xFF5B7BFF, 0xFF3A3FC4); return b;
            case "com.fengos.fmexplorer": own(c, v, R.drawable.ic_folder, a.label, 0xFFFFB84D, 0xFFE07A1F); return b;
            case "com.formovie.gsettings": own(c, v, R.drawable.ic_settings, a.label, 0xFF7E8CA3, 0xFF414B5E); return b;
            default:
        }
        try {
            ComponentName n = new ComponentName(a.pkg, a.cls);
            Drawable d = pm.getActivityBanner(n);
            if (d == null) d = pm.getApplicationBanner(a.pkg);
            if (d != null) { d.setBounds(0, 0, AW, AH); d.draw(v); return b; }
            d = pm.getActivityIcon(n);
            // 图标的主色调淡一点铺底，图标放中间
            Bitmap t = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, 48, 48);
            d.draw(new Canvas(t));
            int col = main(t);
            Paint p = new Paint();
            p.setShader(new LinearGradient(0, 0, AW, AH, mix(col, 0xFFFFFFFF, 0.25f), mix(col, 0xFF000000, 0.15f), Shader.TileMode.CLAMP));
            v.drawRect(0, 0, AW, AH, p);
            int s = Math.round(AH * 0.6f);
            d.setBounds((AW - s) / 2, (AH - s) / 2, (AW + s) / 2, (AH + s) / 2);
            d.draw(v);
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            Log.w(UI.TAG, "封面没做成 " + a.pkg, e);
            v.drawColor(0xFF3A4252);
        }
        return b;
    }

    /** 我们自己的功能用同一套封面：渐变底、白色图标、一行字 */
    private static void own(Context c, Canvas v, int icon, String label, int from, int to) {
        Paint p = UI.paint();
        p.setShader(new LinearGradient(0, 0, AW, AH, from, to, Shader.TileMode.CLAMP));
        v.drawRect(0, 0, AW, AH, p);
        p.setShader(null);
        UI.icon(v, c, icon, AW / 2f, AH * 0.4f, 84, p, 0xFFFFFFFF);
        android.text.TextPaint t = UI.text(30, 0xFFFFFFFF, true);
        t.setTextAlign(Paint.Align.CENTER);
        v.drawText(label, AW / 2f, AH * 0.83f, t);
    }

    /** 图标里最有颜色的那种平均一下，灰白黑不算 */
    private static int main(Bitmap b) {
        long r = 0, g = 0, l = 0, n = 0;
        float[] h = new float[3];
        for (int y = 0; y < b.getHeight(); y += 2) for (int x = 0; x < b.getWidth(); x += 2) {
            int v = b.getPixel(x, y);
            if (v >>> 24 < 200) continue;
            android.graphics.Color.colorToHSV(v, h);
            if (h[1] < 0.25f || h[2] < 0.25f) continue;
            r += v >> 16 & 255; g += v >> 8 & 255; l += v & 255; n++;
        }
        return n < 12 ? 0xFF4A5568 : 0xFF000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (l / n);
    }

    private static int mix(int a, int b, float t) {
        int o = 0xFF;
        for (int s = 16; s >= 0; s -= 8) o = o << 8 | Math.round(UI.lerp(a >> s & 255, b >> s & 255, t));
        return o;
    }

    private static Bitmap round(Bitmap s) {
        Bitmap b = Bitmap.createBitmap(AW, AH, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = UI.paint();
        RectF r = new RectF(0, 0, AW, AH);
        Matrix m = new Matrix();
        // 来路不一的图先缩到差不多大再贴，免得缩太狠发毛
        while (s.getWidth() > AW * 2.2f) s = Bitmap.createScaledBitmap(s, s.getWidth() / 2, s.getHeight() / 2, true);
        UI.fill(m, s, r, 0.5f);
        android.graphics.BitmapShader sh = new android.graphics.BitmapShader(s, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        sh.setLocalMatrix(m);
        p.setShader(sh);
        float k = Tile.R * 1.12f;
        c.drawRoundRect(r, k, k, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE); // 一圈极淡的边，白底封面放在亮壁纸上也有形
        p.setStrokeWidth(2);
        p.setColor(0x1F000000);
        r.inset(1, 1);
        c.drawRoundRect(r, k - 1, k - 1, p);
        return b;
    }
}
