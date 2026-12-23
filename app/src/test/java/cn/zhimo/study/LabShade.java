package cn.zhimo.study;

import android.graphics.*;
import java.io.FileOutputStream;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;

/** 笔影效果图。shade.png：三支笔（列）× 离纸高度（行）；shade-tilt.png：三支笔 × 五种倾角；shade-tip.png：笔头 4 倍放大。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabShade {
    static final int[] INK = {0xff17191f, 0xff17191f, 0xffde8b21};
    BoardView v;

    void cue(Canvas c, int kind, float x, float y, int tilt, float height, float den) {
        HoverCue h = new HoverCue(v, den);
        h.inside = true; h.x = x; h.y = y; h.shade = 1f; h.shown = kind;
        for (int i = 0; i < 60; i++) h.pose((float) Math.toRadians(tilt), (float) Math.toRadians(-48), height, 20);
        h.draw(c, kind, INK[kind], 5.4f, false);
    }

    static void save(Bitmap m, String n) throws Exception {
        try (FileOutputStream o = new FileOutputStream(System.getProperty("out") + "/" + n)) { m.compress(Bitmap.CompressFormat.PNG, 100, o); }
    }

    static Canvas paper(Bitmap m) { Canvas c = new Canvas(m); c.drawColor(0xfffbfcff); return c; }

    @Test public void go() throws Exception {
        v = Robolectric.buildActivity(MainActivity.class).setup().get().board;
        Bitmap a = Bitmap.createBitmap(1140, 840, Bitmap.Config.ARGB_8888), b = Bitmap.createBitmap(1400, 840, Bitmap.Config.ARGB_8888), t = Bitmap.createBitmap(1140, 380, Bitmap.Config.ARGB_8888);
        Canvas ca = paper(a), cb = paper(b), ct = paper(t);
        float[] hs = {0f, .2f, .6f};
        int[] ts = {5, 20, 35, 50, 62};
        for (int k = 0; k < 3; k++) {
            for (int r = 0; r < 3; r++) cue(ca, k, 50 + k * 380, 40 + r * 280, 48, hs[r], 2.5f);
            for (int q = 0; q < 5; q++) cue(cb, k, 40 + q * 280, 40 + k * 280, ts[q], .05f, 2.5f);
            ct.save();
            ct.clipRect(k * 380, 0, k * 380 + 374, 380);
            cue(ct, k, 30 + k * 380, 30, 48, 0f, 10f);
            ct.restore();
        }
        save(a, "shade.png"); save(b, "shade-tilt.png"); save(t, "shade-tip.png");
    }
}
