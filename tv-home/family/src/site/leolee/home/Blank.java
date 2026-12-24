package site.leolee.home;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/*
 * 家庭版没有的功能，在这里占个位：名字和用法跟 src/ 里的一样，但什么都不做。
 * 打包时 src/ 里的同名文件不参加编译，所以那些代码根本不在家庭版的安装包里。
 */

/** 照片墙：永远是空的，应用按「上」直接到右上角 */
final class Gallery extends View {
    Gallery(Context c) { super(c); setVisibility(GONE); }
    boolean empty() { return true; }
    int col() { return 0; }
    boolean enter(int col) { return false; }
    void leave() { }
    void step(int d) { }
    void show(List<Prints.Print> l, boolean anim) { }
    void scroll(float y, float t) { }
    void release() { }
}

final class Prints {
    static final class Print { Bitmap pic; }
    private Prints() { }
    static List<Print> deal(Context c, int theme, boolean next) { return new ArrayList<>(); }
    static void load(Context c, Print p) { }
}

final class Viewer extends Panel {
    Viewer(Context c, Host h, Gallery g) { super(c, h, 1, 0, 0, 1, 1, 0, 0, 0); }
    static Sheet of(Context c, Host h, Gallery g) { return new Viewer(c, h, g); }
    @Override void paint(Canvas c) { }
    @Override public void move(int k, long held) { }
    @Override public void click() { }
}

final class ThemeSheet extends Panel {
    ThemeSheet(Context c, Desk d) { super(c, d, 1, 0, 0, 1, 1, 0, 0, 0); }
    static Bitmap plate(Bitmap glass) { return null; }
    void glass(Bitmap b) { }
    @Override void paint(Canvas c) { }
    @Override public void move(int k, long held) { }
    @Override public void click() { }
}

final class Festive extends View {
    Festive(Context c) { super(c); setVisibility(GONE); }
    void run(boolean on) { }
    void scroll(float t) { }
}

final class Cloud {
    Cloud(Context c) { }
    int poll() throws Exception { return 0; }
}

final class Sweet {
    Sweet(AccessibilityService c) { }
    void hearts(String from, int n, boolean busy) { }
    void photo(String from, int n, Bitmap thumb, boolean small, boolean video) { }
    void midnight(long lead) { }
    void home() { }
    void destroy() { }
}

final class Pulse {
    interface Sink {
        void hearts(String from, int n);
        void photos(String from, int n, Bitmap thumb, boolean video);
    }
    Pulse(Context c, Sink s) { }
    void start() { }
    void stop() { }
}

final class ThemeProvider {
    static final boolean dictating = false;
    private ThemeProvider() { }
}
