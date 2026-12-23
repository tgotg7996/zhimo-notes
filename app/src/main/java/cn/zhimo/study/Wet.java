package cn.zhimo.study;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * 湿墨层：正在写的这一笔，盖在画面缓存（Tiles）上面。坐标是层像素。
 * 由 CPU 画进小方块，和缓存是同一种画法。若书写时让显卡直接画、抬笔后换成位图，
 * 两种抗锯齿的边缘深浅不同，整笔会在抬笔瞬间抖一下。
 * 每帧只描变了的那一小段，只重传碰到的方块；抬笔时原样并进缓存，不再重画。
 */
final class Wet {
    static final int SIZE = 256;
    private static final int SPARE = 24;
    private final HashMap<Long, Bitmap> live = new HashMap<>();
    private final ArrayDeque<Bitmap> spare = new ArrayDeque<>();
    private final Easel easel = new Easel();

    /** 重画 r 范围内的墨。painter 见 Easel.paint。 */
    void paint(Rect r, Easel.Painter painter) {
        if (r.isEmpty()) return;
        easel.paint(r, painter);
        for (int y = Math.floorDiv(r.top, SIZE); y * SIZE < r.bottom; y++)
            for (int x = Math.floorDiv(r.left, SIZE); x * SIZE < r.right; x++) {
                Bitmap b = live.get(key(x, y));
                if (b == null) {
                    b = spare.isEmpty() ? Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888) : spare.pop();
                    b.eraseColor(0);
                    live.put(key(x, y), b);
                }
                easel.copy(b, x * SIZE, y * SIZE);
            }
    }

    /** 抬笔：并进画面缓存。 */
    void settle(Tiles tiles) {
        for (Map.Entry<Long, Bitmap> t : live.entrySet()) tiles.stamp(t.getValue(), x(t.getKey()) * SIZE, y(t.getKey()) * SIZE);
        drop();
    }

    /** 画布已平移到层像素原点。 */
    void draw(Canvas c) {
        for (Map.Entry<Long, Bitmap> t : live.entrySet()) c.drawBitmap(t.getValue(), x(t.getKey()) * SIZE, y(t.getKey()) * SIZE, null);
    }

    void drop() {
        if (live.isEmpty()) return;
        for (Bitmap b : live.values()) if (spare.size() < SPARE) spare.push(b);
        live.clear();
    }

    private static long key(int x, int y) { return ((long) x << 32) ^ (y & 0xffffffffL); }
    private static int x(long key) { return (int) (key >> 32); }
    private static int y(long key) { return (int) key; }
}
