package cn.zhimo.study;

import java.io.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.*;

/** 索引：移动、防环、回收站、损坏回退、索引缺失。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="w1280dp-h854dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabShelf {
    private static List<String> l(String... s) { return Arrays.asList(s); }

    private static void refused(Shelf shelf, String folder, String target) {
        try {
            shelf.move(l(folder), l(), target);
            Assert.fail("不该能移动");
        } catch (IOException expected) { }
    }

    @Test public void index() throws Exception {
        File dir = RuntimeEnvironment.getApplication().getFilesDir();
        Shelf shelf = new Shelf(RuntimeEnvironment.getApplication());
        List<String> all = l("n1", "n2", "n3");
        // 没有索引：全部在根目录、都不隐藏
        for (String id : all) {
            Assert.assertEquals("", shelf.read().folderOf(id));
            Assert.assertFalse(shelf.read().hidden(id));
        }
        String a = shelf.newFolder("甲", "", 0), b = shelf.newFolder("乙", a, 1), c = shelf.newFolder("丙", b, 2);
        shelf.move(l(), l("n1"), c);
        Assert.assertEquals(c, shelf.read().folderOf("n1"));

        // 防环
        refused(shelf, a, a);
        refused(shelf, a, c);
        refused(shelf, b, "不存在");
        Assert.assertEquals("", shelf.read().folders.get(a).parent);

        // 层级上限 20
        String deep = "";
        for (int i = 0; i < 20; i++) deep = shelf.newFolder("层" + i, deep, 0);
        try {
            shelf.newFolder("超了", deep, 0);
            Assert.fail();
        } catch (IOException expected) { }
        refused(shelf, a, shelf.read().path(deep).get(17).id);
        shelf.move(l(a), l(), shelf.read().path(deep).get(16).id);
        shelf.move(l(a), l(), "");

        // 文件夹整体进回收站，里面跟着隐藏
        shelf.trash(l(a), l());
        Assert.assertTrue(shelf.read().hidden("n1"));
        Assert.assertFalse(shelf.read().alive(c));
        refused(shelf, deep, c);
        shelf.restore(l(a), l());
        Assert.assertFalse(shelf.read().hidden("n1"));
        Assert.assertEquals(c, shelf.read().folderOf("n1"));

        // 原位置已不在：恢复到根目录
        shelf.trash(l(), l("n1"));
        shelf.trash(l(c), l());
        shelf.trash(l(b), l());
        shelf.restore(l(), l("n1"));
        Assert.assertEquals("", shelf.read().folderOf("n1"));
        Assert.assertFalse(shelf.read().hidden("n1"));
        shelf.restore(l(c), l());
        Assert.assertEquals("", shelf.read().folders.get(c).parent);

        // 单独删掉的笔记不算在文件夹里
        shelf.move(l(), l("n2", "n3"), a);
        shelf.trash(l(), l("n3"));
        HashSet<String> subs = new HashSet<>(), inside = new HashSet<>();
        shelf.read().under(a, all, subs, inside);
        Assert.assertEquals(new HashSet<>(l("n2")), inside);

        // 主文件坏了用备份
        File main = new File(dir, "library.json"), bak = new File(dir, "library.json.bak");
        Assert.assertTrue(bak.isFile());
        write(main, "{坏了");
        Assert.assertEquals(a, shelf.read().folderOf("n2"));
        // 再写一次：坏文件不能顶掉好备份
        shelf.newFolder("丁", "", 0);
        Assert.assertEquals(a, shelf.read().folderOf("n2"));
        write(main, "");
        Assert.assertEquals(a, shelf.read().folderOf("n2"));

        // 两个都坏：当空索引，全部回根目录；坏文件留底
        write(main, "x");
        write(bak, "y");
        for (String id : all) {
            Assert.assertEquals("", shelf.read().folderOf(id));
            Assert.assertFalse(shelf.read().hidden(id));
        }
        shelf.newFolder("戊", "", 0);
        Assert.assertTrue(new File(dir, "library.json.broken").isFile());

        // 成环、上级丢失的索引
        write(main, "{\"folders\":[{\"id\":\"x\",\"parent\":\"y\"},{\"id\":\"y\",\"parent\":\"x\"},"
                + "{\"id\":\"z\",\"parent\":\"没了\"}],\"notes\":{\"n1\":{\"folder\":\"没了\"}}}");
        Shelf.Index index = shelf.read();
        Assert.assertTrue(index.path("x").size() <= 2);
        Assert.assertTrue(index.alive("x") && index.alive("y") && index.alive("z"));
        Assert.assertEquals("", index.folders.get("z").parent);
        Assert.assertEquals("", index.folderOf("n1"));
    }

    private static void write(File f, String s) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(s.getBytes("UTF-8")); }
    }
}
