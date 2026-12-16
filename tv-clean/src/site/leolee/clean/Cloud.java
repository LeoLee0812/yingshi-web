package site.leolee.clean;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 从云端相册拉照片，联网就行，不经过电脑。停在桌面时每 5 分钟由 StickerService 叫一次。
 * 云端有什么这里就有什么：加了就下载，删了就跟着删。照片放 files/album（相册 App 也看这里）；
 * 名字以 tg- 开头的是后来传的，还没有电脑裁好的贴纸，自己做一张放 files/cloud/photo，Stickers 抽图时一起用。
 * 地址和只读钥匙由电脑头一次放到 files/cloud.json，读进私有目录后马上删掉。
 */
class Cloud {
    private final File home, album, stickers;
    private final SharedPreferences sp;

    Cloud(Context c) {
        home = c.getExternalFilesDir(null);
        album = new File(home, "album");
        stickers = new File(home, "cloud/photo");
        sp = c.getSharedPreferences("cloud", Context.MODE_PRIVATE);
    }

    /** 返回桌面能用的新照片有几张。中途断网就停在那里，下次接着来 */
    int poll() throws Exception {
        File conf = new File(home, "cloud.json");
        if (conf.exists()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            copy(new FileInputStream(conf), o);
            JSONObject j = new JSONObject(o.toString("UTF-8"));
            if (sp.edit().putString("url", j.getString("url")).putString("token", j.getString("token")).commit()) conf.delete();
        }
        String url = sp.getString("url", ""), token = sp.getString("token", "");
        if (url.isEmpty()) return 0;
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        load(url + "/api/photos", token, o);
        JSONArray all = new JSONArray(o.toString("UTF-8"));
        if (all.length() == 0) return 0; // 云端空了多半是出了岔子，不跟着清空
        album.mkdirs();
        stickers.mkdirs();
        int fresh = 0;
        Set<String> keep = new HashSet<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject p = all.getJSONObject(i);
            String name = p.getString("name"), v = p.getString("v");
            if (!name.matches("[\\w-]{1,80}")) continue;
            keep.add(name);
            File f = new File(album, name + ".jpg"), s = new File(stickers, name + ".png");
            if (!f.exists() || !v.equals(sp.getString("v_" + name, ""))) {
                File part = new File(album, name + ".jpg.part");
                try (OutputStream out = new FileOutputStream(part)) { load(url + "/p/web/" + name, token, out); }
                if (part.length() != p.getLong("size") || !part.renameTo(f)) throw new Exception("没下完整 " + name);
                sp.edit().putString("v_" + name, v).apply();
                s.delete();
            }
            if (name.startsWith("tg-") && !s.exists()) {
                // 贴纸做不出来不要紧，相册里照样能看
                try { sticker(f, s, name); fresh++; } catch (Exception | OutOfMemoryError e) { Log.w("YJSticker", "这张先不上桌面 " + name, e); }
            }
        }
        prune(album, keep);
        prune(stickers, keep);
        return fresh;
    }

    private void prune(File d, Set<String> keep) {
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName(), stem = n.contains(".") ? n.substring(0, n.indexOf('.')) : n;
            if (!keep.contains(stem) && f.delete()) sp.edit().remove("v_" + stem).apply();
        }
    }

    private static void sticker(File src, File dst, String name) throws Exception {
        BitmapFactory.Options op = new BitmapFactory.Options();
        op.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(src.getPath(), op);
        int big = Math.max(op.outWidth, op.outHeight);
        op.inJustDecodeBounds = false;
        for (op.inSampleSize = 1; big / (op.inSampleSize * 2) >= 660; ) op.inSampleSize *= 2;
        Bitmap b = BitmapFactory.decodeFile(src.getPath(), op);
        if (b == null) throw new Exception("图解不开");
        Bitmap out = Frame.make(b, (name.hashCode() & 0x7fffffff) % 5);
        File part = new File(dst.getPath() + ".part");
        try (OutputStream o = new FileOutputStream(part)) { out.compress(Bitmap.CompressFormat.PNG, 100, o); }
        out.recycle();
        if (!part.renameTo(dst)) throw new Exception("存不下贴纸");
    }

    private static void load(String url, String token, OutputStream out) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("User-Agent", "our-album-tv");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("云端返回 " + code);
            copy(c.getInputStream(), out);
        } finally { c.disconnect(); }
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] b = new byte[8192];
        try { for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n); } finally { in.close(); }
    }
}
