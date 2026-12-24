package site.leolee.album;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.Toast;

/** 我们的相册：照片墙，确认键放大，放大后每 6 秒自动换下一张。照片全在投影仪本机，自己不联网。
 * 看大图时按「下」能删，删的活交给桌面 tv-home（它管着本机照片和云端） */
public class AlbumActivity extends Activity {
    private AlbumView view;
    private final java.util.List<ServiceConnection> links = new java.util.ArrayList<>();

    boolean delete(String name) {
        ServiceConnection c = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName n, IBinder b) { }
            @Override public void onServiceDisconnected(ComponentName n) { }
        };
        links.add(c); // 留到退出相册再松手，让它有时间删完云端的；没删完它下次也会补
        boolean ok = false;
        try { ok = bindService(new Intent("delete:" + name).setClassName("site.leolee.home", "site.leolee.home.PhotoService"), c, BIND_AUTO_CREATE); }
        catch (SecurityException e) { Log.w("YJAlbum", "没有删除权限", e); }
        if (!ok) Toast.makeText(this, R.string.failed, Toast.LENGTH_SHORT).show();
        return ok;
    }

    /** 视频由桌面那边全屏播，放完回到这里 */
    void play(String name) {
        try { startActivity(new Intent().setClassName("site.leolee.home", "site.leolee.home.PlayActivity").putExtra("name", name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)); }
        catch (RuntimeException e) { Log.w("YJAlbum", "视频打不开", e); Toast.makeText(this, R.string.failed, Toast.LENGTH_SHORT).show(); }
    }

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
    protected void onDestroy() {
        for (ServiceConnection c : links) try { unbindService(c); } catch (IllegalArgumentException ignored) { }
        view.close(); super.onDestroy(); }

    @Override
    public boolean onKeyDown(int k, KeyEvent e) { return view.key(k) || super.onKeyDown(k, e); }
}
