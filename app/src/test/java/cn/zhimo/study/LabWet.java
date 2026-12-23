package cn.zhimo.study;

import android.graphics.*;
import android.os.*;
import android.view.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

/** 湿墨层：逐帧增量画出来的画面，必须和整屏重画的画面一致；抬笔前后也一致。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabWet {
    static final int W = 1600, H = 900;
    BoardView b; Doc d; long clock = 100000;
    final Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    final Canvas cv = new Canvas(bmp);

    @Before public void up() {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        b = new BoardView(a);
        new android.widget.FrameLayout(a).addView(b);
        b.layout(0, 0, W, H);
        b.maps.autoSpace = false;
        d = new Doc("lab");
        d.roots.add(new Node("."));
        d.zoom = 1;
        b.open(d);
        d.cx = 3000; d.cy = 3000;
        b.draw(cv);
    }

    void ev(int act, Sim.S s, long t0) {
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
        p.id = 0; p.toolType = MotionEvent.TOOL_TYPE_STYLUS;
        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
        c.x = s.x; c.y = s.y; c.pressure = s.p;
        MotionEvent e = MotionEvent.obtain(t0, s.t, act, 1, new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{c}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_STYLUS, 0);
        b.onTouchEvent(e);
        e.recycle();
    }

    int[] shot() { b.draw(cv); int[] p = new int[W * H]; bmp.getPixels(p, 0, W, 0, 0, W, H); return p; }

    /** 差值超过 limit 的像素数；far 之内（离抬笔点的像素距离）不计，那里允许补笔锋。 */
    static int differ(int[] a, int[] z, int limit, float x, float y, float far) {
        int n = 0;
        for (int i = 0; i < a.length; i++) {
            int g = Math.max(Math.abs(Color.green(a[i]) - Color.green(z[i])), Math.max(Math.abs(Color.red(a[i]) - Color.red(z[i])), Math.abs(Color.blue(a[i]) - Color.blue(z[i]))));
            if (g > limit && Math.hypot(i % W - x, i / W - y) > far) n++;
        }
        return n;
    }

    static int most(int[] a, int[] z, float x, float y, float far) {
        int most = 0;
        for (int i = 0; i < a.length; i++) if (Math.hypot(i % W - x, i / W - y) > far)
            for (int k = 0; k < 24; k += 8) most = Math.max(most, Math.abs((a[i] >> k & 255) - (z[i] >> k & 255)));
        return most;
    }

    void redraw() throws Exception {
        java.lang.reflect.Field f = BoardView.class.getDeclaredField("dirty");
        f.setAccessible(true);
        f.setBoolean(b, true);
    }

    @Test public void incrementalEqualsFull() throws Exception {
        String[] name = {"钢笔", "铅笔", "马克笔"};
        float[] width = {2.4f, 3f, 14f};
        double[][][] ks = {{{300, 300}, {390, 300}, {392, 360}, {370, 345}}, {{500, 200}, {470, 290}, {400, 340}},
                {{200, 400}, {260, 380}, {330, 430}, {420, 395}, {520, 440}, {640, 390}, {800, 450}, {950, 400}, {1100, 440}, {1300, 380}},
                {{250, 250}, {262, 262}}, {{254, 700}, {258, 500}, {900, 505}, {770, 515}, {255, 518}}, {{-20, 100}, {200, 60}, {1590, 10}}};
        StringBuilder log = new StringBuilder();
        for (float zoom : new float[]{1f, 2.63f, .41f}) for (int kind = 0; kind < 3; kind++) {
            d.items.clear();
            b.refresh();
            d.zoom = zoom;
            b.tool = kind; b.width = width[kind]; b.sensitivity = 1f; b.color = 0xff153278;
            shot();
            int worstUp = 0, worstMid = 0, mostUp = 0, mostMid = 0;
            for (int q = 0; q < ks.length; q++) {
                ArrayList<Sim.S> l = Sim.stroke(ks[q], q == 2 ? 1.2 : 1.6, q % 2 == 0, .45, clock, new Random(q));
                long t0 = l.get(0).t;
                ev(0, l.get(0), t0);
                int[] live = shot();
                for (int i = 1; i < l.size(); i++) {
                    ev(2, l.get(i), t0);
                    if (i % 2 == 0 || i == l.size() - 1) live = shot();
                }
                Sim.S z = l.get(l.size() - 1);
                ev(1, z, t0);
                clock = z.t + 100;
                int[] up = shot();
                // 允许补笔锋的范围：约 5.8 个笔宽，或最后 12ms 走过的距离；马克笔没有收锋
                Sim.S old = z;
                for (Sim.S v : l) if (v.t <= z.t - 12) old = v;
                float far = kind == 2 ? 0 : Math.max(6.5f * width[kind] * zoom * 2.5f, (float) Math.hypot(z.x - old.x, z.y - old.y)) + 6;
                worstUp = Math.max(worstUp, differ(live, up, 24, z.x, z.y, far));
                mostUp = Math.max(mostUp, most(live, up, z.x, z.y, far));
                redraw();
                int[] full = shot();
                worstMid = Math.max(worstMid, differ(up, full, 24, 0, 0, -1));
                mostMid = Math.max(mostMid, most(up, full, 0, 0, -1));
            }
            log.append(String.format("缩放%.2f %s：抬笔前后跳变 %d 像素（最大差 %d）；增量与整屏重画不符 %d 像素（最大差 %d）%n", zoom, name[kind], worstUp, mostUp, worstMid, mostMid));
            // 对照：0.6.3 在平板上由显卡直接画，抬笔时每笔有 126～306 个像素差值超过 24
            Assert.assertTrue(log.toString(), worstUp == 0 && worstMid <= 3);
        }
        System.out.print(log);
        d.zoom = 1;
    }

    /** 不重画整屏缓存，连写很多笔（笔迹互相叠压），再整屏重画，两者一致；撤销后不留残影。 */
    @Test public void pile() throws Exception {
        b.tool = 2; b.width = 14; b.color = 0xffde8b21;
        int[] blank = shot();
        for (int i = 0; i < 24; i++) {
            ArrayList<Sim.S> l = Sim.stroke(new double[][]{{200 + i * 9, 200 + i * 7}, {700 - i * 5, 420}}, 3, false, .4, clock, new Random(i));
            for (int j = 0; j < l.size(); j++) ev(j == 0 ? 0 : 2, l.get(j), l.get(0).t);
            shot();
            ev(1, l.get(l.size() - 1), l.get(0).t);
            clock = l.get(l.size() - 1).t + 90;
        }
        int[] wet = shot();
        redraw();
        int gap = differ(wet, shot(), 6, 0, 0, -1);
        System.out.println("24 笔半透明马克笔叠压：增量与整屏重画相差 " + gap + " 像素");
        Assert.assertEquals(0, gap);
        while (!d.items.isEmpty()) b.undo();
        Assert.assertEquals("撤销后不留残影", 0, differ(blank, shot(), 2, 0, 0, -1));
    }

    @Test public void cost() {
        b.tool = 0; b.width = 4; b.sensitivity = 1;
        ArrayList<Sim.S> l = Sim.stroke(new double[][]{{100, 100}, {1500, 150}, {1500, 300}, {100, 350}, {100, 500}, {1500, 560}, {1400, 800}, {100, 850}}, 1.2, false, .4, clock, new Random(1));
        ev(0, l.get(0), l.get(0).t);
        ArrayList<Long> ns = new ArrayList<>();
        for (int i = 1; i + 1 < l.size(); i += 2) {
            ev(2, l.get(i), l.get(0).t);
            ev(2, l.get(i + 1), l.get(0).t);
            long t = System.nanoTime();
            b.draw(cv);
            ns.add(System.nanoTime() - t);
        }
        ev(1, l.get(l.size() - 1), l.get(0).t);
        Collections.sort(ns);
        System.out.printf("一笔 %d 个采样点的超长笔画，每帧整个画布绘制 中位 %.2fms 最慢 %.2fms（Mac，含整屏贴图）%n", l.size(), ns.get(ns.size() / 2) / 1e6, ns.get(ns.size() - 1) / 1e6);
    }
}
