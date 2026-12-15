package site.leolee.hangul;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import java.util.Locale;

/** 遥控器键盘：自己画格子、自己管焦点。双辅音和 ㅒㅖ 单独占一行，不用按 Shift。 */
public class KeyboardView extends View {
    static final int KO = 0, EN = 1, SYM = 2;
    /** 功能键的代号，其余按键直接就是要输入的文字 */
    static final String DEL = "⌫", SHIFT = "⇧", LANG = "lang", NUM = "num", ZH = "zh",
            LEFT = "◀", RIGHT = "▶", SPACE = " ", GO = "go", MIC = "mic";

    interface Listener { void onKey(String key); }

    private static final String[][] LETTERS = {
            {"ㅃㅉㄸㄲㅆ!~-ㅒㅖ", "ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔ", "ㅁㄴㅇㄹㅎㅗㅓㅏㅣ⌫", "ㅋㅌㅊㅍㅠㅜㅡ,.?"},
            {"1234567890", "qwertyuiop", "asdfghjkl⌫", "⇧zxcvbnm.@"},
            {"1234567890", "!?.,:;'\"~-", "@#&%+=*/_⌫", "()[]<>$₩^|"}};
    private static final String[] BOTTOM = {MIC, LANG, NUM, ZH, LEFT, RIGHT, SPACE, GO};
    /** 最后一行每个键占几列，加起来是 10 */
    private static final int[] SPAN = {1, 1, 1, 1, 1, 1, 2, 2};

    private static final int BLUE = Color.parseColor("#1A73E8"), INK = Color.parseColor("#0F2A4A"),
            PANEL = Color.parseColor("#EEF3FA"), FUNC = Color.parseColor("#D5E1F2");

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private Listener listener;
    private int mode = KO, row = 1, col = 0;
    private boolean caps;
    private String go = "완료";
    /** 正在语音输入时盖在键盘上的一句话，null 就是普通键盘 */
    private String voice;
    private float level;

    public KeyboardView(Context c) {
        super(c);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextLocale(Locale.KOREAN);
    }

    void setListener(Listener l) { listener = l; }
    int mode() { return mode; }
    void setMode(int m) { mode = m; caps = false; invalidate(); }
    void toggleCaps() { caps = !caps; invalidate(); }
    void setGo(String label) { go = label; invalidate(); }
    void home() { row = 1; col = 0; invalidate(); }
    void setVoice(String text) { voice = text; level = 0; invalidate(); }
    void setLevel(float v) { level = Math.max(v, level * 0.7f); invalidate(); }
    /** 说完一句，焦点直接落到「搜索」上，再按一下 OK 就搜 */
    void focusGo() { row = 4; col = 9; invalidate(); }

    private static int cells(int row) { return row == 4 ? BOTTOM.length : 10; }

    private String keyAt(int row, int i) {
        if (row == 4) return BOTTOM[i];
        String k = LETTERS[mode][row].substring(i, i + 1);
        return mode == EN && caps ? k.toUpperCase(Locale.US) : k;
    }

    /** 最后一行的键宽窄不一，把「第几个键」和「第几列」互相换算 */
    private static int startCol(int row, int i) {
        if (row < 4) return i;
        int c = 0;
        for (int k = 0; k < i; k++) c += SPAN[k];
        return c;
    }

    private static int indexAtCol(int row, int c) {
        if (row < 4) return c;
        for (int i = 0, end = 0; i < SPAN.length; i++) if (c < (end += SPAN[i])) return i;
        return SPAN.length - 1;
    }

    /** col 记的是列号，上下穿过宽键再出来还在原来那一列 */
    void move(int dx, int dy) {
        if (dy != 0) row = Math.max(0, Math.min(4, row + dy));
        if (dx != 0) {
            int n = cells(row);
            col = startCol(row, (indexAtCol(row, col) + dx + n) % n);
        }
        invalidate();
    }

    String focused() { return keyAt(row, indexAtCol(row, col)); }

    void press() { if (listener != null) listener.onKey(focused()); }

    private String label(String k) {
        if (k.equals(LANG)) return mode == KO ? "영어" : "한글";
        if (k.equals(NUM)) return "123";
        if (k.equals(ZH)) return "中文";
        if (k.equals(SPACE)) return "띄어쓰기";
        if (k.equals(GO)) return go;
        return k;
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        // 高度约占屏幕四成，给上面的输入框和搜索结果留地方
        setMeasuredDimension(width, Math.round(width * 0.235f));
    }

    private void cell(int row, int i) {
        float gap = getHeight() * 0.018f, side = getWidth() * 0.14f;
        float cw = (getWidth() - side * 2) / 10f, ch = (getHeight() - gap * 4) / 5f;
        int c = startCol(row, i), span = row == 4 ? SPAN[i] : 1;
        r.set(side + c * cw + gap, gap * 2 + row * ch + gap, side + (c + span) * cw - gap, gap * 2 + (row + 1) * ch - gap);
    }

    @Override
    protected void onDraw(Canvas cv) {
        cv.drawColor(PANEL);
        if (voice != null) { drawVoice(cv); return; }
        int focus = indexAtCol(row, col);
        for (int y = 0; y < 5; y++) {
            for (int i = 0; i < cells(y); i++) {
                String k = keyAt(y, i);
                cell(y, i);
                boolean on = y == row && i == focus;
                boolean func = y == 4 || k.equals(DEL) || k.equals(SHIFT);
                p.setColor(on ? BLUE : func ? FUNC : Color.WHITE);
                float round = r.height() * 0.2f;
                cv.drawRoundRect(r, round, round, p);
                p.setColor(on ? Color.WHITE : k.equals(SHIFT) && caps ? BLUE : INK);
                if (k.equals(MIC)) { mic(cv, r.centerX(), r.centerY(), r.height() * 0.62f); continue; }
                String s = label(k);
                p.setTextSize(r.height() * (s.length() > 1 ? 0.42f : 0.58f));
                cv.drawText(s, r.centerX(), r.centerY() - (p.ascent() + p.descent()) / 2, p);
            }
        }
    }

    private void drawVoice(Canvas cv) {
        float w = getWidth(), h = getHeight(), x = w / 2, y = h * 0.36f, base = h * 0.2f;
        p.setColor(FUNC);
        cv.drawCircle(x, y, base * (1 + level * 0.5f), p);
        p.setColor(BLUE);
        cv.drawCircle(x, y, base, p);
        p.setColor(Color.WHITE);
        mic(cv, x, y, base * 1.1f);
        p.setColor(INK);
        p.setTextSize(h * 0.11f);
        cv.drawText(voice, x, h * 0.84f, p);
    }

    /** 麦克风图标，用当前画笔颜色，s 是整体高度 */
    private void mic(Canvas cv, float x, float y, float s) {
        float w = s * 0.17f, top = y - s / 2;
        r.set(x - w, top, x + w, top + s * 0.6f);
        cv.drawRoundRect(r, w, w, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(s * 0.08f);
        r.set(x - w * 1.8f, top + s * 0.1f, x + w * 1.8f, top + s * 0.78f);
        cv.drawArc(r, 0, 180, false, p);
        cv.drawLine(x, top + s * 0.78f, x, top + s * 0.96f, p);
        cv.drawLine(x - w * 1.2f, top + s * 0.96f, x + w * 1.2f, top + s * 0.96f, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** 飞鼠或触摸屏也能点 */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_DOWN) return true;
        if (voice != null) { press(); return true; }
        for (int y = 0; y < 5; y++) for (int i = 0; i < cells(y); i++) {
            cell(y, i);
            if (r.contains(e.getX(), e.getY())) {
                row = y;
                col = startCol(y, i);
                invalidate();
                press();
                return true;
            }
        }
        return true;
    }
}
