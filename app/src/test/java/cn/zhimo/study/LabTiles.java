package cn.zhimo.study;

import android.graphics.*;
import android.os.Looper;
import android.view.*;
import java.time.Duration;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

/** 画面缓存的后台路径：真实线程、接近真实的帧间隔。平移缩放途中不空、不重画旧的，停下后与整屏重画一致。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabTiles {
    static final int W = 3200, H = 1810;
    final LabErase kit = new LabErase();
    BoardView b; Doc d;
    /** 每帧主线程耗时；出现空白（既没有正图也没有底图）的帧数。 */
    final ArrayList<Float> cost = new ArrayList<>();
    int gaps;

    @Before public void up() {
        kit.up();
        b = kit.b;
    }

    @After public void down() { Tiles.inline = true; }

    void scene(float zoom) {
        Tiles.inline = true;
        kit.scene(zoom, 0);
        d = kit.d;
        b.tool = 0;
        b.tiles.reset();
        Tiles.inline = false;
        kit.calm();
    }

    void frame() {
        long t = System.nanoTime();
        b.draw(kit.cv);
        float ms = (System.nanoTime() - t) / 1e6f;
        cost.add(ms);
        if (!b.tiles.covered()) gaps++;
        try { Thread.sleep(Math.max(1, 8 - (long) ms)); } catch (InterruptedException e) { throw new AssertionError(e); }
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(8));
    }

    /** 一指平移或两指缩放。 */
    void pan(float dx, float dy, int frames) {
        long t = kit.clock += 1000;
        kit.hand(MotionEvent.ACTION_DOWN, t, t, 1600, 900);
        for (int i = 1; i <= frames; i++) {
            kit.hand(MotionEvent.ACTION_MOVE, t, t + i * 8, 1600 + dx * i, 900 + dy * i);
            frame();
        }
        kit.hand(MotionEvent.ACTION_UP, t, t + frames * 8 + 8, 1600 + dx * frames, 900 + dy * frames);
    }

    void pinch(float from, float to, int frames) {
        long t = kit.clock += 1000;
        kit.hand(MotionEvent.ACTION_DOWN, t, t, 1600 - from, 900);
        kit.hand(MotionEvent.ACTION_POINTER_DOWN | 1 << 8, t, t + 4, 1600 - from, 900, 1600 + from, 900);
        for (int i = 1; i <= frames; i++) {
            float r = (float) (from * Math.pow(to / from, i / (double) frames));
            kit.hand(MotionEvent.ACTION_MOVE, t, t + 4 + i * 8, 1600 - r, 900, 1600 + r, 900);
            frame();
        }
        kit.hand(MotionEvent.ACTION_POINTER_UP | 1 << 8, t, t + frames * 8 + 8, 1600 - to, 900, 1600 + to, 900);
        kit.hand(MotionEvent.ACTION_UP, t, t + frames * 8 + 12, 1600 - to, 900);
    }

    void report(String name) {
        System.out.printf("%s：每帧主线程 %s｜%d 帧里有空白 %d 帧%n", name, LabErase.mid(cost), cost.size(), gaps);
        cost.clear();
        gaps = 0;
    }

    /** 停下后画面必须与从头整块重画一致。 */
    void same(String name) throws Exception {
        kit.calm();
        int[] now = kit.shot();
        b.tiles.reset();
        int[] full = kit.shot();
        System.out.println("  停下后" + LabErase.same(now, full, name, "tiles"));
        kit.calm();
    }

    @Test public void panKeepsWhatIsDrawn() throws Exception {
        scene(.83f);
        int before = b.tiles.painted.get();
        pan(-12, -4, 60);
        int edge = b.tiles.painted.get() - before;
        report("平移 720×240 像素");
        Assert.assertEquals(0, gaps);
        // 右边和下边各露出一两列、一行，加上外圈；远少于整屏重画的几十块再乘以刷新次数
        System.out.println("途中只补画了 " + edge + " 块（一屏约 35 块）");
        Assert.assertTrue("平移途中重画了 " + edge, edge < 50);
        same("平移");
        before = b.tiles.painted.get();
        pan(3, 1, 20);
        kit.calm();
        Assert.assertTrue("在预备好的范围内挪动几乎不用画", b.tiles.painted.get() - before <= 36);
        pan(-60, 0, 30);
        report("快速平移 1800 像素");
        same("快速平移");
    }

    @Test public void zoomNeverShowsHoles() throws Exception {
        for (float[] z : new float[][]{{.83f, 200, 600}, {2.6f, 600, 200}, {2.6f, 700, 100}, {.83f, 300, 330}, {6f, 800, 90}}) {
            scene(z[0]);
            pinch(z[1], z[2], 45);
            String name = String.format("缩放 %.2f → %.2f", z[0], d.zoom);
            int holes = gaps;
            report(name);
            Assert.assertTrue(name + " 空白帧 " + holes, holes == 0);
            // 松手到换上清楚的一套
            int wait = 0;
            while (!b.tiles.steady(b.den * d.zoom) && wait < 200) { frame(); wait++; }
            System.out.printf("  松手后 %d 帧换上清楚的画面%n", wait);
            cost.clear();
            gaps = 0;
            same(name);
        }
    }

    /** 平移、缩放、写、擦、撤销混着来，中间不等后台，最后必须和整屏重画一致。 */
    @Test public void mixedEqualsFull() throws Exception {
        for (int round = 0; round < 3; round++) {
            scene(new float[]{.83f, 2.6f, .4f}[round]);
            float x = d.cx, y = d.cy, zoom = d.zoom;
            b.width = 2.4f; b.sensitivity = 1; b.color = 0xffc0392b;
            Random r = new Random(round);
            StringBuilder log = new StringBuilder();
            for (int k = 0; k < 26; k++) {
                int op = r.nextInt(8);
                if (op < 2) { pan(r.nextInt(30) - 15, r.nextInt(20) - 10, 5 + r.nextInt(10)); log.append("移 "); }
                else if (op == 2) { pinch(300, 200 + r.nextInt(250), 6 + r.nextInt(8)); log.append("缩 "); }
                else if (op < 5) { b.tool = 0; kit.go(r, 4 + r.nextInt(14), false); log.append("写 "); }
                else if (op == 5) { b.tool = 3; b.eraserSize = 20 + r.nextInt(30); kit.go(r, 4 + r.nextInt(20), false); log.append("擦 "); }
                else if (op == 6) { b.undo(); log.append("撤销 "); }
                else { b.redo(); log.append("重做 "); }
                if (r.nextBoolean()) frame();
                if (k == 12) { d.cx = x; d.cy = y; d.zoom = zoom; b.invalidate(); }
            }
            same(log.toString());
        }
    }

    /** 拖一张占半个屏幕的图，松手后的第一帧它就得在新位置，不能闪没。 */
    @Test public void dropDoesNotBlink() throws Exception {
        scene(1.7f);
        Item pic = null;
        for (Item it : d.items) if (it.kind == 3) pic = it;
        b.tool = 4;
        b.selectOne(pic);
        for (int i = 0; i < 4; i++) frame();
        float x = 1500, y = 900;
        long t = kit.clock += 1000;
        kit.ev(MotionEvent.ACTION_DOWN, x, y, t, t);
        for (int i = 1; i <= 12; i++) {
            kit.ev(MotionEvent.ACTION_MOVE, x - i * 14, y + i * 9, t, t + i * 8);
            frame();
        }
        kit.ev(MotionEvent.ACTION_UP, x - 168, y + 108, t, t + 104);
        int[] first = kit.shot();
        Assert.assertNotSame("图确实被挪动了", pic, b.selected.get(0));
        kit.calm();
        System.out.println("松手后第一帧" + LabErase.same(first, kit.shot(), "松手第一帧", "drop"));
    }
}
