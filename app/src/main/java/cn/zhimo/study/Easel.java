package cn.zhimo.study;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;

/**
 * 画架：先在稍大的底板上画好一小块，再裁进各个小方块。
 * 四周多画 MARGIN 像素再裁掉：曲线若正好在边上被截断，抗锯齿会和整块重画时差一点。
 */
final class Easel {
    interface Painter { void paint(Canvas c); }

    static final int MARGIN = 40;
    final Canvas canvas = new Canvas();
    private final Canvas desk = new Canvas();
    private final Paint swap = new Paint();
    private final Rect area = new Rect(), from = new Rect(), to = new Rect();
    private Bitmap board;

    Easel() { swap.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC)); }

    /** 画好 r 这一块（层像素）。painter 拿到的画布已平移成层像素坐标，只需画对 r 外扩 MARGIN 以内。 */
    void paint(Rect r, Painter painter) {
        area.set(r);
        int w = area.width() + 2 * MARGIN, h = area.height() + 2 * MARGIN;
        if (board == null || board.getWidth() < w || board.getHeight() < h) {
            int nw = Math.max(w, board == null ? 256 : board.getWidth()), nh = Math.max(h, board == null ? 256 : board.getHeight());
            board = Bitmap.createBitmap((nw + 63) & ~63, (nh + 63) & ~63, Bitmap.Config.ARGB_8888);
        }
        desk.setBitmap(board);
        int save = desk.save();
        desk.clipRect(0, 0, w, h);
        desk.drawColor(0, PorterDuff.Mode.CLEAR);
        desk.translate(MARGIN - area.left, MARGIN - area.top);
        painter.paint(desk);
        desk.restoreToCount(save);
        desk.setBitmap(null);
    }

    /** 把刚画好的内容原样搬进 b，b 的左上角在层像素 (x, y)。 */
    void copy(Bitmap b, int x, int y) {
        to.set(x, y, x + b.getWidth(), y + b.getHeight());
        if (!to.intersect(area)) return;
        from.set(to);
        from.offset(MARGIN - area.left, MARGIN - area.top);
        to.offset(-x, -y);
        canvas.setBitmap(b);
        canvas.drawBitmap(board, from, to, swap);
        canvas.setBitmap(null);
    }
}
