package cn.zhimo.study;

import android.view.DragEvent;
import android.view.View;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.*;
import org.robolectric.util.ReflectionHelpers;

/** 真实点击走一遍：新建 → 移动 → 删当前 → 恢复 → 返回键 → 合并挑选。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="w1280dp-h854dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabLibFlow {
    private Kit k;
    private MainActivity a;

    private String id(String name) {
        for (Map.Entry<String, String> e : a.store.list().entrySet())
            if (e.getValue().equals(name)) return e.getKey();
        return null;
    }
    private String folderId(String name) {
        for (Shelf.Folder f : a.shelf.read().folders.values()) if (f.name.equals(name)) return f.id;
        return null;
    }
    private void drag(View target, int action, List<String> keys) {
        DragEvent e = ReflectionHelpers.callConstructor(DragEvent.class);
        ReflectionHelpers.setField(e, "mAction", action);
        ReflectionHelpers.setField(e, "mLocalState", keys);
        View.OnDragListener listener = ReflectionHelpers.getField(
                ReflectionHelpers.getField(target, "mListenerInfo"), "mOnDragListener");
        listener.onDrag(target, e);
        k.settle();
    }

    @Test public void flow() throws Exception {
        k = new Kit();
        a = k.a;
        String course = a.board.doc.id;
        Assert.assertEquals("course", course);

        // 旧笔记升级后全部在根目录
        k.tap("文件");
        Assert.assertTrue(a.library.isOpen());
        Assert.assertNotNull(k.find("笔记 王道操作系统 · 85 讲"));

        // 新建文件夹 → 在里面新建笔记（回车两下也只建一个）
        k.tap("新建");
        k.tap("新建文件夹");
        k.type("操作系统");
        k.tap("紫色");
        k.tap("创建");
        Assert.assertEquals(4, a.shelf.read().folders.values().iterator().next().color);
        k.tap("文件夹 操作系统");
        Assert.assertNotNull(k.find("目录 操作系统"));
        k.tap("新建");
        k.tap("新建笔记");
        k.type("页表");
        k.tap("创建");
        Assert.assertFalse(a.library.isOpen());
        String note = id("页表");
        Assert.assertEquals(note, a.board.doc.id);
        Assert.assertEquals(folderId("操作系统"), a.shelf.read().folderOf(note));

        // 再开文件界面，定位在当前笔记的文件夹
        k.tap("文件");
        Assert.assertNotNull(k.find("笔记 页表"));
        Assert.assertNotNull(k.find("目录 操作系统"));

        // 移动到根目录
        k.tap("更多 页表");
        k.tap("移动到");
        Assert.assertFalse("当前位置不能选", k.need("放到 操作系统").isEnabled());
        k.tap("放到 我的笔记");
        k.tap("移到这里");
        Assert.assertEquals("", a.shelf.read().folderOf(note));
        Assert.assertNull(k.find("笔记 页表"));

        // 拖进文件夹
        k.tap("目录 我的笔记");
        k.hold("笔记 页表");
        Assert.assertNotNull(k.find("移动到"));
        Assert.assertNull("多选时没有＋", k.find("新建"));
        drag(k.need("文件夹 操作系统"), DragEvent.ACTION_DROP, Arrays.asList("n:" + note));
        Assert.assertEquals(folderId("操作系统"), a.shelf.read().folderOf(note));
        Assert.assertNotNull(k.find("新建"));

        // 删除正在编辑的：画布换占位，且永不保存
        k.tap("文件夹 操作系统");
        k.tap("更多 页表");
        k.tap("删除");
        Assert.assertTrue(a.isBlank());
        Assert.assertNull(a.save());
        Assert.assertTrue(a.library.isOpen());
        a.library.hide();
        Assert.assertTrue("占位时收不起文件界面", a.library.isOpen());
        a.penKeys.run(0);

        // 占位状态下分享进来：先记着
        a.imports.handleShareIntent(new android.content.Intent(android.content.Intent.ACTION_SEND)
                .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, "稍后插入"));
        Assert.assertTrue(a.board.doc.items.isEmpty());

        // 重启后上次的笔记在回收站 → 直接停在文件界面
        Kit again = new Kit();
        Assert.assertTrue(again.a.isBlank() && again.a.library.isOpen());

        // 回收站恢复
        k.tap("目录 我的笔记");
        k.tap("回收站");
        k.tap("笔记 页表");
        k.tap("恢复");
        Assert.assertFalse(a.shelf.read().hidden(note));
        Assert.assertEquals(folderId("操作系统"), a.shelf.read().folderOf(note));
        k.back();

        // 打开后，之前分享的内容插进来
        k.tap("文件夹 操作系统");
        k.tap("笔记 页表");
        Assert.assertFalse(a.library.isOpen());
        Assert.assertEquals(note, a.board.doc.id);
        Assert.assertEquals("稍后插入", a.board.doc.items.get(0).text);

        // 返回键：弹层 → 搜索 → 多选 → 上级 → 回笔记
        k.tap("文件");
        k.hold("笔记 页表");
        k.tap("移动到");
        Assert.assertNotNull(Pop.top(a));
        k.back();
        Assert.assertNull(Pop.top(a));
        Assert.assertNotNull(k.find("取消"));
        k.back();
        Assert.assertNull(k.find("取消"));
        k.tap("搜索");
        k.back();
        Assert.assertNull(k.find("搜索框"));
        Assert.assertNotNull(k.find("目录 操作系统"));
        k.back();
        Assert.assertNull(k.find("目录 操作系统"));
        Assert.assertTrue(a.library.isOpen());
        k.back();
        Assert.assertFalse(a.library.isOpen());
        Assert.assertFalse(a.isFinishing());

        // 标题菜单重命名
        k.tap("当前笔记菜单");
        k.tap("重命名");
        k.type("页表与快表");
        k.tap("确定");
        Assert.assertEquals("页表与快表", a.store.load(note).name);

        // 合并挑选：排除自己、没有＋，点了就合并
        int roots = a.board.doc.roots.size();
        k.tap("当前笔记菜单");
        k.tap("并排合并其他笔记");
        k.tap("目录 我的笔记");
        Assert.assertNull(k.find("新建"));
        k.tap("文件夹 操作系统");
        Assert.assertNull(k.find("笔记 页表与快表"));
        k.tap("目录 我的笔记");
        k.tap("笔记 王道操作系统 · 85 讲");
        Assert.assertFalse(a.library.isOpen());
        Assert.assertEquals(note, a.board.doc.id);
        Assert.assertTrue(a.board.doc.roots.size() > roots);
        Assert.assertEquals(1, a.store.load(course).roots.size());

        // 复制副本在同一文件夹
        k.tap("文件");
        k.tap("更多 页表与快表");
        k.tap("复制副本");
        String copy = id("页表与快表 副本");
        Assert.assertNotNull(copy);
        Assert.assertEquals(folderId("操作系统"), a.shelf.read().folderOf(copy));

        // 旋转后文件夹和多选还在
        k.hold("笔记 页表与快表 副本");
        org.robolectric.RuntimeEnvironment.setQualifiers("+w854dp-h1280dp-port");
        a.onConfigurationChanged(a.getResources().getConfiguration());
        k.settle();
        Assert.assertNotNull(k.find("取消"));
        Assert.assertNotNull(k.find("目录 操作系统"));
        k.back();

        // 删掉整个文件夹（含正在编辑的），再彻底删除：笔记不会被自动保存写回来
        k.tap("目录 我的笔记");
        k.tap("更多 操作系统");
        k.tap("删除");
        Assert.assertTrue(a.isBlank());
        Doc stale = a.store.load(note);
        k.tap("回收站");
        k.tap("更多 操作系统");
        k.tap("彻底删除");
        Assert.assertNotNull("确认框写明数量", findText(a.frame, "共 2 个笔记"));
        k.tap("彻底删除");
        Assert.assertNull(id("页表与快表"));
        Assert.assertNull(id("页表与快表 副本"));
        Assert.assertNull(a.shelf.read().folders.get(folderId("操作系统")));
        Assert.assertNotNull("别的笔记不受影响", id("王道操作系统 · 85 讲"));
        // 模拟迟到的自动保存
        a.board.open(stale);
        a.save().get();
        Assert.assertNull(id("页表与快表"));
        a.blankOut();

        // 在根目录按返回正常退出
        k.back();
        k.back();
        Assert.assertTrue(a.isFinishing());
    }

    /** 删光之后重启不再自动造课程导图。 */
    @Test public void noCourseAgain() throws Exception {
        k = new Kit();
        a = k.a;
        k.tap("文件");
        k.tap("更多 王道操作系统 · 85 讲");
        k.tap("删除");
        k.tap("回收站");
        k.tap("清空");
        k.tap("彻底删除");
        Assert.assertTrue(a.store.list().isEmpty());
        Kit again = new Kit();
        Assert.assertTrue(again.a.isBlank() && again.a.library.isOpen());
        Assert.assertTrue(again.a.store.list().isEmpty());
    }

    private static View findText(View v, String part) {
        if (v instanceof android.widget.TextView && ((android.widget.TextView) v).getText().toString().contains(part))
            return v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findText(g.getChildAt(i), part);
                if (found != null) return found;
            }
        }
        return null;
    }
}
