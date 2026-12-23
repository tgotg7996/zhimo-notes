package cn.zhimo.study;
import android.content.*; import android.content.pm.*; import android.view.*; import android.widget.*;
import org.junit.*; import org.junit.runner.RunWith; import org.robolectric.*; import org.robolectric.annotation.*; import org.robolectric.shadows.ShadowToast;
import static org.junit.Assert.*; import static org.robolectric.Shadows.shadowOf;

/** 胶囊唯一、保存失败中止、安装各分支。 */
@RunWith(RobolectricTestRunner.class) @Config(sdk=35, qualifiers="w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabUpdateFlow {
    UpdateKit k;
    @Before public void setup() throws Exception { k = new UpdateKit().start(); UpdateKit.deliver(12); }

    int capsules(View v) {
        int n = v == k.u.layer ? 1 : 0;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) n += capsules(((ViewGroup) v).getChildAt(i));
        return n;
    }

    @Test public void oneCapsuleAndLater() {
        k.u.check(false); k.u.check(false); k.settle(); k.check(false);
        assertEquals(Updater.READY, k.u.state);
        ViewGroup content = k.a.findViewById(android.R.id.content);
        assertEquals(2, content.getChildCount()); assertEquals(1, capsules(content));
        assertEquals("新版 0.6.0 已就绪", k.u.head.getText().toString());
        assertEquals("更新不再反复弹安装确认", k.u.sub.getText().toString());
        assertFalse("胶囊不挡画布", k.u.layer.isClickable());
        k.u.skip.performClick(); k.check(false);
        assertEquals(Updater.HIDDEN, k.u.state);
        // 电脑再提醒一次就重新出现，意图用完即清
        Intent in = new Intent(Updater.ACTION_UPDATE);
        k.a.imports.handleShareIntent(in); k.settle();
        assertEquals(Updater.READY, k.u.state); assertEquals(Intent.ACTION_MAIN, in.getAction());
    }

    /** 笔记删进回收站后更新：占位文档不落盘；彻底删除的笔记不因更新前的保存复活。 */
    @Test public void blankAndPurgedNeverSaved() throws Exception {
        java.util.Set<String> before = new java.util.HashSet<>(k.a.store.list().keySet());
        assertFalse(before.isEmpty());
        k.a.blankOut(); k.check(false); k.u.go.performClick();
        k.until(() -> Updater.liveSession != -1, "占位状态也能更新");
        assertEquals(before, k.a.store.list().keySet());
        k.reply(PackageInstaller.STATUS_FAILURE_ABORTED, null);
        Doc d = new Doc("要删的"); k.a.store.save(d); k.a.openDoc(k.a.store.load(d.id), false); k.settle();
        Shelf.purged.add(d.id); k.a.store.delete(d.id);
        k.u.go.performClick(); k.until(() -> Updater.liveSession != -1, "再次提交");
        assertEquals(before, k.a.store.list().keySet());
        Shelf.purged.remove(d.id);
    }

    /** Mac 接手：先存盘再放 ready，改名成 taken 后枝墨不动手；Mac 装失败删掉 taken，才改由自己装。 */
    @Test public void macTakesOver() throws Exception {
        java.io.File ready = Updater.file(k.a, "ready"), taken = Updater.file(k.a, "taken");
        Doc d = new Doc("更新前"); k.a.store.save(d); k.a.openDoc(k.a.store.load(d.id), false); k.a.board.doc.name = "刚改的名字";
        k.check(false); k.u.go.performClick(); assertFalse("没存好不放 ready", ready.exists());
        k.until(ready::exists, "放出 ready");
        assertEquals("刚改的名字", k.a.store.load(d.id).name); assertEquals(-1, Updater.liveSession);
        assertTrue(ready.renameTo(taken));
        for (int i = 0; i < 100; i++) { k.settle(); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); }
        assertEquals("Mac 装的时候不能自己也装", -1, Updater.liveSession); assertEquals(Updater.INSTALLING, k.u.state);
        assertTrue(taken.delete()); k.until(() -> Updater.liveSession != -1, "改由自己装");
        assertFalse(ready.exists());
    }

    /** Mac 拿走后一直没装完：给原因，能重试；放弃后 ready 不能留着。 */
    @Test public void macNeverFinishes() {
        java.io.File ready = Updater.file(k.a, "ready"), taken = Updater.file(k.a, "taken");
        k.check(false); k.u.go.performClick(); k.until(ready::exists, "放出 ready"); assertTrue(ready.renameTo(taken));
        for (int i = 0; i < 250 && k.u.state == Updater.INSTALLING; i++) { k.settle(); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); }
        assertEquals(Updater.FAILED, k.u.state); assertEquals("电脑那边没装完，看看数据线", k.u.sub.getText().toString());
        assertEquals(-1, Updater.liveSession); assertFalse(k.u.layer.isClickable());
        taken.delete(); k.u.go.performClick(); k.until(ready::exists, "重试又放出 ready");
        k.a.updater.destroy(); new Updater(k.a); k.settle(); assertFalse("重建界面后收回旧的 ready", ready.exists());
    }

    @Test public void saveFailureAborts() {
        k.check(false);
        k.a.store = new Store(k.a) { @Override synchronized void save(Doc d) throws Exception { throw new java.io.IOException("满了"); } };
        k.u.go.performClick();
        assertEquals(Updater.SAVING, k.u.state); assertTrue("保存时挡住画布", k.u.layer.isClickable());
        k.settle();
        assertEquals(Updater.READY, k.u.state);
        assertEquals(-1, Updater.liveSession); assertEquals(0, UpdateKit.sessions());
        assertEquals("笔记没保存成功，先不更新", ShadowToast.getTextOfLatestToast());
        assertFalse(k.u.layer.isClickable()); assertTrue(UpdateKit.apk().exists());
    }

    @Test public void confirmFailRetry() {
        k.check(false); k.u.go.performClick();
        k.until(() -> Updater.liveSession != -1 && Updater.prefs(k.a).contains("sha"), "提交");
        assertEquals(Updater.INSTALLING, k.u.state);
        int first = Updater.liveSession;
        // 系统要求确认
        Intent ask = new Intent("test.CONFIRM");
        k.reply(PackageInstaller.STATUS_PENDING_USER_ACTION, ask);
        assertEquals(Updater.CONFIRM, k.u.state);
        assertEquals("test.CONFIRM", shadowOf(k.a).getNextStartedActivity().getAction());
        // 弹窗丢了：「继续」先存盘再叫一次
        k.u.go.performClick(); k.settle();
        assertEquals("test.CONFIRM", shadowOf(k.a).getNextStartedActivity().getAction());
        assertEquals(Updater.CONFIRM, k.u.state);
        // 用户取消：回到可更新，不算错误
        k.reply(PackageInstaller.STATUS_FAILURE_ABORTED, null);
        assertEquals(Updater.READY, k.u.state); assertEquals(-1, Updater.liveSession);
        // 失败：给原因和重试，保留 apk，会话清掉
        k.u.go.performClick(); k.until(() -> Updater.liveSession != -1 && Updater.liveSession != first, "再次提交");
        k.reply(PackageInstaller.STATUS_FAILURE_STORAGE, null);
        assertEquals(Updater.FAILED, k.u.state); assertEquals("平板空间不够，清一下再试", k.u.sub.getText().toString());
        assertTrue(UpdateKit.apk().exists()); assertEquals(0, UpdateKit.sessions());
        k.check(false); assertEquals("回前台不冲掉失败提示", Updater.FAILED, k.u.state);
        k.u.go.performClick(); k.until(() -> Updater.liveSession != -1, "重试");
        // 旧会话的回话要忽略
        new Updater.Result().onReceive(k.a, new Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                .putExtra(PackageInstaller.EXTRA_SESSION_ID, first));
        assertEquals(Updater.INSTALLING, k.u.state);
        // 一直没回话：超时给重试
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(Updater.STUCK_MS + 100));
        assertEquals(Updater.FAILED, k.u.state); assertEquals(0, UpdateKit.sessions());
    }

    @Test public void confirmSurvivesRecreateAndLater() {
        k.check(false); k.u.go.performClick();
        k.until(() -> Updater.liveSession != -1 && Updater.prefs(k.a).contains("sha"), "提交");
        k.ctl.windowFocusChanged(false);
        k.reply(PackageInstaller.STATUS_PENDING_USER_ACTION, new Intent("test.CONFIRM"));
        assertNull("不在前台不硬弹", shadowOf(k.a).getNextStartedActivity());
        k.ctl.pause().stop().destroy();
        k.ctl = Robolectric.buildActivity(MainActivity.class).setup(); k.a = k.ctl.get(); k.u = k.a.updater; k.settle();
        assertEquals(Updater.CONFIRM, k.u.state);
        k.u.skip.performClick();
        assertEquals(Updater.HIDDEN, k.u.state); assertEquals(0, UpdateKit.sessions()); assertFalse(k.u.layer.isClickable());
    }

    @Test public void nowWaitsForIdle() {
        // 有弹窗（窗口没焦点）时不动手
        k.ctl.windowFocusChanged(false);
        k.a.imports.handleShareIntent(new Intent(Updater.ACTION_UPDATE).putExtra("now", true)); k.settle();
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5));
        assertEquals(Updater.READY, k.u.state);
        k.ctl.windowFocusChanged(true);
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1000));
        assertEquals("停够 1.5 秒才开始", Updater.READY, k.u.state);
        k.until(() -> k.u.state == Updater.INSTALLING, "自动安装");
    }

    @Test public void historyRelaunchIsNotConsent() {
        Intent in = new Intent(Updater.ACTION_UPDATE).putExtra("now", true).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY);
        k.a.imports.handleShareIntent(in); k.settle();
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5));
        assertEquals(Updater.READY, k.u.state);
    }

    @Test public void replacedClearsAndToast() {
        Updater.prefs(k.a).edit().putLong("at", System.currentTimeMillis()).commit();
        try { Updater.file(k.a, "taken").createNewFile(); } catch (java.io.IOException e) { throw new AssertionError(e); }
        new Updater.Replaced().onReceive(k.a, new Intent(Intent.ACTION_MY_PACKAGE_REPLACED));
        assertFalse(UpdateKit.apk().exists()); assertFalse(UpdateKit.json().exists()); assertFalse(Updater.file(k.a, "taken").exists());
        assertEquals(MainActivity.class.getName(), shadowOf((android.app.Application) UpdateKit.app()).getNextStartedActivity().getComponent().getClassName());
        // 版本号变大后第一次启动提示一次
        Updater.prefs(k.a).edit().putLong("seen", 10).commit();
        ShadowToast.reset(); new Updater(k.a);
        assertTrue(ShadowToast.getTextOfLatestToast().startsWith("已更新到 "));
        ShadowToast.reset(); new Updater(k.a);
        assertNull(ShadowToast.getTextOfLatestToast());
    }
}
