package site.leolee.album;

import android.service.dreams.DreamService;

/** 屏保：我们的照片一张张慢慢放（Slides）。按任意键退出 */
public class AlbumDream extends DreamService {
    private Slides slides;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        slides = new Slides(this);
        setContentView(slides);
    }

    @Override
    public void onDreamingStarted() { super.onDreamingStarted(); slides.start(); }

    @Override
    public void onDreamingStopped() { slides.stop(); super.onDreamingStopped(); }

    @Override
    public void onDetachedFromWindow() { slides.close(); super.onDetachedFromWindow(); }
}
