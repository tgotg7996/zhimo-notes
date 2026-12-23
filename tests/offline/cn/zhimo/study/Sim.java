package cn.zhimo.study;
import java.util.*;
/** 240Hz 手写模拟：折线关键点 -> (x, y, 压力, 时间)，坐标为屏幕像素。flick=true 为快速甩出收笔。 */
final class Sim {
    static final class S { float x, y, p; long t; }

    static ArrayList<S> stroke(double[][] k, double v0, boolean flick, double base, long t0, Random r) {
        double[] at = new double[k.length];
        for (int i = 1; i < k.length; i++) at[i] = at[i - 1] + Math.hypot(k[i][0] - k[i - 1][0], k[i][1] - k[i - 1][1]);
        double total = at[k.length - 1], s = 0, ms = 0;
        ArrayList<double[]> raw = new ArrayList<>();
        while (true) {
            int i = 1;
            while (i < k.length - 1 && at[i] < s) i++;
            double u = Math.min(1, (s - at[i - 1]) / Math.max(1e-6, at[i] - at[i - 1]));
            raw.add(new double[]{k[i - 1][0] + (k[i][0] - k[i - 1][0]) * u, k[i - 1][1] + (k[i][1] - k[i - 1][1]) * u, ms});
            if (s >= total) break;
            double v = v0 * Math.min(1, .35 + s / 8);
            // 转角处减速
            for (int j = 1; j < k.length - 1; j++) {
                double a = Math.atan2(k[j][1] - k[j - 1][1], k[j][0] - k[j - 1][0]) - Math.atan2(k[j + 1][1] - k[j][1], k[j + 1][0] - k[j][0]);
                a = Math.abs(Math.atan2(Math.sin(a), Math.cos(a)));
                if (a > .6) v *= Math.min(1, .3 + Math.abs(s - at[j]) / 10);
            }
            if (flick) v *= 1 + 2.6 * Math.max(0, 1 - (total - s) / (.45 * total));
            else v *= Math.min(1, .25 + (total - s) / 8);
            s = Math.min(total, s + v * 4.17);
            ms += 4.17;
        }
        ArrayList<S> out = new ArrayList<>();
        double end = raw.get(raw.size() - 1)[2];
        for (double[] q : raw) {
            S a = new S();
            double up = Math.min(1, .18 + q[2] / 22), down = flick ? Math.min(1, .10 + (end - q[2]) / 28) : 1;
            a.x = (float) (q[0] + r.nextGaussian() * .12);
            a.y = (float) (q[1] + r.nextGaussian() * .12);
            a.p = (float) Math.max(.02, base * up * down + r.nextGaussian() * .006);
            a.t = t0 + Math.round(q[2]);
            out.add(a);
        }
        if (!flick) for (int j = 1; j <= 4; j++) {
            S a = new S(), z = out.get(out.size() - 1);
            a.x = z.x + (float) (r.nextGaussian() * .1);
            a.y = z.y + (float) (r.nextGaussian() * .1);
            a.p = (float) Math.max(.02, base * (1 - j * .24));
            a.t = z.t + 4;
            out.add(a);
        }
        return out;
    }
}
