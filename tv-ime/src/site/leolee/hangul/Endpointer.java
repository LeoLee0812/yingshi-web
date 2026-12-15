package site.leolee.hangul;

/** 按音量判断什么时候开口、什么时候说完。每 100ms 喂一帧；纯 Java，能在电脑上测 */
class Endpointer {
    private static final int LEAD = 80, TAIL = 10, MAX = 120; // 8 秒没开口、停顿 1 秒、最长 12 秒
    private double noise = -1, peak;
    private int n, loud, first = -1, last = -1;

    static double rms(short[] b) {
        double mean = 0, sum = 0;
        for (short v : b) mean += v;
        mean /= b.length;
        for (short v : b) sum += (v - mean) * (v - mean);
        return Math.sqrt(sum / b.length);
    }

    /** 返回 true 表示该结束了 */
    boolean feed(double rms) {
        n++;
        peak = Math.max(peak, rms);
        // 蓝牙麦克风刚打开时会先送一段纯静音，不能当成底噪
        if (rms >= 1) {
            if (noise < 0) noise = Math.min(rms, 400);
            else if (rms < noise) noise = rms * 0.5 + noise * 0.5;
            else noise = Math.min(noise * 1.02, 400);
        }
        boolean on = rms > threshold() && rms > peak * 0.12;
        if (on) { loud++; last = n; if (loud >= 2 && first < 0) first = n; }
        else if (first < 0) loud = 0;
        if (first < 0) return n >= LEAD;
        return n - last >= TAIL || n >= MAX;
    }

    private double threshold() { return Math.max(120, noise * 2.5); }
    boolean spoke() { return first >= 0; }
    /** 从头到尾几乎是 0：遥控器没连上或者麦克风被系统静音 */
    boolean silent() { return peak < 1; }
    float level(double rms) { return (float) Math.max(0, Math.min(1, Math.log10(Math.max(rms, 30) / 30) / 2.2)); }
}
