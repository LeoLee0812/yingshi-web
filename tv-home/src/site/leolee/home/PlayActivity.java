package site.leolee.home;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.VideoView;
import java.io.File;
import java.util.Collections;
import java.util.Map;

/**
 * 全屏播一段群里的视频，桌面和相册都叫它。确认暂停，左右快退快进 5 秒，返回退出，放完自己退出。
 * 本机有就放本机的，没下载就从云端边下边放。
 */
public class PlayActivity extends Activity {
    private VideoView video;
    private Bar bar;
    private MediaPlayer player;
    private int at; // 切出去再回来接着放

    static void open(Context c, String name) {
        c.startActivity(new Intent(c, PlayActivity.class).putExtra("name", name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        UI.init(this);
        String name = String.valueOf(getIntent().getStringExtra("name"));
        if (!name.matches("[\\w-]{1,80}")) { finish(); return; }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundColor(0xFF000000);
        video = new VideoView(this);
        f.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        bar = new Bar(this);
        f.addView(bar, new FrameLayout.LayoutParams(-1, -1));
        setContentView(f);
        video.setFocusable(false); // 按键都归这一页管
        video.setOnPreparedListener(m -> { player = m; bar.ready = true; bar.show(); });
        video.setOnCompletionListener(m -> finish());
        video.setOnErrorListener((m, what, extra) -> {
            Log.w(UI.TAG, "视频放不了 " + name + " " + what + "/" + extra);
            android.widget.Toast.makeText(this, Lang.t("这段视频放不了，看看网络", "영상을 재생할 수 없어요. 네트워크를 확인해 주세요"), android.widget.Toast.LENGTH_LONG).show();
            finish();
            return true;
        });
        File local = Clips.file(this, name);
        if (local.exists()) video.setVideoPath(local.getPath());
        else {
            SharedPreferences sp = getSharedPreferences("cloud", MODE_PRIVATE);
            Map<String, String> h = Collections.singletonMap("Authorization", "Bearer " + sp.getString("token", ""));
            video.setVideoURI(Uri.parse(sp.getString("url", "") + "/p/video/" + name), h);
        }
        video.start();
    }

    @Override protected void onPause() { super.onPause(); if (video != null) { at = video.getCurrentPosition(); video.pause(); } }
    @Override protected void onResume() { super.onResume(); if (at > 0) { video.seekTo(at); video.start(); at = 0; } }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); recreate(); }

    @Override
    public boolean onKeyDown(int k, KeyEvent e) {
        boolean left = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_MEDIA_REWIND, right = k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
        if (left || right) {
            if (!bar.ready) return true;
            int to = Math.max(0, Math.min(video.getDuration() - 500, video.getCurrentPosition() + (left ? -5000 : 5000)));
            if (player != null) player.seekTo(to, MediaPlayer.SEEK_CLOSEST); else video.seekTo(to);
            bar.show();
            return true;
        }
        if (UI.ok(k) || k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (e.getRepeatCount() == 0 && bar.ready) { if (video.isPlaying()) video.pause(); else video.start(); bar.show(); }
            return true;
        }
        return super.onKeyDown(k, e);
    }

    /** 底下的进度条，动一下遥控器出来 3 秒；暂停时一直在 */
    private final class Bar extends View {
        boolean ready;
        private long until;
        private final Paint p = UI.paint(), t = UI.text(30, 0xFFFFFFFF, true);

        Bar(Context c) { super(c); }

        void show() { until = SystemClock.uptimeMillis() + 3000; invalidate(); }

        private String clock(int ms) { int s = ms / 1000; return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60; }

        @Override
        protected void onDraw(Canvas c) {
            c.scale(getWidth() / (float) UI.W, getHeight() / (float) UI.H);
            if (!ready) { // 等着：三个点轮流亮
                for (int i = 0; i < 3; i++) { p.setColor(UI.fade(0xFFFFFFFF, 0.3f + 0.6f * (float) Math.max(0, Math.sin(SystemClock.uptimeMillis() / 220.0 - i)))); c.drawCircle(UI.W / 2f + (i - 1) * 44, UI.H / 2f, 11, p); }
                postInvalidateDelayed(60);
                return;
            }
            boolean run = video.isPlaying();
            float a = run ? Math.min(1, (until - SystemClock.uptimeMillis()) / 400f) : 1;
            if (a <= 0) return;
            int now = video.getCurrentPosition(), all = Math.max(1, video.getDuration());
            float x0 = 260, x1 = UI.W - 260, y = UI.H - 84;
            p.setColor(UI.fade(0x80000000, a));
            c.drawRoundRect(110, y - 40, UI.W - 110, y + 40, 40, 40, p);
            p.setColor(UI.fade(0x59FFFFFF, a));
            c.drawRoundRect(x0, y - 4, x1, y + 4, 4, 4, p);
            p.setColor(UI.fade(0xFFFF7C9C, a));
            float x = UI.lerp(x0, x1, Math.min(1, now / (float) all));
            c.drawRoundRect(x0, y - 4, x, y + 4, 4, 4, p);
            c.drawCircle(x, y, 11, p);
            t.setColor(UI.fade(0xFFFFFFFF, a));
            t.setTextAlign(Paint.Align.CENTER);
            c.drawText(clock(now), 190, y + 11, t);
            c.drawText(clock(all), UI.W - 190, y + 11, t);
            if (!run) { p.setColor(0x99000000); c.drawCircle(UI.W / 2f, UI.H / 2f, 74, p); p.setColor(0xFFFFFFFF); c.drawRoundRect(UI.W / 2f - 26, UI.H / 2f - 32, UI.W / 2f - 8, UI.H / 2f + 32, 5, 5, p); c.drawRoundRect(UI.W / 2f + 8, UI.H / 2f - 32, UI.W / 2f + 26, UI.H / 2f + 32, 5, 5, p); }
            else postInvalidateDelayed(until - SystemClock.uptimeMillis() < 500 ? 30 : 200);
        }
    }
}
