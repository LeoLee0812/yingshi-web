package site.leolee.screen;

import android.content.ClipData;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Base64;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Semaphore;

/**
 * 投影仪这头的抓屏和遥控小程序，不是 App：电脑用 adb 推一个 dex 过来，app_process 直接跑，断开就退出，不常驻。
 * 投影仪没有硬件编码器，H264 只能软压，又慢又卡；所以让显卡把画面缩小，逐帧压成 JPEG，画面没变就一帧都不发。
 * 标准输出：[4 字节长度][内容]…，内容是 JPEG，或者一段 JSON：{w, h 图多大，q 画面四个角在图里的位置}
 * 标准输入，一行一条：
 *   a              收到一帧了，可以再发（同时最多两帧在路上，网慢时丢帧，不攒延迟）
 *   k 扫描码 1|0   遥控器按下、松开。写进红外接收器的输入节点，跟真按遥控器走同一条路
 *   t d|m|u x y    手指按下、移动、抬起，x y 是 0 到 1
 *   s base64       把文字粘进正选中的输入框
 */
public final class Main {
    private static final String REMOTE = "MStar Smart TV IR Receiver";
    private static final Semaphore credit = new Semaphore(2);
    private static final Object lock = new Object();
    private static boolean fresh;
    private static FileOutputStream remote;
    private static final Set<Integer> held = new HashSet<>();
    private static Object input;
    private static Method inject;
    private static long downAt;

    public static void main(String[] a) throws Exception {
        OutputStream out = new FileOutputStream(FileDescriptor.out);
        System.setOut(System.err); // 标准输出只走画面，别的话都去标准错误
        int w = Integer.parseInt(a[0]), h = w * 9 / 16, q = Integer.parseInt(a[1]);

        input = Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null);
        inject = input.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
        try { remote = new FileOutputStream(node(REMOTE)); } catch (Exception e) { System.err.println("遥控节点打不开，改用系统按键：" + e); }

        Thread t = new Thread(Main::listen, "input");
        t.start();

        ByteArrayOutputStream jpg = new ByteArrayOutputStream(1 << 17);
        HandlerThread ht = new HandlerThread("frames");
        ht.start();
        Handler hand = new Handler(ht.getLooper());
        String angle = null;
        ImageReader reader = null;
        IBinder screen = null;
        Bitmap b = null;
        Rect cut = null;
        int cw = 0, ch = 0;
        long grab = 0, pack = 0, looked = 0;
        int count = 0;
        for (;;) {
            credit.acquire();
            Image im = null;
            while (im == null) {
                long now = SystemClock.uptimeMillis();
                if (angle == null || now - looked > 5000) { // 重新校正过就再量一遍
                    looked = now;
                    String g = angles();
                    if (!g.equals(angle)) {
                        angle = g;
                        if (screen != null) { control("destroyDisplay", screen); reader.close(); }
                        float[] q4 = corners(hand, w, h); // 四个角，0 到 1
                        float x0 = 1, y0 = 1, x1 = 0, y1 = 0;
                        for (int i = 0; i < 8; i += 2) { x0 = Math.min(x0, q4[i]); x1 = Math.max(x1, q4[i]); y0 = Math.min(y0, q4[i + 1]); y1 = Math.max(y1, q4[i + 1]); }
                        cw = w;
                        ch = h;
                        int l = (int) (x0 * cw), t0 = (int) (y0 * ch);
                        cut = new Rect(l, t0, Math.min(cw, (int) Math.ceil(x1 * cw)), Math.min(ch, (int) Math.ceil(y1 * ch)));
                        StringBuilder m = new StringBuilder("{\"w\":" + cut.width() + ",\"h\":" + cut.height() + ",\"q\":[");
                        for (int i = 0; i < 8; i++) m.append(i > 0 ? "," : "").append(i % 2 == 0 ? q4[i] * cw - cut.left : q4[i] * ch - cut.top);
                        send(out, m.append("]}").toString().getBytes("UTF-8"));
                        reader = ImageReader.newInstance(cw, ch, PixelFormat.RGBA_8888, 3);
                        reader.setOnImageAvailableListener(r -> { synchronized (lock) { fresh = true; lock.notify(); } }, hand);
                        screen = display(reader.getSurface(), cw, ch, 0);
                        b = null;
                    }
                }
                synchronized (lock) { if (!fresh) lock.wait(1000); if (!fresh) continue; fresh = false; }
                im = reader.acquireLatestImage();
            }
            long t1 = SystemClock.uptimeMillis();
            Image.Plane p = im.getPlanes()[0];
            if (b == null) b = Bitmap.createBitmap(p.getRowStride() / p.getPixelStride(), ch, Bitmap.Config.ARGB_8888);
            b.copyPixelsFromBuffer(p.getBuffer());
            im.close();
            Bitmap c = Bitmap.createBitmap(b, cut.left, cut.top, cut.width(), cut.height());
            long t2 = SystemClock.uptimeMillis();
            jpg.reset();
            c.compress(Bitmap.CompressFormat.JPEG, q, jpg);
            if (c != b) c.recycle();
            grab += t2 - t1;
            pack += SystemClock.uptimeMillis() - t2;
            if (a.length > 2 && ++count % 20 == 0) { System.err.println(cut + " 取图 " + grab / 20 + " 毫秒，压缩 " + pack / 20 + " 毫秒"); grab = pack = 0; }
            send(out, jpg.toByteArray());
        }
    }

    private static void send(OutputStream out, byte[] d) throws Exception {
        byte[] m = new byte[d.length + 4];
        for (int i = 0; i < 4; i++) m[i] = (byte) (d.length >> (24 - 8 * i));
        System.arraycopy(d, 0, m, 4, d.length);
        out.write(m);
        out.flush();
    }

    // ---------- 梯形校正 ----------
    // 开着梯形校正时，系统把每块屏的画面都掰歪了再给，虚拟屏也一样；系统截屏是正的，但一张要 0.2 秒。
    // 所以照样用虚拟屏抓歪的，把四个角的位置告诉网页，由网页掰正，投影仪不多干活。

    private static String angles() {
        StringBuilder s = new StringBuilder();
        try {
            Method get = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            for (String k : new String[] {"vendor.formovie.keystone.angh", "vendor.formovie.keystone.angv", "vendor.formovie.keystone.angz", "vendor.mstar.trapezoid.enable"}) s.append(get.invoke(null, k)).append(',');
        } catch (Exception ignored) { }
        return s.toString();
    }

    /** 在一块谁也看不见的虚拟屏上放一张白图，看它被掰成什么样，量出左上、右上、右下、左下四个角。
     *  校正挪的是固定的像素数，不按比例来，所以一定要用抓图时一样的尺寸量 */
    private static float[] corners(Handler hand, int w, int h) throws Exception {
        float[] whole = {0, 0, 1, 0, 1, 1, 0, 1};
        int stack = 7788;
        ImageReader r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
        Class<?> sc = Class.forName("android.view.SurfaceControl"), sb = Class.forName("android.view.SurfaceControl$Builder"), ss = Class.forName("android.view.SurfaceSession");
        Object b = sb.getConstructor(ss).newInstance(ss.getConstructor().newInstance());
        sb.getMethod("setName", String.class).invoke(b, "leo-white");
        sb.getMethod("setSize", int.class, int.class).invoke(b, 1920, 1080);
        sb.getMethod("setFormat", int.class).invoke(b, PixelFormat.RGBA_8888);
        Object white = sb.getMethod("build").invoke(b);
        IBinder d = null;
        try {
            sc.getMethod("openTransaction").invoke(null);
            try {
                sc.getMethod("setLayerStack", int.class).invoke(white, stack);
                sc.getMethod("setLayer", int.class).invoke(white, 1);
                sc.getMethod("show").invoke(white);
            } finally { sc.getMethod("closeTransaction").invoke(null); }
            Surface s = Surface.class.getConstructor().newInstance();
            Surface.class.getMethod("copyFrom", sc).invoke(s, white);
            d = display(r.getSurface(), w, h, stack);
            for (int k = 0; k < 6; k++) {
                android.graphics.Canvas c = s.lockCanvas(null);
                c.drawColor(0xFFFFFFFF);
                s.unlockCanvasAndPost(c);
                Thread.sleep(150);
                Image im = r.acquireLatestImage();
                if (im == null) continue;
                float[] q = measure(im, w, h);
                im.close();
                if (q != null) return q;
            }
            System.err.println("四个角没量出来，当没校正");
        } catch (Exception e) { System.err.println("四个角没量出来，当没校正：" + (e.getCause() != null ? e.getCause() : e)); }
        finally {
            if (d != null) control("destroyDisplay", d);
            sc.getMethod("destroy").invoke(white);
            r.close();
        }
        return whole;
    }

    private static float[] measure(Image im, int w, int h) {
        Image.Plane p = im.getPlanes()[0];
        java.nio.ByteBuffer d = p.getBuffer();
        int[] best = {Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE};
        float[] q = new float[8];
        int n = 0;
        byte[] line = new byte[w * 4];
        for (int y = 0; y < h; y++) {
            d.position(y * p.getRowStride());
            d.get(line);
            for (int x = 0; x < w; x++) {
                if ((line[x * 4] & 255) < 128) continue;
                n++;
                int a = x + y, m = x - y;
                if (a < best[0]) { best[0] = a; q[0] = x; q[1] = y; }
                if (m > best[1]) { best[1] = m; q[2] = x + 1; q[3] = y; }
                if (a > best[2]) { best[2] = a; q[4] = x + 1; q[5] = y + 1; }
                if (m < best[3]) { best[3] = m; q[6] = x; q[7] = y + 1; }
            }
        }
        if (n < w * h / 20) return null;
        for (int i = 0; i < 8; i++) q[i] /= i % 2 == 0 ? w : h;
        return q;
    }

    private static void control(String m, IBinder d) throws Exception { Class.forName("android.view.SurfaceControl").getMethod(m, IBinder.class).invoke(null, d); }

    /** 开一块虚拟屏，照着某一叠图层画，0 是主屏。用的是系统隐藏接口，跟 screenrecord 一样 */
    private static IBinder display(Surface s, int w, int h, int stack) throws Exception {
        Class<?> c = Class.forName("android.view.SurfaceControl");
        IBinder d = (IBinder) c.getMethod("createDisplay", String.class, boolean.class).invoke(null, "leo-screen", true);
        c.getMethod("openTransaction").invoke(null);
        try {
            c.getMethod("setDisplaySurface", IBinder.class, Surface.class).invoke(null, d, s);
            c.getMethod("setDisplayProjection", IBinder.class, int.class, Rect.class, Rect.class).invoke(null, d, 0, new Rect(0, 0, 1920, 1080), new Rect(0, 0, w, h));
            c.getMethod("setDisplayLayerStack", IBinder.class, int.class).invoke(null, d, stack);
        } finally { c.getMethod("closeTransaction").invoke(null); }
        return d;
    }

    // ---------- 遥控 ----------

    private static void listen() {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(FileDescriptor.in)))) {
            for (String l; (l = r.readLine()) != null; ) {
                String[] p = l.split(" ");
                try {
                    switch (p[0]) {
                        case "a": if (credit.availablePermits() < 2) credit.release(); break;
                        case "k": key(Integer.parseInt(p[1]), p[2].equals("1")); break;
                        case "t": touch(p[1].charAt(0), Float.parseFloat(p[2]) * 1920, Float.parseFloat(p[3]) * 1080); break;
                        case "s": paste(new String(Base64.decode(p[1], 0), "UTF-8")); break;
                        default:
                    }
                } catch (Exception e) { System.err.println("这条没办成 " + p[0] + "：" + (e.getCause() != null ? e.getCause() : e)); }
            }
        } catch (Exception ignored) { }
        // 断开了：按着没松的键松掉，然后退出
        for (int k : held.toArray(new Integer[0])) try { key(k, false); } catch (Exception ignored) { }
        System.exit(0);
    }

    /** /proc/bus/input/devices 不给看，问 getevent */
    private static String node(String name) throws Exception {
        String path = "";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new ProcessBuilder("getevent", "-p").redirectErrorStream(true).start().getInputStream()))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("add device")) path = l.substring(l.indexOf("/dev/"));
                if (l.contains("\"" + name + "\"")) return path;
            }
        }
        throw new Exception("没有 " + name);
    }

    private static void key(int scan, boolean down) throws Exception {
        if (down) held.add(scan); else held.remove(scan);
        if (remote != null) {
            byte[] e = new byte[32]; // 32 位系统的 input_event 是 16 字节：时间 8，类型 2，编号 2，值 4；后面跟一条同步
            e[8] = 1; e[10] = (byte) scan; e[11] = (byte) (scan >> 8); e[12] = (byte) (down ? 1 : 0);
            remote.write(e);
            return;
        }
        int k = scan == 103 ? 19 : scan == 108 ? 20 : scan == 105 ? 21 : scan == 106 ? 22 : scan == 28 ? 23 : scan == 158 ? 4 : scan == 102 ? 3 : scan == 139 ? 82 : scan == 115 ? 24 : scan == 114 ? 25 : 164;
        press(k, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP);
    }

    private static void press(int k, int action) throws Exception {
        long t = SystemClock.uptimeMillis();
        inject.invoke(input, new KeyEvent(t, t, action, k, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD), 0);
    }

    private static void touch(char a, float x, float y) throws Exception {
        long t = SystemClock.uptimeMillis();
        if (a == 'd') downAt = t;
        MotionEvent e = MotionEvent.obtain(downAt, t, a == 'd' ? MotionEvent.ACTION_DOWN : a == 'm' ? MotionEvent.ACTION_MOVE : MotionEvent.ACTION_UP, x, y, a == 'u' ? 0 : 1, 1, 0, 1, 1, 0, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        inject.invoke(input, e, 0);
        e.recycle();
    }

    /** 放进剪贴板再粘贴，中文韩文都行 */
    private static void paste(String s) throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "clipboard");
        Object c = Class.forName("android.content.IClipboard$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
        c.getClass().getMethod("setPrimaryClip", ClipData.class, String.class).invoke(c, ClipData.newPlainText("", s), "com.android.shell");
        press(279, KeyEvent.ACTION_DOWN);
        press(279, KeyEvent.ACTION_UP);
    }
}
