package cn.zhimo.study;

import android.graphics.*;
import android.os.*;
import android.view.*;
import java.time.Duration;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

/** 写完停笔之后：抬笔那一帧、以及自动避让前后，已有笔迹在屏幕上动没动。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabSettle {
    static final int W = 1600, H = 900;
    BoardView b; Doc d; long clock;
    final Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    final Canvas cv = new Canvas(bmp);

    void open(float zoom) {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        b = new BoardView(a);
        new android.widget.FrameLayout(a).addView(b);
        b.layout(0, 0, W, H);
        d = new Doc("lab");
        Node root = new Node("操作系统");
        for (String s : new String[]{"进程管理", "内存管理", "文件管理", "输入输出"}) {
            Node n = new Node(s); n.parent = root; root.kids.add(n);
            for (int i = 0; i < 3; i++) { Node m = new Node(s + " " + i); m.parent = n; n.kids.add(m); }
        }
        d.roots.add(root);
        d.zoom = zoom;
        b.open(d);
        d.zoom = zoom;
        Node n = root.kids.get(1).kids.get(1);
        d.cx = n.x + n.w + 90; d.cy = n.y + 3.3f;
        b.color = 0xff17191f; b.width = 2.4f; b.sensitivity = .65f;
        b.draw(cv);
        clock = SystemClock.uptimeMillis() + 5000;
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

    static String diff(int[] a, int[] z) {
        int n = 0, max = 0;
        for (int i = 0; i < a.length; i++) { int g = Math.abs(Color.green(a[i]) - Color.green(z[i])); if (g > 8) n++; max = Math.max(max, g); }
        return n + " 像素变了，最大差 " + max;
    }

    @Test public void settle() {
        for (float zoom : new float[]{1f, 1.37f, .8f}) for (int two = 0; two < 3; two++) {
            open(zoom);
            float cx = d.cx, cy = d.cy;
            Random r = new Random(4);
            int[] live = null, up = null;
            // 在一个节点右侧连写三行，越写越往下，会触发避让
            for (int row = 0; row < 3; row++) for (int k = 0; k < 6; k++) {
                float x = 800 - (90 + (two == 2 ? 60 : 0)) * zoom * 2.5f + (two == 2 ? 0 : 40) + k * 48, y = 450 + row * 62 + (two == 1 && row == 2 ? 150 : 0);
                if (two == 1 && row == 2 && k == 0) clock += 4000;
                ArrayList<Sim.S> l = Sim.stroke(new double[][]{{x, y}, {x + 34, y - 2}, {x + 32, y + 36}}, .8, k % 2 == 0, .38, clock, r);
                long t0 = l.get(0).t;
                ev(0, l.get(0), t0);
                for (int i = 1; i < l.size(); i++) ev(2, l.get(i), t0);
                live = shot();
                ev(1, l.get(l.size() - 1), t0);
                up = shot();
                clock = l.get(l.size() - 1).t + 120;
            }
            System.out.println("缩放" + zoom + " 抬笔前后：" + diff(live, up));
            RectF[] at = new RectF[d.items.size()];
            for (int i = 0; i < at.length; i++) at[i] = d.items.get(i).world();
            float z = zoom * 2.5f;
            for (int i = 0; i < 8; i++) {
                 
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
            }
            b.settleNow();
            int[] rest = shot();
            float far = 0;
            StringBuilder o = new StringBuilder();
            for (int i = 0; i < at.length; i++) {
                float dy = (d.items.get(i).world().top - d.cy - at[i].top + cy) * z, dx = (d.items.get(i).world().left - d.cx - at[i].left + cx) * z;
                far = Math.max(far, (float) Math.hypot(dx, dy));
                if (i % 6 == 0) o.append(String.format(" 行%d(%.2f,%.2f)", i / 6, dx, dy));
            }
            HashSet<String> owners = new HashSet<>();
            for (Item it : d.items) owners.add(it.owner == null ? "-" : it.owner.title);
            org.junit.Assert.assertTrue("刚写的笔迹在避让后不动 " + far, far < .05f);
            System.out.printf("[" + (two == 2 ? "写到标题下方，下面的节点要让位" : two == 1 ? "写完一个节点再写另一个" : "只在一个节点旁写") + "] 缩放%.2f 停笔3秒后：视野移动(%.4f,%.4f)px 笔迹在屏幕上最多移动%.2fpx%s 归属%s | 画面 %s%n", zoom, (d.cx - cx) * z, (d.cy - cy) * z, far, o, owners, diff(up, rest));
        }
    }
}
