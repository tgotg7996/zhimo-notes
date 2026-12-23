package cn.zhimo.study;

import android.graphics.RectF;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;

/** 可见对象的均匀网格索引，按世界坐标查找。只在主线程使用。 */
final class SpatialIndex {
    private static final float CELL = 512;

    private final IdentityHashMap<Item, Slot> slots = new IdentityHashMap<>();
    private final HashMap<Long, ArrayList<Slot>> grid = new HashMap<>();
    /** 横跨很多格的大对象单独放，不逐格登记。 */
    private final ArrayList<Slot> big = new ArrayList<>();
    private int stamp;

    void clear() {
        slots.clear();
        grid.clear();
        big.clear();
    }

    Slot get(Item it) { return slots.get(it); }

    boolean has(Item it) { return slots.containsKey(it); }

    Collection<Slot> all() { return slots.values(); }

    int size() { return slots.size(); }

    void add(Item it, double z) {
        Slot s = new Slot(it, z);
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

    void remove(Item it) {
        Slot s = slots.remove(it);
        if (s == null) return;
        if (s.big) big.remove(s);
        else for (int x = cell(s.r.left); x <= cell(s.r.right); x++)
            for (int y = cell(s.r.top); y <= cell(s.r.bottom); y++) {
                ArrayList<Slot> list = grid.get(key(x, y));
                if (list != null) list.remove(s);
            }
    }

    /** 与 q 相交的对象，按层次从下到上。每次返回新列表，可以交给后台线程。 */
    ArrayList<Slot> query(RectF q) {
        ArrayList<Slot> out = new ArrayList<>();
        stamp++;
        long cells = (long) (cell(q.right) - cell(q.left) + 1) * (cell(q.bottom) - cell(q.top) + 1);
        if (cells > 256 || cells > slots.size()) {
            for (Slot s : slots.values()) if (RectF.intersects(s.r, q)) out.add(s);
        } else {
            for (int x = cell(q.left); x <= cell(q.right); x++)
                for (int y = cell(q.top); y <= cell(q.bottom); y++) {
                    ArrayList<Slot> list = grid.get(key(x, y));
                    if (list != null) for (Slot s : list) take(s, q, out);
                }
            for (Slot s : big) take(s, q, out);
        }
        Collections.sort(out, (m, n) -> Double.compare(m.z, n.z));
        return out;
    }

    private void take(Slot s, RectF q, ArrayList<Slot> out) {
        if (s.stamp != stamp && RectF.intersects(s.r, q)) {
            s.stamp = stamp;
            out.add(s);
        }
    }

    private static int cell(float v) { return (int) Math.floor(v / CELL); }

    private static long key(int x, int y) { return ((long) x << 32) ^ (y & 0xffffffffL); }
}
