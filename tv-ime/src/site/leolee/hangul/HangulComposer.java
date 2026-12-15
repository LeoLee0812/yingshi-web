package site.leolee.hangul;

/**
 * 两벌식（韩国标准双式键盘）组字器，纯 Java，不依赖安卓，电脑上就能跑测试。
 * 一次只管一个正在拼的音节：初声 + 中声 + 终声。拼不下时把拼好的部分吐出来，剩下的接着拼。
 */
public class HangulComposer {
    private static final String CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    private static final String JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ";
    /** 第 0 位表示没有终声 */
    private static final String JONG = "\0ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";
    /** 复合元音和复合终声：前两个字母合成第三个 */
    private static final String[] PAIRS = {
            "ㅗㅏㅘ", "ㅗㅐㅙ", "ㅗㅣㅚ", "ㅜㅓㅝ", "ㅜㅔㅞ", "ㅜㅣㅟ", "ㅡㅣㅢ",
            "ㄱㅅㄳ", "ㄴㅈㄵ", "ㄴㅎㄶ", "ㄹㄱㄺ", "ㄹㅁㄻ", "ㄹㅂㄼ", "ㄹㅅㄽ", "ㄹㅌㄾ", "ㄹㅍㄿ", "ㄹㅎㅀ", "ㅂㅅㅄ"};

    /** 0 表示这个位置还空着 */
    private char cho, jung, jong;

    public static boolean isJamo(char c) { return isVowel(c) || CHO.indexOf(c) >= 0; }

    private static boolean isVowel(char c) { return JUNG.indexOf(c) >= 0; }

    private static char combine(char a, char b) {
        for (String p : PAIRS) if (p.charAt(0) == a && p.charAt(1) == b) return p.charAt(2);
        return 0;
    }

    /** 把复合字母拆成两个；不是复合的返回 null */
    private static String split(char c) {
        for (String p : PAIRS) if (p.charAt(2) == c) return p.substring(0, 2);
        return null;
    }

    /** 输入一个字母，返回因此定下来的文字（可能是空串），正在拼的用 text() 取 */
    public String input(char c) { return isVowel(c) ? vowel(c) : consonant(c); }

    private String consonant(char c) {
        if (cho != 0 && jung != 0) {
            if (jong == 0 && JONG.indexOf(c) > 0) { jong = c; return ""; }
            char j = jong == 0 ? 0 : combine(jong, c);
            if (j != 0) { jong = j; return ""; }
        }
        String done = flush();
        cho = c;
        return done;
    }

    private String vowel(char v) {
        if (jong != 0) {
            // 终声其实是下一个音节的初声：각 + ㅏ → 가가；复合终声只搬走后一半：닭 + ㅣ → 달기
            String two = split(jong);
            char next = two == null ? jong : two.charAt(1);
            jong = two == null ? 0 : two.charAt(0);
            String done = flush();
            cho = next;
            jung = v;
            return done;
        }
        if (jung == 0) { jung = v; return ""; }
        char j = combine(jung, v);
        if (j != 0) { jung = j; return ""; }
        String done = flush();
        jung = v;
        return done;
    }

    /** 退掉最后一个字母；没有正在拼的返回 false，由调用方去删前面的字 */
    public boolean backspace() {
        if (jong != 0) { String t = split(jong); jong = t == null ? 0 : t.charAt(0); }
        else if (jung != 0) { String t = split(jung); jung = t == null ? 0 : t.charAt(0); }
        else if (cho != 0) cho = 0;
        else return false;
        return true;
    }

    public boolean isEmpty() { return cho == 0 && jung == 0; }

    /** 正在拼的这一个字 */
    public String text() {
        if (isEmpty()) return "";
        if (jung == 0) return String.valueOf(cho);
        if (cho == 0) return String.valueOf(jung);
        int t = jong == 0 ? 0 : JONG.indexOf(jong);
        return String.valueOf((char) (0xAC00 + (CHO.indexOf(cho) * 21 + JUNG.indexOf(jung)) * 28 + t));
    }

    /** 取出正在拼的字并清空 */
    public String flush() {
        String s = text();
        cho = jung = jong = 0;
        return s;
    }
}
