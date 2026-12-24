package site.leolee.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/**
 * 群里发来的视频。封面跟照片放在一起（album/名字.jpg），所以照片墙和相册照常显示；片子放 files/video/名字.mp4。
 * files/clips.json 记着哪些是视频、各有几秒，相册 App 也看这个文件。
 * 盘小：给系统留出 300MB，不够就不下载，播的时候直接从云端放。
 */
final class Clips {
    private static final long SPARE = 300L << 20;
    private static final java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean();
    private static JSONObject all;
    private static long read = -1;

    private Clips() { }

    private static File list(Context c) { return new File(Store.dir(c, "."), "clips.json"); }

    static File file(Context c, String name) { return new File(Store.dir(c, "video"), name + ".mp4"); }

    /** 几秒，0 就是照片 */
    static synchronized int seconds(Context c, String name) {
        File f = list(c);
        if (all == null || f.lastModified() != read) {
            read = f.lastModified();
            try { all = f.exists() ? new JSONObject(Http.read(f)) : new JSONObject(); } catch (Exception e) { all = new JSONObject(); }
        }
        return all.optInt(name);
    }

    /** 云端现在有哪些视频。先写名单再下载，没下完也能从云端播。返回封面换了的有几张 */
    static int sync(Context c, JSONObject now, String url, String token) throws Exception {
        if (!busy.compareAndSet(false, true)) return 0; // 上一轮还在下
        try { return pull(c, now, url, token); } finally { busy.set(false); }
    }

    private static int pull(Context c, JSONObject now, String url, String token) throws Exception {
        if (!list(c).exists() && now.length() == 0) return 0;
        String s = now.toString();
        if (!list(c).exists() || !s.equals(Http.read(list(c)))) Http.write(list(c), s);
        File[] old = Store.dir(c, "video").listFiles();
        if (old != null) for (File f : old) if (!f.getName().endsWith(".mp4") || !now.has(f.getName().substring(0, f.getName().length() - 4))) f.delete();
        List<String> names = new ArrayList<>();
        for (java.util.Iterator<String> i = now.keys(); i.hasNext(); ) names.add(i.next());
        java.util.Collections.sort(names, java.util.Collections.reverseOrder()); // 新的先下
        int made = 0;
        for (String n : names) {
            File f = file(c, n);
            if (f.exists()) continue;
            if (f.getParentFile().getUsableSpace() < SPARE) { Log.i(UI.TAG, "盘不够了，视频 " + n + " 播的时候再从云端放"); break; }
            Http.save(url + "/p/video/" + n, token, f, -1);
            if (cover(c, n, f)) made++;
        }
        return made;
    }

    /** 云端的封面只有 320 宽，下载完从片子里截一张清楚的换上 */
    private static boolean cover(Context c, String name, File f) {
        MediaMetadataRetriever m = new MediaMetadataRetriever();
        File to = new File(Store.dir(c, "album"), name + ".jpg"), part = new File(to.getPath() + ".part");
        try {
            m.setDataSource(f.getPath());
            Bitmap b = m.getFrameAtTime(Math.min(1000000L, seconds(c, name) * 300000L));
            if (b == null) return false;
            try (OutputStream o = new FileOutputStream(part)) { b.compress(Bitmap.CompressFormat.JPEG, 90, o); }
            b.recycle();
            return part.renameTo(to);
        } catch (Exception | OutOfMemoryError e) { Log.w(UI.TAG, "封面没截出来 " + name, e); part.delete(); return false; }
        finally { try { m.release(); } catch (Exception ignored) { } }
    }
}
