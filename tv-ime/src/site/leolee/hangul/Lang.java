package site.leolee.hangul;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.util.Log;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import java.util.List;
import java.util.Locale;

/**
 * 整台投影仪的语言：系统语言和默认输入法一起换，桌面、影视等 App 自己会跟着系统走。
 * 装好后要授权一次（见 README）：CHANGE_CONFIGURATION、WRITE_SECURE_SETTINGS、appops WRITE_SETTINGS
 */
class Lang {
    static final String HOME = "app.orchard.tv";

    static boolean korean() { return "ko".equals(Locale.getDefault().getLanguage()); }

    /** 返回 false 说明没授权，什么都没换成 */
    static boolean apply(Context c, boolean ko) {
        try {
            String ime = ko ? own(c) : other(c);
            if (ime != null) Settings.Secure.putString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD, ime);
            if (korean() != ko) {
                Locale l = ko ? Locale.KOREA : Locale.SIMPLIFIED_CHINESE;
                Class.forName("com.android.internal.app.LocalePicker").getMethod("updateLocale", Locale.class).invoke(null, l);
            }
            return true;
        } catch (Exception e) {
            Log.w("HangulLang", "切换失败", e);
            return false;
        }
    }

    /** 只换输入法，不动系统语言。返回换完是不是韩语键盘，换不了返回 null */
    static Boolean toggleIme(Context c) {
        String own = own(c), other = other(c);
        if (own == null || other == null) return null;
        boolean ko = !own.equals(Settings.Secure.getString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD));
        if (ko && keyboardOpen(c)) HangulIme.showSoon();
        try {
            if (ko || !HangulIme.leaveTo(other))
                Settings.Secure.putString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD, ko ? own : other);
            return ko;
        } catch (RuntimeException e) {
            Log.w("HangulLang", "切输入法失败", e);
            return null;
        }
    }

    /** 别的输入法的键盘是不是正开着。隐藏接口，拿不到就当没开，顶多多按一下 OK */
    private static boolean keyboardOpen(Context c) {
        try {
            Object h = InputMethodManager.class.getMethod("getInputMethodWindowVisibleHeight")
                    .invoke(c.getSystemService(Context.INPUT_METHOD_SERVICE));
            return (Integer) h > 0;
        } catch (Exception e) { return false; }
    }

    private static List<InputMethodInfo> imes(Context c) {
        return ((InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE)).getEnabledInputMethodList();
    }

    static String own(Context c) {
        for (InputMethodInfo i : imes(c)) if (i.getPackageName().equals(c.getPackageName())) return i.getId();
        return null;
    }

    /** 中文输入法：优先搜狗，没有就用别的 */
    static String other(Context c) {
        String any = null;
        for (InputMethodInfo i : imes(c)) {
            if (i.getPackageName().contains("sogou")) return i.getId();
            if (any == null && !i.getPackageName().equals(c.getPackageName())) any = i.getId();
        }
        return any;
    }

    static void goHome(Context c) {
        Intent i = c.getPackageManager().getLeanbackLaunchIntentForPackage(HOME);
        if (i == null) i = c.getPackageManager().getLaunchIntentForPackage(HOME);
        if (i == null) return;
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }
}
