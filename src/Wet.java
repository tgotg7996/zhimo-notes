package cn.zhimo.study;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * 湿墨层：盖在整屏缓存上的一批小方块，放正在写的这一笔（live）和上次整屏重画之后写完的笔迹（done）。
 * 两者都由 CPU 画进位图，和整屏缓存是同一种画法。若书写时让显卡直接画、抬笔后换成位图，
 * 两种抗锯齿的边缘深浅不同，整笔会在抬笔瞬间抖一下；而且每次抬笔都要重传整屏缓存（平板实测约 17ms），会卡掉两帧。
 * 每帧只描变了的那一小段，只重传碰到的方块；抬笔时方块原样转入 done，不再重画。
 * 整屏缓存重画时已包含全部笔迹，done 随之清空。
 */
final class Wet {
    interface Painter { void paint(Canvas c); }

    /** MARGIN：底板四周多画一圈再裁掉。曲线若正好在边上被截断，抗锯齿会和整屏重画时差一点。 */
    static final int SIZE = 256, MARGIN = 40;
    private static final int SPARE = 24;
    private final HashMap<Integer, Bitmap> done = new HashMap<>(), live = new HashMap<>();
    private final ArrayDeque<Bitmap> spare = new ArrayDeque<>();
    private final Canvas canvas = new Canvas(), desk = new Canvas();
    private final Paint swap = new Paint();
    private final Rect area = new Rect(), from = new Rect(), to = new Rect();
    private Bitmap board;

    Wet() { swap.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC)); }

    /** 重画 r（屏幕像素）范围内的 live：painter 只需画对这个范围外扩 MARGIN 以内的内容。 */
    void paint(RectF r, int w, int h, Painter painter) {
        area.set((int) Math.floor(Math.max(0, r.left)), (int) Math.floor(Math.max(0, r.top)),
                (int) Math.ceil(Math.min(w, r.right)), (int) Math.ceil(Math.min(h, r.bottom)));
        if (area.left >= area.right || area.top >= area.bottom) return;
        int bw = area.width() + 2 * MARGIN, bh = area.height() + 2 * MARGIN;
        if (board == null || board.getWidth() < bw || board.getHeight() < bh) {
            int nw = Math.max(bw, board == null ? SIZE : board.getWidth()), nh = Math.max(bh, board == null ? SIZE : board.getHeight());
            board = Bitmap.createBitmap((nw + 63) & ~63, (nh + 63) & ~63, Bitmap.Config.ARGB_8888);
        }
        desk.setBitmap(board);
        int save = desk.save();
        desk.clipRect(0, 0, bw, bh);
        desk.drawColor(0, PorterDuff.Mode.CLEAR);
        desk.translate(MARGIN - area.left, MARGIN - area.top);
        painter.paint(desk);
        desk.restoreToCount(save);
        for (int y = area.top / SIZE; y <= (area.bottom - 1) / SIZE; y++)
            for (int x = area.left / SIZE; x <= (area.right - 1) / SIZE; x++) {
                int key = y << 12 | x;
                Bitmap b = live.get(key);
                if (b == null) {
                    b = spare.isEmpty() ? Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888) : spare.pop();
                    b.eraseColor(0);
                    live.put(key, b);
                }
                to.set(x * SIZE, y * SIZE, x * SIZE + SIZE, y * SIZE + SIZE);
                if (!to.intersect(area)) continue;
                from.set(to);
                from.offset(MARGIN - area.left, MARGIN - area.top);
                to.offset(-x * SIZE, -y * SIZE);
                canvas.setBitmap(b);
                canvas.drawBitmap(board, from, to, swap);
            }
        canvas.setBitmap(null);
        desk.setBitmap(null);
    }

    /** 抬笔：这一笔落定。没有旧墨的方块直接转过去，有旧墨的叠上去。 */
    void settle() {
        for (Map.Entry<Integer, Bitmap> t : live.entrySet()) {
            Bitmap under = done.get(t.getKey());
            if (under == null) {
                done.put(t.getKey(), t.getValue());
                continue;
            }
            canvas.setBitmap(under);
            canvas.drawBitmap(t.getValue(), 0, 0, null);
            canvas.setBitmap(null);
            keep(t.getValue());
        }
        live.clear();
    }

    void draw(Canvas c) {
        draw(c, done);
        draw(c, live);
    }

    private static void draw(Canvas c, HashMap<Integer, Bitmap> tiles) {
        for (Map.Entry<Integer, Bitmap> t : tiles.entrySet())
            c.drawBitmap(t.getValue(), (t.getKey() & 0xfff) * SIZE, (t.getKey() >> 12) * SIZE, null);
    }

    boolean settled() { return done.isEmpty(); }

    void dropLive() { drop(live); }

    void dropDone() { drop(done); }

    private void drop(HashMap<Integer, Bitmap> tiles) {
        if (tiles.isEmpty()) return;
        for (Bitmap b : tiles.values()) keep(b);
        tiles.clear();
    }

    private void keep(Bitmap b) { if (spare.size() < SPARE) spare.push(b); }
}
