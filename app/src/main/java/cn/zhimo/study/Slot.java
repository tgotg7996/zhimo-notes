package cn.zhimo.study;

import android.graphics.RectF;

/** 画布上的一个对象在建索引那一刻的快照：内容、位置、层次都不再变。后台画图线程只读它，不碰文档。 */
final class Slot {
    final Item it;
    /** 世界坐标包围盒。 */
    final RectF r;
    /** 层次，小的在下。 */
    final double z;
    /** 所属节点当时的位置；笔迹坐标是相对它的。 */
    final float ox, oy;
    /** 以下两个只给 SpatialIndex 用。 */
    int stamp;
    boolean big;

    Slot(Item it, double z) {
        this.it = it;
        this.z = z;
        r = it.world();
        ox = it.ox();
        oy = it.oy();
    }
}
