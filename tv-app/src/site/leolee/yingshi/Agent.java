package site.leolee.yingshi;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 投影仪助手：在投影仪上开一个局域网接口（9988 端口），只接受那台 Mac（和本机）的请求。
 *   GET  /ping              设备信息
 *   GET  /apps              已装应用列表
 *   POST /install           请求体是 APK：存下来调起系统安装界面（电视上要点「安装」）
 *   POST /launch?pkg=包名   打开某个 App（pkg 为空就回到影视）
 *   POST /intent?action=…&cmp=包名/类名   按 action 或组件名打开任意页面（比如藏起来的原生设置）
 *   GET  /pkgs              全部包名（含没有桌面图标的系统应用）
 *   GET  /screenshot        截屏（JPEG）；第一次会在电视上弹「开始截取」，勾上「不再显示」以后就不用再点
 * 没有 ADB 那种系统权限：装 App 必须电视上确认，按键、输入这类也做不了。
 */
public class Agent {
    public static final int PORT = 9988;
    static final int REQ_CAPTURE = 7;

    private final Activity act;
    private volatile String allowHost = null;
    private ServerSocket server;
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private MediaProjection projection;
    private Handler capHandler;

    public Agent(Activity act) { this.act = act; }

    /** 只放行这台 Mac 的地址（影视站所在主机） */
    public void allow(String host) { allowHost = host; }

    public void start() {
        HandlerThread ht = new HandlerThread("capture");
        ht.start();
        capHandler = new Handler(ht.getLooper());
        new Thread(new Runnable() {
            public void run() {
                try {
                    server = new ServerSocket(PORT);
                    while (true) {
                        final Socket s = server.accept();
                        pool.execute(new Runnable() { public void run() { handle(s); } });
                    }
                } catch (Exception ignored) {
                }
            }
        }).start();
    }

    public void stop() {
        try { if (server != null) server.close(); } catch (Exception ignored) { }
        if (projection != null) projection.stop();
    }

    // ---------- 已装应用 ----------
    public JSONArray apps() {
        JSONArray arr = new JSONArray();
        PackageManager pm = act.getPackageManager();
        List<PackageInfo> list = pm.getInstalledPackages(0);
        for (PackageInfo p : list) {
            try {
                ApplicationInfo ai = p.applicationInfo;
                boolean launchable = pm.getLeanbackLaunchIntentForPackage(p.packageName) != null
                        || pm.getLaunchIntentForPackage(p.packageName) != null;
                if (!launchable) continue;
                JSONObject o = new JSONObject();
                o.put("pkg", p.packageName);
                o.put("label", String.valueOf(ai.loadLabel(pm)));
                o.put("version", p.versionName);
                o.put("system", (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0);
                o.put("mb", new File(ai.sourceDir).length() / 1048576);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        return arr;
    }

    public JSONObject info() throws Exception {
        JSONObject o = new JSONObject();
        o.put("model", Build.MODEL);
        o.put("device", Build.DEVICE);
        o.put("brand", Build.BRAND);
        o.put("sdk", Build.VERSION.SDK_INT);
        o.put("release", Build.VERSION.RELEASE);
        o.put("abi", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "");
        o.put("free", act.getFilesDir().getFreeSpace());
        o.put("agent", PORT);
        try { o.put("appVersion", act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName); } catch (Exception ignored) { }
        return o;
    }

    // ---------- HTTP ----------
    private void handle(Socket s) {
        try {
            s.setSoTimeout(60000);
            InetAddress ra = s.getInetAddress();
            String from = ra.getHostAddress();
            if (!ra.isLoopbackAddress() && (allowHost == null || !allowHost.equals(from))) {
                reply(s, 403, "application/json", "{\"error\":\"forbidden\"}".getBytes("UTF-8"));
                return;
            }
            InputStream in = s.getInputStream();
            String head = readHead(in);
            String[] lines = head.split("\r\n");
            String[] rl = lines[0].split(" ");
            String method = rl[0];
            String target = rl.length > 1 ? rl[1] : "/";
            long len = 0;
            for (String l : lines) {
                int i = l.indexOf(':');
                if (i > 0 && l.substring(0, i).trim().equalsIgnoreCase("content-length")) len = Long.parseLong(l.substring(i + 1).trim());
            }
            String path = target;
            Map<String, String> q = new HashMap<>();
            int qi = target.indexOf('?');
            if (qi >= 0) {
                path = target.substring(0, qi);
                for (String kv : target.substring(qi + 1).split("&")) {
                    int e = kv.indexOf('=');
                    if (e > 0) q.put(kv.substring(0, e), Uri.decode(kv.substring(e + 1)));
                }
            }

            if (path.equals("/ping")) { json(s, info()); return; }
            if (path.equals("/apps")) { json(s, new JSONObject().put("apps", apps())); return; }
            if (path.equals("/launch")) { json(s, launch(q.get("pkg"))); return; }
            if (path.equals("/intent")) { json(s, intent(q.get("action"), q.get("cmp"))); return; }
            if (path.equals("/pkgs")) {
                org.json.JSONArray a = new org.json.JSONArray();
                for (PackageInfo p : act.getPackageManager().getInstalledPackages(0)) a.put(p.packageName);
                json(s, new JSONObject().put("pkgs", a)); return;
            }
            if (path.equals("/install") && method.equals("POST")) { json(s, install(in, len)); return; }
            if (path.equals("/screenshot")) {
                byte[] jpg = screenshot();
                if (jpg == null) { reply(s, 409, "application/json", "{\"need\":\"consent\"}".getBytes("UTF-8")); return; }
                reply(s, 200, "image/jpeg", jpg);
                return;
            }
            reply(s, 404, "application/json", "{\"error\":\"not found\"}".getBytes("UTF-8"));
        } catch (Exception e) {
            try { reply(s, 500, "application/json", ("{\"error\":" + JSONObject.quote(String.valueOf(e)) + "}").getBytes("UTF-8")); } catch (Exception ignored) { }
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    private static String readHead(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c, m = 0;
        while ((c = in.read()) != -1) {
            b.write(c);
            m = (c == '\r' || c == '\n') ? m + 1 : 0;
            if (m == 4 || b.size() > 16384) break;
        }
        return b.toString("UTF-8");
    }

    private static void json(Socket s, JSONObject o) throws Exception {
        reply(s, 200, "application/json; charset=utf-8", o.toString().getBytes("UTF-8"));
    }

    private static void reply(Socket s, int code, String type, byte[] body) throws Exception {
        OutputStream out = s.getOutputStream();
        String h = "HTTP/1.1 " + code + " X\r\nContent-Type: " + type + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    // ---------- 打开 App ----------
    private JSONObject launch(String pkg) throws Exception {
        if (pkg == null || pkg.isEmpty()) pkg = act.getPackageName();
        PackageManager pm = act.getPackageManager();
        Intent it = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (it == null) it = pm.getLaunchIntentForPackage(pkg);
        if (it == null) return new JSONObject().put("ok", false).put("error", "no launcher");
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        act.startActivity(it);
        return new JSONObject().put("ok", true);
    }

    /** 按 action / 组件名直接打开某个页面，用来调出厂商藏起来的原生设置 */
    private JSONObject intent(String action, String cmp) throws Exception {
        Intent it = new Intent(action == null || action.isEmpty() ? Intent.ACTION_MAIN : action);
        if (cmp != null && !cmp.isEmpty()) {
            android.content.ComponentName c = android.content.ComponentName.unflattenFromString(cmp);
            if (c == null) return new JSONObject().put("ok", false).put("error", "bad cmp");
            it.setComponent(c);
        }
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { act.startActivity(it); } catch (Exception e) { return new JSONObject().put("ok", false).put("error", String.valueOf(e)); }
        return new JSONObject().put("ok", true);
    }

    // ---------- 装 APK ----------
    private JSONObject install(InputStream in, long len) throws Exception {
        if (len <= 0) return new JSONObject().put("ok", false).put("error", "empty");
        File f = new File(act.getCacheDir(), "push.apk");
        FileOutputStream fo = new FileOutputStream(f);
        byte[] buf = new byte[65536];
        long left = len;
        int n;
        while (left > 0 && (n = in.read(buf, 0, (int) Math.min(buf.length, left))) > 0) { fo.write(buf, 0, n); left -= n; }
        fo.close();
        if (left > 0) return new JSONObject().put("ok", false).put("error", "short body");
        PackageInfo pi = act.getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
        JSONObject r = new JSONObject().put("ok", true).put("bytes", len);
        if (pi != null) r.put("pkg", pi.packageName).put("version", pi.versionName);
        // 安卓 8 起要先允许「影视」安装未知来源应用：没允许就打开那个设置页
        if (Build.VERSION.SDK_INT >= 26 && !act.getPackageManager().canRequestPackageInstalls()) {
            Intent st = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.getPackageName()));
            st.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(st);
            return r.put("ok", false).put("need", "unknown-sources");
        }
        Intent it = new Intent(Intent.ACTION_VIEW);
        it.setDataAndType(Uri.parse("content://" + ApkProvider.AUTH + "/push.apk"), "application/vnd.android.package-archive");
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        act.startActivity(it);
        return r;
    }

    // ---------- 截屏 ----------
    /** 还没授权就在电视上弹授权框，返回 null */
    private byte[] screenshot() throws Exception {
        if (projection == null) {
            act.runOnUiThread(new Runnable() {
                public void run() {
                    MediaProjectionManager mpm = (MediaProjectionManager) act.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                    act.startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
                }
            });
            return null;
        }
        DisplayMetrics dm = new DisplayMetrics();
        ((WindowManager) act.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
        int w = dm.widthPixels, h = dm.heightPixels;
        ImageReader reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        VirtualDisplay vd = projection.createVirtualDisplay("yingshi-cap", w, h, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, capHandler);
        Image img = null;
        try {
            for (int i = 0; i < 40 && img == null; i++) { Thread.sleep(100); img = reader.acquireLatestImage(); }
            if (img == null) throw new Exception("no frame");
            Image.Plane p = img.getPlanes()[0];
            ByteBuffer bb = p.getBuffer();
            int rowPad = p.getRowStride() - p.getPixelStride() * w;
            Bitmap bmp = Bitmap.createBitmap(w + rowPad / p.getPixelStride(), h, Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(bb);
            Bitmap crop = Bitmap.createBitmap(bmp, 0, 0, w, h);
            int tw = Math.min(1280, w);
            Bitmap small = Bitmap.createScaledBitmap(crop, tw, h * tw / w, true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            small.compress(Bitmap.CompressFormat.JPEG, 82, out);
            return out.toByteArray();
        } finally {
            if (img != null) img.close();
            vd.release();
            reader.close();
        }
    }

    /** MainActivity.onActivityResult 转过来：用户同意截屏 */
    public void onCaptureResult(int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null) return;
        MediaProjectionManager mpm = (MediaProjectionManager) act.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projection = mpm.getMediaProjection(resultCode, data);
    }
}
