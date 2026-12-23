package cn.zhimo.study;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.DragEvent;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Toast;
import java.util.*;

class BoardView extends View {
    private static final int NONE = 0, DRAW = 1, ERASE = 2, RECT = 3, MOVE = 4, SCALE = 5, PAN = 6, PINCH = 7, IGNORE = 8, MENU = 9, ADJUST = 10;
    final SelectionBar menu;
    private static final float CELL = 512, MAX_ZOOM = 64;
    private static final int BG = 0xfffbfcff;

    Doc doc;
    Maps maps = new Maps();
    int tool = 0, color = 0xff202633;
    float width = 2.5f, sensitivity = .65f, eraserSize = 24;
    boolean whole, finger, adjustNodes, adjustCascade = true;
    Node pinned;
    ArrayList<Item> selected = new ArrayList<>();

    private static class Slot { Item it; RectF r; double z; int stamp; boolean big; }
    private static class Change {
        ArrayList<Item> del = new ArrayList<>(), add = new ArrayList<>();
        ArrayList<Integer> delAt = new ArrayList<>(), addAt = new ArrayList<>();
    }
    private static class Cmd { Runnable f, b; ArrayList<Change> changes; Node ref; }

    private final MainActivity a;
    private final Ink ink = new Ink();
    private final Nib nib = new Nib();
    final HoverCue hover;
    private final float den, slop;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG);
    private static final float TEXT_K = 4f;
    private final ArrayList<Cmd> undos = new ArrayList<>(), redos = new ArrayList<>();
    private final IdentityHashMap<Item, Slot> slots = new IdentityHashMap<>();
    private final HashMap<Long, ArrayList<Slot>> grid = new HashMap<>();
    private final ArrayList<Slot> big = new ArrayList<>(), found = new ArrayList<>();
    private final HashSet<Node> shown = new HashSet<>();
    private final Set<Item> lifted = Collections.newSetFromMap(new IdentityHashMap<Item, Boolean>());
    private final ArrayList<String> missing = new ArrayList<>();
    private final ArrayList<Integer> missingSize = new ArrayList<>();
    private final RectF view = new RectF(), content = new RectF(), tmp = new RectF(), box = new RectF(), band = new RectF();
    private int stamp;
    private boolean contentDirty = true, dirty = true, rough, crowded;
    /** 缓存画好之后又变了的几块（世界坐标）。擦除、撤销只补画这些地方，不整屏重画。 */
    private final ArrayList<RectF> damage = new ArrayList<>();
    private Bitmap cache;
    private Canvas cacheCanvas;
    private float cacheX, cacheY, cacheScale;
    private final Wet wet = new Wet();
    private final RectF inked = new RectF();
    private float liveX, liveY, liveScale;
    private long renderMs,lastRender;
    /** 平移/缩放途中整屏重画的最短间隔；手一碰就被系统取消、且不超过这么久的，当作手掌误触。单位毫秒。 */
    private static final int REDRAW_MS = 110, PALM_MS = 400;
    /** 手指落下时的画面位置与时刻。 */
    private float homeX, homeY, homeZoom;
    private long handAt;
    private final Paint preview = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float[] simplified = new float[256];
    private void coarse(Canvas c, Slot slot) {
        Item it = slot.it; float[] p=it.pts;
        if(p.length<3)return;
        preview.setColor(it.color);
        preview.setAlpha(it.kind==2?96:it.kind==1?130:230);
        preview.setStrokeWidth(Math.max(.75f / scale(),it.width*.85f));
        preview.setStrokeCap(Paint.Cap.ROUND);
        int end=p.length-3, k=0;
        int step=3*Math.max(1,(p.length/3)/12);
        float x=it.ox(), y=it.oy();
        if((slot.r.width()+slot.r.height())*scale()<2||end==0){c.drawPoint(x+p[0],y+p[1],preview);return;}
        for(int j=0;j<end;j+=step){
            int t=Math.min(end,j+step);
            simplified[k++]=x+p[j];simplified[k++]=y+p[j+1];simplified[k++]=x+p[t];simplified[k++]=y+p[t+1];
        }
        c.drawLines(simplified,0,k,preview);
    }
    private float[] dots = new float[2];

    private int mode, activeId, pinchA, pinchB;
    private boolean moved, byFinger;
    boolean dragHover;
    private float downX, downY, lastX, lastY, worldX, worldY, startDist, startZoom;
    private float anchorX, anchorY, factor = 1, moveX, moveY;
    private Node dragNode, dragRefNode;
    private float dragStartScreenY, dragStartRy, dragStartRx, dragStartOffset, dragDeltaY;
    private ArrayList<Change> erasing;
    private long penUp, lastTime;
    // 一段连续书写（run）只有一个归属；书写期间绝不重排，停笔后由 settleTask 统一让位
    private static final int RUN_MS = 2500, SWITCH_MS = 1000, PEN_SETTLE_MS = 1500, OP_SETTLE_MS = 500, HOVER_MS = 700;
    private static final float ROW_TIGHT = 48f, ROW_REACH = 240f;
    private Node inkOwner, settleAnchor;
    private boolean runLive, spaceDirty;
    private long strokeGap, quietUntil;
    private final RectF lastRect = new RectF(), runArea = new RectF();
    private final Runnable settleTask = new Runnable() {
        public void run() {
            if (!spaceDirty || doc == null) return;
            long wait = quietUntil - SystemClock.uptimeMillis();
            if (mode != NONE || wait > 0) postDelayed(this, Math.max(120, wait));
            else settleNow();
        }
    };
    private final Runnable longPress = new Runnable() {
        public void run() {
            if (doc == null || moved || (mode != PAN && mode != DRAW && mode != RECT && mode != MOVE)) return;
            if (mode == MOVE) {
                if (!byFinger) return;
                Item textItem = hitText(worldX, worldY);
                if (textItem == null) return;
                lifted.clear();
                dirty = true;
                mode = IGNORE;
                invalidate();
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                a.textItemMenu(textItem);
                return;
            }
            Node n = maps.hit(worldX, worldY, 8 / doc.zoom);
            if (n != null) {
                mode = IGNORE;
                nib.clear();
                invalidate();
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                a.nodeMenu(n);
                return;
            }
            if (!byFinger && tool != 5) return;
            Item textItem = hitText(worldX, worldY);
            mode = IGNORE;
            nib.clear();
            invalidate();
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            if (textItem != null) a.textItemMenu(textItem);
            else a.canvasMenu(worldX, worldY);
        }
    };

    BoardView(MainActivity a) {
        super(a);
        this.a = a;
        den = getResources().getDisplayMetrics().density;
        menu = new SelectionBar(this,den);
        hover = new HoverCue(this,den);
        slop = ViewConfiguration.get(a).getScaledTouchSlop();
        setFocusable(true);
        setOnDragListener((v, event) -> {
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_STARTED:
                    return event.getClipDescription() != null;
                case DragEvent.ACTION_DRAG_ENTERED:
                    dragHover = true;
                    invalidate();
                    return true;
                case DragEvent.ACTION_DRAG_LOCATION:
                    return true;
                case DragEvent.ACTION_DRAG_EXITED:
                case DragEvent.ACTION_DRAG_ENDED:
                    if (dragHover) {
                        dragHover = false;
                        invalidate();
                    }
                    return true;
                case DragEvent.ACTION_DROP:
                    dragHover = false;
                    invalidate();
                    return a.handleDrop(event);
            }
            return false;
        });
    }

    void open(Doc d) {
        cancel();
        mode = NONE;
        menu.reset();
        doc = d;
        undos.clear();
        redos.clear();
        selected.clear();
        pinned = null;
        settleAnchor = null;
        lastTime = 0;
        resetInkState();
        // 以磁盘里的旧坐标为锚，避免首次排布（或算法升级）让画面跳动
        Node near = doc.zoom > 0 ? savedAnchor() : null;
        doc.cy += maps.layout(doc, near, near == null ? 0f : near.y);
        rebuild();
        if (doc.zoom <= 0 && getWidth() > 0) overview();
        else {
            invalidate();
            a.status();
        }
    }

    void refresh() {
        if (doc == null) return;
        reindex();
        invalidate();
        a.status();
        a.changed();
    }

    private void resetInkState() {
        removeCallbacks(settleTask);
        spaceDirty = false;
        runLive = false;
        inkOwner = null;
    }

    private Node savedAnchor() {
        Node best = null;
        double distance = Double.MAX_VALUE;
        ArrayList<Node> stack = new ArrayList<>(doc.roots);
        while (!stack.isEmpty()) {
            Node n = stack.remove(stack.size() - 1);
            if (n.w > 0 && n.h > 0) {
                double d = distance(n, doc.cx, doc.cy);
                if (d < distance) { distance = d; best = n; }
            }
            if (!n.collapsed) stack.addAll(n.kids);
        }
        return best;
    }

    private static double distance(Node n, float x, float y) {
        float dx = Math.max(0, Math.max(n.x - x, x - n.x - n.w));
        float dy = Math.max(0, Math.abs(y - n.y) - n.h / 2);
        return Math.hypot(dx, dy);
    }

    private void hold(int ms) { quietUntil = Math.max(quietUntil, SystemClock.uptimeMillis() + ms); }

    /** 关联内容发生变化：只登记，不动布局。 */
    private void inkChanged(Node anchor, int delay) {
        if (anchor == null) return;
        settleAnchor = anchor;
        if (!maps.autoSpace) return;
        spaceDirty = true;
        hold(delay);
        removeCallbacks(settleTask);
        postDelayed(settleTask, delay);
    }

    private static Node ownerOf(Change c) {
        for (Item it : c.add) if (it.owner != null) return it.owner;
        for (Item it : c.del) if (it.owner != null) return it.owner;
        return null;
    }

    /** 立即完成待处理的自动避让。书写/拖动途中调用是空操作。 */
    void settleNow() { settleNow(null); }

    /** prefer：正被用户操作的节点，优先锚定它。 */
    private void settleNow(Node prefer) {
        if (!spaceDirty || doc == null || busy()) return;
        removeCallbacks(settleTask);
        spaceDirty = false;
        if (!maps.autoSpace) return;
        if (!relayout(prefer != null && shown.contains(prefer) ? prefer : pickAnchor(), false)) return;
        a.status();
        a.changed();
    }

    boolean settling() { return spaceDirty; }

    void setAutoSpace(boolean on) {
        if (doc == null || maps.autoSpace == on) { maps.autoSpace = on; return; }
        settleNow();
        maps.autoSpace = on;
        resetInkState();
        relayout(pickAnchor(), true);
        a.status();
        a.changed();
    }

    /** 屏幕上必须保持不动的节点：选区 > 最近写字处（仍可见时）> 离视口中心最近的节点。 */
    private Node pickAnchor() {
        if (getWidth() == 0 || doc.zoom <= 0) return shown.contains(settleAnchor) ? settleAnchor : null;
        RectF v = new RectF(wx(0), wy(0), wx(getWidth()), wy(getHeight()));
        for (Item it : selected) {
            Slot s = slots.get(it);
            if (s != null && it.owner != null && RectF.intersects(v, s.r)) return it.owner;
        }
        Node n = settleAnchor;
        if (n != null && shown.contains(n)) {
            if (RectF.intersects(v, new RectF(n.x, n.y - n.h / 2, n.x + n.w, n.y + n.h / 2))) return n;
            if (n == inkOwner && RectF.intersects(v, lastRect)) return n;
        }
        Node best = null;
        double distance = Double.MAX_VALUE;
        for (Node m : maps.shown) {
            double d = distance(m, doc.cx, doc.cy);
            if (d < distance) { distance = d; best = m; }
        }
        return best;
    }

    /** 重新排布并让 anchor 的世界坐标与屏幕位置都保持不变；没有节点移动时不重建索引。 */
    private boolean relayout(Node anchor, boolean force) {
        if (anchor != null && !shown.contains(anchor)) anchor = null;
        ArrayList<Node> before = new ArrayList<>(maps.shown);
        float[] at = new float[before.size() * 2];
        for (int i = 0; i < before.size(); i++) {
            at[i * 2] = before.get(i).x;
            at[i * 2 + 1] = before.get(i).y;
        }
        Node run = inkOwner;
        float runY = run == null ? 0f : run.y;
        float residual = maps.layout(doc, anchor, anchor == null ? 0f : anchor.y);
        boolean moved = force || before.size() != maps.shown.size();
        for (int i = 0; !moved && i < before.size(); i++) {
            Node n = before.get(i);
            moved = n != maps.shown.get(i) || Math.abs(n.x - at[i * 2]) > .01f || Math.abs(n.y - at[i * 2 + 1]) > .01f;
        }
        if (!moved) return false;
        rebuild();
        doc.cy += residual;
        if (run != null) {
            lastRect.offset(0, run.y - runY);
            runArea.offset(0, run.y - runY);
        }
        invalidate();
        return true;
    }

    private void reindex() {
        resetInkState();
        maps.layout(doc);
        rebuild();
    }

    private void rebuild() {
        shown.clear();
        shown.addAll(maps.shown);
        slots.clear();
        grid.clear();
        big.clear();
        for (int i = 0; i < doc.items.size(); i++) index(doc.items.get(i), i);
        for (int i = selected.size() - 1; i >= 0; i--)
            if (!slots.containsKey(selected.get(i))) selected.remove(i);
        if(selected.isEmpty())menu.reset();
        if (pinned != null && !shown.contains(pinned)) pinned = null;
        contentDirty = dirty = true;
    }

    private static int cell(float v) { return (int) Math.floor(v / CELL); }
    private static long key(int x, int y) { return ((long) x << 32) ^ (y & 0xffffffffL); }

    private void index(Item it, double z) {
        if (it.owner != null && !shown.contains(it.owner)) return;
        Slot s = new Slot();
        s.it = it;
        s.r = it.world();
        s.z = z;
        slots.put(it, s);
        int l = cell(s.r.left), r = cell(s.r.right), t = cell(s.r.top), b = cell(s.r.bottom);
        s.big = (long) (r - l + 1) * (b - t + 1) > 48;
        if (s.big) big.add(s);
        else for (int x = l; x <= r; x++)
            for (int y = t; y <= b; y++) {
                ArrayList<Slot> list = grid.get(key(x, y));
                if (list == null) grid.put(key(x, y), list = new ArrayList<>());
                list.add(s);
            }
    }

    private void unindex(Item it) {
        Slot s = slots.remove(it);
        if (s == null) return;
        if (s.big) big.remove(s);
        else for (int x = cell(s.r.left); x <= cell(s.r.right); x++)
            for (int y = cell(s.r.top); y <= cell(s.r.bottom); y++) {
                ArrayList<Slot> list = grid.get(key(x, y));
                if (list != null) list.remove(s);
            }
    }

    private void query(RectF q) {
        found.clear();
        stamp++;
        long cells = (long) (cell(q.right) - cell(q.left) + 1) * (cell(q.bottom) - cell(q.top) + 1);
        if (cells > 256 || cells > slots.size()) {
            for (Item it : doc.items) {
                Slot s = slots.get(it);
                if (s != null && RectF.intersects(s.r, q)) found.add(s);
            }
            return;
        }
        for (int x = cell(q.left); x <= cell(q.right); x++)
            for (int y = cell(q.top); y <= cell(q.bottom); y++) {
                ArrayList<Slot> list = grid.get(key(x, y));
                if (list != null) for (Slot s : list) take(s, q);
            }
        for (Slot s : big) take(s, q);
        Collections.sort(found, (m, n) -> Double.compare(m.z, n.z));
    }

    private void take(Slot s, RectF q) {
        if (s.stamp != stamp && RectF.intersects(s.r, q)) {
            s.stamp = stamp;
            found.add(s);
        }
    }

    private float scale() { return doc.zoom * den; }
    private float wx(float x) { return doc.cx + (x - getWidth() / 2f) / scale(); }
    private float wy(float y) { return doc.cy + (y - getHeight() / 2f) / scale(); }
    float screenToWorldX(float x) { return doc == null || doc.zoom <= 0 ? 0 : wx(x); }
    float screenToWorldY(float y) { return doc == null || doc.zoom <= 0 ? 0 : wy(y); }

    private void camera(Canvas c) {
        c.translate(getWidth() / 2f, getHeight() / 2f);
        c.scale(scale(), scale());
        c.translate(-doc.cx, -doc.cy);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        cache = null;
        wet.dropLive();
        wet.dropDone();
        ink.endLive();
        if (w <= 0 || h <= 0) return;
        cache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        cacheCanvas = new Canvas(cache);
        dots = new float[2 * (w / 14 + 3) * (h / 14 + 3)];
        dirty = true;
        if (doc != null) {
            if (doc.zoom <= 0 || (ow>0 && oh>0 && doc.zoom<.65f && (w>ow*1.35f || h>oh*1.35f))) overview();
            else a.status();
        }
    }

    private void render() {
        long start = System.nanoTime();
        float s = scale(), w = getWidth(), h = getHeight();
        view.set(wx(0), wy(0), wx(w), wy(h));
        missing.clear();
        missingSize.clear();
        query(view);
        crowded = found.size() > 1200;
        rough = crowded && doc.zoom>=.22f && (mode==PINCH||mode==PAN);
        scene(cacheCanvas, 0, 0, w, h, view);
        wet.dropDone();
        damage.clear();
        cacheX = doc.cx;
        cacheY = doc.cy;
        cacheScale = s;
        dirty = false;
        lastRender = android.os.SystemClock.uptimeMillis();
        renderMs = (System.nanoTime() - start) / 1000000;
    }

    /** 只补画变了的几块，画法与整屏重画相同，其余像素不动。变动太大时返回 false，不如整屏重画。 */
    private boolean patch() {
        float w = getWidth(), h = getHeight(), area = 0;
        for (RectF r : damage) {
            onScreen(r);
            if (!r.intersect(0, 0, w, h)) r.setEmpty();
            area += r.width() * r.height();
        }
        if (area > w * h * .4f) return false;
        for (RectF r : damage) {
            if (r.isEmpty()) continue;
            float l = r.left - Wet.MARGIN - 1, t = r.top - Wet.MARGIN - 1, right = r.right + Wet.MARGIN + 1, bottom = r.bottom + Wet.MARGIN + 1;
            // 重压的笔画会略微超出自己的包围盒，查找范围再放宽一点
            RectF near = new RectF(wx(l) - 4, wy(t) - 4, wx(right) + 4, wy(bottom) + 4);
            query(near);
            wet.patch(r, cache, q -> scene(q, l, t, right, bottom, near));
        }
        damage.clear();
        return true;
    }

    /** 底色、点阵、导图和 found 里的内容。l t r b 为屏幕像素范围，area 是对应的世界坐标范围。 */
    private void scene(Canvas c, float l, float t, float r, float b, RectF area) {
        float s = scale(), w = getWidth(), h = getHeight();
        c.drawColor(BG);
        float gap = Math.max(.0001f,24 * s);
        while (gap < 16*den) gap *= 2;
        while (gap > 35*den) gap *= .5f;
        float x0 = (w / 2 - doc.cx * s) % gap, y0 = (h / 2 - doc.cy * s) % gap;
        int n = 0;
        for (float x = x0 - gap; x < w + gap; x += gap) {
            if (x < l - gap || x > r + gap) continue;
            for (float y = y0 - gap; y < h + gap && n + 1 < dots.length; y += gap) {
                if (y < t - gap || y > b + gap) continue;
                dots[n++] = x;
                dots[n++] = y;
            }
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(1.3f * den);
        paint.setColor(0x20425878);
        c.drawPoints(dots, 0, n, paint);
        c.save();
        camera(c);
        maps.draw(c, area, doc.zoom);
        for (int i = 0; i < found.size(); i++) {
            Slot q = found.get(i);
            if (lifted.contains(q.it)) continue;
            if(q.it.kind<3 && crowded && (doc.zoom<.22f || rough)) coarse(c,q);
            else item(c,q);
        }
        c.restore();
    }

    private void item(Canvas c, Slot s) {
        if (s.it.kind < 3) {
            ink.draw(c, s.it, doc.zoom);
            return;
        }
        if (s.it.kind == 4) {
            drawText(c, s);
            return;
        }
        int size = Math.max(64, Math.min(4096, (int) (Math.max(s.r.width(), s.r.height()) * scale())));
        Bitmap b = a.image(s.it.image, size);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(b == null ? 0xffe4e4e4 : 0xff000000);
        if (b == null) {
            c.drawRect(s.r, paint);
            missing.add(s.it.image);
            missingSize.add(size);
        } else c.drawBitmap(b, null, s.r, paint);
    }

    private StaticLayout textLayout(Item it, float innerW) {
        String str = it.text == null ? "" : it.text;
        float fontSize = Math.max(4f, it.width);
        if (it.layoutCache instanceof StaticLayout
                && Math.abs(it.layoutW - innerW) < 0.05f
                && Math.abs(it.layoutSize - fontSize) < 0.05f
                && it.layoutColor == it.color
                && str.equals(it.layoutText)) {
            return (StaticLayout) it.layoutCache;
        }
        TextPaint tp = new TextPaint(textPaint);
        tp.setTextSize(fontSize * TEXT_K);
        tp.setColor(it.color);
        int wPx = Math.max(1, Math.round(innerW * TEXT_K));
        StaticLayout layout = StaticLayout.Builder.obtain(str, 0, str.length(), tp, wPx)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.35f)
                .setIncludePad(false)
                .build();
        it.layoutCache = layout;
        it.layoutW = innerW;
        it.layoutSize = fontSize;
        it.layoutColor = it.color;
        it.layoutText = str;
        return layout;
    }

    void measureTextItem(Item it, float maxInnerW) {
        float fontSize = Math.max(6f, it.width);
        float padX = fontSize * 0.7f, padY = fontSize * 0.55f;
        String str = it.text == null ? "" : it.text;
        TextPaint tp = new TextPaint(textPaint);
        tp.setTextSize(fontSize * TEXT_K);
        tp.setColor(it.color);
        int wPx = Math.max(1, Math.round(Math.max(40f, maxInnerW) * TEXT_K));
        StaticLayout probe = StaticLayout.Builder.obtain(str, 0, str.length(), tp, wPx)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.35f)
                .setIncludePad(false)
                .build();
        float widest = 0f;
        for (int i = 0; i < probe.getLineCount(); i++) widest = Math.max(widest, probe.getLineWidth(i));
        float innerW = Math.max(fontSize * 1.5f, Math.min(maxInnerW, widest / TEXT_K + 2f));
        it.layoutCache = null;
        StaticLayout layout = textLayout(it, innerW);
        it.w = innerW + padX * 2f;
        it.h = Math.max(fontSize * 1.35f, layout.getHeight() / TEXT_K) + padY * 2f;
        it.update();
    }

    private void drawText(Canvas c, Slot s) {
        Item it = s.it;
        float fontSize = Math.max(4f, it.width);
        float padX = fontSize * 0.7f, padY = fontSize * 0.55f;
        float r = Math.max(3f, fontSize * 0.45f);
        cardPaint.setStyle(Paint.Style.FILL);
        cardPaint.setColor(0xF7FFFFFF);
        c.drawRoundRect(s.r, r, r, cardPaint);
        cardPaint.setStyle(Paint.Style.STROKE);
        cardPaint.setStrokeWidth(Math.max(0.8f / Math.max(doc.zoom, 0.05f), fontSize * 0.07f));
        cardPaint.setColor(0xFFD5DFEE);
        c.drawRoundRect(s.r, r, r, cardPaint);
        if (doc.zoom * fontSize < 2.2f) {
            cardPaint.setStyle(Paint.Style.FILL);
            cardPaint.setColor((it.color & 0x00FFFFFF) | 0x66000000);
            float lineH = Math.max(2f, fontSize * 0.5f);
            for (float yy = s.r.top + padY; yy + lineH < s.r.bottom - padY * 0.5f; yy += fontSize * 1.35f) {
                c.drawRect(s.r.left + padX, yy, Math.max(s.r.left + padX + 4f, s.r.right - padX), yy + lineH, cardPaint);
            }
            return;
        }
        float innerW = Math.max(fontSize, s.r.width() - padX * 2f);
        StaticLayout layout = textLayout(it, innerW);
        c.save();
        c.clipRect(s.r);
        c.translate(s.r.left + padX, s.r.top + padY);
        c.scale(1f / TEXT_K, 1f / TEXT_K);
        layout.draw(c);
        c.restore();
    }

    Item hitText(float wx, float wy) {
        float pad = 6f / Math.max(doc.zoom, 0.1f);
        RectF q = new RectF(wx - pad, wy - pad, wx + pad, wy + pad);
        query(q);
        for (int i = found.size() - 1; i >= 0; i--) {
            Slot s = found.get(i);
            if (s.it.kind == 4 && s.r.contains(wx, wy)) return s.it;
        }
        return null;
    }

    /** 文件界面用的封面：当前画面居中裁成 4:3，缩到 640 宽。 */
    Bitmap cover() {
        if (doc == null || cache == null || doc.zoom <= 0 || busy()) return null;
        if (dirty || cacheX != doc.cx || cacheY != doc.cy || cacheScale != scale() || !wet.settled() || !damage.isEmpty()) render();
        int w = cache.getWidth(), h = cache.getHeight();
        int cw = Math.max(4, Math.min(w, h * 4 / 3)), ch = Math.max(3, cw * 3 / 4);
        Bitmap piece = Bitmap.createBitmap(cache, (w - cw) / 2, Math.max(0, (h - ch) / 2), cw, Math.min(h, ch));
        // 逐次减半，细笔迹缩小后不至于断掉
        while (piece.getWidth() >= 1280)
            piece = Bitmap.createScaledBitmap(piece, piece.getWidth() / 2, piece.getHeight() / 2, true);
        Bitmap out = Bitmap.createScaledBitmap(piece, 640, 480, true);
        return out == cache ? cache.copy(Bitmap.Config.ARGB_8888, false) : out;
    }

    /** 世界坐标范围 -> 屏幕像素范围，四周多留 2 像素给抗锯齿。 */
    private RectF onScreen(RectF r) {
        float s = scale(), x = getWidth() / 2f - doc.cx * s, y = getHeight() / 2f - doc.cy * s;
        r.set(r.left * s + x - 2, r.top * s + y - 2, r.right * s + x + 2, r.bottom * s + y + 2);
        return r;
    }

    /** 正在写的这一笔：只重画这一帧变了的一小段。画法与落定后完全相同，抬笔时像素不变。 */
    private void liveInk(boolean done) {
        if (liveX != doc.cx || liveY != doc.cy || liveScale != scale()) {
            wet.dropLive();
            ink.endLive();
            liveX = doc.cx;
            liveY = doc.cy;
            liveScale = scale();
        }
        if (ink.buildLive(nib, done, inked, (Wet.MARGIN + 4) / scale())) wet.paint(onScreen(inked), getWidth(), getHeight(), q -> {
            camera(q);
            ink.paintLive(q, nib, color, doc.zoom);
        });
    }

    void imageReady() {dirty=true;postInvalidateOnAnimation();}
    @Override protected void onDraw(Canvas c) {
        c.drawColor(BG);
        if (doc == null || cache == null || doc.zoom <= 0) return;
        for (int i = 0; i < missing.size(); i++)
            if (a.image(missing.get(i), missingSize.get(i)) != null) {
                dirty = true;
                break;
            }
        float s = scale();
        // 平移/缩放途中被笔尖打断时，缓存可能还是粗略画法，必须补画清晰版本
        if (rough && mode != PAN && mode != PINCH) dirty = true;
        boolean stale = dirty || cacheX != doc.cx || cacheY != doc.cy || cacheScale != s;
        if (stale) {
            // 手刚按下的一瞬间也先挪动旧画面，等确定是在平移再重画
            long wait = Math.max(lastRender, handAt) + REDRAW_MS - SystemClock.uptimeMillis();
            if ((mode == PAN || mode == PINCH) && renderMs > 10 && !dirty && wait > 0) postInvalidateDelayed(wait);
            else render();
        } else if (!damage.isEmpty() && !patch()) render();
        float r = s / cacheScale;
        c.save();
        c.translate(getWidth() / 2f * (1 - r) + (cacheX - doc.cx) * s, getHeight() / 2f * (1 - r) + (cacheY - doc.cy) * s);
        c.scale(r, r);
        c.drawBitmap(cache, 0, 0, null);
        if (mode == DRAW) liveInk(false);
        else wet.dropLive();
        wet.draw(c);
        c.restore();
        c.save();
        camera(c);
        if(pinned!=null&&pinned.visible){
            paint.setColor(0xffde8b21);paint.setStrokeWidth(1.5f*den/s);paint.setStyle(Paint.Style.STROKE);
            c.drawRoundRect(pinned.x-3,pinned.y-pinned.h/2-3,pinned.x+pinned.w+3,pinned.y+pinned.h/2+3,6,6,paint);
        }
        if (!selected.isEmpty()) {
            selectionBox();
            c.save();
            if (mode == MOVE || mode == SCALE) {
                c.translate(moveX, moveY);
                c.scale(factor, factor, anchorX, anchorY);
                for (int i = 0; i < selected.size(); i++) {
                    Slot q = slots.get(selected.get(i));
                    if (q != null) item(c, q);
                }
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f * den / s);
            paint.setColor(0xff2878e8);
            c.drawRect(box, paint);
            paint.setStyle(Paint.Style.FILL);
            float k = 6 * den / s;
            c.drawCircle(box.left, box.top, k, paint);
            c.drawCircle(box.right, box.top, k, paint);
            c.drawCircle(box.left, box.bottom, k, paint);
            c.drawCircle(box.right, box.bottom, k, paint);
            c.restore();
        }
        if (mode == RECT) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x222878e8);
            c.drawRect(band, paint);
        }
        if (mode == ERASE) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(den / s);
            paint.setColor(0xff777777);
            c.drawCircle(worldX, worldY, eraserSize / 2 / doc.zoom, paint);
        }
        if (adjustNodes) {
            maps.drawAdjustHandles(c, view, doc.zoom, mode == ADJUST ? dragNode : null, adjustCascade);
        }
        c.restore();
        if (adjustNodes && mode == ADJUST && dragNode != null) {
            int dyInt = Math.round(dragDeltaY);
            String badge = (adjustCascade ? "联动 " : "单移 ") + (dyInt >= 0 ? "↓+" + dyInt : "↑" + dyInt);
            float bx = getWidth() / 2f + (dragNode.x + dragNode.w / 2f - doc.cx) * s;
            float by = getHeight() / 2f + (dragNode.y - dragNode.h / 2f - doc.cy) * s - 28f * den;
            by = Math.max(18f * den, Math.min(getHeight() - 28f * den, by));
            cardPaint.setStyle(Paint.Style.FILL);
            cardPaint.setColor(0xEE153675);
            textPaint.setTextSize(13f * den);
            textPaint.setColor(0xFFFFFFFF);
            float tw = textPaint.measureText(badge);
            float halfW = tw / 2f + 12f * den;
            bx = Math.max(halfW + 8f * den, Math.min(getWidth() - halfW - 8f * den, bx));
            c.drawRoundRect(bx - halfW, by - 14f * den, bx + halfW, by + 14f * den, 12f * den, 12f * den, cardPaint);
            c.drawText(badge, bx - tw / 2f, by - (textPaint.ascent() + textPaint.descent()) * 0.5f, textPaint);
        }
        if(!adjustNodes && tool==4 && !selected.isEmpty() && (mode==NONE||mode==MENU||mode==IGNORE))
            menu.draw(c,box,mode==MENU);
        if (dragHover) {
            cardPaint.setStyle(Paint.Style.STROKE);
            cardPaint.setStrokeWidth(4f * den);
            cardPaint.setColor(0xAA255FCA);
            c.drawRect(2f * den, 2f * den, getWidth() - 2f * den, getHeight() - 2f * den, cardPaint);
        }
        drawHover(c);
    }

    private void drawHover(Canvas c) {
        if (!hover.enabled) return;
        int kind = adjustNodes ? HoverCue.ADJUST : hover.eraserEnd ? HoverCue.ERASER : tool;
        hover.draw(c, kind, color, eraserSize * den, whole);
    }

    private void selectionBox() {
        box.setEmpty();
        for (int i = 0; i < selected.size(); i++) {
            Slot s = slots.get(selected.get(i));
            if (s != null) box.union(s.r);
        }
    }

    @Override public boolean onHoverEvent(MotionEvent e) {
        // 笔尖仍悬停在屏幕上方，说明马上要继续写，推迟避让
        int i = e.getActionIndex();
        boolean pen = stylus(e, i);
        if (spaceDirty && pen) hold(HOVER_MS);
        if (!pen || doc == null || !hover.enabled) return super.onHoverEvent(e);
        hover.event(e, i);
        return true;
    }

    /** 已有自绘落点提示时，隐藏系统的悬停光标，避免出现两个。 */
    @Override public PointerIcon onResolvePointerIcon(MotionEvent e, int i) {
        if (hover.enabled && stylus(e, i)) return PointerIcon.getSystemIcon(getContext(), PointerIcon.TYPE_NULL);
        return super.onResolvePointerIcon(e, i);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) hover.leave(false);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(settleTask);
        removeCallbacks(longPress);
        hover.leave(false);
        super.onDetachedFromWindow();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (spaceDirty) postDelayed(settleTask, OP_SETTLE_MS);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (doc == null || doc.zoom <= 0) return true;
        int action = e.getActionMasked(), i = e.getActionIndex();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN && stylus(e, i)) hover.land(stylus(e, i));
        if (action == MotionEvent.ACTION_DOWN) {
            cancel();
            homeX = doc.cx;
            homeY = doc.cy;
            homeZoom = doc.zoom;
            handAt = stylus(e, i) ? 0 : SystemClock.uptimeMillis();
            getParent().requestDisallowInterceptTouchEvent(true);
            if (!stylus(e, i) && e.getEventTime() - penUp < 250) mode = IGNORE;
            else begin(e, i);
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            int current = e.findPointerIndex(activeId);
            boolean pen = current >= 0 && stylus(e, current) && mode != IGNORE && mode != PINCH;
            if (stylus(e, i) && !pen) {
                cancel();
                begin(e, i);
            } else if (!stylus(e, i) && !pen && mode != IGNORE && mode != PINCH && current >= 0) {
                cancel();
                mode = PINCH;
                pinchA = activeId;
                pinchB = e.getPointerId(i);
                int p = e.findPointerIndex(pinchA);
                float mx = (e.getX(p) + e.getX(i)) / 2, my = (e.getY(p) + e.getY(i)) / 2;
                worldX = wx(mx);
                worldY = wy(my);
                startDist = Math.max(1, (float) Math.hypot(e.getX(p) - e.getX(i), e.getY(p) - e.getY(i)));
                startZoom = doc.zoom;
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            move(e);
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            if (stylus(e, i)) hover.lift();
            int id = e.getPointerId(i);
            if (mode == PINCH && (id == pinchA || id == pinchB)) {
                mode = IGNORE;
                viewChanged();
            } else if (mode != PINCH && id == activeId && mode != IGNORE) {
                if (stylus(e, i)) penUp = e.getEventTime();
                if ((e.getFlags() & 0x20) != 0) cancel();
                else {
                    if(mode==MENU || mode==RECT || mode==SCALE || mode==MOVE)move(e);
                    if(mode==DRAW)nib.end(wx(e.getX(i)), wy(e.getY(i)), byFinger ? .52f : e.getPressure(i), e.getEventTime());
                    finish(e.getEventTime());
                }
                mode = IGNORE;
            }
            if (action == MotionEvent.ACTION_UP) mode = NONE;
            if (spaceDirty) hold(OP_SETTLE_MS);
            invalidate();
        } else if (action == MotionEvent.ACTION_CANCEL) {
            cancel();
            mode = NONE;
            // 写字时手掌蹭到屏幕，系统随后会取消这次触摸：画面退回原位，也就不必整屏重画
            if (handAt != 0 && e.getEventTime() - e.getDownTime() < PALM_MS) {
                doc.cx = homeX;
                doc.cy = homeY;
                doc.zoom = homeZoom;
                a.updateZoom();
            }
        }
        return true;
    }

    private boolean stylus(MotionEvent e, int i) {
        int t = e.getToolType(i);
        return t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER;
    }

    private void begin(MotionEvent e, int i) {
        activeId = e.getPointerId(i);
        downX = lastX = e.getX(i);
        downY = lastY = e.getY(i);
        worldX = wx(downX);
        worldY = wy(downY);
        moved = false;
        byFinger = !stylus(e, i) && e.getToolType(i) != MotionEvent.TOOL_TYPE_MOUSE;
        boolean eraser = e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER;
        if (adjustNodes) {
            Node hit = maps.hit(worldX, worldY, Math.max(16f / doc.zoom, 12f));
            if (hit != null) {
                settleNow(hit);
                mode = ADJUST;
                dragNode = hit;
                dragRefNode = null;
                if (hit.parent != null) {
                    int idx = hit.parent.kids.indexOf(hit);
                    if (idx > 0) dragRefNode = hit.parent.kids.get(idx - 1);
                    else dragRefNode = hit.parent;
                }
                dragStartOffset = maps.offsetOf(hit);
                dragStartScreenY = downY;
                dragStartRy = hit.ry;
                dragStartRx = hit.rx;
                dragDeltaY = 0f;
                invalidate();
                return;
            }
            mode = PAN;
            invalidate();
            return;
        }
        int t = eraser ? 3 : tool;
        if (t==4 && !selected.isEmpty()) {
            selectionBox();
            if(menu.begin(box,downX,downY)){mode=MENU;return;}
            if(grab()){
                if(mode==MOVE && byFinger) postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                return;
            }
        } else if(t!=4 && !selected.isEmpty()) clearSelection();
        if (t == 5 || (byFinger && !finger && t!=4)) mode = PAN;
        else if (t == 3) {
            mode = ERASE;
            erasing = new ArrayList<>();
            erase(worldX, worldY, worldX, worldY);
        } else if (t == 4) {
            selected.clear();
            mode = RECT;
            band.set(worldX, worldY, worldX, worldY);
        } else {
            mode = DRAW;
            strokeGap = lastTime == 0 ? Long.MAX_VALUE : Math.max(0, e.getEventTime() - lastTime);
            nib.begin(t, width, sensitivity, doc.zoom, den);
            ink.endLive();
            wet.dropLive();
            requestUnbufferedDispatch(e);
            nib.add(worldX, worldY, byFinger ? .52f : e.getPressure(i), e.getEventTime());
        }
        if (mode == PAN || (byFinger && (mode == DRAW || mode == RECT))) postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
        invalidate();
    }

    private boolean grab() {
        float k = Math.min(16/doc.zoom, .28f*Math.max(box.width(),box.height()));
        factor = 1;
        moveX = moveY = anchorX = anchorY = 0;
        boolean l = Math.abs(worldX - box.left) < k, r = Math.abs(worldX - box.right) < k;
        boolean t = Math.abs(worldY - box.top) < k, b = Math.abs(worldY - box.bottom) < k;
        if ((l || r) && (t || b)) {
            mode = SCALE;
            anchorX = l ? box.right : box.left;
            anchorY = t ? box.bottom : box.top;
        } else if (box.contains(worldX, worldY)) mode = MOVE;
        else return false;
        lifted.addAll(selected);
        dirty = true;
        invalidate();
        return true;
    }

    private void move(MotionEvent e) {
        if (mode == PINCH) {
            int p = e.findPointerIndex(pinchA), q = e.findPointerIndex(pinchB);
            if (p < 0 || q < 0) return;
            float dist = (float) Math.hypot(e.getX(p) - e.getX(q), e.getY(p) - e.getY(q));
            doc.zoom = clamp(startZoom * dist / startDist);
            doc.cx = worldX - ((e.getX(p) + e.getX(q)) / 2 - getWidth() / 2f) / scale();
            doc.cy = worldY - ((e.getY(p) + e.getY(q)) / 2 - getHeight() / 2f) / scale();
            a.updateZoom();
            invalidate();
            return;
        }
        int i = e.findPointerIndex(activeId);
        if (i < 0 || mode == NONE || mode == IGNORE) return;
        float x = e.getX(i), y = e.getY(i);
        if (!moved && Math.hypot(x - downX, y - downY) > slop) {
            moved = true;
            removeCallbacks(longPress);
        }
        if (mode == ADJUST && dragNode != null) {
            float dy = (y - dragStartScreenY) / scale();
            if (dragNode.parent == null) {
                dragNode.ry = dragStartRy + dy;
                dragDeltaY = dragNode.ry - dragStartRy;
            } else if (adjustCascade) {
                float target = Math.max(0f, dragStartOffset + dy);
                dragDeltaY = target - dragStartOffset;
                dragNode.ry = Math.abs(dragDeltaY) < .01f ? dragStartRy : maps.ryFor(dragNode, target);
            } else {
                dragNode.rx = dragStartRx + dy;
                dragDeltaY = dragNode.rx - dragStartRx;
            }
            relayout(dragRefNode, false);
        } else if (mode == MENU) {
            lastX=x; lastY=y;
            menu.move(x,y,moved);
        } else if (mode == DRAW) {
            for (int h = 0; h < e.getHistorySize(); h++)
                nib.add(wx(e.getHistoricalX(i, h)), wy(e.getHistoricalY(i, h)),
                        byFinger ? .52f : e.getHistoricalPressure(i, h), e.getHistoricalEventTime(h));
            nib.add(wx(x), wy(y), byFinger ? .52f : e.getPressure(i), e.getEventTime());
        } else if (mode == ERASE) {
            float nx = wx(x), ny = wy(y);
            erase(worldX, worldY, nx, ny);
            worldX = nx;
            worldY = ny;
        } else if (mode == PAN && moved) {
            doc.cx -= (x - lastX) / scale();
            doc.cy -= (y - lastY) / scale();
            lastX = x;
            lastY = y;
        } else if (mode == RECT) {
            band.set(worldX, worldY, wx(x), wy(y));
            band.sort();
        } else if (mode == MOVE && moved) {
            moveX = wx(x) - worldX;
            moveY = wy(y) - worldY;
        } else if (mode == SCALE && moved) {
            double from = Math.hypot(worldX - anchorX, worldY - anchorY);
            factor = (float) Math.max(.05, Math.min(20, Math.hypot(wx(x) - anchorX, wy(y) - anchorY) / Math.max(.001, from)));
        }
        invalidate();
    }

    private void finish(long time) {
        removeCallbacks(longPress);
        int done = mode;
        mode = IGNORE;
        if (done == ADJUST && dragNode != null) {
            final Node n = dragNode;
            final float startRy = dragStartRy, startRx = dragStartRx;
            final float endRy = n.ry, endRx = n.rx;
            final Node ref = dragRefNode;
            dragNode = null;
            dragRefNode = null;
            if (Math.abs(endRy - startRy) > 0.2f || Math.abs(endRx - startRx) > 0.2f) {
                final float d = endRy - startRy;
                // 根节点的 ry 会被锚定修正，撤销只能用增量
                if (n.parent == null) push(() -> n.ry += d, () -> n.ry -= d, null, null);
                else push(() -> { n.ry = endRy; n.rx = endRx; }, () -> { n.ry = startRy; n.rx = startRx; }, null, ref);
                a.status();
                a.changed();
            }
        } else if (done == MENU) menu.finish(lastX,lastY,moved);
        else if (done == DRAW) {
            if (byFinger && !moved && maps.hit(worldX, worldY, 6 / doc.zoom) != null) tap();
            else addStroke(time);
        } else if (done == PAN) {
            if (moved) viewChanged();
            else if (!adjustNodes) tap();
        } else if (done == ERASE) {
            if (!erasing.isEmpty()) {
                push(null, null, erasing, null);
                Node owner = null;
                for (int i = erasing.size() - 1; i >= 0 && owner == null; i--) owner = ownerOf(erasing.get(i));
                inkChanged(owner, PEN_SETTLE_MS);
                a.status();
                a.changed();
            }
            erasing = null;
        } else if (done == RECT) {
            float k = 8 / doc.zoom;
            boolean tapped = !moved;
            if (tapped) band.set(worldX - k, worldY - k, worldX + k, worldY + k);
            query(band);
            selected.clear();
            for (Slot s : found)
                if (tapped || band.contains(s.r) || band.contains(s.r.centerX(), s.r.centerY())) selected.add(s.it);
            if (tapped && selected.size() > 1) {
                Item top = selected.get(selected.size() - 1);
                selected.clear();
                selected.add(top);
            }
            if (tapped && selected.isEmpty()) tap();
            a.status();
        } else if (done == MOVE || done == SCALE) {
            lifted.clear();
            dirty = true;
            if (moved) replaceSelected(it -> it.transform(anchorX, anchorY, factor, moveX, moveY));
        }
        invalidate();
    }

    private void cancel() {
        removeCallbacks(longPress);
        if (mode == ADJUST && dragNode != null) {
            dragNode.ry = dragStartRy;
            dragNode.rx = dragStartRx;
            relayout(dragRefNode, true);
            dragNode = null;
            dragRefNode = null;
        }
        if(mode==MENU)menu.reset();
        if (mode == ERASE && erasing != null) {
            for (int i = erasing.size() - 1; i >= 0; i--) apply(erasing.get(i), true);
            erasing = null;
        }
        if (!lifted.isEmpty()) {
            lifted.clear();
            dirty = true;
        }
        nib.clear();
        mode = IGNORE;
        invalidate();
    }

    private void tap() {
        Node n = maps.hit(worldX, worldY, 6 / doc.zoom);
        if (n == null) return;
        if (n.kids.isEmpty()) {
            a.nodeMenu(n);
            return;
        }
        boolean old = n.collapsed;
        edit(() -> n.collapsed = !old, () -> n.collapsed = old, n);
        viewChanged();
    }

    private void addStroke(long time) {
        if (nib.count == 0) return;
        liveInk(true);
        nib.shape(true);
        Item it = new Item();
        it.kind = nib.kind;
        it.color = color;
        it.width = nib.width;
        it.sensitivity = nib.sensitivity;
        it.pts = Arrays.copyOf(nib.pts, nib.size * 3);
        it.update();
        RectF r = it.world();
        Node owner = chooseOwner(r, it.pts[1]);
        if (owner != null) it.rebind(owner);
        lastTime = time;
        nib.clear();
        append(it, true);
    }

    private static boolean near(RectF p, RectF q, float x, float y) {
        return p.left - x < q.right && q.left < p.right + x && p.top - y < q.bottom && q.top < p.bottom + y;
    }

    /** r 为世界坐标包围盒，startY 为起笔 y。规则顺序见规范 4.2，不要调换。 */
    private Node chooseOwner(RectF r, float startY) {
        if (pinned != null && shown.contains(pinned)) {
            runLive = false;
            inkOwner = pinned;
            lastRect.set(r);
            return pinned;
        }
        float u = Math.max(.6f, Math.min(4f, 1f / doc.zoom));
        Node title = maps.titleAt(r);
        // 单笔划线/圈注标题：这一笔归标题，不打断当前段
        if (title != null && r.width() >= Math.max(40f, title.w * .35f)) return title;
        Node row = maps.rowAt(r.left, r.height() > 40f ? startY : r.centerY(), ROW_REACH);
        boolean tight = row != null && r.left - row.x - row.w <= ROW_TIGHT;
        Node target = title != null ? title : tight ? row : null;
        if (runLive && (inkOwner == null || shown.contains(inkOwner))
                && strokeGap <= RUN_MS && near(runArea, r, 64 * u, 48 * u)) {
            boolean word = near(lastRect, r, 48 * u, 12 * u);
            boolean leave = target != null && target != inkOwner && !word
                    && (strokeGap > SWITCH_MS || r.centerX() < runArea.left - 24 * u);
            if (!leave) {
                runArea.union(r);
                lastRect.set(r);
                return inkOwner;
            }
        }
        Node owner = target;
        if (owner == null) {
            Slot s = neighbor(r, 64 * u, 40 * u);
            if (s != null) owner = s.it.owner;
            else if (row != null) owner = row;
            else owner = maps.nearest(r.centerX(), r.centerY());
        }
        runLive = true;
        inkOwner = owner;
        runArea.set(r);
        lastRect.set(r);
        return owner;
    }

    private Slot neighbor(RectF r, float dx, float dy) {
        query(new RectF(r.left - dx, r.top - dy, r.right + dx, r.bottom + dy));
        Slot best = null;
        float distance = Float.MAX_VALUE;
        for (Slot s : found) {
            float x = Math.max(0, Math.max(s.r.left - r.right, r.left - s.r.right));
            float y = Math.max(0, Math.max(s.r.top - r.bottom, r.top - s.r.bottom));
            float d = x * x + y * y;
            if (d <= distance) { distance = d; best = s; }
        }
        return best;
    }

    private void append(Item it) { append(it, false); }

    /** live：就是刚写完、已经在湿墨层里的那一笔，不必再画。 */
    private void append(Item it, boolean live) {
        Change c = new Change();
        c.add.add(it);
        c.addAt.add(doc.items.size());
        boolean wetted = live && !dirty && cache != null && cacheX == doc.cx && cacheY == doc.cy && cacheScale == scale();
        apply(c, false, !wetted);
        if (wetted && slots.containsKey(it)) {
            wet.settle();
            ink.prepare(it);
        }
        inkChanged(it.owner, it.kind < 3 ? PEN_SETTLE_MS : OP_SETTLE_MS);
        ArrayList<Change> list = new ArrayList<>();
        list.add(c);
        push(null, null, list, null);
        invalidate();
        a.status();
        a.changed();
    }

    private void erase(float x1, float y1, float x2, float y2) {
        float r = eraserSize / 2 / doc.zoom;
        RectF q = new RectF(Math.min(x1, x2) - r, Math.min(y1, y2) - r, Math.max(x1, x2) + r, Math.max(y1, y2) + r);
        query(q);
        for (Slot s : new ArrayList<>(found)) {
            if (s.it.kind >= 3) continue;
            ArrayList<Item> rest = ink.cut(s.it, x1, y1, x2, y2, r, whole);
            int at = rest == null ? -1 : doc.items.lastIndexOf(s.it);
            if (at < 0) continue;
            Change c = new Change();
            c.del.add(s.it);
            c.delAt.add(at);
            for (int i = 0; i < rest.size(); i++) {
                c.add.add(rest.get(i));
                c.addAt.add(at + i);
            }
            apply(c, false);
            erasing.add(c);
        }
    }

    private void apply(Change c, boolean reverse) { apply(c, reverse, true); }

    /** redraw：画面上对应的地方需要补画。 */
    private void apply(Change c, boolean reverse, boolean redraw) {
        ArrayList<Item> out = reverse ? c.add : c.del, in = reverse ? c.del : c.add;
        ArrayList<Integer> outAt = reverse ? c.addAt : c.delAt, inAt = reverse ? c.delAt : c.addAt;
        for (int i = out.size() - 1; i >= 0; i--) {
            doc.items.remove((int) outAt.get(i));
            if (redraw) spoil(out.get(i));
            unindex(out.get(i));
        }
        for (int i = 0; i < in.size(); i++) {
            int at = inAt.get(i);
            doc.items.add(at, in.get(i));
            Slot prev = null;
            for (int j = at - 1; j >= 0 && prev == null; j--) prev = slots.get(doc.items.get(j));
            Slot next = at + 1 < doc.items.size() ? slots.get(doc.items.get(at + 1)) : null;
            double z = prev == null ? (next == null ? 0 : next.z - 1) : next == null || next.z <= prev.z ? prev.z + 1e-5 : (prev.z + next.z) / 2;
            index(in.get(i), z);
            if (redraw) spoil(in.get(i));
        }
        contentDirty = true;
    }

    /** 记下 it 占的地方，下一帧补画；相交的几块并成一块。已经要整屏重画时不用记。 */
    private void spoil(Item it) {
        Slot s = slots.get(it);
        if (dirty || s == null) return;
        RectF r = new RectF(s.r);
        // 重压时墨迹最宽可达 1.5 倍笔宽，比包围盒略大；文字卡片的边框也压在盒子边上
        float pad = it.width * .3f + 1;
        r.inset(-pad, -pad);
        for (int i = damage.size() - 1; i >= 0; i--) {
            if (!RectF.intersects(damage.get(i), r)) continue;
            r.union(damage.remove(i));
            i = damage.size();
        }
        damage.add(r);
    }

    private void push(Runnable f, Runnable b, ArrayList<Change> changes, Node ref) {
        Cmd c = new Cmd();
        c.f = f;
        c.b = b;
        c.changes = changes;
        c.ref = ref;
        undos.add(c);
        if (undos.size() > 300) undos.remove(0);
        redos.clear();
    }

    void edit(Runnable forward, Runnable backward) { edit(forward, backward, null); }

    /** ref 非空时，结构变化前后 ref 的世界坐标和屏幕位置不变。 */
    void edit(Runnable forward, Runnable backward, Node ref) {
        if (doc == null) return;
        settleNow(ref);
        forward.run();
        push(forward, backward, null, ref);
        structureChanged(ref);
    }

    private void structureChanged(Node ref) {
        if (ref == null || !shown.contains(ref)) { refresh(); return; }
        resetInkState();
        relayout(ref, true);
        a.status();
        a.changed();
    }

    void undo() { history(undos, redos, true); }
    void redo() { history(redos, undos, false); }
    boolean canUndo() { return !undos.isEmpty(); }
    boolean canRedo() { return !redos.isEmpty(); }

    private void history(ArrayList<Cmd> from, ArrayList<Cmd> to, boolean reverse) {
        if (doc == null || from.isEmpty()) return;
        if (mode != NONE) cancel();
        menu.reset();
        Cmd c = from.remove(from.size() - 1);
        to.add(c);
        selected.clear();
        runLive = false;
        if (c.changes == null) {
            settleNow(c.ref);
            (reverse ? c.b : c.f).run();
            structureChanged(c.ref);
            return;
        }
        for (int i = 0; i < c.changes.size(); i++)
            apply(c.changes.get(reverse ? c.changes.size() - 1 - i : i), reverse);
        Node owner = null;
        for (int i = 0; i < c.changes.size() && owner == null; i++) owner = ownerOf(c.changes.get(i));
        inkChanged(owner, OP_SETTLE_MS);
        invalidate();
        a.status();
        a.changed();
    }

    private interface Edit { void run(Item it); }

    private void replaceSelected(Edit op) {
        if (doc == null || selected.isEmpty()) return;
        Set<Item> set = Collections.newSetFromMap(new IdentityHashMap<Item, Boolean>());
        set.addAll(selected);
        Change c = new Change();
        for (int i = 0; i < doc.items.size(); i++) {
            Item old = doc.items.get(i);
            if (!set.contains(old)) continue;
            c.del.add(old);
            c.delAt.add(i);
            if (op != null) {
                Item n = old.copy();
                n.id = old.id;
                op.run(n);
                c.add.add(n);
                c.addAt.add(i);
            }
        }
        apply(c, false);
        inkChanged(ownerOf(c), OP_SETTLE_MS);
        selected.clear();
        selected.addAll(c.add);
        selected.retainAll(slots.keySet());
        ArrayList<Change> list = new ArrayList<>();
        list.add(c);
        push(null, null, list, null);
        invalidate();
        a.status();
        a.changed();
    }

    void message(String s){if(a.board==this)a.toast(s);}

    void copySelected(){
        if(selected.isEmpty())return;
        Change c=new Change();
        float step=24/doc.zoom;
        for(Item it:selected){
            Item copy=it.copy();
            copy.transform(0,0,1,step,step);
            c.addAt.add(doc.items.size()+c.add.size());
            c.add.add(copy);
        }
        apply(c,false);
        inkChanged(ownerOf(c), OP_SETTLE_MS);
        selected.clear();
        selected.addAll(c.add);
        ArrayList<Change> changes=new ArrayList<>();
        changes.add(c);
        push(null,null,changes,null);
        invalidate(); a.status(); a.changed();
    }

    void resetNodeOffset(Node n) {
        if (doc == null || n == null || n.parent == null) return;
        final float oldRy = n.ry, oldRx = n.rx;
        if (oldRy == 0f && oldRx == 0f) return;
        int at = n.parent.kids.indexOf(n);
        edit(() -> { n.ry = 0f; n.rx = 0f; }, () -> { n.ry = oldRy; n.rx = oldRx; },
                at > 0 ? n.parent.kids.get(at - 1) : n.parent);
    }

    void resetAllManualOffsets() {
        if (doc == null) return;
        ArrayList<Node> changed = new ArrayList<>();
        ArrayList<Float> oldRy = new ArrayList<>(), oldRx = new ArrayList<>();
        for (Node n : doc.all()) {
            if (n.parent != null && (n.ry != 0f || n.rx != 0f)) {
                changed.add(n);
                oldRy.add(n.ry);
                oldRx.add(n.rx);
            }
        }
        if (changed.isEmpty()) {
            message("当前没有手动调节过的节点");
            return;
        }
        edit(() -> {
            for (Node n : changed) { n.ry = 0f; n.rx = 0f; }
        }, () -> {
            for (int i = 0; i < changed.size(); i++) {
                changed.get(i).ry = oldRy.get(i);
                changed.get(i).rx = oldRx.get(i);
            }
        });
        message("已恢复全部节点默认间距");
    }

    boolean busy(){return mode!=NONE && mode!=IGNORE;}
    void removeSelected() { replaceSelected(null); }

    void bindSelected(Node n) { menu.reset(); replaceSelected(it -> it.rebind(n)); }

    void clearSelection() {
        menu.reset();
        selected.clear();
        if (!lifted.isEmpty()) {
            lifted.clear();
            dirty = true;
        }
        invalidate();
    }

    void editTextItem(Item target, String newText) {
        if (doc == null || target == null || newText == null) return;
        String clean = newText.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (clean.isEmpty()) return;
        replaceOne(target, it -> {
            float oldInner = Math.max(180f, it.w - it.width * 1.4f);
            it.text = clean;
            measureTextItem(it, Math.max(oldInner, 320f));
        });
    }

    void recolorItem(Item target, int newColor) {
        replaceOne(target, it -> { it.color = newColor; it.layoutCache = null; });
    }

    void deleteOne(Item target) {
        replaceOne(target, null);
    }

    void selectOne(Item target) {
        if (doc == null || target == null || !slots.containsKey(target)) return;
        tool = 4;
        menu.reset();
        selected.clear();
        selected.add(target);
        a.status();
        invalidate();
    }

    private void replaceOne(Item target, Edit op) {
        if (doc == null || target == null) return;
        int at = doc.items.indexOf(target);
        if (at < 0) return;
        Change c = new Change();
        c.del.add(target);
        c.delAt.add(at);
        Item replacement = null;
        if (op != null) {
            replacement = target.copy();
            replacement.id = target.id;
            op.run(replacement);
            c.add.add(replacement);
            c.addAt.add(at);
        }
        apply(c, false);
        inkChanged(ownerOf(c), OP_SETTLE_MS);
        int selAt = selected.indexOf(target);
        if (selAt >= 0) {
            if (replacement != null && slots.containsKey(replacement)) selected.set(selAt, replacement);
            else selected.remove(selAt);
        }
        if (selected.isEmpty()) menu.reset();
        ArrayList<Change> list = new ArrayList<>();
        list.add(c);
        push(null, null, list, null);
        invalidate();
        a.status();
        a.changed();
    }

    void insertImage(String file, int pixelW, int pixelH) {
        insertImageAt(file, pixelW, pixelH, doc == null ? 0 : doc.cx, doc == null ? 0 : doc.cy, null);
    }

    void insertImageAt(String file, int pixelW, int pixelH, float wx, float wy, Node forcedOwner) {
        if (doc == null || pixelW <= 0 || pixelH <= 0) return;
        Item it = new Item();
        it.kind = 3;
        it.image = file;
        float max = doc.zoom > 0 && getWidth() > 0 ? Math.min(getWidth(), getHeight()) / scale() * .52f : 320;
        float k = max / Math.max(pixelW, pixelH);
        it.w = pixelW * k;
        it.h = pixelH * k;
        it.x = wx - it.w / 2;
        it.y = wy - it.h / 2;
        it.update();
        Node n = forcedOwner != null && shown.contains(forcedOwner) ? forcedOwner
                : pinned != null && shown.contains(pinned) ? pinned
                : maps.hit(wx, wy, 0);
        if (n == null) n = maps.nearest(wx, wy);
        if (n != null) it.rebind(n);
        append(it);
        tool = 4;
        menu.reset();
        selected.clear();
        if (slots.containsKey(it)) selected.add(it);
        a.status();
        invalidate();
    }

    Item insertTextAt(String content, float wx, float wy, Node forcedOwner) {
        if (doc == null || content == null) return null;
        String clean = content.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (clean.isEmpty()) return null;
        Item it = new Item();
        it.kind = 4;
        it.text = clean;
        it.color = MainActivity.INK;
        float z = doc.zoom > 0 ? doc.zoom : 1f;
        it.width = z < 0.5f ? Math.min(36f, 16f / (z * 2f)) : z > 2f ? Math.max(8f, 32f / z) : 16f;
        float viewW = doc.zoom > 0 && getWidth() > 0 ? getWidth() / scale() : 640f;
        float maxInnerW = Math.max(180f, Math.min(420f, viewW * 0.52f));
        measureTextItem(it, maxInnerW);
        it.x = wx - it.w * 0.15f;
        it.y = wy - it.h * 0.5f;
        it.update();
        Node n = forcedOwner != null && shown.contains(forcedOwner) ? forcedOwner
                : pinned != null && shown.contains(pinned) ? pinned
                : maps.hit(wx, wy, 0);
        if (n == null) n = maps.nearest(wx, wy);
        if (n != null) it.rebind(n);
        append(it);
        tool = 4;
        menu.reset();
        selected.clear();
        if (slots.containsKey(it)) selected.add(it);
        a.status();
        invalidate();
        return it;
    }

    private static void bounds(RectF out, List<Node> nodes, List<Item> items) {
        out.setEmpty();
        for (Node n : nodes) out.union(n.x, n.y - n.h / 2, n.x + n.w, n.y + n.h / 2);
        for (Item it : items)
            if (it.owner == null || nodes.contains(it.owner)) out.union(it.world());
    }

    private void updateContent() {
        if (!contentDirty) return;
        content.setEmpty();
        for (Node n : maps.shown) content.union(n.x, n.y - n.h / 2, n.x + n.w, n.y + n.h / 2);
        for (Slot s : slots.values()) content.union(s.r);
        contentDirty = false;
    }

    private float fit() {
        updateContent();
        if (content.isEmpty() || getWidth() == 0) return 1;
        return Math.min(getWidth() / den / content.width(), getHeight() / den / content.height()) * .92f;
    }

    private float clamp(float z) {
        return Math.max(Math.min(.25f, fit()), Math.min(MAX_ZOOM, z));
    }

    private void viewChanged() {
        if (mode==IGNORE && found.size()>1200) dirty=true;
        invalidate();
        a.status();
        a.changed();
    }

    void overview() {
        if (doc == null || getWidth() == 0) return;
        doc.zoom = Math.min(1.5f, fit());
        doc.cx = content.isEmpty() ? 0 : content.centerX();
        doc.cy = content.isEmpty() ? 0 : content.centerY();
        viewChanged();
    }

    void zoomBy(float f) {
        if (doc == null || doc.zoom <= 0) return;
        doc.zoom = clamp(doc.zoom * f);
        viewChanged();
    }

    private void collapse(Map<Node, Boolean> wanted) {
        ArrayList<Node> changed = new ArrayList<>();
        for (Map.Entry<Node, Boolean> e : wanted.entrySet())
            if (e.getKey().collapsed != e.getValue()) changed.add(e.getKey());
        if (changed.isEmpty()) return;
        Runnable flip = () -> {
            for (Node n : changed) n.collapsed = !n.collapsed;
        };
        edit(flip, flip);
    }

    void focus(Node n) {
        if (doc == null || n == null) return;
        HashMap<Node, Boolean> wanted = new HashMap<>();
        for (Node p = n.parent; p != null; p = p.parent) wanted.put(p, false);
        collapse(wanted);
        doc.zoom = Math.max(.8f, Math.min(1.5f, doc.zoom));
        doc.cx = n.x + getWidth() / scale() * .25f;
        doc.cy = n.y;
        viewChanged();
    }

    void levels(int depth) {
        if (doc == null) return;
        HashMap<Node, Boolean> wanted = new HashMap<>();
        for (Node n : doc.all()) {
            int d = 0;
            for (Node p = n.parent; p != null; p = p.parent) d++;
            if (!n.kids.isEmpty()) wanted.put(n, d >= depth);
        }
        collapse(wanted);
        overview();
    }

    void showLesson(int p) {
        if (doc == null) return;
        HashMap<Node, Boolean> wanted = new HashMap<>();
        HashSet<Node> open = new HashSet<>();
        Node first = null;
        ArrayList<Node> all = doc.all();
        for (Node n : all) {
            if (p <= 0 || n.episode != p) continue;
            if (first == null) first = n;
            for (Node q = n; q != null; q = q.parent) open.add(q);
        }
        if (first == null) {
            Toast.makeText(a, "当前导图没有第 " + p + " 讲", Toast.LENGTH_SHORT).show();
            return;
        }
        for (Node n : all) {
            boolean inside = false;
            for (Node q = n; q != null; q = q.parent) inside |= q.episode == p;
            if (!n.kids.isEmpty()) wanted.put(n, !inside && !open.contains(n));
        }
        collapse(wanted);
        RectF area=new RectF();
        for(Node n : maps.shown){
            Node ancestor=n;
            while(ancestor!=null && ancestor!=first) ancestor=ancestor.parent;
            if(ancestor!=null)area.union(n.x,n.y-n.h/2,n.x+n.w+24,n.y+n.h/2);
        }
        if(area.isEmpty()||getWidth()==0){focus(first);return;}
        doc.zoom=Math.min(1.65f,.9f*Math.min(getWidth()/den/area.width(),getHeight()/den/area.height()));
        doc.cx=area.centerX();doc.cy=area.centerY();viewChanged();
    }

    void merge(Doc d) {
        if (doc == null || d == null) return;
        for (Node n : d.all()) n.id = UUID.randomUUID().toString();
        for (Item it : d.items) it.id = UUID.randomUUID().toString();
        settleNow();
        Maps other = new Maps();
        other.autoSpace = maps.autoSpace;
        other.layout(d);
        RectF add = new RectF();
        bounds(add, other.shown, d.items);
        updateContent();
        float dx = content.isEmpty() || add.isEmpty() ? 0 : content.right + 160 - add.left;
        float dy = content.isEmpty() || add.isEmpty() ? 0 : content.top - add.top;
        ArrayList<Node> roots = new ArrayList<>(d.roots);
        ArrayList<Item> items = new ArrayList<>(d.items);
        float[] want = new float[roots.size() * 2];
        for (int i = 0; i < roots.size(); i++) {
            want[i * 2] = roots.get(i).x + dx;
            want[i * 2 + 1] = roots.get(i).y + dy;
        }
        for (Item it : items)
            if (it.owner == null) it.transform(0, 0, 1, dx, dy);
        for (int i=0; i<roots.size();i++){
            roots.get(i).rx=want[2*i]; roots.get(i).ry=want[2*i+1];
        }
        selected.clear();
        int nodeAt = doc.roots.size(), itemAt = doc.items.size();
        edit(() -> {
            doc.roots.addAll(nodeAt, roots);
            doc.items.addAll(itemAt, items);
        }, () -> {
            doc.roots.subList(nodeAt, nodeAt + roots.size()).clear();
            doc.items.subList(itemAt, itemAt + items.size()).clear();
        });
        overview();
    }
}
