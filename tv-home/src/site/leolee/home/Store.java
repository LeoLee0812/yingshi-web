package site.leolee.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.io.File;
import java.util.Iterator;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 桌面自己记的东西都在一份设置里；照片、贴纸、壁纸在外部目录 files/ 下面（电脑能直接推，相册 App 也从这里读）：
 * album/ 云端相册的照片，stickers/full/ 精裁过的照片，stickers/chiikawa|xmas/ 主题贴纸，
 * stickers/theme/ 主题底图和预览，stickers/tile/ 影视封面，covers/ 应用封面，daily/ 必应壁纸。
 */
final class Store {
    private Store() { }

    static SharedPreferences sp(Context c) { return c.getSharedPreferences("home", Context.MODE_PRIVATE); }

    static File dir(Context c, String name) {
        File d = new File(c.getExternalFilesDir(null), name);
        d.mkdirs();
        return d;
    }

    /**
     * 电脑放过来的 files/config.json 收进设置里，收完删掉。能写：order 应用顺序、hidden 隐藏的、name.包名 改过的名字、
     * theme 主题、festive 圣诞装饰、lamp 亮度、place/placeKo/lat/lon 天气的城市（中文名、韩文名、经纬度）。没写的不动
     */
    static void config(Context c) {
        Adb.adopt(c);
        File f = new File(c.getExternalFilesDir(null), "config.json");
        if (!f.exists()) return;
        try {
            JSONObject j = new JSONObject(Http.read(f));
            SharedPreferences.Editor e = sp(c).edit();
            for (Iterator<String> it = j.keys(); it.hasNext(); ) {
                String k = it.next();
                Object v = j.get(k);
                if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
                else if (v instanceof Integer) e.putInt(k, (Integer) v);
                else if (v instanceof JSONArray) e.putString(k, ((JSONArray) v).join(",").replace("\"", "").replace("\\/", "/"));
                else e.putString(k, v.toString());
            }
            if (e.commit()) f.delete();
        } catch (Exception e) { Log.w(UI.TAG, "电脑给的配置没读懂", e); }
    }
}
