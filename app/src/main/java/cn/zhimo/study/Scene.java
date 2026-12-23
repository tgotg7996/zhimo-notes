package cn.zhimo.study;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * 把画布内容画到任意一块位图上：底色、点阵、导图、图片、文字、笔迹。
 * 自带全套画笔，每个线程各用一个实例；要画的内容全在 Shot 里，画的过程中不读文档。
 *
 * 坐标约定：「层像素」= 世界坐标 × 缩放，原点是世界原点。所有小块、湿墨和补画都用它，
 * 所以同一处内容不管由谁、什么时候画，落到的像素都一样。
 */
final class Scene {
    /** 一批小块共用的只读内容。 */
    static final class Shot {
        /** 层像素与世界坐标之比。 */
        final float scale;
        /** 显示时还会再放大多少倍。低清底图大于 1，点阵、线宽和远景简化按显示时的样子算。 */
        final float mag;
        /** 屏幕密度。scale × mag / den 就是用户看到的缩放倍数。 */
        final float den;
        Plate plate;
        ArrayList<Slot> slots;
        final HashMap<String, Bitmap> pictures = new HashMap<>();
        /** 同屏对象太多，远景时笔迹用折线代替。 */
        boolean crowded;

        Shot(float scale, float mag, float den) {
            this.scale = scale;
            this.mag = mag;
            this.den = den;
        }

        float zoom() { return scale * mag / den; }
    }

    static final int BG = 0xfffbfcff;
    /** 重压的笔画、文字卡片的边框会略微超出包围盒，查找时四周放宽这么多（世界坐标）。 */
    static final float SPILL = 4;
    private static final float TEXT_K = 4f;

    final Ink ink = new Ink();
    private final Plate.Pens pens = new Plate.Pens();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint card = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thin = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF area = new RectF();
    private float[] dots = new float[512];
    private final float[] lines = new float[256];

    /** c 的 (0, 0) 对应层像素 (left, top)，只需画对 w × h 以内。 */
    void paint(Canvas c, Shot s, int left, int top, int w, int h) {
        c.drawColor(BG);
        dots(c, s, left, top, w, h);
        float k = s.scale, zoom = s.zoom();
        area.set(left / k - SPILL, top / k - SPILL, (left + w) / k + SPILL, (top + h) / k + SPILL);
        c.save();
        c.translate(-left, -top);
        c.scale(k, k);
        s.plate.draw(c, area, zoom, pens);
        c.restore();
        boolean rough = s.crowded && zoom < .22f;
        for (int i = 0; i < s.slots.size(); i++) {
            Slot q = s.slots.get(i);
            if (!RectF.intersects(q.r, area)) continue;
            c.save();
            // 先用双精度算出对象在这块位图里的位置，放大几十倍、离原点很远时也不会抖
            if (q.it.kind < 3 && !rough) {
                c.translate((float) (q.ox * (double) k - left), (float) (q.oy * (double) k - top));
                c.scale(k, k);
                ink.fill(c, q, zoom);
            } else {
                c.translate(-left, -top);
                c.scale(k, k);
                if (q.it.kind < 3) coarse(c, q, k);
                else if (q.it.kind == 4) text(c, q, zoom);
                else picture(c, q, s.pictures.get(q.it.image));
            }
            c.restore();
        }
    }

    /** 点阵固定在世界坐标上，间距随缩放翻倍或减半，屏幕上始终疏密适中。 */
    private void dots(Canvas c, Shot s, int left, int top, int w, int h) {
        double gap = 24.0 * s.scale;
        double low = 16 * s.den / s.mag, high = 35 * s.den / s.mag;
        if (gap < 1e-4) return;
        while (gap < low) gap *= 2;
        while (gap > high) gap /= 2;
        int n = 0;
        float r = 2 * s.den / s.mag;
        for (double i = Math.floor((left - r) / gap); i * gap <= left + w + r; i++)
            for (double j = Math.floor((top - r) / gap); j * gap <= top + h + r; j++) {
                if (n + 2 > dots.length) dots = java.util.Arrays.copyOf(dots, dots.length * 2);
                dots[n++] = (float) (i * gap - left);
                dots[n++] = (float) (j * gap - top);
            }
        thin.setStrokeCap(Paint.Cap.ROUND);
        thin.setStrokeWidth(1.3f * s.den / s.mag);
        thin.setColor(0x20425878);
        c.drawPoints(dots, 0, n, thin);
    }

    /** 远景且对象极多时，笔迹只连十几个点。 */
    private void coarse(Canvas c, Slot q, float scale) {
        Item it = q.it;
        float[] p = it.pts;
        if (p.length < 3) return;
        thin.setColor(it.color);
        thin.setAlpha(it.kind == 2 ? 96 : it.kind == 1 ? 130 : 230);
        thin.setStrokeWidth(Math.max(.75f / scale, it.width * .85f));
        thin.setStrokeCap(Paint.Cap.ROUND);
        int end = p.length - 3, n = 0, step = 3 * Math.max(1, (p.length / 3) / 12);
        if ((q.r.width() + q.r.height()) * scale < 2 || end == 0) {
            c.drawPoint(q.ox + p[0], q.oy + p[1], thin);
            return;
        }
        for (int j = 0; j < end; j += step) {
            int t = Math.min(end, j + step);
            lines[n++] = q.ox + p[j];
            lines[n++] = q.oy + p[j + 1];
            lines[n++] = q.ox + p[t];
            lines[n++] = q.oy + p[t + 1];
        }
        c.drawLines(lines, 0, n, thin);
    }

    /** 画布已变换到世界坐标。b 为 null 表示图片还没解码好，先画灰底。 */
    void picture(Canvas c, Slot q, Bitmap b) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(b == null ? 0xffe4e4e4 : 0xff000000);
        if (b == null) c.drawRect(q.r, paint);
        else c.drawBitmap(b, null, q.r, paint);
    }

    /** 文字卡片。画布已变换到世界坐标。 */
    void text(Canvas c, Slot q, float zoom) {
        Item it = q.it;
        float size = Math.max(4f, it.width), padX = size * 0.7f, padY = size * 0.55f, r = Math.max(3f, size * 0.45f);
        card.setStyle(Paint.Style.FILL);
        card.setColor(0xF7FFFFFF);
        c.drawRoundRect(q.r, r, r, card);
        card.setStyle(Paint.Style.STROKE);
        card.setStrokeWidth(Math.max(0.8f / Math.max(zoom, 0.05f), size * 0.07f));
        card.setColor(0xFFD5DFEE);
        c.drawRoundRect(q.r, r, r, card);
        if (zoom * size < 2.2f) {
            card.setStyle(Paint.Style.FILL);
            card.setColor((it.color & 0x00FFFFFF) | 0x66000000);
            float high = Math.max(2f, size * 0.5f);
            for (float y = q.r.top + padY; y + high < q.r.bottom - padY * 0.5f; y += size * 1.35f)
                c.drawRect(q.r.left + padX, y, Math.max(q.r.left + padX + 4f, q.r.right - padX), y + high, card);
            return;
        }
        c.save();
        c.clipRect(q.r);
        c.translate(q.r.left + padX, q.r.top + padY);
        c.scale(1f / TEXT_K, 1f / TEXT_K);
        // 排版结果缓存在对象上，内部带可变状态，多个线程不能同时画同一张卡片
        synchronized (it) { layout(it, Math.max(size, q.r.width() - padX * 2f)).draw(c); }
        c.restore();
    }

    private static TextPaint face(int color, float size) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG);
        p.setTextSize(size * TEXT_K);
        p.setColor(color);
        return p;
    }

    private static StaticLayout wrap(String s, TextPaint p, float width) {
        return StaticLayout.Builder.obtain(s, 0, s.length(), p, Math.max(1, Math.round(width * TEXT_K)))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.35f)
                .setIncludePad(false)
                .build();
    }

    private static StaticLayout layout(Item it, float inner) {
        String s = it.text == null ? "" : it.text;
        float size = Math.max(4f, it.width);
        if (it.layoutCache instanceof StaticLayout && Math.abs(it.layoutW - inner) < 0.05f && Math.abs(it.layoutSize - size) < 0.05f
                && it.layoutColor == it.color && s.equals(it.layoutText)) return (StaticLayout) it.layoutCache;
        StaticLayout l = wrap(s, face(it.color, size), inner);
        it.layoutCache = l;
        it.layoutW = inner;
        it.layoutSize = size;
        it.layoutColor = it.color;
        it.layoutText = s;
        return l;
    }

    /** 按文字内容定卡片大小，每行最宽 max（世界坐标）。只对还没放上画布的对象调用。 */
    static void measure(Item it, float max) {
        float size = Math.max(6f, it.width), padX = size * 0.7f, padY = size * 0.55f;
        StaticLayout probe = wrap(it.text == null ? "" : it.text, face(it.color, size), Math.max(40f, max));
        float widest = 0f;
        for (int i = 0; i < probe.getLineCount(); i++) widest = Math.max(widest, probe.getLineWidth(i));
        float inner = Math.max(size * 1.5f, Math.min(max, widest / TEXT_K + 2f));
        it.layoutCache = null;
        it.w = inner + padX * 2f;
        it.h = Math.max(size * 1.35f, layout(it, inner).getHeight() / TEXT_K) + padY * 2f;
        it.update();
    }
}
