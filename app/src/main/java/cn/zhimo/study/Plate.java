package cn.zhimo.study;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

/** 排好版的导图底稿，由 Maps.plate() 生成，内容不可变，可以同时被多个线程绘制。 */
final class Plate {
    static final class Cell {
        Cell parent;
        float x, y, w, h, anchor, size, lineHeight, prefix, labelWidth;
        int style, accent, fill;
        String label, number;
        String[] lines;
        boolean kids, collapsed;
    }

    /** 画笔和临时对象，每个线程一份。 */
    static final class Pens {
        private static final Typeface NORMAL = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL);
        private static final Typeface BOLD = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        Pens() {
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
        }

        private void style(float size, boolean heavy, int color, Paint.Align align) {
            text.setTextSize(size);
            text.setTypeface(heavy ? BOLD : NORMAL);
            text.setColor(color);
            text.setTextAlign(align);
        }
    }

    private final Cell[] cells;

    Plate(Cell[] cells) { this.cells = cells; }

    /** 画布已变换到世界坐标。只画与 view 相交的部分；zoom 决定线宽和远景简化。 */
    void draw(Canvas c, RectF view, float zoom, Pens p) {
        float stroke = Math.max(1.8f, 0.8f / Math.max(zoom, 0.001f));
        p.line.setStrokeWidth(stroke);
        for (Cell b : cells) {
            Cell a = b.parent;
            if (a == null) continue;
            float x1 = a.x + a.w, y1 = a.anchor, x2 = b.x, y2 = b.anchor;
            if (x2 < view.left || x1 > view.right || Math.max(y1, y2) + stroke < view.top || Math.min(y1, y2) - stroke > view.bottom) continue;
            p.line.setColor(b.style == Maps.CHAPTER ? b.accent : Maps.BLUE);
            float start = x1 + Maps.BUTTON_OFFSET, mid = (start + x2) / 2;
            p.path.rewind();
            p.path.moveTo(x1, y1);
            p.path.lineTo(start, y1);
            p.path.cubicTo(mid, y1, mid, y2, x2, y2);
            c.drawPath(p.path, p.line);
        }
        for (Cell n : cells) {
            if (n.x > view.right || n.x + n.w + Maps.BUTTON_OFFSET + Maps.BUTTON_RADIUS < view.left
                    || n.y - n.h / 2 > view.bottom || n.y + n.h / 2 + Maps.BUTTON_RADIUS < view.top) continue;
            draw(c, n, zoom, p);
        }
    }

    private static void draw(Canvas c, Cell n, float zoom, Pens p) {
        float top = n.y - n.h / 2, base = n.anchor;
        if (n.style == Maps.ROOT) {
            p.fill.setColor(Maps.NAVY);
            p.rect.set(n.x, top, n.x + n.w, top + n.h);
            c.drawRoundRect(p.rect, n.h / 2, n.h / 2, p.fill);
        } else if (n.style == Maps.CHAPTER) {
            p.fill.setColor(n.fill);
            p.rect.set(n.x, top, n.x + n.w, top + n.h);
            c.drawRoundRect(p.rect, 10, 10, p.fill);
        } else {
            p.line.setColor(Maps.BLUE);
            c.drawLine(n.x, base, n.x + n.w, base, p.line);
        }
        if (zoom < 0.18f && n.style > Maps.CHAPTER) {
            p.fill.setColor(n.label != null ? Maps.BLUE : 0xFF9CA3AF);
            c.drawRect(n.x + 4, n.y - 4, n.x + n.w - 4, n.y + 4, p.fill);
        } else {
            float x = n.x + (n.style == Maps.ROOT ? 24 : n.style == Maps.CHAPTER ? 14 : 8);
            float first = n.y - (n.lines.length - 1) * n.lineHeight / 2;
            if (n.number != null) {
                p.fill.setColor(n.accent);
                float cx = x + 10;
                c.drawCircle(cx, n.y, 11, p.fill);
                p.style(13, true, 0xFFFFFFFF, Paint.Align.CENTER);
                c.drawText(n.number, cx, n.y + 4.7f, p.text);
                // 带课号的章节节点不存在：课号节点使用 LESSON 样式
                x += n.prefix;
            } else if (n.label != null) {
                p.fill.setColor(Maps.BLUE);
                p.rect.set(x, first - 10, x + n.labelWidth, first + 10);
                c.drawRoundRect(p.rect, 6, 6, p.fill);
                p.style(13, true, 0xFFFFFFFF, Paint.Align.CENTER);
                c.drawText(n.label, p.rect.centerX(), first + 4.7f, p.text);
                x += n.prefix;
            }
            p.style(n.size, n.style <= Maps.TOPIC, n.style == Maps.ROOT ? 0xFFFFFFFF : Maps.DARK, Paint.Align.LEFT);
            for (int i = 0; i < n.lines.length; i++)
                c.drawText(n.lines[i], x, first + i * n.lineHeight + n.size * 0.36f, p.text);
        }
        if (!n.kids) return;
        float bx = n.x + n.w + Maps.BUTTON_OFFSET;
        p.line.setColor(n.style == Maps.CHAPTER ? n.accent : Maps.BLUE);
        c.drawLine(n.x + n.w, base, bx, base, p.line);
        p.fill.setColor(0xFFFFFFFF);
        c.drawCircle(bx, base, Maps.BUTTON_RADIUS, p.fill);
        c.drawCircle(bx, base, Maps.BUTTON_RADIUS, p.line);
        c.drawLine(bx - 4, base, bx + 4, base, p.line);
        if (n.collapsed) c.drawLine(bx, base - 4, bx, base + 4, p.line);
    }
}
