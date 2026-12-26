package cn.zhimo.study;

import android.content.Intent;
import android.graphics.*;
import android.view.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;

/** 课件包：导入、排布、收起、批注归属、撤销和重复导入。图片是现画的，不含任何真实课件。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabSlides {
    private Kit kit;
    private BoardView b;

    /** 每讲若干页，页上写着讲次和页码。 */
    static File pack(File folder, int[]... lessons) throws Exception {
        File f = new File(folder, "test" + Slides.SUFFIX);
        StringBuilder json = new StringBuilder("{\"format\":1,\"lessons\":[");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(f))) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            for (int i = 0; i < lessons.length; i++) {
                json.append(i == 0 ? "" : ",").append("{\"p\":").append(lessons[i][0]).append(",\"title\":\"测试讲\",\"images\":[");
                for (int k = 0; k < lessons[i][1]; k++) {
                    String name = "P" + lessons[i][0] + "/" + k + ".png";
                    json.append(k == 0 ? "" : ",").append('"').append(name).append('"');
                    Bitmap page = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(page);
                    c.drawColor(Color.HSVToColor(new float[]{lessons[i][0] * 47 % 360, .15f, 1}));
                    p.setTextSize(160);
                    c.drawText("P" + lessons[i][0] + "-" + (k + 1), 200, 320, p);
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    page.compress(Bitmap.CompressFormat.PNG, 100, out);
                    zip.putNextEntry(new ZipEntry(name));
                    zip.write(out.toByteArray());
                    zip.closeEntry();
                }
                json.append("]}");
            }
            zip.putNextEntry(new ZipEntry("slides.json"));
            zip.write(json.append("]}").toString().getBytes("UTF-8"));
            zip.closeEntry();
        }
        return f;
    }

    private static File inbox(MainActivity a) {
        File box = new File(a.getExternalCacheDir(), "inbox");
        box.mkdirs();
        return box;
    }

    private void waitFor(String what, java.util.function.BooleanSupplier ok) {
        for (int i = 0; i < 200 && !ok.getAsBoolean(); i++) kit.settle();
        Assert.assertTrue(what, ok.getAsBoolean());
    }

    /** 与电脑推送同一条路：文件进收件箱，再发一个意图；在弹出的确认框里点「放入」。 */
    static void send(Kit kit, File pack) {
        MainActivity a = kit.a;
        ShadowAlertDialog.reset();
        a.onNewIntent(new Intent(MainActivity.ACTION_USB_PASTE).putExtra("file", pack.getName()));
        for (int i = 0; i < 100 && ShadowAlertDialog.getLatestAlertDialog() == null; i++) kit.settle();
    }

    private Node lesson(int p) {
        for (Node n : b.doc.all()) if (n.episode == p) return n;
        throw new AssertionError("P" + p);
    }

    static Node deck(Node lesson) {
        for (Node k : lesson.kids) if (k.slides()) return k;
        return null;
    }

    private RectF area(Node deck) {
        RectF r = new RectF();
        for (Slot s : b.slots.all()) if (s.it.owner == deck && s.it.kind == 3) r.union(s.r);
        return r;
    }

    private float edge(Node n, float right) {
        if (n.slides() || !n.visible) return right;
        right = Math.max(right, n.x + n.w);
        for (Item it : b.doc.items) if (it.owner == n) right = Math.max(right, it.world().right);
        for (Node k : n.kids) right = edge(k, right);
        return right;
    }

    private Item ink(Node owner, float x, float y, float w, float h) {
        Item it = new Item();
        it.color = 0xffd93636; it.width = 2; it.owner = owner;
        it.pts = new float[]{x, y, .5f, x + w / 2, y + h, .5f, x + w, y, .5f};
        it.update();
        return it;
    }

    private void pen(float wx, float wy) {
        float k = b.doc.zoom * b.den, x = b.getWidth() / 2f + (wx - b.doc.cx) * k, y = b.getHeight() / 2f + (wy - b.doc.cy) * k;
        long t = 500000;
        for (int i = 0; i <= 6; i++) {
            MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
            p.toolType = MotionEvent.TOOL_TYPE_STYLUS;
            MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
            c.x = x + i * 12; c.y = y + i * 5; c.pressure = .5f;
            MotionEvent e = MotionEvent.obtain(t, t + i * 8, i == 0 ? 0 : i == 6 ? 1 : 2, 1, new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{c}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_STYLUS, 0);
            b.onTouchEvent(e);
            e.recycle();
        }
    }

    @Test public void course() throws Exception {
        kit = new Kit();
        b = kit.a.board;
        b.showLesson(6);
        kit.settle();
        // 第 6 讲右侧已有笔记
        Node six = lesson(6), leaf = six.kids.get(0).kids.get(0);
        b.doc.items.add(ink(leaf, leaf.w + 60, -40, 700, 200));
        b.refresh();
        int items = b.doc.items.size();
        float before = edge(six, 0), y6 = six.y;
        File box = inbox(kit.a);

        send(kit, pack(box, new int[]{6, 12}, new int[]{7, 5}, new int[]{999, 3}));
        android.app.AlertDialog ask = ShadowAlertDialog.getLatestAlertDialog();
        Assert.assertNotNull("没有弹出确认", ask);
        Assert.assertEquals("确认之前不能动笔记", items, b.doc.items.size());
        ask.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick();
        waitFor("课件没有放进去", () -> b.doc.items.size() == items + 17);
        kit.settle();
        Assert.assertEquals("收件箱没清掉", 0, box.list().length);
        File[] backups = kit.a.getExternalFilesDir("backup").listFiles();
        Assert.assertEquals("没有备份", 1, backups.length);
        try (InputStream in = new FileInputStream(backups[0])) {
            Assert.assertEquals("备份内容不对", items, kit.a.store.importDoc(in).items.size());
        }

        Node d6 = deck(six), d7 = deck(lesson(7));
        Assert.assertNotNull(d6);
        Assert.assertNotNull(d7);
        Assert.assertEquals("原有节点不该动", y6, six.y, .01f);
        RectF r6 = area(d6);
        Assert.assertTrue("课件要在笔记右边 " + r6.left + " / " + before, r6.left >= before + 100 && r6.left <= before + 320);
        Assert.assertEquals("以本讲标题为中心", six.y, (d6.y - d6.h / 2 + r6.bottom) / 2, 1);
        Assert.assertTrue("第 7 讲收着，课件不该出现", area(d7).isEmpty());
        kit.shot("课件-第6讲");
        b.focus(d6);
        kit.shot("课件-整份");
        kit.shot("课件-整份");

        // 笔记往右写，课件跟着让
        b.doc.items.add(ink(leaf, leaf.w + 60, 200, 1300, 60));
        b.refresh();
        Assert.assertTrue("笔记变宽后课件要让开", area(d6).left >= edge(six, 0) + 100);

        // 两讲都展开，课件互不重叠
        lesson(7).collapsed = false;
        b.refresh();
        r6 = area(d6);
        RectF r7 = area(d7);
        Assert.assertFalse("两讲的课件叠在一起 " + r6 + r7, RectF.intersects(r6, r7));
        kit.shot("课件-两讲都展开");

        // 写在课件上的字归课件，课件不因此移动
        b.focus(d6);
        kit.settle();
        b.tool = 0;
        float at = d6.y;
        pen(r6.left + 700, r6.bottom - 60);
        kit.settle();
        Item mine = b.doc.items.get(b.doc.items.size() - 1);
        Assert.assertTrue(mine.kind == 0 && mine.owner == d6);
        Assert.assertEquals("写批注后课件挪动了", at, d6.y, .01f);

        // 单独收起、展开
        d6.collapsed = true;
        b.refresh();
        Assert.assertTrue(area(d6).isEmpty());
        d6.collapsed = false;
        b.refresh();
        Assert.assertFalse(area(d6).isEmpty());

        // 收起这一讲
        six.collapsed = true;
        b.refresh();
        Assert.assertTrue(area(d6).isEmpty());
        six.collapsed = false;
        b.refresh();

        // 存盘再读，课件还是课件
        kit.a.save().get();
        Doc again = kit.a.store.load(b.doc.id);
        Assert.assertEquals(b.doc.items.size(), again.items.size());
        int decks = 0;
        for (Node n : again.all()) if (n.slides()) decks++;
        Assert.assertEquals(2, decks);

        // 再导一次：已有课件的跳过，全都有时不再问
        send(kit, pack(box, new int[]{6, 4}, new int[]{7, 4}));
        Assert.assertEquals("没有可放的讲次时只该提示一声", "没有可放的课件",
                String.valueOf(Shadows.shadowOf(ShadowAlertDialog.getLatestAlertDialog()).getTitle()));
        ShadowAlertDialog.getLatestAlertDialog().dismiss();
        int now = b.doc.items.size();
        kit.settle();
        Assert.assertEquals(now, b.doc.items.size());

        // 连同批注一路撤销，回到放课件之前
        while (b.canUndo()) b.undo();
        Assert.assertNull(deck(six));
        for (Item it : b.doc.items) Assert.assertNotEquals("撤销后还留着课件图片", 3, it.kind);
        while (b.canRedo()) b.redo();
        Assert.assertNotNull(deck(six));
    }

    @Test public void broken() throws Exception {
        kit = new Kit();
        b = kit.a.board;
        int items = b.doc.items.size();
        File f = new File(inbox(kit.a), "bad" + Slides.SUFFIX);
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(new byte[]{1, 2, 3}); }
        kit.a.onNewIntent(new Intent(MainActivity.ACTION_USB_PASTE).putExtra("file", f.getName()));
        waitFor("坏包没清掉", () -> !f.exists());
        Assert.assertEquals(items, b.doc.items.size());
    }
}
