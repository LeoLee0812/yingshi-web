package site.leolee.hangul;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URL;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONObject;

/**
 * 说一句话变成文字：录遥控器麦克风 → 松开语音键（或停顿一下）结束 → 发给家里电脑上的识别服务。
 * 遥控器只有按住语音键时才送声音，所以先等声音来，等不到就提示按住语音键。
 * 录音只放在内存里，识别完就丢。回调都在主线程。
 */
class Dictation {
    static final int ERR_MIC = 1, ERR_NET = 2, ERR_ASR = 3, ERR_SILENT = 4;
    static final int PORT = 5297;
    private static final String TAG = "HangulVoice";
    private static final int RATE = 16000, FRAME = RATE / 10; // 100ms 一帧

    interface Listener {
        void onLevel(float level); // 0~1，给音量条用
        void onSpeech(); // 遥控器的声音来了
        void onThinking();
        void onText(String text); // 没听清就是空字符串
        void onError(int code);
    }

    private final Context ctx;
    private final Listener out;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stop, cancelled, held;
    private volatile long stopAt = Long.MAX_VALUE;
    /** 正在录音的那一个，按键守护靠它判断语音键归谁 */
    private static volatile Dictation recording;
    private final AudioManager.OnAudioFocusChangeListener focus = change -> { };

    private Dictation(Context c, Listener l) { ctx = c.getApplicationContext(); out = l; }

    static Dictation start(Context c, String lang, Listener l) {
        Dictation d = new Dictation(c, l);
        recording = d;
        Bridge.dictating(d.ctx, true);
        new Thread(() -> d.run(lang), "dictation").start();
        return d;
    }

    /** 语音键按下：正在录的话就改成「按住说」，返回是否接管 */
    static boolean keyDown() {
        Dictation d = recording;
        if (d == null) return false;
        d.held = true;
        d.stopAt = Long.MAX_VALUE;
        return true;
    }

    /** 语音键松开：再多收 0.5 秒蓝牙里没到的尾巴 */
    static void keyUp() {
        Dictation d = recording;
        if (d != null && d.held) d.stopAt = android.os.SystemClock.uptimeMillis() + 500;
    }

    /** 不等停顿，马上拿已经录到的去识别 */
    void stop() { stop = true; }

    /** 放弃这次，之后不会再有回调 */
    void cancel() { cancelled = true; stop = true; }

    private void post(Runnable r) { main.post(() -> { if (!cancelled) r.run(); }); }

    private void run(String lang) {
        // 边录边找电脑、预热模型，说完就能马上识别
        Thread warm = new Thread(() -> {
            try { request(ctx, "/warm", new byte[0], 3000); } catch (IOException ignored) { }
        }, "dictation-warm");
        warm.start();
        byte[] pcm;
        try { pcm = record(); } finally { if (recording == this) { recording = null; Bridge.dictating(ctx, false); } }
        if (cancelled || pcm == null) return;
        if (pcm.length == 0) { post(() -> out.onText("")); return; }
        post(out::onThinking);
        try {
            warm.join(8000);
            String text = recognize(ctx, pcm, lang);
            post(() -> out.onText(text));
        } catch (InterruptedException ignored) {
        } catch (NoHost e) {
            post(() -> out.onError(ERR_NET));
        } catch (Exception e) {
            Log.w(TAG, "识别失败", e);
            post(() -> out.onError(ERR_ASR));
        }
    }

    /** 返回 null 表示麦克风打不开（已经报过错），空数组表示没人说话 */
    private byte[] record() {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        AudioRecord rec = null;
        am.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE);
        try {
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE * 2));
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("打不开录音设备");
            rec.startRecording();
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException("录音没开始");

            ByteArrayOutputStream all = new ByteArrayOutputStream();
            Endpointer ep = new Endpointer();
            StringBuilder levels = new StringBuilder();
            short[] buf = new short[FRAME];
            boolean told = false;
            int frames = 0;
            // 没声音时驱动吐静音比实际时间快一倍，等待时长只能看时钟
            long begin = android.os.SystemClock.uptimeMillis();
            while (!stop) {
                int got = 0;
                while (got < FRAME && !stop) {
                    int n = rec.read(buf, got, FRAME - got);
                    if (n <= 0) throw new IllegalStateException("读不到声音 " + n);
                    got += n;
                }
                // 刚打开的头两帧是驱动里残留的一声杂音；真正的声音来之前的静音也不要
                if (++frames <= 2) java.util.Arrays.fill(buf, (short) 0);
                if (told || Endpointer.rms(buf) >= 1) for (int i = 0; i < got; i++) { all.write(buf[i]); all.write(buf[i] >> 8); }
                if (got < FRAME) break;
                double rms = Endpointer.rms(buf);
                levels.append(Math.round(rms)).append(',');
                long now = android.os.SystemClock.uptimeMillis();
                boolean end = (told || rms >= 1) && ep.feed(rms);
                if (!told && rms < 1) end = now - begin > (held ? 15000 : 8000);
                float bar = ep.level(rms);
                post(() -> out.onLevel(bar));
                if (!told && rms >= 1) { told = true; post(out::onSpeech); }
                // 按住说话时以松手为准，不看停顿；最长 15 秒
                if (held ? now >= stopAt || now - begin > 15000 : end) break;
            }
            // 只记音量数字，方便以后调灵敏度，不记内容
            Log.i(TAG, "设备=" + (rec.getRoutedDevice() == null ? "无" : rec.getRoutedDevice().getType())
                    + " 开口=" + ep.spoke() + " 按住=" + held + " 手动结束=" + stop + " 音量=" + levels);
            if (cancelled) return null;
            if (ep.silent()) { post(() -> out.onError(ERR_SILENT)); return null; }
            // 自动判断没听到开口就不送去识别；自己按 OK 结束的，信用户的
            return ep.spoke() || stop || held ? all.toByteArray() : new byte[0];
        } catch (RuntimeException e) {
            Log.w(TAG, "录音失败", e);
            post(() -> out.onError(ERR_MIC));
            return null;
        } finally {
            if (rec != null) { try { rec.stop(); } catch (IllegalStateException ignored) { } rec.release(); }
            am.abandonAudioFocus(focus);
        }
    }

    // ---------- 和电脑通信 ----------

    static class NoHost extends IOException { NoHost() { super("找不到电脑"); } }

    static String recognize(Context c, byte[] pcm, String lang) throws Exception {
        return new JSONObject(request(c, "/asr?lang=" + lang, pcm, 35000)).getString("text");
    }

    /** 先用上次的地址，连不上（电脑换了 IP）就重新扫一遍局域网 */
    private static String request(Context c, String path, byte[] body, int timeout) throws IOException {
        SharedPreferences sp = c.getSharedPreferences("voice", Context.MODE_PRIVATE);
        String host;
        synchronized (Dictation.class) {
            host = sp.getString("host", null);
            if (host == null || !ping(host)) {
                host = scan();
                if (host == null) throw new NoHost();
                sp.edit().putString("host", host).apply();
            }
        }
        return http(host, path, body, timeout);
    }

    private static boolean ping(String host) {
        try { return http(host, "/ping", null, 1500).contains("hangul-voice"); } catch (IOException e) { return false; }
    }

    private static String http(String host, String path, byte[] body, int timeout) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + host + ":" + PORT + path).openConnection(java.net.Proxy.NO_PROXY);
        try {
            c.setConnectTimeout(1500);
            c.setReadTimeout(timeout);
            if (body != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream o = c.getOutputStream()) { o.write(body); }
            }
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] t = new byte[4096];
                for (int n; (n = in.read(t)) > 0; ) b.write(t, 0, n);
            }
            return b.toString("UTF-8");
        } finally { c.disconnect(); }
    }

    /** 逐个试本机所在网段的每个地址，跳过梯子的虚拟网卡 */
    private static String scan() {
        Set<String> nets = new LinkedHashSet<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isPointToPoint()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address && a.isSiteLocalAddress())
                        nets.add(a.getHostAddress().replaceAll("\\d+$", ""));
            }
        } catch (IOException ignored) { }
        AtomicReference<String> hit = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(48);
        for (String net : nets) for (int i = 1; i < 255; i++) {
            String host = net + i;
            pool.execute(() -> {
                if (hit.get() != null) return;
                try (Socket s = new Socket()) { s.connect(new InetSocketAddress(host, PORT), 600); } catch (IOException e) { return; }
                if (ping(host)) hit.compareAndSet(null, host);
            });
        }
        pool.shutdown();
        try { pool.awaitTermination(15, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        pool.shutdownNow();
        return hit.get();
    }
}
