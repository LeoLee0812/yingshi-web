package site.leolee.hangul;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 问云端相册「有没有人比心、发照片」：亮着屏时每 15 秒问一次，回来的只有几十个字节；待机时不问。
 * 地址和钥匙由电脑头一次放到 files/cloud.json（跟「一键清理」同一份），读进私有目录后删掉。
 * 结果交回主线程：比心给 Hearts 飘爱心，照片给 Island 在右下角弹一下。
 */
class Pulse {
    interface Sink {
        void hearts(String from, int n);
        void photos(String from, int n, Bitmap thumb);
    }

    private static final long EVERY = 15000;
    private final Context ctx;
    private final Sink sink;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("pulse");
    private final Handler bg;
    private final SharedPreferences sp;
    private long since; // 上次问到云端的哪个时间，第一次问只记时间不放旧的

    Pulse(Context c, Sink s) {
        ctx = c;
        sink = s;
        sp = c.getSharedPreferences("cloud", Context.MODE_PRIVATE);
        thread.start();
        bg = new Handler(thread.getLooper());
    }

    void start() { bg.removeCallbacks(tick); bg.post(tick); }

    void stop() { bg.removeCallbacksAndMessages(null); thread.quitSafely(); }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            try { if (((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).isInteractive()) poll(); }
            catch (Throwable e) { Log.w("HangulPulse", "这次没问成：" + e); }
            bg.postDelayed(this, EVERY);
        }
    };

    private void poll() throws Exception {
        File conf = new File(ctx.getExternalFilesDir(null), "cloud.json");
        if (conf.exists()) {
            JSONObject j = new JSONObject(new String(read(new FileInputStream(conf)), "UTF-8"));
            if (sp.edit().putString("url", j.getString("url")).putString("token", j.getString("token")).commit()) conf.delete();
        }
        String url = sp.getString("url", ""), token = sp.getString("token", "");
        if (url.isEmpty()) return;
        JSONObject r = new JSONObject(new String(get(url + "/api/pulse?since=" + since, token), "UTF-8"));
        boolean first = since == 0;
        since = r.getLong("now");
        if (first) return;
        JSONArray es = r.getJSONArray("events");
        int hearts = 0, photos = 0;
        String heartFrom = "", photoFrom = "", last = null;
        for (int i = 0; i < es.length(); i++) {
            JSONObject e = es.getJSONObject(i);
            since = Math.max(since, e.getLong("t"));
            if ("heart".equals(e.optString("kind"))) { hearts += Math.max(1, e.optInt("n", 1)); heartFrom = e.optString("from"); }
            else if ("photo".equals(e.optString("kind"))) { photos++; photoFrom = e.optString("from"); last = e.optString("name"); }
        }
        if (hearts + photos > 0) Log.i("HangulPulse", "比心 " + hearts + "，照片 " + photos);
        if (hearts > 0) { final String f = heartFrom; final int n = hearts; ui.post(() -> sink.hearts(f, n)); }
        if (photos > 0) {
            Bitmap thumb = null;
            try { if (last != null && last.matches("[\\w-]{1,80}")) thumb = thumb(get(url + "/p/thumb/" + last, token)); }
            catch (Throwable e) { Log.w("HangulPulse", "缩略图没拿到：" + e); }
            final String f = photoFrom; final int n = photos; final Bitmap b = thumb;
            ui.post(() -> sink.photos(f, n, b));
        }
    }

    /** 720 宽的小图再缩到 200 上下，弹窗里只占一小块 */
    private static Bitmap thumb(byte[] b) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        o.inJustDecodeBounds = false;
        o.inSampleSize = 1;
        while (Math.min(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= 200) o.inSampleSize *= 2;
        return BitmapFactory.decodeByteArray(b, 0, b.length, o);
    }

    private static byte[] get(String url, String token) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("User-Agent", "our-album-tv");
        try {
            if (c.getResponseCode() != 200) throw new Exception("云端返回 " + c.getResponseCode());
            return read(c.getInputStream());
        } finally { c.disconnect(); }
    }

    private static byte[] read(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[4096];
        try { for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n); } finally { in.close(); }
        return o.toByteArray();
    }
}
