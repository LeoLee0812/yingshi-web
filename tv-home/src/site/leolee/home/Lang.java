package site.leolee.home;

import java.util.Calendar;
import java.util.Locale;

/** 界面文字跟着系统语言走：韩语就韩语，其余都中文 */
final class Lang {
    private static final String[] ZH = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"}, KO = {"일요일", "월요일", "화요일", "수요일", "목요일", "금요일", "토요일"};

    private Lang() { }

    static boolean korean() { return "ko".equals(Locale.getDefault().getLanguage()); }

    static String t(String zh, String ko) { return korean() ? ko : zh; }

    static String date(Calendar c) {
        int m = c.get(Calendar.MONTH) + 1, d = c.get(Calendar.DAY_OF_MONTH), w = c.get(Calendar.DAY_OF_WEEK) - 1;
        return korean() ? m + "월 " + d + "일 " + KO[w] : m + "月" + d + "日 " + ZH[w];
    }
}
