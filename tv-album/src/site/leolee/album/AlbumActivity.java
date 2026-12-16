package site.leolee.album;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.WindowManager;

/** 我们的相册：照片墙，确认键放大，放大后每 6 秒自动换下一张。照片全在投影仪本机，不联网 */
public class AlbumActivity extends Activity {
    private AlbumView view;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new AlbumView(this);
        setContentView(view);
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] got) { view.start(); }

    @Override
    protected void onResume() { super.onResume(); view.start(); }

    @Override
    protected void onPause() { view.stop(); super.onPause(); }

    @Override
    protected void onDestroy() { view.close(); super.onDestroy(); }

    @Override
    public boolean onKeyDown(int k, KeyEvent e) { return view.key(k) || super.onKeyDown(k, e); }
}
