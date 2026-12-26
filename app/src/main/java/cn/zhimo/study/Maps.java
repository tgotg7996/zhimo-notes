package cn.zhimo.study;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import java.util.ArrayList;
import java.util.IdentityHashMap;

class Maps {
    ArrayList<Node> shown = new ArrayList<Node>();
    boolean autoSpace = true;

    static final int ROOT = 0, CHAPTER = 1, TOPIC = 2, LESSON = 3, DETAIL = 4;
    static final float BUTTON_OFFSET = 13, BUTTON_RADIUS = 9;
    private static final float HGAP = 52, VGAP = 10;
    private static final float ROOT_GAP = 72, SNAP_DISTANCE = 120;
    // 自动避让：只有真实二维碰撞才让位，让位量按 STEP 取整，避免每加一笔就微调一次
    private static final float NODE_SLACK = 4f, INK_SLACK = 16f, AIR = 12f, STEP = 24f;
    private static final float ATTACH_X = 160f, ATTACH_UP = 40f, ATTACH_DOWN = 72f, MAX_REACH = 2400f;
    // 课件与本讲内容至少隔开 DECK_GAP，按 DECK_STEP 取整，笔记往右写时课件不会一笔一挪
    private static final float DECK_GAP = 120f, DECK_STEP = 160f, DECK_AIR = 14f;
    private static final float NONE = Float.NEGATIVE_INFINITY;
    static final int NAVY = 0xFF153E75, BLUE = 0xFF3B82F6, DARK = 0xFF374151;
    private static final int[] PALETTE = {0xFF3B82F6, 0xFF10B981, 0xFFF59E0B, 0xFF8B5CF6, 0xFFEC4899};

    private static class Info {
        Node node;
        Info parent;
        final ArrayList<Info> kids = new ArrayList<Info>(), decks = new ArrayList<Info>();
        final ArrayList<String> lines = new ArrayList<String>();
        String title, label, number;
        int style = -1, episode, accent, fill;
        float block, ownHalf, kidsTotal, kidsOffset, relTop, relY;
        float offset, over, push;      // 相对默认位置的实际偏移、碰撞深度、自动让位量
        Sky nodeTop, nodeBottom, inkTop, inkBottom;   // 以本子树块顶为 0；无笔迹时 ink* 为 null
        float size, lineHeight, prefix, textWidth, labelWidth;
    }

    private IdentityHashMap<Node, Info> cache = new IdentityHashMap<Node, Info>();
    private final IdentityHashMap<Node, ArrayList<RectF>> notes = new IdentityHashMap<Node, ArrayList<RectF>>();
    /** 每份课件里图片的下沿（相对课件节点）。只看图片，在课件上写批注时课件不会跟着挪。 */
    private final IdentityHashMap<Node, Float> deep = new IdentityHashMap<Node, Float>();

    /** 天际线：按 x 升序、互不重叠的线段，v 为该段的极值。sign=+1 取下沿最大值，-1 取上沿最小值。 */
    private static final class Sky {
        float[] l = new float[4], r = new float[4], v = new float[4];
        int n;

        private void push(float a, float b, float y) {
            if (b <= a) return;
            if (n > 0 && r[n - 1] == a && v[n - 1] == y) { r[n - 1] = b; return; }
            if (n == l.length) {
                l = java.util.Arrays.copyOf(l, n * 2);
                r = java.util.Arrays.copyOf(r, n * 2);
                v = java.util.Arrays.copyOf(v, n * 2);
            }
            l[n] = a; r[n] = b; v[n] = y; n++;
        }

        static Sky of(float a, float b, float y) {
            Sky s = new Sky();
            s.push(a, b, y);
            return s;
        }

        /** 合并两条天际线，q 先整体下移 dy；p、q 均可为 null。不修改入参。 */
        static Sky merge(Sky p, Sky q, float dy, int sign) {
            if (q == null || q.n == 0) return p;
            Sky o = new Sky();
            if (p == null || p.n == 0) {
                for (int j = 0; j < q.n; j++) o.push(q.l[j], q.r[j], q.v[j] + dy);
                return o;
            }
            int i = 0, j = 0;
            float x = Math.min(p.l[0], q.l[0]);
            while (i < p.n || j < q.n) {
                boolean inP = i < p.n && p.l[i] <= x, inQ = j < q.n && q.l[j] <= x;
                float next = Float.POSITIVE_INFINITY;
                if (i < p.n) next = Math.min(next, inP ? p.r[i] : p.l[i]);
                if (j < q.n) next = Math.min(next, inQ ? q.r[j] : q.l[j]);
                if (inP && inQ) o.push(x, next, sign > 0 ? Math.max(p.v[i], q.v[j] + dy) : Math.min(p.v[i], q.v[j] + dy));
                else if (inP) o.push(x, next, p.v[i]);
                else if (inQ) o.push(x, next, q.v[j] + dy);
                x = next;
                while (i < p.n && p.r[i] <= x) i++;
                while (j < q.n && q.r[j] <= x) j++;
            }
            return o;
        }

        /** 上方的下沿 bottom 与下方的上沿 top 在共同 x 区间内的最大重叠；无共同区间返回 NONE。 */
        static float reach(Sky bottom, Sky top) {
            float best = NONE;
            if (bottom == null || top == null) return best;
            for (int i = 0, j = 0; i < bottom.n && j < top.n; ) {
                if (Math.min(bottom.r[i], top.r[j]) > Math.max(bottom.l[i], top.l[j]))
                    best = Math.max(best, bottom.v[i] - top.v[j]);
                if (bottom.r[i] <= top.r[j]) i++; else j++;
            }
            return best;
        }

        float max() {
            float best = NONE;
            for (int i = 0; i < n; i++) best = Math.max(best, v[i]);
            return best;
        }
    }
    private final ArrayList<Info> infos = new ArrayList<Info>();
    private Plate plate;
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG | Paint.LINEAR_TEXT_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Typeface normal = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL);
    private final Typeface bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);

    Maps() {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
    }

    void layout(Doc d) { layout(d, null, 0f); }

    /**
     * 纯函数式排布：结果只取决于节点树、手动偏移和关联笔迹。
     * anchor 非空时，保证它的世界 y 等于 anchorY（把差值记入所在根节点的 ry）。
     * 返回无法用根节点吸收的残差（仅自动排布的后续根节点会出现），由调用方补到 doc.cy。
     */
    float layout(Doc d, Node anchor, float anchorY) {
        shown.clear();
        infos.clear();
        notes.clear();
        deep.clear();
        plate = null;
        collectNotes(d.items);
        IdentityHashMap<Node, Info> old = cache;
        cache = new IdentityHashMap<Node, Info>();
        for (Node root : d.roots) hide(root);
        Node anchorRoot = anchor;
        while (anchorRoot != null && anchorRoot.parent != null) anchorRoot = anchorRoot.parent;
        float bottom = 0, residual = 0;
        for (int i = 0; i < d.roots.size(); i++) {
            Node root = d.roots.get(i);
            int start = shown.size();
            Info info = measure(root, null, 0, i, 0f, old);
            place(info, 0);
            boolean auto = i > 0 && root.rx == 0 && root.ry == 0;
            boolean anchored = root == anchorRoot && anchor.visible;
            // 未指定位置的后续根节点排在已有内容下方，避免重叠
            float dy = auto ? bottom + ROOT_GAP : root.ry - root.y;
            if (anchored) {
                float want = anchorY - anchor.y;
                if (Math.abs(want - dy) > 0.01f) {
                    if (auto) residual = dy - want;
                    else { root.ry = root.y + want; dy = want; }
                }
            }
            for (int j = start; j < shown.size(); j++) {
                Node n = shown.get(j);
                n.x += root.rx;
                n.y += dy;
            }
            float extra = info.inkBottom == null ? 0f : info.inkBottom.max() - info.block;
            if (extra > 0) extra = (float) Math.ceil(extra / STEP) * STEP;
            bottom = Math.max(bottom, dy + info.block + Math.max(0f, extra));
        }
        return residual;
    }

    private void collectNotes(ArrayList<Item> items) {
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            if (it.owner == null || it.bounds == null || it.bounds.isEmpty()) continue;
            if (it.owner.slides()) {
                if (it.owner.collapsed) continue;
                Float low = deep.get(it.owner);
                if (it.kind == 3 && (low == null || low < it.bounds.bottom)) deep.put(it.owner, it.bounds.bottom);
            }
            ArrayList<RectF> list = notes.get(it.owner);
            if (list == null) notes.put(it.owner, list = new ArrayList<RectF>());
            list.add(it.bounds);
        }
    }

    /** 只有与节点连成一片的笔迹才占位；被改绑到远处的孤立内容跟随节点但不撑开布局。 */
    private void measureInk(Info info) {
        info.inkTop = info.inkBottom = null;
        if (!autoSpace) return;
        ArrayList<RectF> rest = notes.get(info.node);
        if (rest == null) return;
        Node n = info.node;
        rest = new ArrayList<RectF>(rest);
        java.util.Collections.sort(rest, (p, q) -> Float.compare(p.top, q.top));
        float l = 0, t = -n.h / 2, r = n.w, b = n.h / 2;
        ArrayList<RectF> used = new ArrayList<RectF>();
        boolean grew = true;
        while (grew && !rest.isEmpty()) {
            grew = false;
            int keep = 0;
            for (int i = 0; i < rest.size(); i++) {
                RectF q = rest.get(i);
                if (q.left <= r + ATTACH_X && q.right >= l - ATTACH_X && q.top <= b + ATTACH_DOWN && q.bottom >= t - ATTACH_UP) {
                    l = Math.min(l, q.left); r = Math.max(r, q.right);
                    t = Math.min(t, q.top); b = Math.max(b, q.bottom);
                    used.add(q);
                    grew = true;
                } else rest.set(keep++, q);
            }
            while (rest.size() > keep) rest.remove(rest.size() - 1);
        }
        info.inkTop = envelope(used, 0, used.size(), n.x, -1);
        info.inkBottom = envelope(used, 0, used.size(), n.x, 1);
    }

    private static Sky envelope(ArrayList<RectF> list, int from, int to, float dx, int sign) {
        if (from >= to) return null;
        if (to - from == 1) {
            RectF q = list.get(from);
            float v = sign > 0 ? Math.min(MAX_REACH, q.bottom) : Math.max(-MAX_REACH, q.top);
            return Sky.of(q.left + dx, q.right + dx, v);
        }
        int mid = (from + to) >>> 1;
        return Sky.merge(envelope(list, from, mid, dx, sign), envelope(list, mid, to, dx, sign), 0f, sign);
    }

    /** 这一讲的节点和笔记最右到哪里（世界坐标），不含课件。 */
    private float edge(Info info) {
        Node n = info.node;
        float right = n.x + n.w + (n.kids.isEmpty() ? 0f : BUTTON_OFFSET + BUTTON_RADIUS);
        ArrayList<RectF> list = notes.get(n);
        if (list != null) for (RectF r : list) right = Math.max(right, n.x + r.right);
        for (Info kid : info.kids) right = Math.max(right, edge(kid));
        return right;
    }

    /** 课件排在本讲全部内容的右边，上下以本讲标题为中心；占的地方算作笔迹，会让相邻各讲让位。 */
    private void placeDecks(Info info, int depth, IdentityHashMap<Node, Info> old) {
        info.decks.clear();
        Node n = info.node;
        if (n.collapsed) return;
        float right = NONE;
        for (int i = 0; i < n.kids.size(); i++) {
            Node k = n.kids.get(i);
            if (!k.slides()) continue;
            if (right == NONE) right = edge(info);
            float x = n.x + (float) Math.ceil((right + DECK_GAP - n.x) / DECK_STEP) * DECK_STEP;
            Info deck = measure(k, info, depth + 1, i, x, old);
            info.decks.add(deck);
            Float low = deep.get(k);
            deck.push = 0f;
            deck.offset = k.ry;
            deck.relTop = info.relY - (low == null ? 0f : (low - k.h / 2) / 2) - deck.relY + k.ry;
            right = edge(deck);
            if (!autoSpace) continue;
            info.nodeTop = Sky.merge(info.nodeTop, deck.nodeTop, deck.relTop, -1);
            info.nodeBottom = Sky.merge(info.nodeBottom, deck.nodeBottom, deck.relTop, 1);
            info.inkTop = Sky.merge(info.inkTop, deck.inkTop, deck.relTop - DECK_AIR, -1);
            info.inkBottom = Sky.merge(info.inkBottom, deck.inkBottom, deck.relTop + DECK_AIR, 1);
        }
    }

    /** 节点当前相对默认位置的偏移（手动或自动）。拖动调距以它为起点。 */
    float offsetOf(Node n) {
        Info info = cache.get(n);
        return info == null ? 0f : info.offset;
    }

    /** 把期望的实际偏移换算成应存入 Node.ry 的值，保证拖动 1:1 跟手、没有死区。 */
    float ryFor(Node n, float target) {
        Info info = cache.get(n);
        float t = Math.max(0f, target);
        if (info == null || info.push <= 0f || t >= info.push) return t;
        return t - info.push;
    }

    /** 中心落在标题框内的节点；忽略折叠按钮。 */
    Node titleAt(RectF r) {
        float x = r.centerX(), y = r.centerY();
        for (int i = 0; i < shown.size(); i++) {
            Node n = shown.get(i);
            if (x >= n.x && x <= n.x + n.w && Math.abs(y - n.y) <= n.h / 2 && r.height() <= n.h * 2f) return n;
        }
        return null;
    }

    /** 行尾批注：y 落在节点所在行、且位于标题右侧 reach 以内的最近节点。 */
    Node rowAt(float left, float y, float reach) {
        Node best = null;
        float gap = reach;
        for (int i = 0; i < shown.size(); i++) {
            Node n = shown.get(i);
            float g = left - n.x - n.w;
            if (g < -12f || g > gap || Math.abs(y - n.y) > n.h / 2 + VGAP / 2) continue;
            gap = g;
            best = n;
        }
        return best;
    }

    private void hide(Node n) {
        n.visible = false;
        for (Node kid : n.kids) hide(kid);
    }

    private Info measure(Node n, Info parent, int depth, int index, float x, IdentityHashMap<Node, Info> old) {
        n.depth = depth;
        n.visible = true;
        int style = depth == 0 ? ROOT : n.episode > 0 ? LESSON : depth == 1 ? CHAPTER
                : depth == 2 ? TOPIC : DETAIL;
        Info info = old.get(n);
        if (info == null) info = new Info();
        String title = n.title == null || n.title.trim().length() == 0 ? "（未命名）" : n.title;
        String number = style == CHAPTER ? String.valueOf(index + 1) : null;
        if (info.style != style || info.episode != n.episode || !title.equals(info.title)) {
            info.style = style;
            info.episode = n.episode;
            info.title = title;
            prepare(info);
        }
        info.number = number;
        info.node = n;
        info.parent = parent;
        info.accent = n.color != 0 ? n.color : style == CHAPTER ? PALETTE[index % PALETTE.length] : BLUE;
        info.fill = (info.accent & 0x00FFFFFF) | 0x22000000;
        float pad = style == ROOT ? 48 : style == CHAPTER ? 30 : 16;
        n.w = info.prefix + info.textWidth + pad;
        n.h = info.lines.size() * info.lineHeight + (style == ROOT ? 24 : style == CHAPTER ? 16 : 10);
        cache.put(n, info);
        shown.add(n);
        infos.add(info);
        info.kids.clear();
        n.x = x;
        measureInk(info);
        float vgap = depth < 2 ? VGAP * 2 : VGAP;
        float own = n.h + vgap;
        info.ownHalf = own / 2f;
        boolean noted = autoSpace && !notes.isEmpty();
        Sky nodeTop = null, nodeBottom = null, inkTop = null, inkBottom = null;
        float cursor = 0f;
        if (!n.collapsed) {
            for (int i = 0; i < n.kids.size(); i++) {
                if (n.kids.get(i).slides()) continue;
                Info kid = measure(n.kids.get(i), info, depth + 1, i, x + n.w + HGAP, old);
                info.kids.add(kid);
                float over = 0f;
                if (noted && info.kids.size() > 1 && (inkBottom != null || kid.inkTop != null)) {
                    float need = Math.max(Sky.reach(inkBottom, kid.nodeTop) - NODE_SLACK,
                            Math.max(Sky.reach(nodeBottom, kid.inkTop) - NODE_SLACK,
                                    Sky.reach(inkBottom, kid.inkTop) - INK_SLACK));
                    over = Math.max(0f, need - cursor);
                }
                kid.over = over;
                kid.push = over > 0f ? (float) Math.ceil((over + AIR) / STEP) * STEP : 0f;
                float ry = kid.node.ry;
                // 手动留出的空位先被笔迹使用；负值表示用户主动压缩自动留白
                kid.offset = ry < 0f ? Math.max(0f, kid.push + ry) : ry >= over ? ry : kid.push;
                kid.relTop = cursor + kid.offset;
                cursor = kid.relTop + kid.block;
                if (noted) {
                    nodeTop = Sky.merge(nodeTop, kid.nodeTop, kid.relTop, -1);
                    nodeBottom = Sky.merge(nodeBottom, kid.nodeBottom, kid.relTop, 1);
                    inkTop = Sky.merge(inkTop, kid.inkTop, kid.relTop, -1);
                    inkBottom = Sky.merge(inkBottom, kid.inkBottom, kid.relTop, 1);
                }
            }
        }
        info.kidsTotal = cursor;
        info.block = Math.max(own, cursor);
        info.kidsOffset = info.kids.isEmpty() ? 0f : (info.block - cursor) / 2f;
        info.relY = info.ownHalf;
        if (!info.kids.isEmpty()) {
            Info first = info.kids.get(0), last = info.kids.get(info.kids.size() - 1);
            float center = info.kidsOffset + (first.relTop + first.relY + anchorShift(first)
                    + last.relTop + last.relY + anchorShift(last)) / 2f - anchorShift(info);
            info.relY = Math.max(info.ownHalf, Math.min(center, Math.max(info.ownHalf, info.block - info.ownHalf)));
        }
        if (noted) {
            float right = x + n.w + (n.kids.isEmpty() ? 0f : BUTTON_OFFSET + BUTTON_RADIUS);
            info.nodeTop = Sky.merge(Sky.of(x, right, info.relY - n.h / 2), nodeTop, info.kidsOffset, -1);
            info.nodeBottom = Sky.merge(Sky.of(x, right, info.relY + n.h / 2), nodeBottom, info.kidsOffset, 1);
            info.inkTop = Sky.merge(Sky.merge(null, info.inkTop, info.relY, -1), inkTop, info.kidsOffset, -1);
            info.inkBottom = Sky.merge(Sky.merge(null, info.inkBottom, info.relY, 1), inkBottom, info.kidsOffset, 1);
        } else info.nodeTop = info.nodeBottom = null;
        placeDecks(info, depth, old);
        return info;
    }

    private static float anchorShift(Info info) {
        return info.style > CHAPTER ? info.node.h / 2 : 0f;
    }

    private void prepare(Info info) {
        int style = info.style;
        info.size = style == ROOT ? 22 : style == CHAPTER ? 18 : style == TOPIC ? 17 : 16;
        info.lineHeight = info.size * 1.4f;
        text.setTextSize(info.size);
        text.setTypeface(style <= TOPIC ? bold : normal);
        String s = info.title;
        info.label = null;
        info.labelWidth = 0;
        info.prefix = style == CHAPTER ? 30 : 0;
        if (info.episode != 0 && style != ROOT) {
            info.label = info.episode < 0 ? "课件" : (info.episode < 10 ? "P0" : "P") + info.episode;
            int i = 1;
            if (info.episode > 0 && (s.startsWith("P") || s.startsWith("p"))) {
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
                if (i > 1) {
                    while (i < s.length() && " .、_-:：".indexOf(s.charAt(i)) >= 0) i++;
                    if (i < s.length()) s = s.substring(i);
                }
            }
            text.setTextSize(13);
            text.setTypeface(bold);
            info.labelWidth = text.measureText(info.label) + 12;
            info.prefix = info.labelWidth + 8;
            text.setTextSize(info.size);
            text.setTypeface(style <= TOPIC ? bold : normal);
        }
        info.lines.clear();
        info.textWidth = 0;
        float limit = style == CHAPTER ? 260 : 390;
        for (String part : s.split("\n")) {
            int start = 0;
            while (start < part.length()) {
                int count = Math.max(1, text.breakText(part, start, part.length(), true, limit, null));
                int end = start + count;
                if(end<part.length() && part.length()-end<=3 && count>8) end=start+(part.length()-start+1)/2;
                if (end < part.length() && Character.isHighSurrogate(part.charAt(end - 1))) {
                    end = end - 1 > start ? end - 1 : end + 1;
                }
                String row = part.substring(start, end);
                info.lines.add(row);
                info.textWidth = Math.max(info.textWidth, text.measureText(row));
                start = end;
            }
        }
        if (info.lines.isEmpty()) info.lines.add("");
    }

    /** x 在 measure 中已确定；这里只累加 y。rx 是纯视觉单移，不影响父节点与兄弟。 */
    private void place(Info info, float top) {
        info.node.y = top + info.relY;
        for (int i = 0; i < info.kids.size(); i++) {
            Info kid = info.kids.get(i);
            place(kid, top + info.kidsOffset + kid.relTop + kid.node.rx);
        }
        for (Info deck : info.decks) place(deck, top + deck.relTop + deck.node.rx);
    }

    void drawAdjustHandles(Canvas c, RectF viewport, float zoom, Node active, boolean cascade) {
        float inv = 1f / Math.max(zoom, 0.05f);
        for (int i = 0; i < infos.size(); i++) {
            Info info = infos.get(i);
            Node n = info.node;
            if (viewport != null && (n.x - 24 > viewport.right || n.x + n.w + 24 < viewport.left
                    || n.y - n.h / 2 - 12 > viewport.bottom || n.y + n.h / 2 + 12 < viewport.top)) continue;
            boolean isActive = n == active;
            boolean hasManual = n.parent != null && (Math.abs(n.ry) > 0.5f || Math.abs(n.rx) > 0.5f);
            if (isActive) {
                fill.setColor(0x221F4FD8);
                rect.set(n.x - 6, n.y - n.h / 2 - 4, n.x + n.w + 6, n.y + n.h / 2 + 4);
                c.drawRoundRect(rect, 8, 8, fill);
                line.setColor(0xFF1F4FD8);
                line.setStrokeWidth(Math.max(1.8f, 1.8f * inv));
                c.drawRoundRect(rect, 8, 8, line);
            } else if (hasManual && zoom >= 0.25f) {
                fill.setColor(0x1610B981);
                rect.set(n.x - 3, n.y - n.h / 2 - 2, n.x + n.w + 3, n.y + n.h / 2 + 2);
                c.drawRoundRect(rect, 6, 6, fill);
            }
            if (zoom >= 0.3f || isActive) {
                float gx = n.x - 11;
                float gy = n.y;
                float r = Math.min(7.5f, Math.max(5.5f, 5.5f * inv));
                fill.setColor(isActive ? 0xFF1F4FD8 : hasManual ? 0xFF0E9F6E : 0xFFE6EEFA);
                c.drawCircle(gx, gy, r, fill);
                line.setColor(isActive || hasManual ? 0xFFFFFFFF : 0xFF3B6EA8);
                line.setStrokeWidth(Math.max(1.2f, 1.2f * inv));
                float a = r * 0.48f;
                c.drawLine(gx, gy - a, gx, gy + a, line);
                c.drawLine(gx - a * 0.55f, gy - a * 0.4f, gx, gy - a, line);
                c.drawLine(gx + a * 0.55f, gy - a * 0.4f, gx, gy - a, line);
                c.drawLine(gx - a * 0.55f, gy + a * 0.4f, gx, gy + a, line);
                c.drawLine(gx + a * 0.55f, gy + a * 0.4f, gx, gy + a, line);
            }
        }
        if (active != null && cascade && active.parent != null) {
            ArrayList<Node> sibs = active.parent.kids;
            int idx = sibs.indexOf(active);
            if (idx >= 0) {
                line.setColor(0x661F4FD8);
                line.setStrokeWidth(Math.max(1.4f, 1.4f * inv));
                for (int j = idx + 1; j < sibs.size(); j++) {
                    Node s = sibs.get(j);
                    if (!s.visible) continue;
                    rect.set(s.x - 3, s.y - s.h / 2 - 2, s.x + s.w + 3, s.y + s.h / 2 + 2);
                    c.drawRoundRect(rect, 6, 6, line);
                }
            }
        }
    }

    private float anchor(Info info, Node n) {
        return info.style > CHAPTER ? n.y + n.h / 2 : n.y;
    }

    /** 当前排布的不可变快照，供任意线程绘制。排布一变就换一份新的。 */
    Plate plate() {
        if (plate != null) return plate;
        IdentityHashMap<Info, Integer> at = new IdentityHashMap<Info, Integer>();
        Plate.Cell[] cells = new Plate.Cell[infos.size()];
        for (int i = 0; i < cells.length; i++) {
            Info info = infos.get(i);
            Node n = info.node;
            Plate.Cell c = cells[i] = new Plate.Cell();
            at.put(info, i);
            // 课件离得远，连线会横穿笔记，不画
            c.parent = info.parent == null || n.slides() ? null : cells[at.get(info.parent)];
            c.x = n.x; c.y = n.y; c.w = n.w; c.h = n.h;
            c.anchor = anchor(info, n);
            c.style = info.style; c.accent = info.accent; c.fill = info.fill;
            c.size = info.size; c.lineHeight = info.lineHeight; c.prefix = info.prefix; c.labelWidth = info.labelWidth;
            c.label = info.label; c.number = info.number;
            c.lines = info.lines.toArray(new String[0]);
            c.kids = !n.kids.isEmpty() || n.slides();
            c.collapsed = n.collapsed;
        }
        return plate = new Plate(cells);
    }

    Node hit(float x, float y, float tolerance) {
        // 按钮优先，避免较大的容差让相邻节点抢占点击
        float reach = BUTTON_RADIUS + tolerance;
        Node best = null;
        float distance = reach * reach;
        for (int i = 0; i < infos.size(); i++) {
            Info info = infos.get(i);
            Node n = info.node;
            if (n.kids.isEmpty() && !n.slides()) continue;
            float dx = x - (n.x + n.w + BUTTON_OFFSET), dy = y - anchor(info, n);
            float d = dx * dx + dy * dy;
            if (x > n.x + n.w && d <= distance) {
                distance = d;
                best = n;
            }
        }
        return best != null ? best : closest(x, y, tolerance);
    }

    Node nearest(float x, float y) {
        return closest(x, y, SNAP_DISTANCE);
    }

    private Node closest(float x, float y, float limit) {
        Node best = null;
        float distance = limit * limit;
        for (int i = 0; i < shown.size(); i++) {
            Node n = shown.get(i);
            float dx = Math.max(0, Math.max(n.x - x, x - n.x - n.w));
            float dy = Math.max(0, Math.abs(y - n.y) - n.h / 2);
            float d = dx * dx + dy * dy;
            if (d <= distance) {
                distance = d;
                best = n;
            }
        }
        return best;
    }
}
