package site.leolee.shared;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * 纪念日：在一起的第一天算第 1 天（韩国的算法），每满 100 天一个节点，每年这天是周年。
 * 屏保（tv-album）和桌面（tv-ime）共用这一份，日期只改这里。
 */
public final class Love {
    private static final int Y = 2026, M = 3, D = 4; // 2026-03-04

    private Love() { }

    private static long epochDay(int y, int m, int d) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(y, m - 1, d);
        return c.getTimeInMillis() / 86400000L;
    }

    private static long today() {
        Calendar n = Calendar.getInstance();
        return epochDay(n.get(Calendar.YEAR), n.get(Calendar.MONTH) + 1, n.get(Calendar.DAY_OF_MONTH));
    }

    /** 今天是在一起的第几天，还没到那天就是 0 */
    public static int day() { return (int) Math.max(0, today() - epochDay(Y, M, D) + 1); }

    /** 下一个节点：{离今天几天, 第几天的节点(100 的倍数) 或 0, 第几周年 或 0}。今天就是节点时离今天 0 天 */
    public static int[] next() {
        int d = day();
        if (d == 0) return new int[] {0, 0, 0};
        int hundred = (d + 99) / 100 * 100;
        long now = today();
        int years = Calendar.getInstance().get(Calendar.YEAR) - Y;
        long ann = epochDay(Y + years, M, D);
        if (ann < now) ann = epochDay(Y + ++years, M, D);
        int toHundred = hundred - d, toYear = (int) (ann - now);
        return toYear <= toHundred && years > 0 ? new int[] {toYear, 0, years} : new int[] {toHundred, hundred, 0};
    }

    /** 今天正好是节点 */
    public static boolean big() { int[] n = next(); return day() > 0 && n[0] == 0; }

    public static String days(boolean ko) {
        int d = day();
        return ko ? "함께한 지 " + d + "일" : "在一起第 " + d + " 天";
    }

    public static String countdown(boolean ko) {
        int[] n = next();
        String what = n[2] > 0 ? (ko ? n[2] + "주년" : (n[2] == 1 ? "一" : String.valueOf(n[2])) + "周年") : (ko ? n[1] + "일" : n[1] + " 天");
        if (n[0] == 0) return ko ? "오늘 " + what + " ♥" : "今天 " + what + " ♥";
        return ko ? what + "까지 D-" + n[0] : "离 " + what + " 还有 " + n[0] + " 天";
    }
}
