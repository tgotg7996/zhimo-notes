package cn.zhimo.study;
import android.content.*; import android.content.pm.*; import android.os.*; import android.view.*;
import org.robolectric.*; import org.robolectric.android.controller.ActivityController;
import java.io.*; import java.nio.file.Files; import java.util.function.BooleanSupplier;
import static org.robolectric.Shadows.shadowOf;

/** 自更新测试的公共布置：假签名、假安装包信息、投递文件。 */
class UpdateKit {
    static final Signature MINE = new Signature("0102"), OTHER = new Signature("0304");
    ActivityController<MainActivity> ctl; MainActivity a; Updater u;

    static Context app() { return RuntimeEnvironment.getApplication(); }
    static ShadowPm pm() { return new ShadowPm(); }
    static class ShadowPm {
        PackageManager real = app().getPackageManager();
        /** 本体固定当作版本 11，测试不随真实版本号变。 */
        void self() { PackageInfo p = shadowOf(real).getInternalMutablePackageInfo(app().getPackageName()); p.setLongVersionCode(11); sign(p, MINE); }
    }
    static void sign(PackageInfo p, Signature s) {
        p.signingInfo = new SigningInfo(); shadowOf(p.signingInfo).setSignatures(new Signature[]{s});
    }
    static File dir() { File d = Updater.dir(app()); d.mkdirs(); return d; }
    static File apk() { return new File(dir(), "update.apk"); }
    static File json() { return new File(dir(), "update.json"); }
    static void write(File f, String s) throws Exception { Files.write(f.toPath(), s.getBytes("UTF-8")); }
    static void archive(String pkg, int code, Signature s) {
        PackageInfo p = new PackageInfo(); p.packageName = pkg; p.setLongVersionCode(code); p.versionName = "0.6.0"; sign(p, s);
        shadowOf(app().getPackageManager()).setPackageArchiveInfo(apk().getPath(), p);
    }
    static void manifest(String sha) throws Exception {
        write(json(), "{\"code\":12,\"name\":\"0.6.0\",\"notes\":[\"更新不再反复弹安装确认\",\"第二条\"],\"sha256\":\"" + sha + "\"}");
    }
    /** 投递一份合格的安装包。 */
    static void deliver(int code) throws Exception {
        write(apk(), "fake apk " + code); archive(app().getPackageName(), code, MINE); manifest(Updater.sha256(apk()));
    }

    UpdateKit start() {
        Updater.liveSession = -1; Updater.confirm = null; Updater.later = false;
        pm().self();
        ctl = Robolectric.buildActivity(MainActivity.class).setup(); a = ctl.get(); u = a.updater;
        ctl.windowFocusChanged(true);
        settle();
        return this;
    }
    /** 等 io 线程和主线程都跑完。 */
    void settle() {
        try { a.io.submit(() -> { }).get(); } catch (Exception e) { throw new AssertionError(e); }
        shadowOf(Looper.getMainLooper()).idle();
        try { a.io.submit(() -> { }).get(); } catch (Exception e) { throw new AssertionError(e); }
        shadowOf(Looper.getMainLooper()).idle();
    }
    void until(BooleanSupplier ok, String what) {
        for (int i = 0; i < 100; i++) { settle(); if (ok.getAsBoolean()) return;
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); }
        throw new AssertionError(what + " state=" + u.state);
    }
    void check(boolean now) { u.check(now); settle(); }
    void reply(int code, Intent ask) {
        Intent in = new Intent(app(), Updater.Result.class).putExtra(PackageInstaller.EXTRA_STATUS, code)
                .putExtra(PackageInstaller.EXTRA_SESSION_ID, Updater.liveSession)
                .putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "boom");
        if (ask != null) in.putExtra(Intent.EXTRA_INTENT, ask);
        new Updater.Result().onReceive(app(), in);
        settle();
    }
    static int sessions() { return app().getPackageManager().getPackageInstaller().getMySessions().size(); }
}
