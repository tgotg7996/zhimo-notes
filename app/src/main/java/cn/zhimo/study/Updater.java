package cn.zhimo.study;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * 自更新：Mac 把 update.apk、update.json 投到外部私有目录，枝墨校验、存好笔记后放一个 ready 文件，
 * Mac 看到就经 USB 覆盖安装（HyperOS 上不用点确认）。没人接手才用 PackageInstaller 会话自己装，那样系统会弹确认。
 */
class Updater {
    static final String ACTION_UPDATE = "cn.zhimo.study.UPDATE";
    static final String ACTION_STATUS = "cn.zhimo.study.INSTALL_STATUS";
    static final int HIDDEN = 0, READY = 1, SAVING = 2, INSTALLING = 3, CONFIRM = 4, FAILED = 5;
    static final long IDLE_MS = 1500, STUCK_MS = 90_000;
    /** 等 Mac 接手多久；接手后最多等它装多久。 */
    static final long MAC_WAIT_MS = 8000, MAC_BUSY_MS = 60_000;
    private static final long MAX_APK = 200L << 20;

    // 进程级：Activity 重建后仍要认得正在进行的安装
    static Updater current;
    static volatile int liveSession = -1;
    static volatile Intent confirm;
    static boolean later;

    static final class Info {
        String name, sha, json, note = "";
        File apk;
    }

    /** 安装包不合格，消息可以直接给用户看。 */
    static final class Reject extends Exception {
        Reject(String why) { super(why); }
    }

    private final MainActivity a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    int state = HIDDEN;
    private Info info;
    private String reason = "";
    private boolean wantNow;
    private long lastActive;

    FrameLayout layer;
    LinearLayout capsule;
    TextView head, sub, go, skip;

    private final Runnable idleTask = this::waitIdle;
    private final Runnable stuckTask = () -> {
        if (state == INSTALLING) fail("系统一直没回应");
    };

    Updater(MainActivity a) {
        this.a = a;
        current = this;
        buildViews();
        noteUpdated();
        if (liveSession != -1) set(confirm != null ? CONFIRM : INSTALLING);
        else background(() -> {
            abandonAll(a);
            file(a, "ready").delete();
        });
    }

    void destroy() {
        ui.removeCallbacksAndMessages(null);
        if (current == this) current = null;
    }

    /** 处理 UPDATE 意图；是它就返回 true。 */
    boolean handle(Intent in) {
        if (!ACTION_UPDATE.equals(in.getAction())) return false;
        // 从最近任务里重新进来时系统会重放旧意图，不能当成又同意了一次
        boolean now = in.getBooleanExtra("now", false)
                && (in.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0;
        in.setAction(Intent.ACTION_MAIN);
        later = false;
        check(now);
        return true;
    }

    void check(boolean now) {
        if (now) { wantNow = true; later = false; }
        if (busyInstalling()) return;
        background(() -> {
            Info found = null;
            String why = null;
            try {
                found = verify(a);
                if (found == null) why = "没有找到新版本";
            } catch (Reject e) {
                why = e.getMessage();
            } catch (Exception e) {
                why = "安装包读不出来";
            }
            Info f = found;
            String w = why;
            ui.post(() -> checked(f, w, now));
        });
    }

    private void checked(Info found, String why, boolean now) {
        if (a.isDestroyed() || busyInstalling()) return;
        if (found == null) {
            info = null;
            wantNow = false;
            ui.removeCallbacks(idleTask);
            set(HIDDEN);
            if (now) a.toast(why);
            return;
        }
        boolean same = info == null || info.sha.equals(found.sha);
        info = found;
        if (later) return;
        if (!(state == FAILED && same && !wantNow)) set(READY);
        if (wantNow) {
            lastActive = SystemClock.uptimeMillis();
            ui.removeCallbacks(idleTask);
            ui.post(idleTask);
        }
    }

    /** 停笔且没有弹窗约 1.5 秒后才开始。 */
    private void waitIdle() {
        if (!wantNow || a.isDestroyed() || info == null) return;
        long t = SystemClock.uptimeMillis();
        if (a.board.busy() || !a.hasWindowFocus()) lastActive = t;
        if (t - lastActive >= IDLE_MS) begin();
        else ui.postDelayed(idleTask, 100);
    }

    private boolean busyInstalling() {
        return state == SAVING || state == INSTALLING || state == CONFIRM;
    }

    /** 保存笔记，成功后建会话安装。 */
    void begin() {
        if (info == null || busyInstalling() || a.isDestroyed() || a.board.busy()) return;
        wantNow = false;
        ui.removeCallbacks(idleTask);
        Info target = info;
        save(SAVING, () -> {
            set(INSTALLING);
            ui.postDelayed(stuckTask, STUCK_MS);
            long since = SystemClock.uptimeMillis();
            background(() -> {
                // 进程随时会被系统换掉，标记必须同步写下
                prefs(a).edit().putString("sha", target.sha).putLong("at", System.currentTimeMillis()).commit();
                try (FileOutputStream out = new FileOutputStream(file(a, "ready"))) {
                    out.write(target.sha.getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    install(target);
                    return;
                }
                waitMac(target, since);
            });
        });
    }

    /**
     * io 线程。改名和删除都是原子的：Mac 把 ready 改名成 taken 就由它装，枝墨先删掉 ready 就由自己装，不会两边同时装。
     * Mac 装失败会删掉 taken，随即改由自己装。
     */
    private void waitMac(Info target, long since) {
        File ready = file(a, "ready"), taken = file(a, "taken");
        long waited = SystemClock.uptimeMillis() - since;
        boolean offered = ready.exists(), busy = taken.exists();
        if (busy && waited >= MAC_BUSY_MS) {
            ui.post(() -> {
                if (state == INSTALLING) fail("电脑那边没装完，看看数据线");
            });
        } else if (busy || offered && (waited < MAC_WAIT_MS || !ready.delete())) {
            ui.postDelayed(() -> {
                if (state == INSTALLING && !a.isDestroyed()) background(() -> waitMac(target, since));
            }, 400);
        } else install(target);
    }

    /** 主线程取快照，io 线程落盘；期间挡住画布，存成功才继续。 */
    private void save(int showing, Runnable next) {
        set(showing);
        a.ui.removeCallbacks(a.saveTask);
        boolean blank = a.isBlank();
        Doc copy;
        try {
            a.board.settleNow();
            copy = Store.snapshot(a.board.doc);
        } catch (RuntimeException e) {
            saveFailed();
            return;
        }
        if (!background(() -> {
            boolean ok = true;
            // 占位文档不是笔记，彻底删除过的也不能写回来
            try { if (!blank && !Shelf.purged.contains(copy.id)) a.store.save(copy); }
            catch (Exception | OutOfMemoryError e) { ok = false; }
            boolean saved = ok;
            ui.post(() -> {
                if (a.isDestroyed()) return;
                if (saved) next.run();
                else saveFailed();
            });
        })) saveFailed();
    }

    private void saveFailed() {
        drop();
        set(READY);
        a.toast("笔记没保存成功，先不更新");
        a.changed();
    }

    private void install(Info target) {
        PackageInstaller installer = a.getPackageManager().getPackageInstaller();
        int id = -1;
        try {
            Info fresh = verify(a);
            if (fresh == null || !fresh.sha.equals(target.sha)) throw new Reject("安装包刚换过，请再点一次");
            abandonAll(a);
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(a.getPackageName());
            params.setSize(fresh.apk.length());
            if (Build.VERSION.SDK_INT >= 31)
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            id = installer.createSession(params);
            liveSession = id;
            confirm = null;
            try (PackageInstaller.Session session = installer.openSession(id)) {
                try (InputStream in = new FileInputStream(fresh.apk);
                     OutputStream out = session.openWrite("base.apk", 0, fresh.apk.length())) {
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    byte[] buf = new byte[65536];
                    for (int n; (n = in.read(buf)) > 0; ) {
                        md.update(buf, 0, n);
                        out.write(buf, 0, n);
                    }
                    if (!hex(md.digest()).equals(target.sha)) throw new Reject("安装包刚换过，请再点一次");
                    session.fsync(out);
                }
                Intent status = new Intent(a, Result.class).setAction(ACTION_STATUS);
                PendingIntent done = PendingIntent.getBroadcast(a.getApplicationContext(), id, status,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
                session.commit(done.getIntentSender());
            }
        } catch (Exception e) {
            if (id != -1) abandon(installer, id);
            int failed = id;
            String why = e instanceof Reject ? e.getMessage()
                    : e instanceof IOException ? "写安装包出错，看看平板空间" : "系统不让装：" + brief(e.getMessage());
            ui.post(() -> {
                if (a.isDestroyed()) return;
                if (liveSession == failed) liveSession = -1;
                if (state == INSTALLING) fail(why);
            });
        }
    }

    /** 系统回话（主线程）。 */
    void status(int code, String message, Intent ask) {
        ui.removeCallbacks(stuckTask);
        if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            confirm = ask;
            set(CONFIRM);
            if (ask == null) fail("系统没给确认窗口");
            else if (a.hasWindowFocus()) showConfirm();
            return;
        }
        drop();
        if (code == PackageInstaller.STATUS_SUCCESS) set(HIDDEN);
        else if (code == PackageInstaller.STATUS_FAILURE_ABORTED) set(info != null ? READY : HIDDEN);
        else fail(explain(code, message));
        if (info == null) check(false);
    }

    static String explain(int code, String message) {
        switch (code) {
            case PackageInstaller.STATUS_FAILURE_STORAGE: return "平板空间不够，清一下再试";
            case PackageInstaller.STATUS_FAILURE_CONFLICT: return "和已装的版本冲突（签名或版本不对）";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: return "安装包和这台平板不兼容";
            case PackageInstaller.STATUS_FAILURE_INVALID: return "安装包坏了，让电脑重发一次";
            case PackageInstaller.STATUS_FAILURE_BLOCKED: return "被系统安全策略拦下了";
            default: return "系统没装上：" + brief(message);
        }
    }

    private static String brief(String s) {
        if (s == null || s.isEmpty()) return "没说原因";
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    private void showConfirm() {
        try {
            a.startActivity(new Intent(confirm));
        } catch (RuntimeException e) {
            fail("打不开系统确认窗口");
        }
    }

    /** 主按钮：更新 / 重试 / 再叫一次确认窗口。 */
    private void primary() {
        if (state == CONFIRM) {
            if (a.board.busy()) return;
            // 弹窗没出来的这段时间可能又写了字，先存一次
            Intent ask = confirm;
            save(SAVING, () -> {
                // 保存期间系统已经回话的话，以它为准
                if (liveSession == -1 || confirm != ask) return;
                set(CONFIRM);
                showConfirm();
            });
        } else if (info == null) check(true);
        else begin();
    }

    private void dismiss() {
        later = true;
        wantNow = false;
        ui.removeCallbacks(idleTask);
        drop();
        set(HIDDEN);
    }

    private void drop() {
        ui.removeCallbacks(stuckTask);
        int id = liveSession;
        liveSession = -1;
        confirm = null;
        // 不再等了就收回，免得 Mac 稍后在用户写字时装上
        background(() -> file(a, "ready").delete());
        if (id != -1) abandon(a.getPackageManager().getPackageInstaller(), id);
    }

    private void fail(String why) {
        drop();
        reason = why;
        set(FAILED);
    }

    private static void abandon(PackageInstaller installer, int id) {
        try { installer.abandonSession(id); } catch (RuntimeException ignored) { }
    }

    static void abandonAll(Context c) {
        try {
            PackageInstaller installer = c.getPackageManager().getPackageInstaller();
            for (PackageInstaller.SessionInfo s : installer.getMySessions()) abandon(installer, s.getSessionId());
        } catch (RuntimeException ignored) { }
    }

    private boolean background(Runnable r) {
        if (a.io.isShutdown()) return false;
        a.io.execute(r);
        return true;
    }

    // ---- 校验 ----

    static File dir(Context c) { return c.getExternalFilesDir("update"); }

    static File file(Context c, String name) { return new File(dir(c), name); }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("update", Context.MODE_PRIVATE); }

    static void clearFiles(Context c) {
        File dir = dir(c);
        if (dir == null) return;
        new File(dir, "update.json").delete();
        new File(dir, "update.apk").delete();
        new File(dir, "ready").delete();
        new File(dir, "taken").delete();
    }

    /** 没有投递（json 还没写完）返回 null；不合格则删掉两个文件并抛出原因。 */
    static Info verify(Context c) throws Exception {
        File dir = dir(c);
        if (dir == null) return null;
        File json = new File(dir, "update.json"), apk = new File(dir, "update.apk");
        if (!json.isFile()) return null;
        String text = null;
        try {
            text = read(json);
            Info info = new Info();
            info.json = text;
            info.apk = apk;
            try {
                JSONObject o = new JSONObject(text);
                o.getInt("code");
                info.name = o.getString("name");
                info.sha = o.getString("sha256").toLowerCase(Locale.ROOT);
                JSONArray notes = o.getJSONArray("notes");
                if (notes.length() > 0) info.note = notes.getString(0);
            } catch (JSONException e) {
                throw new Reject("更新说明文件坏了");
            }
            if (!apk.isFile()) throw new Reject("安装包不见了");
            if (apk.length() > MAX_APK || !sha256(apk).equals(info.sha)) throw new Reject("安装包没传完整");
            SharedPreferences p = prefs(c);
            PackageManager pm = c.getPackageManager();
            PackageInfo self = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            // 测试包版本号可能不变：这一份装过了就别再提示
            if (info.sha.equals(p.getString("sha", null)) && self.lastUpdateTime >= p.getLong("at", Long.MAX_VALUE))
                throw new Reject("这一版已经装过了");
            PackageInfo next = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (next == null) throw new Reject("安装包解析不了");
            if (!c.getPackageName().equals(next.packageName)) throw new Reject("安装包不是枝墨笔记");
            Set<String> mine = signers(self), theirs = signers(next);
            if (mine.isEmpty() || !mine.equals(theirs)) throw new Reject("安装包签名不对");
            long have = self.getLongVersionCode(), got = next.getLongVersionCode();
            if (got < have || got == have && !c.getPackageName().endsWith(".qa"))
                throw new Reject("版本没有比现在新");
            return info;
        } catch (Reject e) {
            // 校验途中电脑可能又投了新的一份，那就别删
            if (text == null || text.equals(read(json))) clearFiles(c);
            throw e;
        }
    }

    private static Set<String> signers(PackageInfo p) {
        HashSet<String> out = new HashSet<>();
        SigningInfo s = p.signingInfo;
        if (s != null && s.getApkContentsSigners() != null)
            for (Signature x : s.getApkContentsSigners()) out.add(x.toCharsString());
        return out;
    }

    private static String read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > 65536) break;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
        }
        return hex(md.digest());
    }

    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder();
        for (byte b : bytes) s.append(String.format(Locale.ROOT, "%02x", b & 255));
        return s.toString();
    }

    /** 版本号变大后的第一次启动提示一下；首次安装不提示。 */
    private void noteUpdated() {
        try {
            PackageInfo p = a.getPackageManager().getPackageInfo(a.getPackageName(), 0);
            SharedPreferences prefs = prefs(a);
            long code = p.getLongVersionCode(), seen = prefs.getLong("seen", 0);
            // 没有记录时：安装过后又覆盖过，说明是从没有自更新的旧版升上来的
            if (seen > 0 ? code > seen : p.lastUpdateTime > p.firstInstallTime)
                a.toast("已更新到 " + p.versionName);
            if (code != seen) prefs.edit().putLong("seen", code).apply();
        } catch (PackageManager.NameNotFoundException ignored) { }
    }

    // ---- 胶囊 ----

    private void buildViews() {
        layer = new FrameLayout(a);
        capsule = new LinearLayout(a);
        capsule.setGravity(Gravity.CENTER_VERTICAL);
        capsule.setPadding(a.dp(22), a.dp(10), a.dp(10), a.dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(a.dp(32));
        bg.setStroke(a.dp(1), 0xffe1e5ef);
        capsule.setBackground(bg);
        capsule.setElevation(a.dp(8));
        capsule.setClickable(true);

        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        head = text(words, 15, MainActivity.INK);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        sub = text(words, 12, 0xff6b7488);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-2, -2);
        wp.setMarginEnd(a.dp(12));
        capsule.addView(words, wp);
        go = button(MainActivity.BLUE, Color.WHITE, this::primary);
        skip = button(Color.WHITE, MainActivity.INK, this::dismiss);
        skip.setText("稍后");

        layer.addView(capsule, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        capsule.setVisibility(View.GONE);
        layer.setOnApplyWindowInsetsListener((v, in) -> {
            place();
            return in;
        });
        layer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) v.post(this::place);
        });
        a.addContentView(layer, new ViewGroup.LayoutParams(-1, -1));
    }

    /** 避开导航栏；窄窗口里压缩文字，别把按钮挤出去。 */
    private void place() {
        WindowInsets in = layer.getRootWindowInsets();
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) capsule.getLayoutParams();
        int bottom = a.dp(20) + (in == null ? 0 : in.getSystemWindowInsetBottom());
        if (p.bottomMargin != bottom) {
            p.bottomMargin = bottom;
            capsule.setLayoutParams(p);
        }
        if (layer.getWidth() > 0) {
            int max = Math.max(a.dp(120), Math.min(a.dp(380), layer.getWidth() - a.dp(220)));
            head.setMaxWidth(max);
            sub.setMaxWidth(max);
        }
    }

    private TextView text(LinearLayout parent, float size, int color) {
        TextView v = new TextView(a);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setSingleLine();
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setMaxWidth(a.dp(380));
        // 默认是 MATCH_PARENT，换字时宽度不会跟着变
        parent.addView(v, new LinearLayout.LayoutParams(-2, -2));
        return v;
    }

    private TextView button(int fill, int color, Runnable action) {
        TextView v = new TextView(a);
        v.setTextSize(14);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        v.setMinWidth(a.dp(64));
        v.setPadding(a.dp(14), 0, a.dp(14), 0);
        v.setBackground(a.toolbar.round(fill));
        ((GradientDrawable) v.getBackground()).setCornerRadius(a.dp(22));
        v.setOnClickListener(x -> action.run());
        capsule.addView(v, new LinearLayout.LayoutParams(-2, a.dp(44)));
        return v;
    }

    private void set(int next) {
        if (next == READY && info == null) next = HIDDEN;
        state = next;
        // 安装进行中挡住画布：快照之后写的字会随进程重启丢掉
        boolean block = busyInstalling();
        layer.setOnTouchListener(block ? (v, e) -> true : null);
        layer.setClickable(block);
        capsule.setVisibility(next == HIDDEN ? View.GONE : View.VISIBLE);
        if (next == HIDDEN) return;
        String title, line = "", action = null;
        if (next == READY) {
            title = "新版 " + info.name + " 已就绪";
            line = info.note;
            action = "更新";
        } else if (next == SAVING) {
            title = "正在保存笔记…";
        } else if (next == INSTALLING) {
            title = "正在更新，几秒后自动回来";
        } else if (next == CONFIRM) {
            title = "还差一步：在系统弹窗里点确认";
            line = "没看到弹窗就点「继续」";
            action = "继续";
        } else {
            title = "更新没成功";
            line = reason;
            action = "重试";
        }
        head.setText(title);
        sub.setText(line);
        sub.setVisibility(line.isEmpty() ? View.GONE : View.VISIBLE);
        go.setText(action);
        go.setVisibility(action == null ? View.GONE : View.VISIBLE);
        skip.setVisibility(action == null ? View.GONE : View.VISIBLE);
        capsule.setPadding(a.dp(22), a.dp(10), a.dp(action == null ? 22 : 10), a.dp(10));
        capsule.setMinimumHeight(a.dp(64));
    }

    // ---- 接收器 ----

    public static class Result extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent in) {
            int code = in.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            int id = in.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
            // 被放弃的旧会话也会回话，忽略
            if (liveSession != -1 && id != liveSession) return;
            Intent ask = in.getParcelableExtra(Intent.EXTRA_INTENT);
            String message = in.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            if (current != null && !current.a.isDestroyed()) {
                if (liveSession != -1) current.status(code, message, ask);
            } else if (code == PackageInstaller.STATUS_PENDING_USER_ACTION && ask != null) {
                liveSession = id;
                confirm = ask;
                // 在后台时系统可能拦截；下次打开枝墨还能从胶囊里点「继续」
                try { c.startActivity(new Intent(ask).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                catch (RuntimeException ignored) { }
            } else {
                liveSession = -1;
                confirm = null;
            }
        }
    }

    public static class Replaced extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent in) {
            if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(in.getAction())) return;
            clearFiles(c);
            // 只有自己发起的更新才拉回界面；电脑用 adb 装的不抢屏幕
            if (System.currentTimeMillis() - prefs(c).getLong("at", 0) > 5 * 60_000) return;
            try {
                c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException ignored) { }
        }
    }
}
