package cn.zhimo.study;

import android.graphics.Path;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.UUID;

class Node {
    /** episode 取这个值的节点是「课件」：不进树形排列，带着名下的图片排在所属那一讲的最右边。旧版本会当成普通节点显示。 */
    static final int SLIDES = -1;

    String id;
    String title;
    int episode;
    boolean collapsed;
    boolean visible = true;
    Node parent;
    ArrayList<Node> kids = new ArrayList<>();
    float x, y, w, h, rx, ry;
    int depth, color;

    Node(String title) {
        this(title, UUID.randomUUID().toString());
    }
    Node(String title,String id){this.id=id;
        this.title = title;
    }

    boolean slides() { return episode == SLIDES; }

    void add(Node n) {
        n.parent = this;
        kids.add(n);
    }
}

class Item {
    String id;
    Node owner;
    int kind, color;
    float width, sensitivity;
    float[] pts = new float[0];
    String image;
    String text;
    float x, y, w, h;
    RectF bounds = new RectF();
    /** 笔迹轮廓，由 Ink 按需建好后不再改；后台画图线程也会读，所以是 volatile。 */
    volatile Path path;
    Object layoutCache;
    float layoutW, layoutSize;
    int layoutColor;
    String layoutText;

    Item() {this(UUID.randomUUID().toString());}
    Item(String id) {this.id=id;}

    void update() {
        path = null;
        layoutCache = null;
        if (kind == 3 || kind == 4) {
            bounds.set(Math.min(x, x + w), Math.min(y, y + h),
                    Math.max(x, x + w), Math.max(y, y + h));
            return;
        }
        if (pts == null || pts.length < 3) {
            bounds.setEmpty();
            return;
        }
        float left = pts[0], top = pts[1], right = left, bottom = top;
        float pressure = 1f;
        for (int i = 0; i + 2 < pts.length; i += 3) {
            left = Math.min(left, pts[i]);
            top = Math.min(top, pts[i + 1]);
            right = Math.max(right, pts[i]);
            bottom = Math.max(bottom, pts[i + 1]);
            pressure = Math.max(pressure, pts[i + 2]);
        }
        // 零长度笔画（单点）也要有非空包围盒，便于相交和命中判断
        float pad = Math.max(0.5f, width * pressure * 0.5f);
        bounds.set(left - pad, top - pad, right + pad, bottom + pad);
    }

    Item copy() {
        Item c = new Item();
        c.owner = owner;
        c.kind = kind;
        c.color = color;
        c.width = width;
        c.sensitivity = sensitivity;
        c.pts = pts;
        c.image = image;
        c.text = text;
        c.x = x;
        c.y = y;
        c.w = w;
        c.h = h;
        c.bounds.set(bounds);
        return c;
    }

    float ox() {
        return owner == null ? 0f : owner.x;
    }

    float oy() {
        return owner == null ? 0f : owner.y;
    }

    RectF world() {
        RectF r = new RectF(bounds);
        r.offset(ox(), oy());
        return r;
    }

    void rebind(Node n) {
        float dx = ox() - (n == null ? 0f : n.x);
        float dy = oy() - (n == null ? 0f : n.y);
        if (pts != null) {
            float[] next = pts.clone();
            for (int i = 0; i + 2 < next.length; i += 3) {
                next[i] += dx;
                next[i + 1] += dy;
            }
            pts = next;
        }
        x += dx;
        y += dy;
        owner = n;
        update();
    }

    void transform(float anchorX, float anchorY, float factor, float dx, float dy) {
        float originX = ox(), originY = oy();
        float localAnchorX = anchorX - originX;
        float localAnchorY = anchorY - originY;
        if (pts != null) {
            float[] next = pts.clone();
            for (int i = 0; i + 2 < next.length; i += 3) {
                next[i] = localAnchorX + (next[i] - localAnchorX) * factor + dx;
                next[i + 1] = localAnchorY + (next[i + 1] - localAnchorY) * factor + dy;
            }
            pts = next;
        }
        x = localAnchorX + (x - localAnchorX) * factor + dx;
        y = localAnchorY + (y - localAnchorY) * factor + dy;
        w *= factor;
        h *= factor;
        width *= Math.abs(factor);
        update();
    }
}

class Doc {
    String id = UUID.randomUUID().toString();
    String name;
    ArrayList<Node> roots = new ArrayList<>();
    ArrayList<Item> items = new ArrayList<>();
    float cx, cy, zoom;

    Doc(String name) {
        this.name = name;
    }

    ArrayList<Node> all() {
        ArrayList<Node> result = new ArrayList<>();
        ArrayList<Node> stack = new ArrayList<>();
        for (int i = roots.size() - 1; i >= 0; i--) {
            stack.add(roots.get(i));
        }
        while (!stack.isEmpty()) {
            Node n = stack.remove(stack.size() - 1);
            result.add(n);
            for (int i = n.kids.size() - 1; i >= 0; i--) {
                stack.add(n.kids.get(i));
            }
        }
        return result;
    }

    Node find(String id) {
        if (id == null) {
            return null;
        }
        for (Node n : all()) {
            if (id.equals(n.id)) {
                return n;
            }
        }
        return null;
    }
}
