package site.leolee.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import java.io.File;
import java.net.HttpURLConnection;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 从云端相册拉照片，联网就行，不经过电脑。停在桌面时每 5 分钟看一次，有人发照片时马上看。
 * 云端有什么这里就有什么：加了就下载，删了就跟着删。照片放 files/album（相册 App 也看这里）。
 * 在投影仪的相册里删照片：先记一笔、本机马上删，再去删云端的；没网就留着，下次补删。云端会先挪进回收站留 30 天。
 * 地址和钥匙（能看、能删，不能传）由电脑头一次放到 files/cloud.json，读进私有目录后马上删掉。
 */
final class Cloud {
    private static final String NAME = "[\\w-]{1,80}";
    private final Context ctx;
    private final File album;
    private final SharedPreferences sp;

    Cloud(Context c) {
        ctx = c;
        album = Store.dir(c, "album");
        sp = c.getSharedPreferences("cloud", Context.MODE_PRIVATE);
    }

    static void config(Context c) throws Exception {
        File f = new File(c.getExternalFilesDir(null), "cloud.json");
        if (!f.exists()) return;
        JSONObject j = new JSONObject(Http.read(f));
        if (c.getSharedPreferences("cloud", Context.MODE_PRIVATE).edit().putString("url", j.getString("url")).putString("token", j.getString("token")).commit()) f.delete();
    }

    /** 返回能上桌面的新照片有几张。中途断网就停在那里，下次接着来 */
    int poll() throws Exception {
        JSONObject clips = new JSONObject();
        int n = photos(clips);
        if (n < 0) return 0;
        // 视频大，下载放在锁外面，不然这时候删照片要干等
        return n + Clips.sync(ctx, clips, sp.getString("url", ""), sp.getString("token", ""));
    }

    /** 没连上云端返回 -1。clips 里填好哪些是视频 */
    private int photos(JSONObject clips) throws Exception {
        synchronized (Cloud.class) {
            config(ctx);
            String url = sp.getString("url", ""), token = sp.getString("token", "");
            if (url.isEmpty()) return -1;
            flush(url, token);
            Set<String> gone = sp.getStringSet("gone", new HashSet<>()), keep = new HashSet<>();
            JSONArray all = new JSONArray(Http.text(url + "/api/photos", token));
            if (all.length() == 0) return -1; // 云端空了多半是出了岔子，不跟着清空
            int fresh = 0;
            for (int i = 0; i < all.length(); i++) {
                JSONObject p = all.getJSONObject(i);
                String name = p.getString("name"), v = p.getString("v");
                if (!name.matches(NAME) || gone.contains(name)) continue;
                keep.add(name);
                if (p.optInt("s") > 0) clips.put(name, p.getInt("s"));
                File f = new File(album, name + ".jpg");
                if (f.exists() && v.equals(sp.getString("v_" + name, ""))) continue;
                boolean first = !f.exists();
                Http.save(url + "/p/web/" + name, token, f, p.getLong("size"));
                sp.edit().putString("v_" + name, v).apply();
                if (first && name.startsWith("tg-") && !Prints.strip(f)) fresh++;
            }
            File[] fs = album.listFiles();
            if (fs != null) for (File f : fs) {
                String n = f.getName(), stem = n.contains(".") ? n.substring(0, n.indexOf('.')) : n;
                if (!keep.contains(stem)) { f.delete(); drop(stem); }
            }
            return fresh;
        }
    }

    /** 相册里按了删除。先记下再删本机的，中途断电也会接着删 */
    void delete(String name) {
        if (!name.matches(NAME)) return;
        synchronized (Cloud.class) {
            Set<String> gone = new HashSet<>(sp.getStringSet("gone", new HashSet<>()));
            gone.add(name);
            sp.edit().putStringSet("gone", gone).commit();
        }
        drop(name);
    }

    /** 本机上这张照片的所有样子：相册大图、电脑精裁的（跟相册里同名） */
    private void drop(String name) {
        new File(album, name + ".jpg").delete();
        Clips.file(ctx, name).delete();
        new File(Store.dir(ctx, "stickers/full"), name + ".jpg").delete();
        File[] made = new File(ctx.getCacheDir(), "prints").listFiles((d, n) -> n.startsWith(name + "-"));
        if (made != null) for (File f : made) f.delete();
        sp.edit().remove("v_" + name).apply();
    }

    private void flush(String url, String token) throws Exception {
        for (String name : new HashSet<>(sp.getStringSet("gone", new HashSet<>()))) {
            HttpURLConnection c = Http.open(url + "/api/photos/" + name, token);
            c.setRequestMethod("DELETE");
            try { if (c.getResponseCode() != 200) throw new Exception("云端没删掉 " + c.getResponseCode()); } finally { c.disconnect(); }
            Set<String> left = new HashSet<>(sp.getStringSet("gone", new HashSet<>()));
            left.remove(name);
            sp.edit().putStringSet("gone", left).commit();
            Log.i(UI.TAG, "云端删了 " + name);
        }
    }
}
