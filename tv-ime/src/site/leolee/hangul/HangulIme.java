package site.leolee.hangul;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

/** 韩语输入法本体：遥控器方向键选字母，OK 输入，返回键收起键盘 */
public class HangulIme extends InputMethodService implements KeyboardView.Listener {
    private final HangulComposer composer = new HangulComposer();
    private KeyboardView kb;
    private long lastKey;
    private Dictation voice;
    private static HangulIme live;
    private boolean backDown;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable hideTip = () -> { if (voice == null && kb != null) kb.setVoice(null); };

    private final Runnable sendVoice = () -> { if (isInputViewShown()) enter(); };

    @Override
    public void onCreate() { super.onCreate(); live = this; }

    /** 键盘开着时按下语音键：直接开始听，不用先点麦克风。返回是否接管 */
    static boolean voiceKey() {
        HangulIme me = live;
        if (me == null || me.kb == null || !me.isInputViewShown()) return false;
        if (me.voice == null) { me.finish(me.getCurrentInputConnection()); me.listen(); }
        return Dictation.keyDown();
    }

    /** 键盘正开着时从自己切到别的输入法，新键盘会接着弹出来。返回是否切了 */
    static boolean leaveTo(String id) {
        HangulIme me = live;
        if (me == null || !me.isInputViewShown()) return false;
        me.finish(me.getCurrentInputConnection());
        me.switchInputMethod(id);
        return true;
    }

    private static long showUntil;

    /** 刚从别的输入法切过来、那边键盘还开着：接上输入框后自己弹出来 */
    static void showSoon() { showUntil = SystemClock.uptimeMillis() + 3000; }

    @Override
    public View onCreateInputView() {
        kb = new KeyboardView(this);
        kb.setListener(this);
        return kb;
    }

    /** 不要占满全屏，让人看得见搜索框和结果 */
    @Override
    public boolean onEvaluateFullscreenMode() { return false; }

    /** 投影仪可能接着别的「键盘」设备（遥控器、手柄），照样要弹出来 */
    @Override
    public boolean onEvaluateInputViewShown() { super.onEvaluateInputViewShown(); return true; }

    @Override
    public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        composer.flush();
        if (info.inputType != InputType.TYPE_NULL && SystemClock.uptimeMillis() < showUntil) {
            showUntil = 0;
            ui.post(() -> requestShowSelf(0));
        }
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        kb.setGo(goLabel(info));
        if (restarting) return; // 同一个输入框刷新时保持原来的键盘和焦点
        kb.setMode(startMode(info.inputType));
        kb.home();
    }

    @Override
    public void onFinishInputView(boolean finishing) {
        cancelVoice();
        super.onFinishInputView(finishing);
    }

    @Override
    public void onDestroy() { cancelVoice(); if (live == this) live = null; super.onDestroy(); }

    @Override
    public void onFinishInput() {
        cancelVoice();
        composer.flush();
        super.onFinishInput();
    }

    static int startMode(int type) {
        int cls = type & InputType.TYPE_MASK_CLASS, var = type & InputType.TYPE_MASK_VARIATION;
        if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME) return KeyboardView.SYM;
        if (cls == InputType.TYPE_CLASS_TEXT && (var == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || var == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || var == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                || var == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || var == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                || var == InputType.TYPE_TEXT_VARIATION_URI)) return KeyboardView.EN;
        return KeyboardView.KO;
    }

    private static String goLabel(EditorInfo info) {
        switch (info.imeOptions & EditorInfo.IME_MASK_ACTION) {
            case EditorInfo.IME_ACTION_SEARCH: return "검색";
            case EditorInfo.IME_ACTION_GO: return "이동";
            case EditorInfo.IME_ACTION_NEXT: return "다음";
            case EditorInfo.IME_ACTION_SEND: return "보내기";
            default: return "완료";
        }
    }

    private static boolean isOk(int code) {
        return code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    private static boolean isArrow(int code) {
        return code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_RIGHT;
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (kb != null && isInputViewShown()) {
            if (voice != null) {
                // 正在听：OK 马上识别，返回键取消，方向键不管
                if (isOk(code)) { if (e.getRepeatCount() == 0) voice.stop(); return true; }
                if (code == KeyEvent.KEYCODE_BACK) { backDown = true; cancelVoice(); return true; }
                if (isArrow(code)) return true;
            }
            if (isArrow(code)) {
                kb.move(code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0,
                        code == KeyEvent.KEYCODE_DPAD_UP ? -1 : code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0);
                return true;
            }
            if (isOk(code)) {
                // 按住不放只对退格连发，免得一个字母打出一串
                if (e.getRepeatCount() == 0 || kb.focused().equals(KeyboardView.DEL)) kb.press();
                return true;
            }
        }
        return super.onKeyDown(code, e);
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK && backDown) { backDown = false; return true; }
        if (kb != null && isInputViewShown() && (isArrow(code) || isOk(code))) return true;
        return super.onKeyUp(code, e);
    }

    @Override
    public void onKey(String k) {
        if (voice != null) { voice.stop(); return; }
        ui.removeCallbacks(hideTip);
        ui.removeCallbacks(sendVoice);
        kb.setVoice(null);
        InputConnection ic = getCurrentInputConnection();
        lastKey = SystemClock.uptimeMillis();
        switch (k) {
            case KeyboardView.MIC: finish(ic); listen(); return;
            case KeyboardView.SHIFT: kb.toggleCaps(); return;
            case KeyboardView.LANG: finish(ic); kb.setMode(kb.mode() == KeyboardView.KO ? KeyboardView.EN : KeyboardView.KO); return;
            case KeyboardView.NUM: finish(ic); kb.setMode(KeyboardView.SYM); return;
            case KeyboardView.ZH:
                finish(ic);
                String other = Lang.other(this);
                if (other != null) switchInputMethod(other);
                return;
            case KeyboardView.GO:
                finish(ic);
                enter();
                return;
            case KeyboardView.LEFT: finish(ic); moveCursor(ic, -1); return;
            case KeyboardView.RIGHT: finish(ic); moveCursor(ic, 1); return;
            default: type(composer, ic, k);
        }
    }

    private void enter() {
        if (!sendDefaultEditorAction(true)) sendKeyChar('\n');
    }

    private void listen() {
        ui.removeCallbacks(sendVoice);
        ui.removeCallbacks(hideTip);
        kb.setVoice("음성 버튼을 누른 채 말씀하세요");
        // 英文键盘上按麦克风就当英文听，其余按韩语听
        voice = Dictation.start(this, kb.mode() == KeyboardView.EN ? "en" : "ko", new Dictation.Listener() {
            @Override public void onLevel(float v) { kb.setLevel(v); }
            @Override public void onSpeech() { kb.setVoice("듣고 있어요"); }
            @Override public void onThinking() { kb.setVoice("글자로 바꾸는 중"); }
            @Override public void onText(String text) {
                voice = null;
                if (text.isEmpty()) { tip("잘 못 들었어요. 다시 말씀해 주세요"); return; }
                kb.setVoice(null);
                InputConnection ic = getCurrentInputConnection();
                if (ic == null) return;
                lastKey = SystemClock.uptimeMillis();
                ic.commitText(text, 1);
                kb.focusGo();
                // 说完直接搜，不用再按确定。等一下是让 App 先把字收进去，网页类的搜索框要慢半拍
                ui.postDelayed(sendVoice, 350);
            }
            @Override public void onError(int code) {
                voice = null;
                tip(code == Dictation.ERR_SILENT ? "음성 버튼을 누른 채 말씀하세요" : code == Dictation.ERR_MIC ? "리모컨 마이크를 켤 수 없어요"
                        : code == Dictation.ERR_NET ? "컴퓨터가 꺼져 있거나 같은 와이파이가 아니에요" : "인식하지 못했어요. 다시 해 주세요");
            }
        });
    }

    /** 提示停两秒自己消失，期间按任何键也会消失 */
    private void tip(String text) {
        kb.setVoice(text);
        ui.removeCallbacks(hideTip);
        ui.postDelayed(hideTip, 2200);
    }

    private void cancelVoice() {
        ui.removeCallbacks(sendVoice);
        if (voice != null) { voice.cancel(); voice = null; }
        if (kb != null) kb.setVoice(null);
    }

    /** 往输入框里打一个键：字母进组字器，退格先退字母，其他直接上屏 */
    static void type(HangulComposer composer, InputConnection ic, String k) {
        if (ic == null) return;
        ic.beginBatchEdit();
        if (k.equals(KeyboardView.DEL)) {
            if (composer.backspace()) ic.setComposingText(composer.text(), 1);
            else backspace(ic);
        } else if (HangulComposer.isJamo(k.charAt(0))) {
            String done = composer.input(k.charAt(0));
            if (!done.isEmpty()) ic.commitText(done, 1);
            ic.setComposingText(composer.text(), 1);
        } else {
            ic.commitText(composer.flush() + k, 1);
        }
        ic.endBatchEdit();
    }

    private static void backspace(InputConnection ic) {
        CharSequence sel = ic.getSelectedText(0);
        if (sel != null && sel.length() > 0) { ic.commitText("", 1); return; }
        CharSequence before = ic.getTextBeforeCursor(2, 0);
        if (before == null) {
            // 输入框不肯告诉我们内容，就当按了一下实体退格键
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
            ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL));
        } else if (before.length() > 0) {
            // 表情这类占两个字符的要一起删
            boolean pair = before.length() == 2 && Character.isSurrogatePair(before.charAt(0), before.charAt(1));
            ic.deleteSurroundingText(pair ? 2 : 1, 0);
        }
    }

    private void finish(InputConnection ic) {
        composer.flush();
        if (ic != null) ic.finishComposingText();
    }

    private static void moveCursor(InputConnection ic, int d) {
        if (ic == null) return;
        CharSequence t = d < 0 ? ic.getTextBeforeCursor(1, 0) : ic.getTextAfterCursor(1, 0);
        if (t == null || t.length() == 0) return; // 到头了，别让焦点跑出输入框
        int code = d < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT;
        ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    /** 输入框被 App 改了或光标被挪走：把没拼完的字定下来。刚按过键的回报可能是旧的，忽略 */
    @Override
    public void onUpdateSelection(int os, int oe, int ns, int ne, int cs, int ce) {
        super.onUpdateSelection(os, oe, ns, ne, cs, ce);
        if (composer.isEmpty() || SystemClock.uptimeMillis() - lastKey < 300) return;
        if (ns != ne || ns != ce) finish(getCurrentInputConnection());
    }
}
