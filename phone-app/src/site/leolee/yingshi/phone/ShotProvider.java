package site.leolee.yingshi.phone;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 把缓存目录里的视频截图暴露成 content:// URI，供系统分享面板（识图 / 微信 / 豆包等）读取。
 * 实现了 OpenableColumns 查询，避免部分国产 App 拿不到文件名和大小时拒收图片。
 */
public class ShotProvider extends ContentProvider {
    private File resolve(Uri uri) throws FileNotFoundException {
        String seg = uri.getLastPathSegment();
        if (seg == null || seg.contains("/") || seg.contains("..")) throw new FileNotFoundException();
        File f = new File(new File(getContext().getCacheDir(), "shots"), seg);
        if (!f.exists()) throw new FileNotFoundException();
        return f;
    }

    @Override
    public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) { return "image/jpeg"; }

    @Override
    public Cursor query(Uri uri, String[] projection, String sel, String[] args, String sort) {
        try {
            File f = resolve(uri);
            String[] cols = projection != null ? projection : new String[]{ OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
            MatrixCursor mc = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
                else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
            }
            mc.addRow(row);
            return mc;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
