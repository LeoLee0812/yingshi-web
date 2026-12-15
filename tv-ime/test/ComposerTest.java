import java.text.Normalizer;
import java.util.Random;
import site.leolee.hangul.HangulComposer;

/** 组字器测试：固定用例 + 全部 11172 个音节 + 随机长句，拆字用 JDK 自带的 NFD 当独立标准 */
public class ComposerTest {
    static final String CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    static final String[] JUNG = {"ㅏ","ㅐ","ㅑ","ㅒ","ㅓ","ㅔ","ㅕ","ㅖ","ㅗ","ㅗㅏ","ㅗㅐ","ㅗㅣ","ㅛ","ㅜ","ㅜㅓ","ㅜㅔ","ㅜㅣ","ㅠ","ㅡ","ㅡㅣ","ㅣ"};
    static final String[] JONG = {"ㄱ","ㄲ","ㄱㅅ","ㄴ","ㄴㅈ","ㄴㅎ","ㄷ","ㄹ","ㄹㄱ","ㄹㅁ","ㄹㅂ","ㄹㅅ","ㄹㅌ","ㄹㅍ","ㄹㅎ","ㅁ","ㅂ","ㅂㅅ","ㅅ","ㅆ","ㅇ","ㅈ","ㅊ","ㅋ","ㅌ","ㅍ","ㅎ"};
    static int fail = 0, total = 0;

    static String keys(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : Normalizer.normalize(s, Normalizer.Form.NFD).toCharArray()) {
            if (c >= 0x1100 && c <= 0x1112) b.append(CHO.charAt(c - 0x1100));
            else if (c >= 0x1161 && c <= 0x1175) b.append(JUNG[c - 0x1161]);
            else if (c >= 0x11A8 && c <= 0x11C2) b.append(JONG[c - 0x11A8]);
            else b.append(c);
        }
        return b.toString();
    }

    /** 「<」代表退格 */
    static String type(String keys) {
        HangulComposer c = new HangulComposer();
        StringBuilder out = new StringBuilder();
        for (char k : keys.toCharArray()) {
            if (k == '<') { if (!c.backspace() && out.length() > 0) out.setLength(out.length() - 1); }
            else if (HangulComposer.isJamo(k)) out.append(c.input(k));
            else out.append(c.flush()).append(k);
        }
        return out.append(c.flush()).toString();
    }

    static void eq(String keys, String want) {
        total++;
        String got = type(keys);
        if (!got.equals(want) && fail++ < 20) System.out.println("不对：" + keys + " → " + got + "，应为 " + want);
    }

    public static void main(String[] a) {
        for (String s : new String[]{"안녕하세요", "기생충", "오징어 게임", "닭이 있다", "값을 읽어요", "괜찮아", "꽃보다 남자", "웬만하면", "뷁", "의사 생활", "앉아 많이 없애"}) eq(keys(s), s);
        eq("ㅋㅋㅋ", "ㅋㅋㅋ"); eq("ㅠㅠ", "ㅠㅠ"); eq("ㄷㅏㄹㄱㅣ", "달기"); eq("ㅏㄱ", "ㅏㄱ"); eq("ㄱㅏㄸㅏ", "가따");
        eq("ㄷㅏㄹㄱ<", "달"); eq("ㄷㅏㄹㄱ<<", "다"); eq("ㄱㅗㅏ<", "고"); eq("ㄱ<", ""); eq("ㄱㅏㄴㅏ<", "가ㄴ"); eq("ㄱㅏㄴㅏ<<", "가"); eq("ㄱㅏㄴㅏ<<<", "");
        for (char c = 0xAC00; c <= 0xD7A3; c++) eq(keys("" + c), "" + c);
        Random r = new Random(1);
        for (int i = 0; i < 200000; i++) {
            StringBuilder s = new StringBuilder();
            for (int j = 0; j < 8; j++) s.append((char) (0xAC00 + r.nextInt(11172)));
            eq(keys(s.toString()), s.toString());
        }
        System.out.println(total + " 条用例，失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
