package cn.zhimo.study;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 画面缓存。画布按「层像素」（世界坐标 × 缩放）切成小块，后台线程画，主线程只贴图。
 *
 * 同时最多有三套：
 * - shown：正在显示的一套，平时与屏幕像素一一对应；缩放手势中被拉伸着用。
 * - next：缩放变了或排布变了之后的新一套，看得见的部分全部画好才一次换上，不会一块块冒出来。
 * - under：约四分之一清晰度、范围大得多的底图，垫在下面，平移和缩小时边缘不会空着。
 *
 * 除 Job.run 外都在主线程。后台只碰自己的位图和不可变的 Shot。
 */
final class Tiles {
    interface Source {
        /** 备好画 area（世界坐标）所需的只读内容。主线程调用。 */
        Scene.Shot shot(float scale, float mag, RectF area);
        void redraw();
    }

    static final int STILL = 0, PAN = 1, PINCH = 2;
    /** 每块多带一圈边：拉伸时相邻两块的接缝取得到对方的像素，被边界截断的曲线也藏在这圈里。 */
    static final int SIZE = 512, APRON = 8, SIDE = SIZE + 2 * APRON;
    /** 测试用：所有活在主线程立刻做完，画面随时精确。 */
    static boolean inline;

    /** 手势途中，拉伸超过这个倍数、或停住这么久，就换一套清楚的。 */
    private static final float STRETCH = 1.5f;
    private static final int PAUSE_MS = 100;
    /** 缩小途中，画面四周只剩这么多（占屏幕的比例）就准备下一套。 */
    private static final double AHEAD = .15;
    /** 停笔这么久才更新底图。 */
    private static final int UNDER_MS = 400;
    /** 底图在屏幕四周各多铺几个屏幕。 */
    private static final double UNDER_REACH = 1;
    /** 备用位图最多留几张；停手几秒后缩到 IDLE_POOL。 */
    private static final int POOL = 8, IDLE_POOL = 4, IDLE_MS = 3000;

    private static final class Tile {
        final int x, y;
        Bitmap bmp;
        /** version：内容每变一次加一；drawn：bmp 画的是哪一版。 */
        volatile int version;
        int drawn = -1, failed;
        Job job;

        Tile(int x, int y) { this.x = x; this.y = y; }

        boolean fresh() { return bmp != null && drawn == version; }
        int left() { return x * SIZE - APRON; }
        int top() { return y * SIZE - APRON; }
    }

    private static final class Range {
        final int l, t, r, b;
        Range(int l, int t, int r, int b) { this.l = l; this.t = t; this.r = r; this.b = b; }
        Range grow(int n) { return new Range(l - n, t - n, r + n, b + n); }
        boolean has(Tile q) { return q.x >= l && q.x < r && q.y >= t && q.y < b; }
    }

    private static final class Level {
        final float scale, mag;
        final int epoch;
        final HashMap<Long, Tile> tiles = new HashMap<>();
        /** 换上之前必须画好的范围；画好是在第几帧。 */
        Range need;
        int doneAt;
        boolean counted, crowded;
        volatile boolean dead;

        Level(float scale, float mag, int epoch) { this.scale = scale; this.mag = mag; this.epoch = epoch; }

        Tile get(int x, int y) { return tiles.get(key(x, y)); }

        /** 范围内都有画面可用；strict 时还要求是最新内容。 */
        boolean ready(Range q, boolean strict) {
            for (int y = q.t; y < q.b; y++) for (int x = q.l; x < q.r; x++) {
                Tile t = get(x, y);
                if (t == null || t.failed < 3 && (strict ? !t.fresh() : t.bmp == null)) return false;
            }
            return true;
        }
    }

    /** 后台的一件活，rank 小的先做，同级先来先做。 */
    private abstract static class Work implements Runnable, Comparable<Work> {
        final int rank;
        final long order;

        Work(int rank, long order) { this.rank = rank; this.order = order; }

        @Override public int compareTo(Work o) { return rank != o.rank ? Integer.compare(rank, o.rank) : Long.compare(order, o.order); }
    }

    private final class Job extends Work {
        final Level level;
        final Tile tile;
        final Scene.Shot shot;
        final int version;
        final AtomicInteger state = new AtomicInteger();
        Bitmap out;
        boolean failed;
        private boolean over;

        Job(Level level, Tile tile, Scene.Shot shot, int rank) {
            super(rank, orders++);
            this.level = level;
            this.tile = tile;
            this.shot = shot;
            version = tile.version;
        }

        @Override public void run() {
            if (!state.compareAndSet(0, 1)) return;
            boolean here = Looper.myLooper() == Looper.getMainLooper();
            if (!level.dead && tile.version == version) try {
                Bitmap b = take();
                Canvas c = new Canvas(b);
                scenes.get().paint(c, shot, tile.left(), tile.top(), SIDE, SIDE);
                c.setBitmap(null);
                // 提前传给显卡，免得几十块一起换上时挤在同一帧；四周备用的和底图多半用不上，不占显存
                if (!here && rank == 0) b.prepareToDraw();
                out = b;
                painted.incrementAndGet();
            } catch (RuntimeException | OutOfMemoryError e) {
                failed = true;
                Log.w("zhimo", "画面小块没画成", e);
            }
            // 先入队再通知：急等的主线程一醒来就要收
            done.add(this);
            synchronized (this) {
                over = true;
                notifyAll();
            }
            if (!here && posted.compareAndSet(false, true)) handler.post(wake);
        }

        /** 主线程急等：还没人画就自己画，否则等它画完。 */
        void finish() {
            run();
            synchronized (this) {
                boolean interrupted = false;
                while (!over) try { wait(); } catch (InterruptedException e) { interrupted = true; }
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private final Source source;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ConcurrentLinkedQueue<Job> done = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean posted = new AtomicBoolean();
    private final Runnable wake = this::wake, later = this::plan, idle = () -> shrink(IDLE_POOL);
    private final ThreadLocal<Scene> scenes = ThreadLocal.withInitial(Scene::new);
    private final ThreadPoolExecutor crew;
    private final ArrayDeque<Bitmap> pool = new ArrayDeque<>();
    /** 刚换下来的位图：上一帧可能还在用，隔两帧再回收。 */
    private final ArrayList<Bitmap> retired = new ArrayList<>();
    private final ArrayList<Integer> retiredAt = new ArrayList<>();
    private final ArrayList<RectF> damage = new ArrayList<>();
    private final Easel easel = new Easel();
    private final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect src = new Rect(APRON, APRON, APRON + SIZE, APRON + SIZE), px = new Rect();
    private final RectF dst = new RectF();

    /** 从头画过的小块数，排查性能和测试用。 */
    final AtomicInteger painted = new AtomicInteger();

    private Level shown, next, under, underNext;
    private int epoch, frames;
    private long orders;
    // 最近一帧的视图
    private double ox, oy;
    private float scale;
    private int width, height, kind;
    /** exact 见 frame；shrinking：手势正在缩小；urgent 见同名方法。 */
    private boolean exact, shrinking, urgent;
    private long scaledAt, damagedAt, idleAt;

    Tiles(Source source) {
        this.source = source;
        int n = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 2));
        crew = new ThreadPoolExecutor(n, n, 5, TimeUnit.SECONDS, new PriorityBlockingQueue<Runnable>(), r -> new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY);
            r.run();
        }, "zhimo-tile"));
        crew.allowCoreThreadTimeOut(true);
    }

    // ---- 内容变了 ----

    /** 后台没有活，画面也不再等什么。 */
    boolean idle() { return next == null && underNext == null && crew.getActiveCount() == 0 && crew.getQueue().isEmpty() && done.isEmpty(); }

    /** 换了文档：旧画面全部作废，下一帧立刻画出新的。 */
    void reset() {
        shown = drop(shown);
        next = drop(next);
        under = drop(under);
        underNext = drop(underNext);
        damage.clear();
        epoch++;
    }

    /** 排布整个变了：先继续显示旧画面，新的画好再换。 */
    void restage() {
        epoch++;
        damage.clear();
    }

    /** r（世界坐标）里的内容变了，下一帧之前补画。相交的几块并成一块。 */
    void damage(RectF r) {
        RectF q = new RectF(r);
        for (int i = damage.size() - 1; i >= 0; i--) {
            if (!RectF.intersects(damage.get(i), q)) continue;
            q.union(damage.remove(i));
            i = damage.size();
        }
        damage.add(q);
    }

    /** 下一帧必须精确。放下拖着的对象时用：它不再单独画，缓存里又还没有，后台补画的两三帧里会闪没。 */
    void urgent() { urgent = true; }

    /** 当前画面精确、完整、与屏幕一一对应：湿墨可以直接并进来。 */
    boolean steady(float s) {
        return shown != null && shown.epoch == epoch && shown.scale == s && scale == s && damage.isEmpty() && shown.ready(visible(shown), true);
    }

    /** 把一块湿墨叠到正在显示的画面上。b 的左上角在层像素 (x, y)。 */
    void stamp(Bitmap b, int x, int y) {
        for (int j = Math.floorDiv(y - APRON, SIZE); j * SIZE - APRON < y + b.getHeight(); j++)
            for (int i = Math.floorDiv(x - APRON, SIZE); i * SIZE - APRON < x + b.getWidth(); i++) {
                Tile t = shown.get(i, j);
                if (t == null || t.bmp == null) continue;
                easel.canvas.setBitmap(t.bmp);
                easel.canvas.drawBitmap(b, x - t.left(), y - t.top(), null);
                easel.canvas.setBitmap(null);
            }
    }

    /** 湿墨并进来之后调用。r 是这一笔的范围：屏幕里的部分已经画好，屏幕外的和底图交给后台补。 */
    void stamped(RectF r) {
        px(r, shown.scale, px);
        Rect screen = new Rect((int) Math.ceil(-ox), (int) Math.ceil(-oy), (int) Math.floor(width - ox), (int) Math.floor(height - oy));
        for (Tile t : shown.tiles.values()) {
            Rect q = new Rect(t.left(), t.top(), t.left() + SIDE, t.top() + SIDE);
            if (!q.intersect(px)) continue;
            boolean whole = screen.contains(q) && t.fresh();
            t.version++;
            if (whole) t.drawn = t.version;
        }
        spoil(next, r);
        spoil(under, r);
        spoil(underNext, r);
        damagedAt = SystemClock.uptimeMillis();
    }

    private static void px(RectF r, float s, Rect out) {
        out.set((int) Math.floor(r.left * (double) s) - 2, (int) Math.floor(r.top * (double) s) - 2,
                (int) Math.ceil(r.right * (double) s) + 2, (int) Math.ceil(r.bottom * (double) s) + 2);
    }

    /** 标记过期，旧画面先留着用，等后台重画。 */
    private void spoil(Level v, RectF r) {
        if (v == null) return;
        px(r, v.scale, px);
        for (Tile t : v.tiles.values()) if (px.intersects(t.left(), t.top(), t.left() + SIDE, t.top() + SIDE)) t.version++;
    }

    /** 处理积下的改动：看得见的小范围当场补画，其余交给后台。 */
    private void mend() {
        if (damage.isEmpty()) return;
        damagedAt = SystemClock.uptimeMillis();
        boolean live = shown != null && shown.epoch == epoch;
        Range v = live ? visible(shown) : null;
        double area = 0;
        ArrayList<Rect> spots = new ArrayList<>();
        for (RectF r : damage) {
            spoil(next, r);
            spoil(under, r);
            spoil(underNext, r);
            if (!live) continue;
            Rect q = new Rect();
            px(r, shown.scale, q);
            // 屏幕外的小块只标过期
            for (Tile t : shown.tiles.values()) if (!v.has(t) && q.intersects(t.left(), t.top(), t.left() + SIDE, t.top() + SIDE)) t.version++;
            if (!q.intersect(v.l * SIZE - APRON, v.t * SIZE - APRON, v.r * SIZE + APRON, v.b * SIZE + APRON)) continue;
            spots.add(q);
            area += (double) q.width() * q.height();
        }
        damage.clear();
        double k = live ? shown.scale / (double) scale : 1;
        boolean small = area < width * k * height * k * .4;
        for (Rect q : spots) {
            if (small) {
                RectF world = new RectF((q.left - Easel.MARGIN) / shown.scale, (q.top - Easel.MARGIN) / shown.scale,
                        (q.right + Easel.MARGIN) / shown.scale, (q.bottom + Easel.MARGIN) / shown.scale);
                Scene.Shot shot = shot(shown, world);
                easel.paint(q, c -> {
                    int l = q.left - Easel.MARGIN, t = q.top - Easel.MARGIN;
                    c.translate(l, t);
                    scenes.get().paint(c, shot, l, t, q.width() + 2 * Easel.MARGIN, q.height() + 2 * Easel.MARGIN);
                });
            }
            for (int y = v.t; y < v.b; y++) for (int x = v.l; x < v.r; x++) {
                Tile t = shown.get(x, y);
                if (t == null || !q.intersects(t.left(), t.top(), t.left() + SIDE, t.top() + SIDE)) continue;
                boolean fresh = t.fresh();
                t.version++;
                if (!small || t.bmp == null) continue;
                easel.copy(t.bmp, t.left(), t.top());
                if (fresh) t.drawn = t.version;
            }
        }
    }

    // ---- 每一帧 ----

    /**
     * 画出当前视图。屏幕坐标 = (ox, oy) + 层像素。
     * kind：手势种类；exact：正在写字、擦除或拖节点，必须立刻是最新的精确画面。
     */
    void frame(Canvas c, double ox, double oy, float s, int w, int h, int kind, boolean exact) {
        long now = SystemClock.uptimeMillis();
        boolean stay = s == scale && Math.abs(ox - this.ox) < 1.5 && Math.abs(oy - this.oy) < 1.5;
        look(ox, oy, s, w, h, now);
        this.kind = kind;
        exact |= urgent;
        urgent = false;
        this.exact = exact;
        frames++;
        reuse();
        collect();
        mend();
        boolean right = shown != null && shown.epoch == epoch && shown.scale == s;
        // 排布变了：镜头没动就先留着旧画面等新的，镜头也跳走了（定位到某一讲）旧画面对不上，当场画完
        boolean jump = shown != null && shown.epoch != epoch && next == null && !stay;
        if (inline || exact || shown == null || jump || !right && kind == STILL && !covered()) settle();
        else if (!right) chase(now);
        else {
            next = drop(next);
            request(shown, visible(shown), 0);
        }
        paint(c);
        plan();
        if (now < idleAt) return;
        // 每帧都重新计时太啰嗦，一秒一次就够
        idleAt = now + 1000;
        handler.removeCallbacks(idle);
        handler.postDelayed(idle, IDLE_MS);
    }

    private void look(double ox, double oy, float s, int w, int h, long now) {
        if (s != scale) {
            scaledAt = now;
            shrinking = s < scale;
        }
        this.ox = ox;
        this.oy = oy;
        scale = s;
        width = w;
        height = h;
    }

    /** 立刻得到精确画面：主线程和后台一起画，画完才返回。 */
    private void settle() {
        if (shown == null || shown.epoch != epoch || shown.scale != scale) {
            Level v = next != null && next.epoch == epoch && next.scale == scale ? next : new Level(scale, 1, epoch);
            if (next != v) drop(next);
            next = null;
            finish(v, visible(v));
            drop(shown);
            shown = v;
        } else finish(shown, visible(shown));
    }

    private void finish(Level v, Range q) {
        request(v, q, 0);
        for (int y = q.b - 1; y >= q.t; y--) for (int x = q.r - 1; x >= q.l; x--) {
            Tile t = v.get(x, y);
            if (t != null && t.job != null) t.job.finish();
        }
        collect();
    }

    /** 画面与目标不符但能凑合看：后台准备新的一套，好了再换。 */
    private void chase(long now) {
        boolean pinch = kind == PINCH;
        // 手势结束后只要最终清晰度，途中那套不必再等
        if (next != null && (next.epoch != epoch || !pinch && next.scale != scale)) next = drop(next);
        if (next == null) {
            float ratio = scale / shown.scale;
            long rest = scaledAt + PAUSE_MS - now;
            boolean moving = pinch && rest > 0, out = moving && shrinking;
            if (moving && shown.epoch == epoch && ratio < STRETCH && shown.ready(out ? around(shown, AHEAD) : visible(shown), false)) {
                handler.removeCallbacks(redraw);
                handler.postDelayed(redraw, rest + 1);
                return;
            }
            // 正在缩小：等画好时视野又大了一圈，所以直接按更小的缩放画，范围也放宽
            next = new Level(out ? scale * .75f : scale, 1, epoch);
            next.need = out ? around(next, 2 * AHEAD) : visible(next);
        }
        request(next, next.need, 0);
        if (!next.ready(next.need, true)) return;
        // 隔一帧再换：几十块位图还在传给显卡，马上就用会把这一帧堵住
        if (next.doneAt == 0) next.doneAt = frames;
        if (next.doneAt == frames) {
            source.redraw();
            return;
        }
        drop(shown);
        shown = next;
        next = null;
        if (shown.scale != scale) source.redraw();
        else request(shown, visible(shown), 0);
    }

    private final Runnable redraw = new Runnable() { public void run() { source.redraw(); } };

    /** 不靠底图就铺得满屏幕。 */
    boolean sharp() { return shown.ready(visible(shown), false); }

    /** 现有画面（含底图）铺得满屏幕。 */
    boolean covered() {
        return sharp() || under != null && under.ready(visible(under), false);
    }

    private void paint(Canvas c) {
        if (under != null && !sharp()) paint(c, under);
        paint(c, shown);
    }

    private void paint(Canvas c, Level v) {
        Range q = visible(v);
        double k = scale / (double) v.scale * SIZE;
        Paint p = v.scale == scale ? null : smooth;
        for (int y = q.t; y < q.b; y++) for (int x = q.l; x < q.r; x++) {
            Tile t = v.get(x, y);
            if (t == null || t.bmp == null) continue;
            dst.set((float) (ox + x * k), (float) (oy + y * k), (float) (ox + (x + 1) * k), (float) (oy + (y + 1) * k));
            c.drawBitmap(t.bmp, src, dst, p);
        }
    }

    /** 把视图画到另一张画布上（做封面用），内容保证最新。 */
    void copy(Canvas c, double ox, double oy, float s, int w, int h) {
        look(ox, oy, s, w, h, SystemClock.uptimeMillis());
        mend();
        settle();
        Range q = visible(shown);
        for (int y = q.t; y < q.b; y++) for (int x = q.l; x < q.r; x++) {
            Tile t = shown.get(x, y);
            if (t == null || t.bmp == null) continue;
            dst.set((float) (ox + x * SIZE), (float) (oy + y * SIZE), (float) (ox + (x + 1) * SIZE), (float) (oy + (y + 1) * SIZE));
            c.drawBitmap(t.bmp, src, dst, smooth);
        }
    }

    // ---- 预备与回收 ----

    /** 眼前的画完之后，再备好四周一圈和底图。 */
    private void plan() {
        if (inline || shown == null || next != null || shown.epoch != epoch || shown.scale != scale) return;
        Range v = visible(shown);
        if (!shown.ready(v, true)) return;
        // 走远了才清，来回小幅挪动不反复重画
        if (shown.tiles.size() > 2 * (v.r - v.l) * (v.b - v.t)) evict(shown, v.grow(1));
        request(shown, v.grow(1), 1);
        if (kind != STILL || exact) return;
        long rest = damagedAt + UNDER_MS - SystemClock.uptimeMillis();
        if (rest > 0) {
            handler.removeCallbacks(later);
            handler.postDelayed(later, rest + 1);
            return;
        }
        float ratio = under == null ? 0 : scale / under.scale;
        if (under == null || under.epoch != epoch || ratio < 1.9f || ratio > 8.2f) {
            float want = (float) Math.pow(2, Math.round(Math.log(scale / 4) / Math.log(2)));
            if (underNext == null || underNext.epoch != epoch || underNext.scale != want) {
                drop(underNext);
                underNext = new Level(want, scale / want, epoch);
            }
            underNext.need = around(underNext, UNDER_REACH);
            request(underNext, underNext.need, 2);
            if (underNext.ready(underNext.need, true)) {
                drop(under);
                under = underNext;
                underNext = null;
            }
            return;
        }
        underNext = drop(underNext);
        request(under, around(under, UNDER_REACH), 2);
        evict(under, around(under, UNDER_REACH * 1.5));
    }

    private void wake() {
        posted.set(false);
        if (collect()) source.redraw();
        else plan();
    }

    /** 收下后台画好的小块。返回是否影响眼前的画面。 */
    private boolean collect() {
        boolean news = false;
        for (Job j = done.poll(); j != null; j = done.poll()) {
            Tile t = j.tile;
            if (t.job == j) t.job = null;
            if (j.failed) t.failed++;
            if (j.out == null) continue;
            if (j.level.dead || t.version != j.version) {
                put(j.out);
                continue;
            }
            if (t.bmp != null) retire(t.bmp);
            t.bmp = j.out;
            t.drawn = j.version;
            news |= j.rank == 0;
        }
        return news;
    }

    private void request(Level v, Range q, int rank) {
        ArrayList<Tile> todo = new ArrayList<>();
        // 底图不急，一次只派两块，免得占满后台线程、急活排不上
        int room = Integer.MAX_VALUE;
        if (rank == 2) {
            room = 2;
            for (Tile one : v.tiles.values()) if (one.job != null) room--;
        }
        int l = Integer.MAX_VALUE, t = l, r = Integer.MIN_VALUE, b = r;
        for (int y = q.t; y < q.b; y++) for (int x = q.l; x < q.r; x++) {
            Tile one = v.get(x, y);
            if (one == null) v.tiles.put(key(x, y), one = new Tile(x, y));
            if (one.fresh() || one.failed >= 3) continue;
            // 已在排队且内容没过期；急着要的话提到前面重排
            if (one.job != null && one.job.version == one.version && (one.job.rank <= rank || one.job.state.get() != 0)) continue;
            if (todo.size() >= room) continue;
            todo.add(one);
            l = Math.min(l, x); t = Math.min(t, y);
            r = Math.max(r, x + 1); b = Math.max(b, y + 1);
        }
        if (todo.isEmpty()) return;
        float k = v.scale;
        Scene.Shot shot = shot(v, new RectF((l * SIZE - APRON) / k, (t * SIZE - APRON) / k, (r * SIZE + APRON) / k, (b * SIZE + APRON) / k));
        for (Tile one : todo) {
            Job old = one.job;
            // 旧的那份若还没开始就作废；已在画的画完会因版本不符被丢弃
            if (old != null && old.state.compareAndSet(0, 2)) crew.getQueue().remove(old);
            one.job = new Job(v, one, shot, rank);
            if (!inline) crew.execute(one.job);
        }
    }

    private Scene.Shot shot(Level v, RectF area) {
        area.inset(-Scene.SPILL, -Scene.SPILL);
        Scene.Shot s = source.shot(v.scale, v.mag, area);
        if (!v.counted) {
            v.counted = true;
            v.crowded = s.slots.size() > 1200;
        }
        s.crowded = v.crowded;
        return s;
    }

    private Range visible(Level v) { return range(v, 0, 0); }

    /** 视图四周各放宽 n 个屏幕。 */
    private Range around(Level v, double n) { return range(v, width * n, height * n); }

    private Range range(Level v, double dx, double dy) {
        double k = v.scale / (double) scale / SIZE;
        int l = (int) Math.floor((-ox - dx) * k), t = (int) Math.floor((-oy - dy) * k);
        return new Range(l, t, Math.max(l + 1, (int) Math.ceil((width - ox + dx) * k)), Math.max(t + 1, (int) Math.ceil((height - oy + dy) * k)));
    }

    private void evict(Level v, Range keep) {
        for (Iterator<Tile> it = v.tiles.values().iterator(); it.hasNext(); ) {
            Tile t = it.next();
            if (keep.has(t)) continue;
            cancel(t);
            it.remove();
        }
    }

    /** 作废一套，返回 null 方便赋值。 */
    private Level drop(Level v) {
        if (v == null) return null;
        v.dead = true;
        for (Tile t : v.tiles.values()) cancel(t);
        v.tiles.clear();
        return null;
    }

    private void cancel(Tile t) {
        t.version++;
        if (t.job != null && t.job.state.compareAndSet(0, 2)) crew.getQueue().remove(t.job);
        t.job = null;
        if (t.bmp != null) retire(t.bmp);
        t.bmp = null;
    }

    private void retire(Bitmap b) {
        retired.add(b);
        retiredAt.add(frames);
    }

    private void reuse() {
        int n = 0;
        while (n < retired.size() && retiredAt.get(n) <= frames - 2) put(retired.get(n++));
        if (n == 0) return;
        retired.subList(0, n).clear();
        retiredAt.subList(0, n).clear();
    }

    private void put(Bitmap b) {
        synchronized (pool) {
            if (pool.size() < POOL) {
                pool.push(b);
                return;
            }
        }
        free(b);
    }

    /**
     * 释放一张位图有时要几毫秒，几十张一起放会卡住主线程，所以交给后台。
     * 排在所有活前面：拖到新的一批画完再放，显存峰值会翻倍。
     */
    private void free(Bitmap b) {
        crew.execute(new Work(-1, orders++) { @Override public void run() { b.recycle(); } });
    }

    /** 换下来的全部释放，备用位图只留 n 张。 */
    private void shrink(int n) {
        for (Bitmap b : retired) free(b);
        retired.clear();
        retiredAt.clear();
        synchronized (pool) { while (pool.size() > n) free(pool.pop()); }
    }

    private Bitmap take() {
        synchronized (pool) { if (!pool.isEmpty()) return pool.pop(); }
        Bitmap b = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888);
        b.setHasAlpha(false);
        return b;
    }

    /** 系统内存紧张或界面不可见：只留眼前的。 */
    void trim() {
        under = drop(under);
        underNext = drop(underNext);
        if (shown != null && width > 0) evict(shown, visible(shown));
        shrink(0);
    }

    private static long key(int x, int y) { return ((long) x << 32) ^ (y & 0xffffffffL); }
}
