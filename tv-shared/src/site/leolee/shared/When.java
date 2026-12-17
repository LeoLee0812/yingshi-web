package site.leolee.shared;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 照片是什么时候发的：群里和网站上传的照片名字是 tg-年月日-时分秒-…（北京时间，云端相册起的），
 * Telegram 会抹掉原图的拍摄时间，所以只能写发送时间。早期精选的 001~039 没有时间，返回 null 不显示。
 */
public final class When {
    private static final Pattern NAME = Pattern.compile("tg-(\\d{4})(\\d{2})(\\d{2})-(\\d{2})(\\d{2})\\d{2}");
    private static final String[] ZH = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"}, KO = {"일", "월", "화", "수", "목", "금", "토"};

    private When() { }

    /** 例：12月17日 周四 00:57 / 12월 17일 (목) 00:57；不是今年的前面带年份 */
    public static String of(String name, boolean ko) {
        Matcher m = NAME.matcher(name == null ? "" : name);
        if (!m.find()) return null;
        int y = Integer.parseInt(m.group(1)), mo = Integer.parseInt(m.group(2)), d = Integer.parseInt(m.group(3));
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(y, mo - 1, d);
        int wd = c.get(Calendar.DAY_OF_WEEK) - 1;
        String year = y == Calendar.getInstance().get(Calendar.YEAR) ? "" : y + (ko ? "년 " : "年");
        String time = m.group(4) + ":" + m.group(5);
        return ko ? year + mo + "월 " + d + "일 (" + KO[wd] + ") " + time : year + mo + "月" + d + "日 " + ZH[wd] + " " + time;
    }
}
