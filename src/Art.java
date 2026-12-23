package cn.zhimo.study;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** 文件界面用到的自绘图形：线条图标、文件夹、带阴影的圆角底。 */
final class Art {
    private Art() { }

    static final String[] COLOR_NAMES = {"蓝色", "黄色", "绿色", "粉色", "紫色", "橙色", "灰色"};
    /** 后片、前片、角标文字。 */
    static final int[][] COLORS = {
            {0xff9dbaf8, 0xffc3d6fd, 0xff3d63c4},
            {0xfff5d36b, 0xfffde69c, 0xff9a7a12},
            {0xff94d5ad, 0xffc0e9cf, 0xff2e7d52},
            {0xfff3a8c4, 0xfffbcfdf, 0xffb04a72},
            {0xffbdaaf0, 0xffd9cefa, 0xff6650b0},
            {0xfff6b886, 0xfffcd7ba, 0xffa85d24},
            {0xffbfc6d5, 0xffdbe0ea, 0xff5a647a}};

    static final int BACK = 0, RIGHT = 1, CARET = 2, SEARCH = 3, SORT = 4, TRASH = 5, PLUS = 6, CHECK = 7,
            CLOSE = 8, NOTE = 9, FOLDER = 10, FOLDER_PLUS = 11, COURSE = 12, RESTORE = 13, PEN = 14,
            MOVE = 15, COPY = 16, EXPORT = 17, MERGE = 18, ARCHIVE = 19, DOWN = 20;

    static final class Icon extends Drawable {
        private final int kind, size;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Icon(int kind, int color, int size) {
            this.kind = kind;
            this.size = size;
            p.setColor(color);
            p.setStrokeWidth(1.8f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

        private void line(Canvas c, float... v) {
            path.rewind();
            path.moveTo(v[0], v[1]);
            for (int i = 2; i < v.length; i += 2) path.lineTo(v[i], v[i + 1]);
            c.drawPath(path, p);
        }
        private void box(Canvas c, float l, float t, float r, float b, float round) {
            c.drawRoundRect(l, t, r, b, round, round, p);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            c.save();
            c.translate(b.exactCenterX() - size / 2f, b.exactCenterY() - size / 2f);
            c.scale(size / 24f, size / 24f);
            p.setStyle(Paint.Style.STROKE);
            switch (kind) {
                case BACK: line(c, 15, 5, 8, 12, 15, 19); break;
                case RIGHT: line(c, 9, 6, 15, 12, 9, 18); break;
                case DOWN: line(c, 6, 9, 12, 15, 18, 9); break;
                case CARET:
                    p.setStyle(Paint.Style.FILL);
                    path.rewind();
                    path.moveTo(7, 9.5f);
                    path.lineTo(17, 9.5f);
                    path.lineTo(12, 15.5f);
                    path.close();
                    c.drawPath(path, p);
                    break;
                case SEARCH: c.drawCircle(10.5f, 10.5f, 6.5f, p); line(c, 15.5f, 15.5f, 20, 20); break;
                case SORT: line(c, 4, 6, 20, 6); line(c, 4, 12, 15, 12); line(c, 4, 18, 10, 18); break;
                case TRASH:
                    line(c, 4, 7, 20, 7);
                    line(c, 9, 7, 9, 4, 15, 4, 15, 7);
                    line(c, 6, 7, 7, 20, 17, 20, 18, 7);
                    line(c, 10, 11, 10, 16);
                    line(c, 14, 11, 14, 16);
                    break;
                case PLUS: p.setStrokeWidth(2); line(c, 12, 4, 12, 20); line(c, 4, 12, 20, 12); break;
                case CHECK: p.setStrokeWidth(2.6f); line(c, 5, 12.5f, 10, 17, 19, 7.5f); break;
                case CLOSE: line(c, 6, 6, 18, 18); line(c, 18, 6, 6, 18); break;
                case NOTE:
                    box(c, 5, 3, 19, 21, 2.5f);
                    line(c, 9, 8, 15, 8);
                    line(c, 9, 12, 15, 12);
                    line(c, 9, 16, 12, 16);
                    break;
                case FOLDER: case FOLDER_PLUS:
                    line(c, 3, 8, 3, 6, 5, 5, 9, 5, 11, 7, 19, 7, 21, 9, 21, 17, 19, 19, 5, 19, 3, 17, 3, 8);
                    if (kind == FOLDER_PLUS) { line(c, 12, 10, 12, 16); line(c, 9, 13, 15, 13); }
                    break;
                case COURSE:
                    box(c, 3, 9.5f, 9, 14.5f, 1.5f);
                    box(c, 15, 3.5f, 21, 8.5f, 1.5f);
                    box(c, 15, 15.5f, 21, 20.5f, 1.5f);
                    line(c, 9, 12, 12, 12, 12, 6, 15, 6);
                    line(c, 12, 12, 12, 18, 15, 18);
                    break;
                case RESTORE:
                    c.drawArc(5, 5, 19, 19, -140, 290, false, p);
                    line(c, 5.5f, 3.5f, 6.5f, 7.8f, 10.8f, 7);
                    break;
                case PEN: line(c, 4, 20, 5, 15.5f, 16, 4.5f, 19.5f, 8, 8.5f, 19, 4, 20); line(c, 14, 6.5f, 17.5f, 10); break;
                case MOVE:
                    line(c, 12, 19, 4, 19, 3, 17, 3, 6, 5, 5, 9, 5, 11, 7, 19, 7, 21, 9, 21, 11);
                    line(c, 13, 16, 21, 16);
                    line(c, 18, 13, 21, 16, 18, 19);
                    break;
                case COPY: box(c, 8, 8, 20, 20, 2.5f); line(c, 16, 4, 5, 4, 4, 5, 4, 16); break;
                case EXPORT: line(c, 12, 15, 12, 4); line(c, 8, 8, 12, 4, 16, 8); line(c, 5, 13, 5, 20, 19, 20, 19, 13); break;
                case MERGE: box(c, 3, 5, 10, 19, 1.5f); box(c, 14, 5, 21, 19, 1.5f); break;
                case ARCHIVE: line(c, 12, 4, 12, 15); line(c, 8, 11, 12, 15, 16, 11); line(c, 5, 13, 5, 20, 19, 20, 19, 13); break;
                default: break;
            }
            p.setStrokeWidth(1.8f);
            c.restore();
        }
    }

    /** 圆角文件夹：深一点的后片带标签，浅色前片盖在上面。 */
    static void folder(Canvas c, RectF r, int color, String count, Paint p) {
        int[] tone = COLORS[color];
        float w = r.width(), h = r.height(), u = w / 140f;
        Path back = new Path();
        float tab = r.top + 14 * u, round = 12 * u;
        back.moveTo(r.left, r.top + round);
        back.quadTo(r.left, r.top, r.left + round, r.top);
        back.lineTo(r.left + w * .38f, r.top);
        back.cubicTo(r.left + w * .46f, r.top, r.left + w * .46f, tab, r.left + w * .55f, tab);
        back.lineTo(r.right - round, tab);
        back.quadTo(r.right, tab, r.right, tab + round);
        back.lineTo(r.right, r.bottom - round);
        back.quadTo(r.right, r.bottom, r.right - round, r.bottom);
        back.lineTo(r.left + round, r.bottom);
        back.quadTo(r.left, r.bottom, r.left, r.bottom - round);
        back.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(tone[0]);
        p.setShadowLayer(5 * u, 0, 2 * u, 0x1c1b2a4a);
        c.drawPath(back, p);
        p.clearShadowLayer();
        p.setColor(tone[1]);
        c.drawRoundRect(r.left, r.top + h * .25f, r.right, r.bottom, round, round, p);
        if (count == null) return;
        p.setTextSize(12 * u);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        float bw = Math.max(20 * u, p.measureText(count) + 10 * u);
        float right = r.right - 9 * u, bottom = r.bottom - 9 * u;
        p.setColor(0x8cffffff);
        c.drawRoundRect(right - bw, bottom - 18 * u, right, bottom, 6 * u, 6 * u, p);
        p.setColor(tone[2]);
        c.drawText(count, right - bw / 2, bottom - 9 * u - (p.ascent() + p.descent()) / 2, p);
        p.setTypeface(null);
        p.setTextAlign(Paint.Align.LEFT);
    }

    /** 带柔和阴影的圆角底；阴影画在 pad 留出的边里，软件和硬件绘制都一样。 */
    static final class Card extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float pad, round, blur;
        Card(int color, float pad, float round, float blur) {
            this.pad = pad;
            this.round = round;
            this.blur = blur;
            p.setColor(color);
            p.setShadowLayer(blur, 0, blur / 3, 0x30162447);
        }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            c.drawRoundRect(b.left + pad, b.top + pad, b.right - pad, b.bottom - pad, round, round, p);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
