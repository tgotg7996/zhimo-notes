package cn.zhimo.study;

import android.app.AlertDialog;
import android.graphics.BitmapFactory;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 课件包：把各讲的课件截图按讲次放进当前导图，排在每一讲笔记的右边。
 * 包是一个 zip：slides.json 写明讲次、标题和图片顺序，其余是图片。格式见 docs/USER_GUIDE.md。
 */
final class Slides {
    static final String SUFFIX = ".slides.zip";
    /** 每页宽度、页间距、第一排离标题的距离（世界坐标）。 */
    private static final float WIDE = 480, GAP = 20, HEAD = 46;
    private static final int MAX_PAGES = 5000;
    private static final long MAX_JSON = 4L << 20, MAX_IMAGE = 32L << 20, MAX_TOTAL = 1L << 30;

    static final class Lesson {
        int episode;
        String title;
        final ArrayList<String> files = new ArrayList<>();
        Node node;
        final ArrayList<Item> pages = new ArrayList<>();
    }

    interface Progress { void at(int done); }

    private final MainActivity a;
    private boolean working;

    Slides(MainActivity a) { this.a = a; }

    /** 从文件选择器选的包：先拷到缓存目录再读。 */
    void pick(Uri uri) {
        File pack = new File(a.getCacheDir(), UUID.randomUUID() + SUFFIX);
        new Thread(() -> {
            try (InputStream in = a.getContentResolver().openInputStream(uri)) {
                copy(in, pack, MAX_TOTAL);
                a.ui.post(() -> open(pack));
            } catch (Exception e) {
                pack.delete();
                a.ui.post(() -> a.toast("无法读取这个文件"));
            }
        }).start();
    }

    /** 读清单、问一次、备份、放进当前笔记。pack 用完即删。 */
    void open(File pack) {
        if (working) { a.toast("正在放课件，请稍等"); return; }
        working = true;
        new Thread(() -> {
            try {
                ArrayList<Lesson> all = read(pack);
                a.ui.post(() -> ask(pack, all));
            } catch (Exception e) {
                a.ui.post(() -> stop(pack, "课件包无法识别或已损坏"));
            }
        }).start();
    }

    private void stop(File pack, String message) {
        working = false;
        pack.delete();
        if (message != null && !a.isDestroyed()) a.toast(message);
    }

    static ArrayList<Lesson> read(File pack) throws Exception {
        ArrayList<Lesson> all = new ArrayList<>();
        try (ZipFile zip = new ZipFile(pack)) {
            ZipEntry e = zip.getEntry("slides.json");
            if (e == null) throw new IOException("缺少清单");
            ByteArrayOutputStream text = new ByteArrayOutputStream();
            try (InputStream in = zip.getInputStream(e)) { copy(in, text, MAX_JSON); }
            JSONArray rows = new JSONObject(new String(text.toByteArray(), StandardCharsets.UTF_8)).getJSONArray("lessons");
            int pages = 0;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                Lesson l = new Lesson();
                l.episode = row.getInt("p");
                l.title = row.optString("title", "");
                JSONArray files = row.getJSONArray("images");
                for (int k = 0; k < files.length(); k++) {
                    String name = files.getString(k);
                    if (zip.getEntry(name) == null) throw new IOException("缺少图片");
                    l.files.add(name);
                }
                pages += files.length();
                if (pages > MAX_PAGES) throw new IOException("页数过多");
                if (l.episode > 0 && !l.files.isEmpty()) all.add(l);
            }
        }
        return all;
    }

    private void ask(File pack, ArrayList<Lesson> all) {
        if (a.isDestroyed() || a.isBlank()) { stop(pack, "先打开要放课件的笔记"); return; }
        Doc target = a.board.doc;
        ArrayList<Lesson> fits = match(target, all);
        int pages = 0;
        for (Lesson l : fits) pages += l.files.size();
        if (fits.isEmpty()) {
            stop(pack, null);
            new AlertDialog.Builder(a).setTitle("没有可放的课件")
                    .setMessage("「" + target.name + "」里没有对应的讲次，或者这些讲都已经放过课件。")
                    .setPositiveButton("知道了", null).show();
            return;
        }
        int total = pages;
        new AlertDialog.Builder(a).setTitle("放入课件")
                .setMessage("给「" + target.name + "」的 " + fits.size() + " 讲放入课件，共 " + total + " 页。\n\n"
                        + "课件排在每一讲节点和笔记的右边，收起这一讲时一起收起。原有笔记不动，放之前会自动备份，放完可以撤销。"
                        + (fits.size() < all.size() ? "\n\n另有 " + (all.size() - fits.size()) + " 讲在这份笔记里没有，或已经放过，会跳过。" : ""))
                .setNegativeButton("取消", (d, w) -> stop(pack, null))
                .setPositiveButton("放入", (d, w) -> install(pack, target, fits, total))
                .setOnCancelListener(d -> stop(pack, null)).show();
    }

    /** 笔记里有这一讲、并且还没放过课件的。 */
    static ArrayList<Lesson> match(Doc d, ArrayList<Lesson> all) {
        HashMap<Integer, Node> nodes = new HashMap<>();
        for (Node n : d.all()) if (n.episode > 0 && !nodes.containsKey(n.episode)) nodes.put(n.episode, n);
        ArrayList<Lesson> fits = new ArrayList<>();
        for (Lesson l : all) {
            l.node = nodes.remove(l.episode);
            boolean had = l.node == null;
            if (l.node != null) for (Node k : l.node.kids) had |= k.slides();
            if (!had) fits.add(l);
        }
        return fits;
    }

    private void install(File pack, Doc target, ArrayList<Lesson> fits, int total) {
        a.board.settleNow();
        Doc before = Store.snapshot(target);
        AlertDialog wait = new AlertDialog.Builder(a).setTitle("正在放入课件").setMessage("正在备份笔记…").setCancelable(false).show();
        new Thread(() -> {
            ArrayList<File> made = new ArrayList<>();
            try {
                backup(before);
                unpack(pack, fits, made, n -> {
                    if (n % 10 == 0) a.ui.post(() -> { if (wait.isShowing()) wait.setMessage(n + " / " + total + " 页"); });
                });
                a.ui.post(() -> {
                    if (a.isDestroyed()) { discard(made); stop(pack, null); return; }
                    wait.dismiss();
                    if (a.board.doc != target) { discard(made); stop(pack, "笔记已经切换，没有放入课件"); return; }
                    place(fits);
                    stop(pack, "已放入 " + total + " 页课件，展开一讲后往右看");
                });
            } catch (Exception | OutOfMemoryError e) {
                discard(made);
                a.ui.post(() -> {
                    if (!a.isDestroyed()) wait.dismiss();
                    stop(pack, "没有放入课件，请检查存储空间");
                });
            }
        }).start();
    }

    private static void discard(ArrayList<File> made) { for (File f : made) f.delete(); }

    /** 放课件之前的整份笔记，存在应用的外部目录里，电脑可以取走。 */
    private void backup(Doc d) throws Exception {
        File folder = a.getExternalFilesDir("backup");
        if (folder == null) throw new IOException("没有外部存储");
        folder.mkdirs();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        File out = new File(folder, "before-slides-" + stamp + ".zip");
        try (FileOutputStream f = new FileOutputStream(out)) {
            a.store.exportDoc(d, f);
            f.getFD().sync();
        } catch (Exception e) {
            out.delete();
            throw e;
        }
    }

    /** 图片拷进图片目录，算好每一页的位置。 */
    private void unpack(File pack, ArrayList<Lesson> fits, ArrayList<File> made, Progress progress) throws Exception {
        long total = 0;
        int done = 0;
        try (ZipFile zip = new ZipFile(pack)) {
            for (Lesson l : fits) {
                l.pages.clear();
                for (String name : l.files) {
                    File f = new File(a.store.images(), UUID.randomUUID() + ".img");
                    made.add(f);
                    try (InputStream in = zip.getInputStream(zip.getEntry(name))) { total += copy(in, f, MAX_IMAGE); }
                    if (total > MAX_TOTAL) throw new IOException("内容过大");
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(f.getPath(), o);
                    if (o.outWidth <= 0 || o.outHeight <= 0) throw new IOException("不是图片");
                    Item it = new Item();
                    it.kind = 3;
                    it.image = f.getName();
                    it.w = WIDE;
                    it.h = WIDE * o.outHeight / o.outWidth;
                    l.pages.add(it);
                    progress.at(++done);
                }
                arrange(l.pages);
            }
        }
    }

    /** 从左到右、从上到下排成横向的方阵，坐标相对课件节点。 */
    static void arrange(ArrayList<Item> pages) {
        int n = pages.size(), rows = n <= 4 ? 1 : n <= 10 ? 2 : n <= 18 ? 3 : (n + 5) / 6, cols = (n + rows - 1) / rows;
        float y = HEAD;
        for (int i = 0; i < n; i += cols) {
            float high = 0;
            for (int k = i; k < Math.min(n, i + cols); k++) {
                Item it = pages.get(k);
                it.x = (k - i) * (WIDE + GAP);
                it.y = y;
                it.update();
                high = Math.max(high, it.h);
            }
            y += high + GAP;
        }
    }

    /** 给每一讲挂上课件节点。只增加内容，一步可撤销。 */
    void place(ArrayList<Lesson> fits) {
        ArrayList<Node> decks = new ArrayList<>();
        ArrayList<Item> items = new ArrayList<>();
        for (Lesson l : fits) {
            Node deck = new Node(String.format(Locale.ROOT, "P%02d %s · %d 页", l.episode, l.title, l.pages.size()));
            deck.episode = Node.SLIDES;
            deck.parent = l.node;
            for (Item it : l.pages) it.owner = deck;
            decks.add(deck);
            items.addAll(l.pages);
        }
        a.board.addDecks(decks, items);
    }

    private static long copy(InputStream in, File f, long limit) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            copy(in, out, limit);
            out.getFD().sync();
        }
        return f.length();
    }

    private static void copy(InputStream in, OutputStream out, long limit) throws IOException {
        if (in == null) throw new IOException("无法读取");
        byte[] buffer = new byte[65536];
        long total = 0;
        for (int n; (n = in.read(buffer)) > 0; ) {
            total += n;
            if (total > limit) throw new IOException("文件过大");
            out.write(buffer, 0, n);
        }
    }
}
