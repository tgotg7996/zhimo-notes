package cn.zhimo.study;

import java.util.ArrayList;
import java.util.List;

/** 撤销与重做的两叠步骤。只管存取，怎么执行由 BoardView 决定。 */
final class History {
    /** 画布对象的一次增删。对象不可变，编辑就是删旧的、在同一位置加新的。下标都是执行那一刻的，升序。 */
    static final class Change {
        final ArrayList<Item> del = new ArrayList<>(), add = new ArrayList<>();
        final ArrayList<Integer> delAt = new ArrayList<>(), addAt = new ArrayList<>();

        /** 牵涉到的第一个节点，没有则为 null。 */
        Node owner() {
            for (Item it : add) if (it.owner != null) return it.owner;
            for (Item it : del) if (it.owner != null) return it.owner;
            return null;
        }
    }

    /** 可撤销的一步：要么是一串对象增删，要么是改节点结构的一对动作。 */
    static final class Step {
        final List<Change> changes;
        final Runnable forward, backward;
        /** 结构变化前后在屏幕上保持不动的节点，可为 null。 */
        final Node ref;

        private Step(List<Change> changes, Runnable forward, Runnable backward, Node ref) {
            this.changes = changes;
            this.forward = forward;
            this.backward = backward;
            this.ref = ref;
        }
    }

    private static final int LIMIT = 300;
    private final ArrayList<Step> undos = new ArrayList<>(), redos = new ArrayList<>();

    void push(List<Change> changes) { push(new Step(changes, null, null, null)); }

    void push(Runnable forward, Runnable backward, Node ref) { push(new Step(null, forward, backward, ref)); }

    private void push(Step s) {
        undos.add(s);
        if (undos.size() > LIMIT) undos.remove(0);
        redos.clear();
    }

    boolean canUndo() { return !undos.isEmpty(); }

    boolean canRedo() { return !redos.isEmpty(); }

    /** 取出要撤销的一步并放进重做那叠，没有则返回 null。 */
    Step undo() { return move(undos, redos); }

    Step redo() { return move(redos, undos); }

    private static Step move(ArrayList<Step> from, ArrayList<Step> to) {
        if (from.isEmpty()) return null;
        Step s = from.remove(from.size() - 1);
        to.add(s);
        return s;
    }

    void clear() {
        undos.clear();
        redos.clear();
    }
}
