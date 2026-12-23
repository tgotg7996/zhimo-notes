package cn.zhimo.study;

import android.graphics.*;
import android.os.Looper;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.io.FileOutputStream;
import java.time.Duration;
import java.util.*;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;

/** 文件界面测试的公共动作：真实触摸事件、等后台任务、截图。 */
final class Kit {
    final MainActivity a;
    Kit() {
        a = Robolectric.buildActivity(MainActivity.class).setup().get();
        settle();
    }
    Kit(MainActivity activity) { a = activity; settle(); }

    void settle() {
        for (int i = 0; i < 4; i++) {
            try {
                if (!a.io.isShutdown()) a.io.submit(() -> { }).get();
                Thread.sleep(40);
            } catch (Exception e) { throw new AssertionError(e); }
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
        }
    }

    private static boolean shown(View v) {
        for (View x = v; x != null; x = x.getParent() instanceof View ? (View) x.getParent() : null)
            if (x.getVisibility() != View.VISIBLE) return false;
        return true;
    }

    private static void collect(View v, String desc, List<View> out) {
        boolean named = desc.contentEquals(String.valueOf(v.getContentDescription()))
                || v instanceof TextView && !(v instanceof EditText) && desc.contentEquals(((TextView) v).getText());
        if (named && shown(v)) out.add(v);
        if (v instanceof ViewGroup)
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) collect(((ViewGroup) v).getChildAt(i), desc, out);
    }

    View find(String desc) {
        ArrayList<View> out = new ArrayList<>();
        collect(a.frame, desc, out);
        return out.isEmpty() ? null : out.get(out.size() - 1);
    }

    View need(String desc) {
        View v = find(desc);
        if (v == null) throw new AssertionError("找不到：" + desc);
        if (!v.isAttachedToWindow()) throw new AssertionError("没挂到窗口上：" + desc);
        return v;
    }

    private void send(int action, float x, float y, long down) {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        a.getWindow().getDecorView().dispatchTouchEvent(e);
        e.recycle();
    }

    private float[] center(View v) {
        int[] at = new int[2];
        v.getLocationInWindow(at);
        return new float[]{at[0] + v.getWidth() / 2f, at[1] + v.getHeight() / 2f};
    }

    void tap(String desc) { tap(need(desc)); }

    void tap(View v) {
        float[] c = center(v);
        long down = SystemClock.uptimeMillis();
        send(MotionEvent.ACTION_DOWN, c[0], c[1], down);
        send(MotionEvent.ACTION_UP, c[0], c[1], down);
        settle();
    }

    void hold(String desc) {
        float[] c = center(need(desc));
        long down = SystemClock.uptimeMillis();
        send(MotionEvent.ACTION_DOWN, c[0], c[1], down);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(800));
        send(MotionEvent.ACTION_UP, c[0], c[1], down);
        settle();
    }

    void back() { a.onBackPressed(); settle(); }

    void type(String text) {
        ((EditText) need("名字输入框")).setText(text);
        settle();
    }

    void shot(String name) {
        settle();
        Bitmap b = Bitmap.createBitmap(a.frame.getWidth(), a.frame.getHeight(), Bitmap.Config.ARGB_8888);
        a.frame.draw(new Canvas(b));
        try (FileOutputStream out = new FileOutputStream(System.getProperty("out") + "/" + name + ".png")) {
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
        } catch (Exception e) { throw new AssertionError(e); }
    }

    // ---- 造数据 ----

    String folder(String name, String parent, int color) {
        try { return a.io.submit(() -> a.shelf.newFolder(name, parent, color)).get(); }
        catch (Exception e) { throw new AssertionError(e); }
    }

    /** 用课程导图的某一讲做笔记，顺带生成真实封面。lesson 为 0 时没有封面。 */
    String note(String name, String into, int lesson, long ago) {
        try {
            Doc d = lesson > 0 ? a.store.template() : new Doc(name);
            d.id = UUID.randomUUID().toString();
            d.name = name;
            a.openDoc(d, false);
            if (lesson > 0) {
                a.board.showLesson(lesson);
                settle();
                a.capture();
            }
            a.save().get();
            a.shelf.place(d.id, into);
            new java.io.File(a.getFilesDir(), "docs/" + d.id + ".zm").setLastModified(System.currentTimeMillis() - ago);
            return d.id;
        } catch (Exception e) { throw new AssertionError(e); }
    }
}
