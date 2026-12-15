package site.leolee.hangul;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.EditText;
import java.io.File;
import java.io.FileOutputStream;

/**
 * 不上屏的自测：在内存里建输入框和键盘，走真实的焦点移动和输入通道，再把键盘画成图片存下来。
 * 投影仪上放着片也能跑：adb shell am instrument -w site.leolee.hangul/.SelfTest
 */
public class SelfTest extends Instrumentation {
    private final StringBuilder log = new StringBuilder();

    @Override
    public void onCreate(Bundle b) { super.onCreate(b); start(); }

    @Override
    public void onStart() {
        final boolean[] ok = {true};
        runOnMainSync(() -> {
            try { run(ok); } catch (Throwable t) { ok[0] = false; log.append(android.util.Log.getStackTraceString(t)); }
        });
        voice(ok);
        Bundle r = new Bundle();
        r.putString("stream", log + (ok[0] ? "\n全部通过\n" : "\n有失败\n"));
        finish(ok[0] ? Activity.RESULT_OK : Activity.RESULT_CANCELED, r);
    }

    /** 不开麦克风：把 files/ 下事先推来的录音（数字.pcm）走真实网络送去识别，顺便测自动找电脑 */
    private void voice(boolean[] ok) {
        File[] fs = getTargetContext().getExternalFilesDir(null).listFiles((d, n) -> n.endsWith(".pcm"));
        if (fs == null || fs.length == 0) return;
        java.util.Arrays.sort(fs);
        getTargetContext().getSharedPreferences("voice", 0).edit().clear().commit();
        for (File f : fs) {
            long t = System.currentTimeMillis();
            try {
                byte[] b = new byte[(int) f.length()];
                try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) { in.readFully(b); }
                String s = Dictation.recognize(getTargetContext(), b, "ko");
                log.append("语音 ").append(f.getName()).append(" → ").append(s);
                ok[0] &= !s.isEmpty();
            } catch (Exception e) { ok[0] = false; log.append("语音失败 ").append(f.getName()).append(' ').append(e); }
            log.append("（").append(System.currentTimeMillis() - t).append(" ms）\n");
        }
    }

    private void run(boolean[] ok) throws Exception {
        EditText box = new EditText(getTargetContext());
        InputConnection ic = box.onCreateInputConnection(new EditorInfo());
        HangulComposer comp = new HangulComposer();
        KeyboardView kb = new KeyboardView(getTargetContext());
        kb.setListener(k -> HangulIme.type(comp, ic, k));
        kb.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), 0);
        kb.layout(0, 0, kb.getMeasuredWidth(), kb.getMeasuredHeight());

        String[][] cases = {{"ㄱㅣㅅㅐㅇㅊㅜㅇ", "기생충"}, {"ㅇㅗㅈㅣㅇㅇㅓ ㄱㅔㅇㅣㅁ", "오징어 게임"}, {"ㄲㅗㅊㅂㅗㄷㅏ", "꽃보다"},
                {"ㄷㅏㄹㄱㅣ", "달기"}, {"ㄱㅏㄴㅏ⌫⌫⌫", ""}, {"ㅎㅏㄴ, ㅅㅏ⌫⌫⌫⌫", "한"}};
        for (String[] c : cases) {
            box.setText("");
            comp.flush();
            int steps = 0;
            for (char k : c[0].toCharArray()) steps += go(kb, String.valueOf(k));
            String got = box.getText().toString();
            boolean pass = got.equals(c[1]);
            ok[0] &= pass;
            log.append(pass ? "通过 " : "失败 ").append(c[0]).append(" → ").append(got).append("（方向键 ").append(steps).append(" 下）\n");
        }
        String[] names = {"ko", "en", "sym", "voice"};
        for (int m = 0; m < 4; m++) {
            if (m < 3) kb.setMode(m);
            else { kb.setVoice("듣고 있어요"); kb.setLevel(0.6f); }
            kb.home();
            Bitmap bm = Bitmap.createBitmap(kb.getWidth(), kb.getHeight(), Bitmap.Config.ARGB_8888);
            kb.draw(new Canvas(bm));
            try (FileOutputStream o = new FileOutputStream(new File(getTargetContext().getExternalFilesDir(null), names[m] + ".png"))) {
                bm.compress(Bitmap.CompressFormat.PNG, 100, o);
            }
        }
    }

    /** 像人一样用方向键走到某个键再按 OK，返回走了几步 */
    private int go(KeyboardView kb, String key) {
        int steps = 0;
        for (int y = 0; y < 5; y++) kb.move(0, -1);
        for (int y = 0; y < 5; y++) {
            for (int x = 0; x < 10; x++) {
                if (kb.focused().equals(key)) { kb.press(); return steps; }
                kb.move(1, 0);
                steps++;
            }
            kb.move(0, 1);
            steps++;
        }
        throw new IllegalStateException("键盘上走不到：" + key);
    }
}
