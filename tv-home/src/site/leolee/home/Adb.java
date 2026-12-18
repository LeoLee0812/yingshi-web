package site.leolee.home;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Base64;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.function.Consumer;
import javax.crypto.Cipher;

/**
 * 连本机的 adbd（127.0.0.1:5555）跑一条 shell 命令。
 * 普通 App 没权限调灯、强停别的 App，借本机 ADB 就有了，和电脑上 adb shell 一个级别。
 * 固件要授权的话，第一次连会弹「允许 USB 调试吗」，勾「始终允许」以后就不再问。
 * 协议参考 AOSP system/core/adb/protocol.txt。
 */
final class Adb {
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257;
    private static final int VERSION = 0x01000000, MAXDATA = 4096;
    /** SHA-1 的 DigestInfo 前缀：adbd 用 RSA_verify(NID_sha1) 校验，把 20 字节 token 当摘要 */
    private static final byte[] SHA1_PREFIX = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};

    private final Context ctx;
    private InputStream in;
    private OutputStream out;
    private static Handler queue;

    private Adb(Context ctx) { this.ctx = ctx; }

    /** 一条条排队在后台跑；没成隔 2 秒再试，最多 tries 次（刚开机时 adbd 可能还没起来）。done 在主线程收到输出，失败是 null */
    static synchronized void run(Context c, String cmd, int tries, Consumer<String> done) {
        if (queue == null) {
            HandlerThread t = new HandlerThread("home-adb");
            t.start();
            queue = new Handler(t.getLooper());
        }
        queue.post(() -> {
            String got = null;
            for (int i = 0; got == null && i < tries; i++) {
                try { got = new Adb(c).shell(cmd, 5555); }
                catch (Exception e) {
                    Log.w(UI.TAG, "本机 ADB 没跑成：" + e);
                    if (i + 1 < tries) try { Thread.sleep(2000); } catch (InterruptedException x) { break; }
                }
            }
            String s = got;
            if (done != null) UI.main.post(() -> done.accept(s));
        });
    }

    static void run(Context c, String cmd) { run(c, cmd, 3, null); }

    /** 跑命令，返回输出；连不上或没授权抛异常 */
    private String shell(String cmd, int port) throws Exception {
        Socket s = new Socket();
        s.connect(new InetSocketAddress("127.0.0.1", port), 3000);
        s.setSoTimeout(30000);
        in = s.getInputStream();
        out = s.getOutputStream();
        try {
            send(CNXN, VERSION, MAXDATA, "host::\0".getBytes("UTF-8"));
            boolean sentKey = false, signed = false;
            while (true) {
                int[] h = new int[6];
                byte[] data = read(h);
                if (h[0] == CNXN) break;
                if (h[0] != AUTH) throw new Exception("意外的报文");
                KeyPair kp = keys(); // 固件不要授权时走不到这里，也就不用花几秒生成钥匙
                if (!signed) {
                    send(AUTH, 2, 0, sign(kp.getPrivate(), data));
                    signed = true;
                } else if (!sentKey) {
                    // 签名没被认：把公钥发过去，投影仪上弹授权框，等用户点允许（最多 30 秒）
                    send(AUTH, 3, 0, pubKey((RSAPublicKey) kp.getPublic()));
                    sentKey = true;
                } else throw new Exception("没有授权");
            }
            send(OPEN, 1, 0, ("shell:" + cmd + "\0").getBytes("UTF-8"));
            ByteArrayOutputStream res = new ByteArrayOutputStream();
            while (true) {
                int[] h = new int[6];
                byte[] data = read(h);
                if (h[0] == WRTE) { res.write(data); send(OKAY, 1, h[1], new byte[0]); }
                else if (h[0] == CLSE) break;
            }
            return res.toString("UTF-8");
        } finally {
            try { s.close(); } catch (Exception ignored) { }
        }
    }

    private void send(int cmd, int a0, int a1, byte[] data) throws Exception {
        ByteBuffer b = ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        int sum = 0;
        for (byte x : data) sum += x & 0xff;
        b.putInt(cmd).putInt(a0).putInt(a1).putInt(data.length).putInt(sum).putInt(~cmd).put(data);
        out.write(b.array());
        out.flush();
    }

    private byte[] read(int[] h) throws Exception {
        byte[] head = readN(24);
        ByteBuffer b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 6; i++) h[i] = b.getInt();
        return readN(h[3]);
    }

    private byte[] readN(int n) throws Exception {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(buf, off, n - off);
            if (r < 0) throw new Exception("连接断了");
            off += r;
        }
        return buf;
    }

    private static byte[] sign(PrivateKey k, byte[] token) throws Exception {
        byte[] payload = new byte[SHA1_PREFIX.length + token.length];
        System.arraycopy(SHA1_PREFIX, 0, payload, 0, SHA1_PREFIX.length);
        System.arraycopy(token, 0, payload, SHA1_PREFIX.length, token.length);
        Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        c.init(Cipher.ENCRYPT_MODE, k);
        return c.doFinal(payload);
    }

    /** adbd 认的公钥格式：小端的 len、n0inv、n、rr、e，base64 后接名字 */
    private static byte[] pubKey(RSAPublicKey pk) throws Exception {
        int words = 64; // 2048 位
        BigInteger n = pk.getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = r32.subtract(n.mod(r32).modInverse(r32));
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(n);
        ByteBuffer b = ByteBuffer.allocate(4 + 4 + words * 4 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(words).putInt(n0inv.intValue());
        for (int i = 0; i < words; i++) b.putInt(n.shiftRight(32 * i).mod(r32).intValue());
        for (int i = 0; i < words; i++) b.putInt(rr.shiftRight(32 * i).mod(r32).intValue());
        b.putInt(pk.getPublicExponent().intValue());
        String s = Base64.encodeToString(b.array(), Base64.NO_WRAP) + " leo-home@projector\0";
        return s.getBytes("UTF-8");
    }

    /**
     * 电脑放过来的 files/adbkey（电脑连投影仪用的那把，PEM 格式）收进私有目录，收完删掉。
     * 正式版固件连本机 ADB 也要授权，跟电脑共用一把，投影仪上就只用点一次「允许」
     */
    static void adopt(Context c) {
        File f = new File(c.getExternalFilesDir(null), "adbkey");
        if (!f.exists()) return;
        try {
            byte[] der = Base64.decode(new String(readAll(f), "UTF-8").replaceAll("-----[^-]+-----|\\s", ""), Base64.DEFAULT);
            RSAPrivateKey k = (RSAPrivateKey) KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
            write(new File(c.getFilesDir(), "adbkey"), der);
            write(new File(c.getFilesDir(), "adbkey.pub"), (k.getModulus() + ",65537").getBytes("UTF-8")); // adb 生成的钥匙指数固定是 65537
            Log.i(UI.TAG, "跟电脑共用一把调试钥匙");
        } catch (Exception e) { Log.w(UI.TAG, "电脑给的钥匙没读懂", e); }
        f.delete();
    }

    /** 第一次生成一对 2048 位 RSA 钥匙，存在 App 私有目录里 */
    private KeyPair keys() throws Exception {
        File pri = new File(ctx.getFilesDir(), "adbkey"), pub = new File(ctx.getFilesDir(), "adbkey.pub");
        KeyFactory kf = KeyFactory.getInstance("RSA");
        if (pri.exists() && pub.exists()) {
            PrivateKey p = kf.generatePrivate(new PKCS8EncodedKeySpec(readAll(pri)));
            String[] parts = new String(readAll(pub), "UTF-8").split(",");
            RSAPublicKey q = (RSAPublicKey) kf.generatePublic(new RSAPublicKeySpec(new BigInteger(parts[0]), new BigInteger(parts[1])));
            return new KeyPair(q, p);
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        RSAPublicKey q = (RSAPublicKey) kp.getPublic();
        write(pri, kp.getPrivate().getEncoded());
        write(pub, (q.getModulus() + "," + q.getPublicExponent()).getBytes("UTF-8"));
        return kp;
    }

    private static byte[] readAll(File f) throws Exception {
        FileInputStream i = new FileInputStream(f);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[4096];
        int n;
        while ((n = i.read(b)) > 0) o.write(b, 0, n);
        i.close();
        return o.toByteArray();
    }

    private static void write(File f, byte[] d) throws Exception {
        FileOutputStream o = new FileOutputStream(f);
        o.write(d);
        o.close();
    }
}
