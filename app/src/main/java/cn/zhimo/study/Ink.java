package cn.zhimo.study;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;

class Ink {
    private static final int PEN = 0, PENCIL = 1, MARKER = 2, IMAGE = 3;
    private static final float GRAIN_SCALE = 0.35f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final BitmapShader grain;
    /** 颗粒贴图的位置。始终按画布原点对齐：书写时还不知道这一笔归哪个节点，若落定后改按节点对齐，颗粒会跳一下。 */
    private final Matrix grainAt = new Matrix();
    private float grainX, grainY;

    Ink() {
        int size = 64;
        int[] pixels = new int[size * size];
        Random random = new Random(7319);
        for (int i = 0; i < pixels.length; i++) {
            int alpha = random.nextInt(10) == 0 ? 45 : 120 + random.nextInt(136);
            pixels[i] = Color.argb(alpha, 255, 255, 255);
        }
        Bitmap source = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
        Bitmap mask = source.extractAlpha();
        source.recycle();
        grain = new BitmapShader(mask, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        grainAt.setScale(GRAIN_SCALE, GRAIN_SCALE);
        grain.setLocalMatrix(grainAt);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    void draw(Canvas c, Item it, float zoom) {
        if (it.kind >= IMAGE || it.pts == null || it.pts.length < 3) return;
        c.save();
        c.translate(it.ox(), it.oy());
        fill(c, it, it.ox(), it.oy(), zoom);
        c.restore();
    }

    /** 画布已平移到所属节点的位置并按世界坐标缩放。可在后台线程调用（每个线程各有自己的 Ink）。 */
    void fill(Canvas c, Slot s, float zoom) {
        if (s.it.pts != null && s.it.pts.length >= 3) fill(c, s.it, s.ox, s.oy, zoom);
    }

    private void fill(Canvas c, Item it, float ox, float oy, float zoom) {
        prepare(it);
        if (it.kind == PENCIL) grain(ox, oy);
        fill(c, it.path, it.kind, it.color, it.width, zoom, it.kind == MARKER && isDot(it));
    }

    /** 画布已平移到 (x, y)，把颗粒贴图挪回画布原点对齐。贴图每 64 格重复一次，只取余数以保住精度。 */
    private void grain(float x, float y) {
        float tile = 64 * GRAIN_SCALE;
        x = -x % tile;
        y = -y % tile;
        if (x == grainX && y == grainY) return;
        grainX = x;
        grainY = y;
        grainAt.setScale(GRAIN_SCALE, GRAIN_SCALE);
        grainAt.postTranslate(x, y);
        grain.setLocalMatrix(grainAt);
    }

    /** 先建好轮廓。抬笔时顺手做掉，免得写了很多笔之后第一次整屏重画要一口气补建。 */
    void prepare(Item it) {
        if (it.path != null) return;
        Path path = new Path();
        trace(it.pts, it.pts.length / 3, it.kind, it.width, it.sensitivity);
        emit(path, 0, it.kind, it.width);
        // 包围盒是惰性计算并写回的，趁还没有别的线程看到它先算好
        path.computeBounds(touched, true);
        it.path = path;
    }

    /** 实时笔迹：与落定共用造型、轮廓和画笔设置。长笔画的前段冻结，每帧只重建尾部。 */
    void drawLive(Canvas c, Nib nib, int color, float zoom) {
        if (buildLive(nib, false, touched, 1e9f)) paintLive(c, nib, color, zoom);
    }

    /**
     * 重建这一帧的轮廓。done：已抬笔，补上收锋。out 返回与上一帧相比可能变了的范围（世界坐标），范围之外的墨逐像素不变。
     * 轮廓只包含 out 外扩 margin 以内的部分，写得再长每帧的工作量也不增加。
     */
    boolean buildLive(Nib nib, boolean done, RectF out, float margin) {
        if (nib.count == 0) return false;
        nib.shape(done);
        if (nib.count < liveCount || liveCount == 0) {
            chunks.clear();
            frozenAt = steadyAt = 0;
            tip.setEmpty();
        }
        liveCount = nib.count;
        trace(nib.pts, nib.size, nib.kind, nib.width, nib.sensitivity);
        // 收锋最长 5.8 个笔宽，再留出平滑与折角窗口；这之前的节点不会再变。马克笔没有收锋
        int safe = nodes - 1, k = frozenAt;
        float room = 0f, need = (nib.kind == MARKER ? 1f : 9f) * nib.width + 4f;
        while (safe > 0 && (room < need || nodes - safe < 8)) {
            room += len[safe - 1];
            safe--;
        }
        out.set(tip);
        float pad = nib.width * .8f + 1f;
        for (int i = Math.min(steadyAt, nodes - 1); i < nodes; i++) grow(out, qx[i], qy[i], pad);
        tip.set(qx[nodes - 1] - pad, qy[nodes - 1] - pad, qx[nodes - 1] + pad, qy[nodes - 1] + pad);
        steadyAt = Math.max(0, safe - 2);
        seen.set(out);
        seen.inset(-margin, -margin);
        live.rewind();
        if (nib.kind == MARKER && nodes > 1) {
            // 只连 seen 附近的线段；断口离得比笔宽还远，圆头露不进来
            boolean pen = false;
            for (int i = 0; i < nodes - 1; i++) {
                float far = nib.width + len[i];
                boolean near = Math.min(qx[i], qx[i + 1]) - far < seen.right && Math.max(qx[i], qx[i + 1]) + far > seen.left
                        && Math.min(qy[i], qy[i + 1]) - far < seen.bottom && Math.max(qy[i], qy[i + 1]) + far > seen.top;
                if (near) {
                    if (!pen) live.moveTo(qx[i], qy[i]);
                    segment(live, i);
                }
                pen = near;
            }
            return true;
        }
        safe -= safe % BLOCK;
        if (nib.kind != MARKER) for (; k < safe; k += BLOCK) {
            Chunk piece = new Chunk();
            strips(piece.path, k, k + BLOCK, nib.width);
            for (int i = k; i <= k + BLOCK; i++) grow(piece.r, qx[i], qy[i], pad + 1f);
            chunks.add(piece);
            frozenAt = k + BLOCK;
        }
        for (Chunk piece : chunks) if (RectF.intersects(piece.r, seen)) live.addPath(piece.path);
        emit(live, frozenAt, nib.kind, nib.width);
        return true;
    }

    /** 已冻结的一段轮廓，每 BLOCK 个节点一段。 */
    private static final class Chunk {
        final Path path = new Path();
        final RectF r = new RectF();
    }

    private static void grow(RectF r, float x, float y, float pad) {
        if (r.isEmpty()) r.set(x - pad, y - pad, x + pad, y + pad);
        else r.union(x - pad, y - pad, x + pad, y + pad);
    }

    void paintLive(Canvas c, Nib nib, int color, float zoom) {
        grain(0, 0);
        fill(c, live, nib.kind, color, nib.width, zoom, nodes == 1);
    }

    void endLive() { liveCount = 0; }

    private void fill(Canvas c, Path path, int kind, int color, float width, float zoom, boolean dot) {
        paint.setShader(null);
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        int alpha = Color.alpha(color);
        if (kind == MARKER) {
            paint.setAlpha(alpha * 96 / 255);
            if (!dot) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(width);
            }
        } else if (kind == PENCIL) {
            // 缩得很小时颗粒会闪烁，改用等效的纯色浅墨
            if (zoom * GRAIN_SCALE < 0.25f) {
                paint.setAlpha(alpha * 120 / 255);
            } else {
                paint.setAlpha(alpha * 190 / 255);
                paint.setShader(grain);
            }
        }
        c.drawPath(path, paint);
    }

    private static boolean isDot(Item it) {
        float[] p = it.pts;
        for (int i = 3; i + 2 < p.length; i += 3) {
            if (Math.hypot(p[i] - p[0], p[i + 1] - p[1]) > 0.01) return false;
        }
        return true;
    }

    /**
     * 压感 -> 笔触直径，实时与落定唯一的宽度来源，对 pressure 单调不减。
     * [FLOOR, 1]：正文。S 形曲线的陡段落在 0.10~0.40，正好是小米笔的日常书写区间。
     * [0, FLOOR)：笔尖区，只由收笔造型写入；旧笔记的压感都不低于 FLOOR，不受影响。
     */
    static float strokeWidth(int kind, float width, float sensitivity, float pressure) {
        if (kind == MARKER) return width;
        float p = clamp(pressure, 0f, 1f), s = clamp(sensitivity, 0f, 1f);
        float body = body(kind, s, Math.max(Nib.FLOOR, p));
        if (p < Nib.FLOOR) {
            float tip = kind == PENCIL ? .3f : .02f;
            tip += (1f - tip) * (1f - Nib.ramp(0f, .3f, s));
            body *= tip + (1f - tip) * p / Nib.FLOOR;
        }
        return width * body;
    }

    private static float body(int kind, float s, float p) {
        if (kind == PENCIL) return clamp(1f + s * 0.35f * ((p - 0.5f) * 1.1f), 0.55f, 1.35f);
        float x = (float) Math.pow(p / .45f, 1.6f), top = .78204f; // top = x/(1+x) 在 p=1 处的值
        float low = 1f - .84f * s, high = 1f + .50f * s;
        return low + (high - low) * Math.min(1f, x / (1f + x) / top);
    }

    /** strokeWidth 的反函数：求出能画出 mul 倍笔宽的压感值。 */
    static float pressureFor(int kind, float sensitivity, float mul) {
        float low = 0f, high = 1f;
        for (int i = 0; i < 16; i++) {
            float mid = (low + high) / 2f;
            if (strokeWidth(kind, 1f, sensitivity, mid) < mul) low = mid;
            else high = mid;
        }
        return high;
    }

    private static float radius(Item it, float pressure) {
        return strokeWidth(it.kind, it.width, it.sensitivity, pressure) / 2f;
    }

    private static float clamp(float v, float min, float max) {
        return v < min ? min : (v > max ? max : v);
    }

    // ---- 中心线：节点坐标、半径、折角标记、段长与转角余弦，数组按需增长并复用 ----
    private static final int BLOCK = 48;
    private int nodes, liveCount, frozenAt, steadyAt;
    private final RectF tip = new RectF(), touched = new RectF(), seen = new RectF();
    private final ArrayList<Chunk> chunks = new ArrayList<>();
    private float[] qx = new float[256], qy = new float[256], qr = new float[256];
    private float[] ux = new float[256], uy = new float[256], ox = new float[256], oy = new float[256];
    private float[] len = new float[256], cos = new float[256];
    private boolean[] corner = new boolean[256];
    private final Path live = new Path();

    /** 采样点 -> 节点。去掉过密的点，标出折角，折角之间做限幅平滑。原始点不修改。 */
    private void trace(float[] p, int count, int kind, float width, float sensitivity) {
        if (qx.length < count) {
            int n = Math.max(count, qx.length * 2);
            qx = new float[n]; qy = new float[n]; qr = new float[n];
            ux = new float[n]; uy = new float[n]; ox = new float[n]; oy = new float[n];
            len = new float[n]; cos = new float[n];
            corner = new boolean[n];
        }
        float min = clamp(width * .10f, .05f, .40f);
        int n = 0;
        for (int i = 0; i < count; i++) {
            float x = p[i * 3], y = p[i * 3 + 1];
            if (n > 0) {
                double d = Math.hypot(x - qx[n - 1], y - qy[n - 1]);
                if (d < min) {
                    if (i < count - 1 || d <= .01) continue;
                    if (n > 1) n--; // 抬笔点必须保留
                }
            }
            qx[n] = x;
            qy[n] = y;
            qr[n++] = strokeWidth(kind, width, sensitivity, p[i * 3 + 2]) / 2f;
        }
        nodes = n;
        measure();
        corners(clamp(width * .6f, .5f, 2.5f));
        smooth(clamp(width * .05f, .02f, .15f));
    }

    private void measure() {
        for (int i = 0; i < nodes - 1; i++) {
            float dx = qx[i + 1] - qx[i], dy = qy[i + 1] - qy[i];
            len[i] = Math.max(1e-6f, (float) Math.hypot(dx, dy));
            ux[i] = dx / len[i];
            uy[i] = dy / len[i];
        }
    }

    /** 以约 0.6 个笔宽为臂长量转角，超过 50° 且为局部最大的点是折角。 */
    private void corners(float arm) {
        for (int i = 0; i < nodes; i++) {
            corner[i] = false;
            cos[i] = 1f;
        }
        for (int i = 1; i < nodes - 1; i++) {
            int a = i, b = i;
            float da = 0f, db = 0f;
            while (a > 0 && da < arm) da += len[--a];
            while (b < nodes - 1 && db < arm) db += len[b++];
            float ax = qx[i] - qx[a], ay = qy[i] - qy[a], bx = qx[b] - qx[i], by = qy[b] - qy[i];
            float la = (float) Math.hypot(ax, ay), lb = (float) Math.hypot(bx, by);
            if (la < arm * .4f || lb < arm * .4f) continue;
            cos[i] = (ax * bx + ay * by) / (la * lb);
        }
        for (int i = 1; i < nodes - 1; i++) {
            if (cos[i] > .643f) continue;
            boolean best = true;
            float d = 0f;
            for (int j = i - 1; j >= 0 && best; j--) {
                d += len[j];
                if (d > arm) break;
                best = cos[j] > cos[i];
            }
            d = 0f;
            for (int j = i + 1; j < nodes && best; j++) {
                d += len[j - 1];
                if (d > arm) break;
                best = cos[j] >= cos[i];
            }
            corner[i] = best;
        }
    }

    /** 两遍 1-2-1 平滑，端点与折角不动；每个点相对原位的位移不超过 cap，只抹抖动不改字形。 */
    private void smooth(float cap) {
        if (nodes < 3) return;
        System.arraycopy(qx, 0, ox, 0, nodes);
        System.arraycopy(qy, 0, oy, 0, nodes);
        for (int pass = 0; pass < 2; pass++) {
            float px = qx[0], py = qy[0], pr = qr[0];
            for (int i = 1; i < nodes - 1; i++) {
                float cx = qx[i], cy = qy[i], cr = qr[i];
                if (!corner[i]) {
                    float dx = (px + 2f * cx + qx[i + 1]) / 4f - ox[i];
                    float dy = (py + 2f * cy + qy[i + 1]) / 4f - oy[i];
                    float d = (float) Math.hypot(dx, dy), k = d > cap ? cap / d : 1f;
                    qx[i] = ox[i] + dx * k;
                    qy[i] = oy[i] + dy * k;
                    qr[i] = (pr + 2f * cr + qr[i + 1]) / 4f;
                }
                px = cx;
                py = cy;
                pr = cr;
            }
        }
        measure();
    }

    // ---- 轮廓：曲线穿过每个节点，左右边线连成整条带子；只在折角与急弯处断开补圆 ----
    private float[] edge = new float[512];
    private int edges;

    private void emit(Path path, int from, int kind, float width) {
        if (nodes == 0) return;
        if (nodes == 1) {
            path.addCircle(qx[0], qy[0], qr[0], Path.Direction.CCW);
            return;
        }
        if (kind == MARKER) {
            path.moveTo(qx[0], qy[0]);
            for (int i = 0; i < nodes - 1; i++) segment(path, i);
            return;
        }
        strips(path, from, nodes - 1, width);
        cap(path, nodes - 1, width);
    }

    private void segment(Path path, int i) {
        float k = len[i] / 3f;
        tangent(i, false);
        float ax = qx[i] + gx * k, ay = qy[i] + gy * k;
        tangent(i + 1, true);
        path.cubicTo(ax, ay, qx[i + 1] - gx * k, qy[i + 1] - gy * k, qx[i + 1], qy[i + 1]);
    }

    private float gx, gy;

    /** 节点切线（按弦长加权）。折角两侧各取自己的方向，曲线因此不会切角。 */
    private void tangent(int i, boolean arriving) {
        if (i == 0) { gx = ux[0]; gy = uy[0]; return; }
        if (i == nodes - 1) { gx = ux[i - 1]; gy = uy[i - 1]; return; }
        if (corner[i]) { int k = arriving ? i - 1 : i; gx = ux[k]; gy = uy[k]; return; }
        float x = ux[i - 1] * len[i] + ux[i] * len[i - 1], y = uy[i - 1] * len[i] + uy[i] * len[i - 1];
        float d = (float) Math.hypot(x, y);
        if (d < 1e-6f) { gx = ux[i]; gy = uy[i]; return; }
        gx = x / d;
        gy = y / d;
    }

    private void cap(Path path, int i, float width) {
        if (qr[i] > width * .02f) path.addCircle(qx[i], qy[i], qr[i], Path.Direction.CCW);
    }

    private void strips(Path path, int from, int to, float width) {
        if (from == 0) cap(path, 0, width);
        edges = 0;
        for (int i = from; i < to; i++) {
            float k = len[i];
            tangent(i, false);
            float ax = gx, ay = gy;
            tangent(i + 1, true);
            float bx = gx, by = gy;
            // 固定每 BLOCK 个节点断开一次，实时冻结与整笔重建得到完全相同的轮廓
            if (i % BLOCK == 0 || corner[i]) {
                flush(path);
                if (corner[i]) cap(path, i, width);
            }
            if (edges == 0) side(qx[i], qy[i], ax, ay, qr[i]);
            float turn = bend(ax, ay, ux[i], uy[i]) + bend(ux[i], uy[i], bx, by);
            int steps = Math.max(1, Math.min(12, (int) Math.ceil(turn / .22f)));
            for (int j = 1; j <= steps; j++) {
                float t = j / (float) steps, u = 1f - t;
                float h0 = u * u * (1f + 2f * t), h1 = t * t * (3f - 2f * t);
                float x = h0 * qx[i] + h1 * qx[i + 1] + k * t * u * (u * ax - t * bx);
                float y = h0 * qy[i] + h1 * qy[i + 1] + k * t * u * (u * ay - t * by);
                float vx, vy;
                if (j == steps) { vx = bx; vy = by; }
                else {
                    float g = 6f * t * u / k, m = u * (1f - 3f * t), q = t * (3f * t - 2f);
                    vx = g * (qx[i + 1] - qx[i]) + m * ax + q * bx;
                    vy = g * (qy[i + 1] - qy[i]) + m * ay + q * by;
                    float d = (float) Math.hypot(vx, vy);
                    if (d < 1e-6f) { vx = ux[i]; vy = uy[i]; } else { vx /= d; vy /= d; }
                }
                bend(path, x, y, vx, vy, qr[i] + (qr[i + 1] - qr[i]) * t, width);
            }
        }
        flush(path);
    }

    private static float bend(float ax, float ay, float bx, float by) {
        return (float) Math.abs(Math.atan2(ax * by - ay * bx, ax * bx + ay * by));
    }

    private float lastX, lastY, lastR;

    /** 追加一个截面。内侧边线若会倒退（弯比笔还窄），先断开并补圆，避免自交镂空。 */
    private void bend(Path path, float x, float y, float dx, float dy, float r, float width) {
        int e = edges * 4 - 4;
        float lx = x - dy * r - edge[e], ly = y + dx * r - edge[e + 1];
        float rx = x + dy * r - edge[e + 2], ry = y - dx * r - edge[e + 3];
        float cx = x - lastX, cy = y - lastY;
        if (lx * cx + ly * cy <= 0f || rx * cx + ry * cy <= 0f) {
            float px = lastX, py = lastY, pr = lastR, d = (float) Math.hypot(cx, cy);
            flush(path);
            if (pr > width * .02f) path.addCircle(px, py, pr, Path.Direction.CCW);
            if (d > 1e-6f) side(px, py, cx / d, cy / d, pr);
            else side(px, py, dx, dy, pr);
        }
        side(x, y, dx, dy, r);
    }

    private void side(float x, float y, float dx, float dy, float r) {
        if (edges * 4 + 4 > edge.length) edge = Arrays.copyOf(edge, edge.length * 2);
        int e = edges++ * 4;
        edge[e] = x - dy * r;
        edge[e + 1] = y + dx * r;
        edge[e + 2] = x + dy * r;
        edge[e + 3] = y - dx * r;
        lastX = x;
        lastY = y;
        lastR = r;
    }

    /** 把累计的左右边线闭合成一个子路径；边线用二次曲线相连，放大 64 倍也没有折线感。 */
    private void flush(Path path) {
        int n = edges;
        edges = 0;
        if (n < 2) return;
        path.moveTo(edge[0], edge[1]);
        for (int i = 1; i < n - 1; i++) {
            int e = i * 4;
            path.quadTo(edge[e], edge[e + 1], (edge[e] + edge[e + 4]) / 2f, (edge[e + 1] + edge[e + 5]) / 2f);
        }
        path.lineTo(edge[n * 4 - 4], edge[n * 4 - 3]);
        path.lineTo(edge[n * 4 - 2], edge[n * 4 - 1]);
        for (int i = n - 2; i > 0; i--) {
            int e = i * 4;
            path.quadTo(edge[e + 2], edge[e + 3], (edge[e + 2] + edge[e - 2]) / 2f, (edge[e + 3] + edge[e - 1]) / 2f);
        }
        path.lineTo(edge[2], edge[3]);
        path.close();
    }

    ArrayList<Item> cut(Item it, float x1, float y1, float x2, float y2,
                        float radius, boolean whole) {
        if (it.kind >= IMAGE || it.pts == null || it.pts.length < 3) return null;
        float ax = x1 - it.ox(), ay = y1 - it.oy();
        float bx = x2 - it.ox(), by = y2 - it.oy();
        float pad = radius + it.width;
        if (it.bounds != null && (Math.max(ax, bx) + pad < it.bounds.left
                || Math.min(ax, bx) - pad > it.bounds.right
                || Math.max(ay, by) + pad < it.bounds.top
                || Math.min(ay, by) - pad > it.bounds.bottom)) return null;

        float[] p = it.pts;
        int n = p.length / 3;
        ArrayList<Item> result = new ArrayList<Item>();
        if (n == 1) {
            return distance(p[0], p[1], ax, ay, bx, by) <= radius + radius(it, p[2])
                    ? result : null;
        }

        Piece piece = new Piece(n * 3);
        piece.add(p[0], p[1], p[2]);
        boolean changed = false;
        float[] range = new float[2];
        for (int i = 0; i < n - 1; i++) {
            int s = i * 3;
            float px = p[s], py = p[s + 1], pp = p[s + 2];
            float dx = p[s + 3] - px, dy = p[s + 4] - py, dp = p[s + 5] - pp;
            float reach = radius + Math.max(radius(it, pp), radius(it, pp + dp));
            if (!erasedRange(px, py, dx, dy, ax, ay, bx, by, reach, range)) {
                piece.add(px + dx, py + dy, pp + dp);
                continue;
            }
            if (whole) return result;
            changed = true;
            float a = range[0], b = range[1];
            if (a > 0f) piece.add(px + dx * a, py + dy * a, pp + dp * a);
            flush(it, piece, result);
            if (b < 1f) {
                piece.add(px + dx * b, py + dy * b, pp + dp * b);
                piece.add(px + dx, py + dy, pp + dp);
            }
        }
        if (!changed) return null;
        flush(it, piece, result);
        return result;
    }

    /** 点到线段的距离沿笔迹线段是凸函数，因此被擦除的部分一定是一个连续区间。 */
    private static boolean erasedRange(float px, float py, float dx, float dy,
                                       float ax, float ay, float bx, float by,
                                       float reach, float[] out) {
        if (Math.max(px, px + dx) < Math.min(ax, bx) - reach
                || Math.min(px, px + dx) > Math.max(ax, bx) + reach
                || Math.max(py, py + dy) < Math.min(ay, by) - reach
                || Math.min(py, py + dy) > Math.max(ay, by) + reach) return false;
        float low = 0f, high = 1f;
        for (int i = 0; i < 36; i++) {
            float m1 = low + (high - low) / 3f, m2 = high - (high - low) / 3f;
            if (distance(px + dx * m1, py + dy * m1, ax, ay, bx, by)
                    <= distance(px + dx * m2, py + dy * m2, ax, ay, bx, by)) high = m2;
            else low = m1;
        }
        float best = (low + high) / 2f;
        if (distance(px, py, ax, ay, bx, by) <= reach) out[0] = 0f;
        else if (distance(px + dx * best, py + dy * best, ax, ay, bx, by) > reach) {
            if (distance(px + dx, py + dy, ax, ay, bx, by) > reach) return false;
            best = 1f;
            out[0] = edge(px, py, dx, dy, ax, ay, bx, by, reach, 0f, best);
        } else out[0] = edge(px, py, dx, dy, ax, ay, bx, by, reach, 0f, best);
        if (distance(px + dx, py + dy, ax, ay, bx, by) <= reach) out[1] = 1f;
        else {
            float inside = distance(px + dx * best, py + dy * best, ax, ay, bx, by) <= reach
                    ? best : 0f;
            out[1] = edge(px, py, dx, dy, ax, ay, bx, by, reach, 1f, inside);
        }
        return true;
    }

    /** 在区间外参数与区间内参数之间二分查找边界。 */
    private static float edge(float px, float py, float dx, float dy,
                              float ax, float ay, float bx, float by,
                              float reach, float outside, float inside) {
        for (int i = 0; i < 24; i++) {
            float m = (outside + inside) / 2f;
            if (distance(px + dx * m, py + dy * m, ax, ay, bx, by) <= reach) inside = m;
            else outside = m;
        }
        return outside;
    }

    private static float distance(float x, float y, float ax, float ay, float bx, float by) {
        float dx = bx - ax, dy = by - ay;
        float length = dx * dx + dy * dy;
        float t = length == 0f ? 0f : clamp(((x - ax) * dx + (y - ay) * dy) / length, 0f, 1f);
        return (float) Math.hypot(x - ax - dx * t, y - ay - dy * t);
    }

    private static void flush(Item source, Piece piece, ArrayList<Item> result) {
        float length = 0f;
        for (int i = 3; i < piece.size; i += 3) {
            length += (float) Math.hypot(piece.data[i] - piece.data[i - 3],
                    piece.data[i + 1] - piece.data[i - 2]);
        }
        // 丢弃肉眼难辨的碎片
        if (piece.size >= 6 && length >= Math.min(0.5f, source.width * 0.25f)) {
            Item item = source.copy();
            item.pts = Arrays.copyOf(piece.data, piece.size);
            item.update();
            result.add(item);
        }
        piece.size = 0;
    }

    private static final class Piece {
        float[] data;
        int size;

        Piece(int capacity) {
            data = new float[Math.max(12, capacity)];
        }

        void add(float x, float y, float pressure) {
            if (size + 3 > data.length) data = Arrays.copyOf(data, data.length * 2);
            data[size++] = x;
            data[size++] = y;
            data[size++] = pressure;
        }
    }
}
