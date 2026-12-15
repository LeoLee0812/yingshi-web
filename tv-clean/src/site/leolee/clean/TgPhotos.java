package site.leolee.clean;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.media.ExifInterface;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 从 Telegram 群里收照片，不用电脑开着。停在桌面时每 5 分钟由 StickerService 叫一次。
 * 原图放 tg/orig（电脑连上后搬走，进相册），做好的贴纸放 tg/photo（Stickers 抽图时一起用）。
 * 机器人的密钥由电脑放到 tg/config.json，读进私有目录后马上删掉。机器人只留 24 小时消息，所以电脑上的 tg.py 也在收。
 */
class TgPhotos {
    /** Telegram 明确拒绝（比如文件太大），重试也没用 */
    private static class Refused extends Exception { Refused(String s) { super(s); } }

    private final File dir;
    private final SharedPreferences sp;

    TgPhotos(Context c) {
        dir = new File(c.getExternalFilesDir(null), "tg");
        sp = c.getSharedPreferences("tg", Context.MODE_PRIVATE);
    }

    /** 返回收到几张。哪一张没下成就停在那里，下次接着来 */
    int poll() throws Exception {
        File conf = new File(dir, "config.json");
        if (conf.exists()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            copy(new FileInputStream(conf), o);
            JSONObject j = new JSONObject(o.toString("UTF-8"));
            if (sp.edit().putString("token", j.getString("token")).putLong("chat", j.getLong("chat")).commit()) conf.delete();
        }
        String token = sp.getString("token", "");
        if (token.isEmpty()) return 0;
        String api = "https://api.telegram.org/bot" + token;
        for (int n = 0; ; ) {
            JSONArray us = json(api + "/getUpdates?offset=" + sp.getLong("offset", 0) + "&timeout=0&allowed_updates=%5B%22message%22%5D").getJSONArray("result");
            if (us.length() == 0) return n;
            for (int i = 0; i < us.length(); i++) {
                JSONObject u = us.getJSONObject(i), m = u.optJSONObject("message");
                if (m != null && m.getJSONObject("chat").getLong("id") == sp.getLong("chat", 0)) {
                    long to = m.optLong("migrate_to_chat_id");
                    if (to != 0) { // 普通群升级成超级群会换群号，也告诉电脑一声
                        sp.edit().putLong("chat", to).apply();
                        dir.mkdirs();
                        try (OutputStream o = new FileOutputStream(new File(dir, "chat"))) { o.write(String.valueOf(to).getBytes("UTF-8")); }
                    }
                    try { if (take(api, token, m)) n++; }
                    catch (Refused e) { Log.w("YJSticker", "群里有张图收不了，跳过：" + e.getMessage()); }
                }
                sp.edit().putLong("offset", u.getLong("update_id") + 1).commit();
            }
        }
    }

    private boolean take(String api, String token, JSONObject m) throws Exception {
        String id = null, ext = ".jpg";
        JSONArray ps = m.optJSONArray("photo");
        JSONObject d = m.optJSONObject("document");
        if (ps != null) {
            int best = 0;
            for (int i = 0; i < ps.length(); i++) {
                JSONObject p = ps.getJSONObject(i);
                int a = p.getInt("width") * p.getInt("height");
                if (a > best) { best = a; id = p.getString("file_id"); }
            }
        } else if (d != null) {
            switch (d.optString("mime_type")) {
                case "image/jpeg": break;
                case "image/png": ext = ".png"; break;
                case "image/webp": ext = ".webp"; break;
                case "image/heic": case "image/heif": ext = ".heic"; break;
                default: return false;
            }
            id = d.getString("file_id");
        }
        if (id == null) return false;
        String name = new SimpleDateFormat("'tg-'yyyyMMdd-HHmmss-", Locale.US).format(new Date(m.getLong("date") * 1000)) + m.getLong("message_id");
        File orig = new File(dir, "orig"), photo = new File(dir, "photo"), part = new File(orig, name + ".part"), f = new File(orig, name + ext);
        orig.mkdirs();
        photo.mkdirs();
        String path = json(api + "/getFile?file_id=" + id).getJSONObject("result").getString("file_path");
        try (OutputStream o = new FileOutputStream(part)) { load("https://api.telegram.org/file/bot" + token + "/" + path, o); }
        if (!part.renameTo(f)) throw new Exception("存不下照片");
        // 贴纸做不出来不要紧，原图已经留下，电脑会再做一遍
        try { sticker(f, new File(photo, name + ".png")); } catch (Exception | OutOfMemoryError e) { Log.w("YJSticker", "这张先不上桌面 " + name, e); }
        return true;
    }

    /** 经典拍立得，尺寸和阴影跟电脑上 sync.py 做的一致：长边 330，四周留 30 */
    private static void sticker(File src, File dst) throws Exception {
        BitmapFactory.Options op = new BitmapFactory.Options();
        op.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(src.getPath(), op);
        int big = Math.max(op.outWidth, op.outHeight);
        if (big <= 0) throw new Exception("认不出这种图");
        op.inJustDecodeBounds = false;
        for (op.inSampleSize = 1; big / (op.inSampleSize * 2) >= 660; ) op.inSampleSize *= 2;
        Bitmap b = BitmapFactory.decodeFile(src.getPath(), op);
        if (b == null) throw new Exception("图解不开");
        Matrix r = new Matrix();
        int turn = new ExifInterface(src.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        r.postRotate(turn == 3 ? 180 : turn == 6 ? 90 : turn == 8 ? 270 : 0);
        float s = 330f / Math.max(b.getWidth(), b.getHeight());
        r.postScale(s, s);
        Bitmap im = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), r, true);
        int w = im.getWidth(), h = im.getHeight();
        Bitmap out = Bitmap.createBitmap(w + 34 + 60, h + 78 + 60, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFCF6);
        p.setShadowLayer(16, 0, 7, 0x80000000);
        c.drawRect(new RectF(30, 30, 30 + w + 34, 30 + h + 78), p);
        p.clearShadowLayer();
        c.drawBitmap(im, 47, 47, p);
        float x = 30 + (w + 34) / 2f, y = 30 + h + 33;
        Path t = new Path();
        t.moveTo(x, y + 27);
        t.cubicTo(x - 28, y + 8, x - 13, y - 9, x, y + 5);
        t.cubicTo(x + 13, y - 9, x + 28, y + 8, x, y + 27);
        p.setColor(0xFFF46E8C);
        c.drawPath(t, p);
        File part = new File(dst.getPath() + ".part");
        try (OutputStream o = new FileOutputStream(part)) { out.compress(Bitmap.CompressFormat.PNG, 100, o); }
        out.recycle();
        if (!part.renameTo(dst)) throw new Exception("存不下贴纸");
    }

    private static JSONObject json(String url) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        load(url, o);
        return new JSONObject(o.toString("UTF-8"));
    }

    /** 自己判断状态码：系统抛的异常会把网址写进日志，网址里有密钥 */
    private static void load(String url, OutputStream out) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        try {
            int code = c.getResponseCode();
            if (code == 400) throw new Refused("400");
            if (code != 200) throw new Exception("Telegram 返回 " + code);
            copy(c.getInputStream(), out);
        } finally { c.disconnect(); }
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] b = new byte[8192];
        try { for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n); } finally { in.close(); }
    }
}
