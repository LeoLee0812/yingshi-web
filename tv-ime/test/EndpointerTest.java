package site.leolee.hangul;

import java.util.Random;

/** 断句测试：模拟不同音量的遥控器麦克风，看能不能正确判断开口和说完 */
public class EndpointerTest {
    static int bad = 0;

    /** zero 段纯静音 → lead 段底噪 → 说话 speak 段（中间带一次 0.4 秒停顿）→ 底噪，返回结束在第几帧 */
    static void run(String name, int zero, int lead, int speak, double noise, double voice, boolean spoke, int lo, int hi) {
        Random r = new Random(7);
        Endpointer e = new Endpointer();
        int i = 0;
        for (; i < 300; i++) {
            int t = i - zero - lead;
            double v = i < zero ? 0 : noise * (0.8 + r.nextDouble() * 0.4);
            boolean gap = t >= speak / 2 && t < speak / 2 + 4;
            if (t >= 0 && t < speak && !gap) v = voice * (0.5 + r.nextDouble());
            if (e.feed(v)) break;
        }
        boolean ok = e.spoke() == spoke && i + 1 >= lo && i + 1 <= hi;
        if (!ok) { bad++; System.out.println("失败 " + name + "：开口=" + e.spoke() + " 结束帧=" + (i + 1)); }
    }

    public static void main(String[] a) {
        run("正常音量", 3, 8, 20, 40, 2000, true, 38, 45);
        run("声音小", 3, 8, 20, 20, 250, true, 36, 45);
        run("环境吵", 0, 10, 20, 300, 3000, true, 37, 44);
        run("一打开就说", 2, 0, 20, 40, 2000, true, 30, 36);
        run("没人说话", 3, 300, 0, 40, 0, false, 80, 80);
        run("吵但没人说话", 0, 300, 0, 350, 0, false, 80, 80);
        run("一直说", 0, 5, 290, 40, 2000, true, 120, 120);
        if (bad > 0) { System.out.println("断句测试失败 " + bad + " 条"); System.exit(1); }
        System.out.println("断句测试通过");
    }
}
