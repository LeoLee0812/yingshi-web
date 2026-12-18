package site.leolee.home;

import java.util.Calendar;

/** 家庭版只有中文 */
final class Lang {
    private static final String[] WEEK = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};

    private Lang() { }

    static boolean korean() { return false; }

    static String t(String zh, String other) { return zh; }

    static String date(Calendar c) { return (c.get(Calendar.MONTH) + 1) + "月" + c.get(Calendar.DAY_OF_MONTH) + "日 " + WEEK[c.get(Calendar.DAY_OF_WEEK) - 1]; }
}
