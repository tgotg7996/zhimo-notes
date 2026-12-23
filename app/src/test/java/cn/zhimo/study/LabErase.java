package cn.zhimo.study;

import android.graphics.*;
import android.view.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

/** 橡皮：在大图上密集批注后来回擦。量每一帧的主线程耗时，并核对局部重画与整屏重画一致。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabErase {
    static final int W = 3200, H = 1810;
    MainActivity a; BoardView b; Doc d; long clock = 100000;
    Bitmap bmp; Canvas cv;

    @Before public void up() {
        a = Robolectric.buildActivity(MainActivity.class).setup().get();
        b = new BoardView(a);
        new android.widget.FrameLayout(a).addView(b);
        b.layout(0, 0, W, H);
        bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        cv = new Canvas(bmp);
    }

    void ev(int act, float x, float y, long t0, long t) {
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
        p.id = 0; p.toolType = MotionEvent.TOOL_TYPE_STYLUS;
        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
        c.x = x; c.y = y; c.pressure = .4f;
        MotionEvent e = MotionEvent.obtain(t0, t, act, 1, new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{c}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_STYLUS, 0);
        b.onTouchEvent(e);
        e.recycle();
    }

    /** 85 讲级别的导图 + 2520×1276 大图 + 5 行手写。笔迹按写字时的缩放生成。 */
    void scene(float zoom, int kind) {
        d = new Doc("lab");
        Node root = new Node("操作系统");
        d.roots.add(root);
        for (int i = 0; i < 6; i++) {
            Node ch = new Node("第 " + i + " 章 进程同步与互斥"); root.add(ch);
            for (int j = 0; j < 14; j++) { Node n = new Node("多生产者与多消费者 " + j); ch.add(n); for (int k = 0; k < 4; k++) n.add(new Node("父亲等盘空 → 放苹果 → V apple " + k)); }
        }
        d.zoom = zoom;
        b.maps.autoSpace = false;
        b.open(d);
        d.zoom = zoom;
        Node n = root.kids.get(2).kids.get(5).kids.get(1);
        d.cx = n.x + n.w + 380; d.cy = n.y;
        Bitmap img = Bitmap.createBitmap(2520, 1276, Bitmap.Config.ARGB_8888);
        Canvas ic = new Canvas(img); ic.drawColor(0xffe8e8e8);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setTextSize(34);
        for (int y = 40; y < 1276; y += 44) ic.drawText("semaphore plate = 1;   P(mutex); 从盘中取出苹果; V(mutex);", 30, y, p);
        for (int s : new int[]{256, 512, 1024, 2048, 4096}) a.pictures.cache.put("pic@" + s, img);
        Item pic = new Item(); pic.kind = 3; pic.image = "pic"; pic.owner = n; pic.x = n.x + n.w + 60; pic.y = n.y - 160; pic.w = 640; pic.h = 324; pic.rebind(n); pic.update(); d.items.add(pic);
        b.refresh();
        // 排布会挪节点，以图最终的位置为画面中心
        RectF at = pic.world();
        d.cx = at.centerX(); d.cy = at.centerY();
        Random r = new Random(3);
        float k = 2.5f * zoom;
        for (int row = 0; row < 5; row++) for (int col = 0; col < 26; col++) for (int s = 0; s < 6; s++) {
            double x = 700 + col * 62 + r.nextInt(34), y = 500 + row * 90 + r.nextInt(44);
            Nib q = new Nib();
            q.begin(kind, 1.8f, .95f, zoom, 2.5f);
            for (Sim.S z : Sim.stroke(new double[][]{{x, y}, {x + 14 + r.nextInt(24), y - 3 + r.nextInt(6)}, {x + r.nextInt(30), y + 10 + r.nextInt(30)}}, .3, r.nextBoolean(), .38, 1000, r))
                q.add(d.cx + (z.x - W / 2f) / k, d.cy + (z.y - H / 2f) / k, z.p, z.t);
            q.shape(true);
            Item it = new Item(); it.kind = kind; it.color = 0xff17191f; it.width = 1.8f; it.sensitivity = .95f;
            it.pts = Arrays.copyOf(q.pts, q.size * 3); it.update(); it.rebind(n); d.items.add(it);
        }
        b.refresh();
        b.draw(cv);
    }

    static String mid(ArrayList<Float> l) { Collections.sort(l); return String.format("中位 %.1f 95%%位 %.1f 最慢 %.1f", l.get(l.size() / 2), l.get(l.size() * 95 / 100), l.get(l.size() - 1)); }

    @Test public void cost() throws Exception {
        for (int kind = 0; kind < 2; kind++) for (float zoom : new float[]{.83f, 2.6f, 6f}) for (int whole = 0; whole < 2; whole++) {
            scene(zoom, kind);
            b.tool = 3; b.whole = whole == 1; b.eraserSize = 24;
            ArrayList<Float> input = new ArrayList<>(), draw = new ArrayList<>();
            int before = d.items.size();
            long t1 = System.nanoTime();
            b.tiles.reset();
            b.draw(cv);
            float full = (System.nanoTime() - t1) / 1e6f;
            int painted = b.tiles.painted.get();
            for (int row = 0; row < 3; row++) {
                long t0 = clock;
                ev(0, 690, 515 + row * 90, t0, t0);
                for (int i = 0; i < 60; i++) {
                    long s = System.nanoTime();
                    ev(2, 690 + i * 26, 515 + row * 90 + (float) Math.sin(i * .7) * 22, t0, t0 + i * 8);
                    input.add((System.nanoTime() - s) / 1e6f);
                    s = System.nanoTime();
                    b.draw(cv);
                    draw.add((System.nanoTime() - s) / 1e6f);
                }
                ev(1, 690 + 59 * 26, 515 + row * 90, t0, t0 + 490);
                clock += 900;
            }
            System.out.printf("%s 缩放%.2f %s 对象%d→%d｜擦除计算 %s｜绘制 %s｜整屏重画一次 %.1f 毫秒%n", kind == 0 ? "钢笔" : "铅笔", zoom, whole == 1 ? "整笔擦" : "像素擦", before, d.items.size(), mid(input), mid(draw), full);
            Assert.assertTrue("确实擦到了东西", before != d.items.size());
            Assert.assertEquals("擦除途中只该补画局部", painted, b.tiles.painted.get());
        }
    }

    int[] shot() { b.draw(cv); int[] p = new int[W * H]; bmp.getPixels(p, 0, W, 0, 0, W, H); return p; }

    /** 不一致时存下对照图（左：局部补画，右：整屏重画），并打印范围。 */
    static void dump(int[] now, int[] full, String name) throws Exception {
        Rect r = new Rect();
        for (int i = 0; i < now.length; i++) if (Math.abs(Color.green(now[i]) - Color.green(full[i])) > 24) r.union(i % W, i / W, i % W + 1, i / W + 1);
        System.out.println("  不符范围 " + r);
        r.inset(-30, -30);
        r.intersect(0, 0, W, H);
        int w = Math.min(r.width(), 900), h = Math.min(r.height(), 900);
        Bitmap two = Bitmap.createBitmap(w * 2 + 10, h, Bitmap.Config.ARGB_8888);
        two.setPixels(now, r.top * W + r.left, W, 0, 0, w, h);
        two.setPixels(full, r.top * W + r.left, W, w + 10, 0, w, h);
        try (java.io.FileOutputStream f = new java.io.FileOutputStream(System.getProperty("out") + "/erase-" + name + ".png")) { two.compress(Bitmap.CompressFormat.PNG, 100, f); }
    }

    /**
     * 两张画面肉眼一致。Skia 画近水平的边缘时按 1/4 行取整，位图原点不同会有零星像素差一档（64 级以内），
     * 看不出来；漏画、错位、颗粒对不齐则会成片出现或差得更多。
     */
    static String same(int[] now, int[] full, String what, String file) throws Exception {
        int bad = LabWet.differ(now, full, 24, 0, 0, -1), most = LabWet.most(now, full, W, 0, 0, -1);
        String r = "与整屏重画不符 " + bad + " 像素（最大差 " + most + "）";
        if (bad > 40 || most > 70) dump(now, full, file);
        Assert.assertTrue(what + "：" + r, bad <= 40 && most <= 70);
        return r;
    }

    /** 等后台把四周和底图都备好。 */
    void calm() {
        for (int i = 0, calm = 0; calm < 3; i++) {
            Assert.assertTrue("后台一直停不下来", i < 1500);
            b.draw(cv);
            try { Thread.sleep(4); } catch (InterruptedException e) { throw new AssertionError(e); }
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200));
            calm = b.tiles.idle() ? calm + 1 : 0;
        }
    }

    /** 沿折线走一趟；draw：每几个事件画一帧。cancel：最后被系统取消。 */
    void go(Random r, int points, boolean cancel) {
        long t0 = clock;
        float x = 650 + r.nextInt(1700), y = 460 + r.nextInt(560), dx = r.nextInt(50) - 25, dy = r.nextInt(30) - 15;
        ev(0, x, y, t0, t0);
        for (int i = 1; i <= points; i++) {
            x += dx + r.nextInt(9) - 4; y += dy + r.nextInt(9) - 4;
            ev(2, x, y, t0, t0 + i * 6);
            if (r.nextInt(3) > 0) b.draw(cv);
        }
        ev(cancel ? 3 : 1, x, y, t0, t0 + points * 6 + 6);
        clock = t0 + points * 6 + 300;
    }

    void hand(int act, long t0, long t, float... xy) {
        int n = xy.length / 2;
        MotionEvent.PointerProperties[] p = new MotionEvent.PointerProperties[n];
        MotionEvent.PointerCoords[] c = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) {
            p[i] = new MotionEvent.PointerProperties(); p[i].id = i; p[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            c[i] = new MotionEvent.PointerCoords(); c[i].x = xy[i * 2]; c[i].y = xy[i * 2 + 1]; c[i].pressure = 1;
        }
        MotionEvent e = MotionEvent.obtain(t0, t, act, n, p, c, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        b.onTouchEvent(e);
        e.recycle();
    }

    /** 手掌蹭一下（单点拖动或两点缩放）随即被系统取消：画面退回原样，已画好的不作废。真正的平移照常生效。 */
    @Test public void palm() throws Exception {
        Tiles.inline = false;
        scene(.83f, 0);
        b.tool = 3; b.eraserSize = 24;
        go(new Random(1), 20, false);
        int[] before = shot();
        float x = d.cx, y = d.cy, z = d.zoom;
        clock += 5000;
        calm();
        for (int two = 0; two < 2; two++) {
            long t = clock += 1000;
            Assert.assertTrue(b.tiles.steady(b.den * d.zoom));
            hand(MotionEvent.ACTION_DOWN, t, t, 2043, 1405);
            b.draw(cv);
            if (two == 1) hand(MotionEvent.ACTION_POINTER_DOWN | 1 << 8, t, t + 10, 2043, 1405, 2300, 1500);
            for (int i = 1; i < 5; i++) {
                if (two == 0) hand(MotionEvent.ACTION_MOVE, t, t + 10 + i * 8, 2043 - i * 30, 1405 - i * 12);
                else hand(MotionEvent.ACTION_MOVE, t, t + 10 + i * 8, 2043 - i * 30, 1405 - i * 12, 2300 + i * 9, 1500);
                b.draw(cv);
            }
            Assert.assertTrue("手势确实带动了画面", x != d.cx);
            if (two == 0) hand(MotionEvent.ACTION_CANCEL, t, t + 60, 1923, 1357);
            else hand(MotionEvent.ACTION_CANCEL, t, t + 60, 1923, 1357, 2336, 1500);
            Assert.assertTrue(d.cx == x && d.cy == y && d.zoom == z);
            // 两指张开得多时后台可能已换了清晰度，退回后再换回来；单指蹭动则什么都不用重画
            if (two == 0) Assert.assertTrue("误触让画好的画面作废了", b.tiles.steady(b.den * d.zoom));
            calm();
            same(before, shot(), "误触退回", "palm");
        }
        long t = clock += 1000;
        hand(MotionEvent.ACTION_DOWN, t, t, 2000, 1000);
        for (int i = 1; i < 9; i++) hand(MotionEvent.ACTION_MOVE, t, t + i * 8, 2000 - i * 30, 1000);
        hand(MotionEvent.ACTION_UP, t, t + 80, 1760, 1000);
        Assert.assertEquals("正常平移不受影响", 240 / 2.5f / z, d.cx - x, 12);
        Tiles.inline = true;
        int[] now = shot();
        b.tiles.reset();
        same(now, shot(), "正常平移", "palm");
        System.out.println("误触取消：画面退回原位；正常平移生效");
    }

    /** 擦、写、撤销、重做、中途取消、删选中的图、插文字随机混着来，一直只补画局部；结果必须和整屏重画一致。 */
    @Test public void patchEqualsFull() throws Exception {
        int patched = 0;
        for (int round = 0; round < 6; round++) {
            float zoom = new float[]{.83f, 2.6f, 6f, .83f, .3f, 1.37f}[round];
            scene(zoom, round % 2);
            b.width = new float[]{2.4f, 2f, 14f}[round % 3]; b.sensitivity = 1; b.color = 0xffc0392b;
            Random r = new Random(round);
            StringBuilder log = new StringBuilder("缩放" + zoom + "：");
            for (int lap = 0; lap < 3; lap++) {
                int painted = b.tiles.painted.get();
                for (int k = 0; k < 14; k++) {
                    int op = r.nextInt(12);
                    if (op < 5) { b.tool = 3; b.whole = r.nextInt(3) == 0; b.eraserSize = 6 + r.nextInt(40); go(r, 4 + r.nextInt(24), op == 4); log.append(op == 4 ? "擦后取消 " : "擦 "); }
                    else if (op < 8) { b.tool = round % 3; go(r, 4 + r.nextInt(14), false); log.append("写 "); }
                    else if (op < 10) { b.undo(); log.append("撤销 "); }
                    else if (op == 10) { b.redo(); log.append("重做 "); }
                    else { b.insertTextAt("P(mutex) 与 V(mutex) 要成对", d.cx + r.nextInt(200) / zoom, d.cy + r.nextInt(200) / zoom, null); b.clearSelection(); log.append("文字 "); }
                    if (r.nextBoolean()) b.draw(cv);
                }
                b.clearSelection();
                int[] now = shot();
                if (b.tiles.painted.get() == painted) patched++;
                b.tiles.reset();
                int[] full = shot();
                System.out.printf("%s%n  %s%n", log, same(now, full, log.toString(), round + "-" + lap));
                log.setLength(0);
            }
        }
        Assert.assertTrue("多数回合应当只做局部补画，实际 " + patched, patched >= 12);
    }
}
