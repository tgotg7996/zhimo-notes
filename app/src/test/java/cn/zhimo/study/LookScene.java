package cn.zhimo.study;

/** 横竖屏共用的一套界面截图。 */
final class LookScene {
    static void run(String tag) throws Exception {
        Kit k = new Kit();
        MainActivity a = k.a;
        // 清掉首启的课程导图，只留造出来的内容
        String course = a.board.doc.id;
        a.ui.removeCallbacks(a.saveTask);
        a.io.submit(() -> { }).get();

        long day = 86400000L;
        String junior = k.folder("大三上", "", 0);
        String os = k.folder("操作系统", junior, 2);
        k.folder("复变", junior, 1);
        k.folder("人工智能", junior, 4);
        k.folder("图像", junior, 3);
        String model = k.folder("数学建模", "", 5);
        String kept = k.folder("旧资料", "", 6);
        k.note("进程通信", "", 15, 60000);
        k.note("死锁与银行家算法", "", 27, day);
        k.note("四级单词", "", 0, 3 * day);
        k.note("第三章作业：页面置换算法的比较与缺页率计算整理", junior, 40, 2 * day);
        k.note("复变第一次作业", junior, 0, 9 * day);
        k.note("国赛真题思路", model, 5, 20 * day);
        String threads = k.note("线程模型", os, 11, 400 * day);
        String trashed = k.note("废稿", "", 52, day);
        String current = k.note("进程调度", "", 20, 1000);
        a.io.submit(() -> {
            a.store.delete(course);
            a.shelf.trash(java.util.Collections.singletonList(kept), java.util.Collections.singletonList(trashed));
            return null;
        }).get();

        k.tap("文件");
        k.shot(tag + "-1-根目录");
        k.tap("文件夹 大三上");
        k.shot(tag + "-2-文件夹内");
        k.tap("新建");
        k.shot(tag + "-3-加号菜单");
        k.tap("新建文件夹");
        k.tap("绿色");
        k.shot(tag + "-4-新建文件夹");
        k.back();
        k.tap("更多 复变");
        k.shot(tag + "-5-单项菜单");
        k.back();
        k.hold("笔记 复变第一次作业");
        k.tap("文件夹 复变");
        k.shot(tag + "-6-多选");
        k.tap("移动到");
        k.tap("放到 操作系统");
        k.shot(tag + "-7-移动到");
        k.back();
        k.back();
        k.tap("搜索");
        ((android.widget.EditText) k.need("搜索框")).setText("作业");
        k.shot(tag + "-8-搜索");
        k.back();
        k.tap("文件夹 人工智能");
        k.shot(tag + "-9-空文件夹");
        k.back();
        k.back();
        k.tap("回收站");
        k.shot(tag + "-10-回收站");
        k.tap("清空");
        k.shot(tag + "-11-彻底删除确认");
        k.back();
        k.back();
        k.tap("返回");
        k.shot(tag + "-12-画布");
        k.tap("当前笔记菜单");
        k.shot(tag + "-13-标题菜单");
        k.tap("并排合并其他笔记");
        k.shot(tag + "-14-合并挑选");
        k.back();
        k.tap("当前笔记菜单");
        k.tap("移动到");
        k.shot(tag + "-15-标题里移动到");
        k.back();
        k.tap("文件");
        k.tap("新建");
        k.tap("新建笔记");
        k.shot(tag + "-16-新建笔记");
        k.back();
        k.hold("笔记 进程通信");
        android.view.View target = k.need("文件夹 大三上");
        android.view.DragEvent e = org.robolectric.util.ReflectionHelpers.callConstructor(android.view.DragEvent.class);
        org.robolectric.util.ReflectionHelpers.setField(e, "mAction", android.view.DragEvent.ACTION_DRAG_ENTERED);
        org.robolectric.util.ReflectionHelpers.setField(e, "mLocalState",
                java.util.Collections.singletonList("n:" + k.a.board.doc.id));
        android.view.View.OnDragListener listener = org.robolectric.util.ReflectionHelpers.getField(
                org.robolectric.util.ReflectionHelpers.getField(target, "mListenerInfo"), "mOnDragListener");
        listener.onDrag(target, e);
        k.shot(tag + "-17-拖到文件夹");
    }
}
