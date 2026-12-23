package cn.zhimo.study;

import android.graphics.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

/** 墨迹稳不稳：已经画到屏幕上的墨，在书写途中和抬笔之后还会不会变。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LabSteady {
    static final float DEN = 2.5f;
    static final int K = 2, W = 320, H = 240;
    /** 名称、关键点（像素）、速度 px/ms、是否甩出。 */
    static final Object[][] CASES = {
            {"横（顿笔收）", new double[][]{{60, 120}, {130, 116}}, .75, false},
            {"长横", new double[][]{{40, 120}, {260, 112}}, 1.0, false},
            {"撇（甩出）", new double[][]{{180, 60}, {165, 110}, {120, 165}}, .9, true},
            {"横折钩", new double[][]{{80, 70}, {160, 66}, {158, 150}, {140, 138}}, .85, true},
            {"点", new double[][]{{120, 100}, {131, 114}}, .35, false},
            {"连笔 m", new double[][]{{60, 140}, {70, 100}, {82, 138}, {94, 100}, {106, 138}, {118, 100}, {132, 138}, {146, 128}}, .8, true},
            {"快写急停", new double[][]{{40, 130}, {250, 118}}, 2.0, false},
            {"快速连笔", new double[][]{{40, 150}, {70, 90}, {95, 150}, {125, 90}, {150, 150}, {180, 90}, {205, 150}}, 2.0, false},
            {"慢写", new double[][]{{60, 120}, {130, 122}}, .28, false},
    };

    static final class R { float oldShrink, shrink, swell, overshoot, back, lift; int flips, lost, oldLost; }

    static R run(int kind, float width, float sens, Object[] c, int seed) {
        Nib nib = new Nib();
        Ink ink = new Ink();
        nib.begin(kind, width, sens, 1f, DEN);
        ArrayList<Sim.S> l = Sim.stroke((double[][]) c[1], (Double) c[2], (Boolean) c[3], .38, 1000, new Random(seed));
        R r = new R();
        int max = l.size() + 2;
        float[] top = new float[max], last = new float[max], dir = new float[max], turn = new float[max];
        Bitmap b = Bitmap.createBitmap(W * K, H * K, Bitmap.Config.ARGB_8888);
        int[] now = new int[W * K * H * K], peak = new int[now.length];
        long[] seen = new long[now.length];
        int at = 0;
        float ahead = 0, headX = 0, headY = 0, tipX = 0, tipY = 0;
        long end = l.get(l.size() - 1).t;
        for (long t = 1008; ; t += 8) {
            boolean done = t > end + 8;
            while (at < l.size() && l.get(at).t <= t) { Sim.S s = l.get(at++); nib.add(s.x / DEN, s.y / DEN, s.p, s.t); }
            b.eraseColor(0);
            Canvas v = new Canvas(b);
            v.scale(DEN * K, DEN * K);
            if (!done) ink.drawLive(v, nib, 0xff000000, 1f);
            else {
                nib.end(l.get(l.size() - 1).x / DEN, l.get(l.size() - 1).y / DEN, 0f, end + 4);
                nib.shape(true);
                Item it = new Item();
                it.kind = kind; it.color = 0xff000000; it.width = width; it.sensitivity = sens;
                it.pts = Arrays.copyOf(nib.pts, nib.size * 3);
                it.update();
                ink.draw(v, it, 1f);
            }
            // 笔尖最前端：冒出采样点多少，以及比上一帧倒退了多少
            int e = nib.count * 3 - 3, z = nib.size * 3 - 3;
            float ex = DEN * (nib.pts[z] - nib.pts[e]), ey = DEN * (nib.pts[z + 1] - nib.pts[e + 1]), out = (float) Math.hypot(ex, ey);
            r.overshoot = Math.max(r.overshoot, out);
            if (ahead > 0f) {
                float mx = DEN * nib.pts[z] - tipX, my = DEN * nib.pts[z + 1] - tipY;
                r.back = Math.max(r.back, -(mx * headX + my * headY) / ahead);
            }
            ahead = out; headX = ex; headY = ey; tipX = DEN * nib.pts[z]; tipY = DEN * nib.pts[z + 1];
            for (int i = 0; i < nib.count; i++) {
                float w = DEN * Ink.strokeWidth(kind, width, sens, nib.pts[i * 3 + 2]);
                if (last[i] > 0) {
                    float d = w - last[i];
                    r.shrink = Math.max(r.shrink, top[i] - w);
                    if (t - nib.when[i] > 24) { r.oldShrink = Math.max(r.oldShrink, top[i] - w); if (i > 2) r.swell = Math.max(r.swell, d); }
                    if (Math.abs(d) > .15f) {
                        if (dir[i] * d < 0) r.flips++;
                        dir[i] = d;
                    }
                }
                last[i] = w;
                top[i] = Math.max(top[i], w);
            }
            b.getPixels(now, 0, W * K, 0, 0, W * K, H * K);
            int lost = 0;
            for (int i = 0; i < now.length; i++) {
                int a = now[i] >>> 24;
                if (peak[i] - a > 90) { lost++; if (t - seen[i] > 32) r.oldLost++; peak[i] = a; }
                else if (a > peak[i]) { if (peak[i] < 90) seen[i] = t; peak[i] = a; }
            }
            r.lost += lost;
            if (done) { r.lift = lost / (float) (K * K); return r; }
        }
    }

    @Test public void report() {
        for (float width : new float[]{2.4f, 4f}) for (Object[] c : CASES) {
            R z = new R();
            int n = 12;
            for (int q = 0; q < n; q++) {
                R r = run(0, width, .65f, c, q);
                z.shrink = Math.max(z.shrink, r.shrink); z.oldShrink = Math.max(z.oldShrink, r.oldShrink);
                z.swell = Math.max(z.swell, r.swell); z.back = Math.max(z.back, r.back); z.overshoot = Math.max(z.overshoot, r.overshoot); z.flips += r.flips; z.lost += r.lost; z.oldLost += r.oldLost; z.lift += r.lift;
            }
            System.out.printf("宽%.1f %-8s 变细最多%.2fpx（旧墨%.2fpx） 旧墨变粗%.2fpx 冒头%.2fpx（倒退%.2fpx） 粗细来回%.1f次/笔 退墨%.0fpx²/笔（旧墨%.0f，抬笔瞬间%.0f）%n",
                    width, c[0], z.shrink, z.oldShrink, z.swell, z.overshoot, z.back, z.flips / (float) n, z.lost / (float) (n * K * K), z.oldLost / (float) (n * K * K), z.lift / n);
            Assert.assertTrue(c[0] + " 书写途中的墨只增不缩", z.oldShrink < .01f && z.flips == 0 && z.back < .01f && z.shrink < .05f);
        }
    }
}
