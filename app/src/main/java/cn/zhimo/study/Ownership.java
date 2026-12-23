package cn.zhimo.study;

import android.graphics.RectF;
import java.util.Set;

/**
 * 新笔迹归属哪个节点。一段连续书写（run）只有一个归属：停顿不长、位置相邻的笔画跟着前面的走，
 * 不会写着写着跳到别的节点上。
 */
final class Ownership {
    private static final int RUN_MS = 2500, SWITCH_MS = 1000;
    private static final float ROW_TIGHT = 48f, ROW_REACH = 240f;

    private final Maps maps;
    private final Set<Node> shown;
    private final SpatialIndex slots;
    private Node owner;
    private boolean live;
    private final RectF last = new RectF(), area = new RectF();

    Ownership(Maps maps, Set<Node> shown, SpatialIndex slots) {
        this.maps = maps;
        this.shown = shown;
        this.slots = slots;
    }

    /** 当前这段的归属；这段已经结束时仍是最后一次的归属。 */
    Node owner() { return owner; }

    /** 最近一笔的范围。 */
    RectF last() { return last; }

    /** 结束当前这段，下一笔重新判断。 */
    void stop() { live = false; }

    void reset() {
        live = false;
        owner = null;
    }

    /** 归属节点被排布挪动了 dy，这段的范围跟着走。 */
    void shift(float dy) {
        last.offset(0, dy);
        area.offset(0, dy);
    }

    private static boolean near(RectF p, RectF q, float x, float y) {
        return p.left - x < q.right && q.left < p.right + x && p.top - y < q.bottom && q.top < p.bottom + y;
    }

    /** r：这一笔的世界坐标包围盒；startY：起笔 y；gap：距上一笔的毫秒数；pinned：锁定的节点。判断有先后，不要调换。 */
    Node choose(RectF r, float startY, long gap, float zoom, Node pinned) {
        if (pinned != null && shown.contains(pinned)) {
            live = false;
            owner = pinned;
            last.set(r);
            return pinned;
        }
        float u = Math.max(.6f, Math.min(4f, 1f / zoom));
        Node title = maps.titleAt(r);
        // 单笔划线/圈注标题：这一笔归标题，不打断当前段
        if (title != null && r.width() >= Math.max(40f, title.w * .35f)) return title;
        Node row = maps.rowAt(r.left, r.height() > 40f ? startY : r.centerY(), ROW_REACH);
        boolean tight = row != null && r.left - row.x - row.w <= ROW_TIGHT;
        Node target = title != null ? title : tight ? row : null;
        if (live && (owner == null || shown.contains(owner)) && gap <= RUN_MS && near(area, r, 64 * u, 48 * u)) {
            boolean word = near(last, r, 48 * u, 12 * u);
            boolean leave = target != null && target != owner && !word && (gap > SWITCH_MS || r.centerX() < area.left - 24 * u);
            if (!leave) {
                area.union(r);
                last.set(r);
                return owner;
            }
        }
        Node next = target;
        if (next == null) {
            Slot s = neighbor(r, 64 * u, 40 * u);
            if (s != null) next = s.it.owner;
            else if (row != null) next = row;
            else next = maps.nearest(r.centerX(), r.centerY());
        }
        live = true;
        owner = next;
        area.set(r);
        last.set(r);
        return next;
    }

    /** 离 r 最近的已有对象，横竖分别不超过 dx、dy。 */
    private Slot neighbor(RectF r, float dx, float dy) {
        Slot best = null;
        float distance = Float.MAX_VALUE;
        for (Slot s : slots.query(new RectF(r.left - dx, r.top - dy, r.right + dx, r.bottom + dy))) {
            float x = Math.max(0, Math.max(s.r.left - r.right, r.left - s.r.right));
            float y = Math.max(0, Math.max(s.r.top - r.bottom, r.top - s.r.bottom));
            float d = x * x + y * y;
            if (d <= distance) { distance = d; best = s; }
        }
        return best;
    }
}
