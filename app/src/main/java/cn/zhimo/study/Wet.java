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
import java.util.HashSet;
import java.util.Map;

/**
 * 湿墨层：盖在整屏缓存上的一批小方块，放正在写的这一笔（live）和上次整屏重画之后写完的笔迹（done）。
 * 两者都由 CPU 画进位图，和整屏缓存是同一种画法。若书写时让显卡直接画、抬笔后换成位图，
 * 两种抗锯齿的边缘深浅不同，整笔会在抬笔瞬间抖一下；而且每次抬笔都要重传整屏缓存（平板实测约 17ms），会卡掉两帧。
 * 每帧只描变了的那一小段，只重传碰到的方块；抬笔时方块原样转入 done，不再重画。
 * 整屏缓存重画时已包含全部笔迹，done 随之清空。
 * 擦除、撤销这类改动也只补画碰到的那一小块（patch）：对应方块先抄一份缓存作底，变成不透明的，盖住缓存里的旧画面。
 */
final class Wet {
    interface Painter { void paint(Canvas c); }

    /** MARGIN：底板四周多画一圈再裁掉。曲线若正好在边上被截断，抗锯齿会和整屏重画时差一点。 */
    static final int SIZE = 256, MARGIN = 40;
    private static final int SPARE = 24;
    private final HashMap<Integer, Bitmap> done = new HashMap<>(), live = new HashMap<>();
    /** done 里哪些方块是抄过底的不透明方块。 */
    private final HashSet<Integer> solid = new HashSet<>();
    private final ArrayDeque<Bitmap> spare = new ArrayDeque<>();
    private final Canvas canvas = new Canvas(), desk = new Canvas();
    private final Paint swap = new Paint();
    private final Rect area = new Rect(), from = new Rect(), to = new Rect();
    private Bitmap board;

    Wet() { swap.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC)); }

    /** 重画 r（屏幕像素）范围内的 live：painter 只需画对这个范围外扩 MARGIN 以内的内容。 */
    void paint(RectF r, int w, int h, Painter painter) { stamp(r, w, h, painter, null); }

    /** 把 r（屏幕像素）范围换成新画面。base 是整屏缓存；painter 要连底色一起画，范围同 paint。 */
    void patch(RectF r, Bitmap base, Painter painter) { stamp(r, base.getWidth(), base.getHeight(), painter, base); }

    private void stamp(RectF r, int w, int h, Painter painter, Bitmap base) {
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
                Bitmap b = base == null ? live.get(key) : solid(key, base);
                if (b == null) live.put(key, b = blank());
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

    private Bitmap blank() {
        Bitmap b = spare.isEmpty() ? Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888) : spare.pop();
        b.eraseColor(0);
        return b;
    }

    /** 不透明方块：第一次用到时抄下缓存，再叠上原来在这一格的湿墨。 */
    private Bitmap solid(int key, Bitmap base) {
        Bitmap old = done.get(key);
        if (!solid.add(key)) return old;
        Bitmap b = blank();
        int x = (key & 0xfff) * SIZE, y = (key >> 12) * SIZE;
        from.set(x, y, Math.min(base.getWidth(), x + SIZE), Math.min(base.getHeight(), y + SIZE));
        to.set(0, 0, from.width(), from.height());
        canvas.setBitmap(b);
        canvas.drawBitmap(base, from, to, swap);
        if (old != null) {
            canvas.drawBitmap(old, 0, 0, null);
            keep(old);
        }
        done.put(key, b);
        return b;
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

    void dropDone() {
        drop(done);
        solid.clear();
    }

    private void drop(HashMap<Integer, Bitmap> tiles) {
        if (tiles.isEmpty()) return;
        for (Bitmap b : tiles.values()) keep(b);
        tiles.clear();
    }

    private void keep(Bitmap b) { if (spare.size() < SPARE) spare.push(b); }
}
