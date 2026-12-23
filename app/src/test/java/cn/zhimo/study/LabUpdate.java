package cn.zhimo.study;
import android.content.*; import android.content.pm.*; import android.view.*;
import org.junit.*; import org.junit.runner.RunWith; import org.robolectric.*; import org.robolectric.annotation.*; import org.robolectric.shadows.ShadowToast;
import java.io.*;
import static org.junit.Assert.*; import static org.robolectric.Shadows.shadowOf;

/** 校验：不合格的投递一律清掉、不出胶囊。 */
@RunWith(RobolectricTestRunner.class) @Config(sdk=35, qualifiers="w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabUpdate {
    UpdateKit k;
    void rejected(String why) {
        k.check(false);
        assertEquals(why, Updater.HIDDEN, k.u.state);
        assertFalse(why + " json", UpdateKit.json().exists());
        assertFalse(why + " apk", UpdateKit.apk().exists());
        ShadowToast.reset();
    }
    @Test public void rejects() throws Exception {
        k = new UpdateKit().start();
        String pkg = k.a.getPackageName();
        // json 还没到：电脑可能正在传，不能删 apk
        UpdateKit.write(UpdateKit.apk(), "half");
        k.check(false);
        assertEquals(Updater.HIDDEN, k.u.state); assertTrue(UpdateKit.apk().exists()); UpdateKit.apk().delete();
        UpdateKit.manifest("00"); rejected("缺 apk");
        UpdateKit.deliver(12); UpdateKit.write(UpdateKit.json(), "{oops"); rejected("坏 json");
        UpdateKit.deliver(12); UpdateKit.write(UpdateKit.json(), "{\"code\":12}"); rejected("缺字段");
        UpdateKit.deliver(12); UpdateKit.manifest("deadbeef"); rejected("sha 不符");
        UpdateKit.deliver(10); rejected("版本低");
        UpdateKit.deliver(11); rejected("正式包版本相同");
        UpdateKit.deliver(12); UpdateKit.archive("com.other", 12, UpdateKit.MINE); rejected("包名不符");
        UpdateKit.deliver(12); UpdateKit.archive(pkg, 12, UpdateKit.OTHER); rejected("签名不符");
        // now=true 时说明原因
        UpdateKit.deliver(10); k.check(true);
        assertEquals("版本没有比现在新", ShadowToast.getTextOfLatestToast());
        UpdateKit.deliver(12); k.check(false);
        assertEquals(Updater.READY, k.u.state);
    }
    @Test public void qaAllowsSameVersion() throws Exception {
        k = new UpdateKit().start();
        final String qa = k.a.getPackageName() + ".qa";
        PackageInfo self = new PackageInfo(); self.packageName = qa; self.setLongVersionCode(11);
        self.applicationInfo = new ApplicationInfo(); self.applicationInfo.packageName = qa;
        UpdateKit.sign(self, UpdateKit.MINE);
        shadowOf(k.a.getPackageManager()).installPackage(self);
        Context c = new ContextWrapper(UpdateKit.app()) { @Override public String getPackageName() { return qa; } };
        UpdateKit.deliver(11); UpdateKit.archive(qa, 11, UpdateKit.MINE);
        assertNotNull(Updater.verify(c));
        // 这一份装过之后（升级时间晚于提交时间）不再提示
        Updater.prefs(c).edit().putString("sha", Updater.sha256(UpdateKit.apk())).putLong("at", 0).commit();
        try { Updater.verify(c); fail(); } catch (Updater.Reject expected) { }
        assertFalse(UpdateKit.json().exists());
    }
}
