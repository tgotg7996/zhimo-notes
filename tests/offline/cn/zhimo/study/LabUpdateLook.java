package cn.zhimo.study;
import android.graphics.*; import android.view.*; import android.content.pm.*;
import org.junit.*; import org.junit.runner.RunWith; import org.robolectric.*; import org.robolectric.annotation.*;
import java.io.*;

/** 胶囊各状态截图：out/update-{横,竖}-{状态}.png。 */
@RunWith(RobolectricTestRunner.class) @Config(sdk=35, qualifiers="w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabUpdateLook {
    void shot(UpdateKit k, String name) throws Exception {
        k.settle();
        View v = k.a.getWindow().getDecorView();
        int w = k.a.getResources().getDisplayMetrics().widthPixels, h = k.a.getResources().getDisplayMetrics().heightPixels;
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        k.settle(); v.layout(0, 0, w, h);
        Bitmap m = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(m));
        Bitmap s = Bitmap.createScaledBitmap(m, w / 2, h / 2, true);
        try (FileOutputStream o = new FileOutputStream(System.getProperty("out") + "/update-" + name + ".png")) {
            s.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }
    void all(String side) throws Exception {
        UpdateKit k = new UpdateKit().start(); UpdateKit.deliver(12); k.check(false);
        shot(k, side + "-1就绪");
        k.u.go.performClick();
        shot_now(k, side + "-2保存");
        k.until(() -> Updater.liveSession != -1 && Updater.prefs(k.a).contains("sha"), "提交");
        shot(k, side + "-3安装");
        k.reply(PackageInstaller.STATUS_PENDING_USER_ACTION, new android.content.Intent("test.CONFIRM"));
        shot(k, side + "-4确认");
        k.reply(PackageInstaller.STATUS_FAILURE_CONFLICT, null);
        shot(k, side + "-5失败");
    }
    /** 不让后台任务推进，拍下当前这一帧。 */
    void shot_now(UpdateKit k, String name) throws Exception {
        View v = k.a.getWindow().getDecorView();
        int w = k.a.getResources().getDisplayMetrics().widthPixels, h = k.a.getResources().getDisplayMetrics().heightPixels;
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        Bitmap m = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(m));
        try (FileOutputStream o = new FileOutputStream(System.getProperty("out") + "/update-" + name + ".png")) {
            Bitmap.createScaledBitmap(m, w / 2, h / 2, true).compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }
    @Test public void land() throws Exception { all("横"); }
    @Test @Config(qualifiers="w854dp-h1280dp-port-400dpi") public void port() throws Exception { all("竖"); }
}
