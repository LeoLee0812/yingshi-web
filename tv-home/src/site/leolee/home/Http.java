package site.leolee.home;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** 联网和读写文件的几个小动作 */
final class Http {
    private Http() { }

    static HttpURLConnection open(String url, String token) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("User-Agent", "our-album-tv");
        return c;
    }

    static void load(String url, String token, OutputStream out) throws Exception {
        HttpURLConnection c = open(url, token);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("对方返回 " + code);
            copy(c.getInputStream(), out);
        } finally { c.disconnect(); }
    }

    static byte[] bytes(String url, String token) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        load(url, token, o);
        return o.toByteArray();
    }

    static String text(String url, String token) throws Exception { return new String(bytes(url, token), "UTF-8"); }

    /** 先写到旁边再改名，中途断网断电都不会留下半截文件。size 小于 0 表示不核对大小 */
    static void save(String url, String token, File to, long size) throws Exception {
        File part = new File(to.getPath() + ".part");
        try (OutputStream o = new FileOutputStream(part)) { load(url, token, o); }
        if (size >= 0 && part.length() != size || !part.renameTo(to)) { part.delete(); throw new Exception("没下完整 " + to.getName()); }
    }

    static String read(File f) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        copy(new FileInputStream(f), o);
        return o.toString("UTF-8");
    }

    static void write(File f, String s) throws Exception {
        File part = new File(f.getPath() + ".part");
        try (OutputStream o = new FileOutputStream(part)) { o.write(s.getBytes("UTF-8")); }
        if (!part.renameTo(f)) throw new Exception("存不下 " + f.getName());
    }

    static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] b = new byte[16384];
        try { for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n); } finally { in.close(); }
    }
}
