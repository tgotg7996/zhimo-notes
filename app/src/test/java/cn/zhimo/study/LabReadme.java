package cn.zhimo.study;

import android.view.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

/** 生成 README 用的截图：课程导图上用三种笔做批注。全程走真实触摸路径。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabReadme {
    private Kit kit;
    private BoardView b;
    private long clock = 100000;
    private final Random r = new Random(5);

    /** 按屏幕像素写一笔。 */
    private void pen(int tool, float width, int color, double speed, boolean flick, double[]... points) {
        b.tool = tool;
        b.width = width;
        b.color = color;
        ArrayList<Sim.S> l = Sim.stroke(points, speed, flick, .45, clock, r);
        for (int i = 0; i < l.size(); i++) event(i == 0 ? 0 : i == l.size() - 1 ? 1 : 2, l.get(i), l.get(0).t);
        clock = l.get(l.size() - 1).t + 120;
    }

    private void event(int act, Sim.S s, long down) {
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
        p.toolType = MotionEvent.TOOL_TYPE_STYLUS;
        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
        c.x = s.x; c.y = s.y; c.pressure = s.p;
        MotionEvent e = MotionEvent.obtain(down, s.t, act, 1, new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{c}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_STYLUS, 0);
        b.onTouchEvent(e);
        e.recycle();
    }

    /** 椭圆弧，角度为圈数。 */
    private static double[][] arc(double x, double y, double rx, double ry, double from, double to) {
        double[][] p = new double[40][];
        for (int i = 0; i < p.length; i++) {
            double t = (from + (to - from) * i / (p.length - 1)) * 2 * Math.PI;
            p[i] = new double[]{x + rx * Math.cos(t), y + ry * Math.sin(t)};
        }
        return p;
    }

    private Node node(String title) {
        for (Node n : b.maps.shown) if (n.title.contains(title)) return n;
        throw new AssertionError(title);
    }

    private double x(Node n, float at) { return b.getWidth() / 2f + (n.x + n.w * at - b.doc.cx) * b.doc.zoom * b.den; }
    private double y(Node n) { return b.getHeight() / 2f + (n.y - b.doc.cy) * b.doc.zoom * b.den; }

    @Test public void annotated() throws Exception {
        kit = new Kit();
        b = kit.a.board;
        Doc d = kit.a.store.template();
        d.id = UUID.randomUUID().toString();
        d.name = "进程调度";
        kit.a.openDoc(d, false);
        b.maps.autoSpace = false;
        b.showLesson(20);
        kit.settle();
        int red = 0xffd93636, ink = 0xff17191f, amber = 0xffffc107, blue = 0xff1f4fd8;
        Node high = node("高级调度"), low = node("低级调度"), rare = node("发生频率最低"), often = node("发生频率最高"), cpu = node("就绪进程获得");
        // 马克笔涂重点
        pen(2, 16, amber, 2.4, false, new double[]{x(often, 0) - 6, y(often)}, new double[]{x(often, 1) + 4, y(often) - 3});
        pen(2, 16, amber, 2.4, false, new double[]{x(rare, 0) - 6, y(rare)}, new double[]{x(rare, 1) + 4, y(rare) - 2});
        // 红笔圈注、划线
        pen(0, 3.2f, red, 2.2, true, arc((x(low, 0) + x(low, 1)) / 2, y(low), (x(low, 1) - x(low, 0)) * .66, 62, -.3, .76));
        pen(0, 3, red, 2, true, new double[]{x(cpu, 0), y(cpu) + 34}, new double[]{x(cpu, .5f), y(cpu) + 38}, new double[]{x(cpu, 1), y(cpu) + 32});
        // 由上到下的箭头
        double ax = Math.max(x(rare, 1), x(often, 1)) + 250, top = y(rare), end = y(often);
        pen(0, 3, blue, 2.4, false, new double[]{ax, top}, new double[]{ax + 46, (top + end) / 2}, new double[]{ax, end});
        pen(0, 3, blue, 1.6, true, new double[]{ax + 44, end - 34}, new double[]{ax, end}, new double[]{ax - 6, end - 58});
        // 铅笔画三级队列草图
        double bx = ax + 170;
        for (int i = 0; i < 3; i++) {
            double t = top + (end - top) * i / 2 - 40;
            pen(1, 2.4f, ink, 1.8, false, new double[]{bx, t}, new double[]{bx + 250, t - 4}, new double[]{bx + 252, t + 78}, new double[]{bx + 2, t + 80}, new double[]{bx, t});
            for (int k = 0; k < i * 2 + 1; k++) pen(1, 2.4f, ink, 1.6, true, new double[]{bx + 26 + k * 44, t + 16}, new double[]{bx + 22 + k * 44, t + 62});
        }
        // 对勾
        pen(0, 4, red, 2, true, new double[]{x(high, 0) - 96, y(high) - 4}, new double[]{x(high, 0) - 74, y(high) + 26}, new double[]{x(high, 0) - 22, y(high) - 46});
        b.tool = 0;
        kit.a.toolbar.useTool(0);
        kit.shot("readme-批注");
        Assert.assertTrue(b.doc.items.size() >= 18);
    }
}
