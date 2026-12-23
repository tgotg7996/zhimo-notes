package cn.zhimo.study;

import android.content.Context;
import android.system.Os;
import android.system.OsConstants;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

class Store {
    private static final int MAGIC = 0x5A4D4431, VERSION = 1;
    private static final int MAX_NODES = 100000, MAX_ITEMS = 500000, MAX_DEPTH = 200;
    private static final int MAX_STRING = 1 << 20, MAX_ITEM_FLOATS = 3000000, MAX_FLOATS = 24000000;
    private static final int MAX_ENTRIES = 5000;
    private static final long MAX_DOC = 256L << 20, MAX_IMAGE = 64L << 20, MAX_TOTAL = 1L << 30;
    private static final String COURSE_ID = "course";
    private static final String IMAGE_NAME = "[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}\\.img";

    private final Context context;
    private final File docs, pictures;

    Store(Context c) {
        context = c.getApplicationContext();
        docs = new File(context.getFilesDir(), "docs");
        pictures = new File(context.getFilesDir(), "images");
        docs.mkdirs();
        pictures.mkdirs();
    }

    File images() {
        pictures.mkdirs();
        return pictures;
    }

    synchronized Doc course() throws Exception {
        if (file(COURSE_ID, "").exists() || file(COURSE_ID, ".bak").exists()) return load(COURSE_ID);
        Doc course = template();
        course.id = COURSE_ID;
        save(course);
        return course;
    }
    Doc template() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream in = context.getAssets().open("course.json")) {
            copy(in, bytes, 32L << 20);
        }
        String text = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        Doc d = new Doc("王道操作系统 · 85 讲");

        d.roots.add(parse(new JSONArray(text),0));

        Node lesson = null;
        ArrayDeque<Node> queue = new ArrayDeque<>(d.roots);
        while (!queue.isEmpty()) {
            Node n = queue.remove();
            n.collapsed = !n.kids.isEmpty();
            if (lesson == null && n.episode == 15) lesson = n;
            queue.addAll(n.kids);
        }
        if (d.roots.size() == 1) d.roots.get(0).collapsed = false;
        if (lesson != null) {
            for (Node n = lesson.parent; n != null; n = n.parent) n.collapsed = false;
            queue.add(lesson);
            while (!queue.isEmpty()) {
                Node n = queue.remove();
                n.collapsed = false;
                queue.addAll(n.kids);
            }
        }
        return d;
    }

    private static Node parse(JSONArray row,int depth) throws Exception {
        if (depth > MAX_DEPTH) throw new IOException("课程深度异常");
        Node n = new Node(row.getString(0));
        n.episode = row.optInt(2,0);
        JSONArray kids = row.getJSONArray(1);
        for (int i=0;i<kids.length();i++) n.add(parse(kids.getJSONArray(i),depth+1));
        return n;
    }

    synchronized Doc load(String id) throws Exception {
        checkId(id);
        Exception failure = null;
        for (String suffix : new String[]{"", ".bak"}) {
            File f = file(id, suffix);
            if (!f.exists()) continue;
            try {
                Doc d = read(f);
                d.id = id;
                return d;
            } catch (IOException | RuntimeException e) {
                failure = e;
            }
        }
        throw new IOException("无法打开文件，主文件与备份均缺失或损坏", failure);
    }

    synchronized void save(Doc d) throws Exception {
        checkId(d.id);
        File target = file(d.id, ""), temp = file(d.id, ".tmp"), backup = file(d.id, ".bak");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                write(d, out);
                out.getFD().sync();
            }
            verify(temp);
            boolean good = false;
            if (target.exists()) {
                try {
                    verify(target);
                    good = true;
                } catch (IOException ignored) {
                    // 保留现有的完好备份，不用损坏文件覆盖
                }
            }
            if (good && !target.renameTo(backup)) throw new IOException("备份失败");
            if (!temp.renameTo(target)) throw new IOException("保存失败");
            try {
                FileDescriptor fd = Os.open(docs.getPath(), OsConstants.O_RDONLY, 0);
                try {
                    Os.fsync(fd);
                } finally {
                    Os.close(fd);
                }
            } catch (Exception ignored) {
                // 部分系统不支持目录同步
            }
        } finally {
            temp.delete();
        }
    }

    synchronized LinkedHashMap<String, String> list() {
        final HashMap<String, Long> times = new HashMap<>();
        File[] files = docs.listFiles();
        if (files != null) {
            for (File f : files) {
                String s = f.getName();
                if (!s.endsWith(".zm") && !s.endsWith(".zm.bak")) continue;
                String id = s.substring(0, s.indexOf(".zm"));
                Long old = times.get(id);
                times.put(id, old == null ? f.lastModified() : Math.max(old, f.lastModified()));
            }
        }
        ArrayList<String> ids = new ArrayList<>(times.keySet());
        Collections.sort(ids, new Comparator<String>() {
            public int compare(String a, String b) {
                return times.get(b).compareTo(times.get(a));
            }
        });
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        for (String id : ids) {
            for (String suffix : new String[]{"", ".bak"}) {
                try (DataInputStream in = new DataInputStream(new FileInputStream(file(id, suffix)))) {
                    if (in.readInt() != MAGIC || in.readInt() != VERSION) continue;
                    result.put(id, readString(in));
                    break;
                } catch (IOException ignored) {
                    // 尝试备份
                }
            }
        }
        return result;
    }

    /** 笔记最后保存时间。 */
    long modified(String id) {
        return Math.max(file(id, "").lastModified(), file(id, ".bak").lastModified());
    }

    synchronized void delete(String id) throws Exception {
        checkId(id);
        for (String suffix : new String[]{".tmp", ".bak", ""}) {
            File f = file(id, suffix);
            if (f.exists() && !f.delete()) throw new IOException("删除失败");
        }
    }

    synchronized void exportDoc(Doc d, OutputStream out) throws Exception {
        HashSet<String> names = new HashSet<>();
        for (Item it : d.items) {
            if (it.kind != 3) continue;
            if (it.image == null || !it.image.matches(IMAGE_NAME) || !new File(images(), it.image).isFile())
                throw new IOException("图片缺失，无法完整导出");
            names.add(it.image);
        }
        if (names.size() >= MAX_ENTRIES) throw new IOException("图片过多");
        ZipOutputStream zip = new ZipOutputStream(out);
        zip.putNextEntry(new ZipEntry("doc.zm"));
        write(d, zip);
        zip.closeEntry();
        long total = 0;
        for (String name : names) {
            zip.putNextEntry(new ZipEntry("images/" + name));
            try (InputStream in = new FileInputStream(new File(images(), name))) {
                total += copy(in, zip, MAX_IMAGE);
            }
            if (total > MAX_TOTAL - MAX_DOC) throw new IOException("备份内容过大");
            zip.closeEntry();
        }
        zip.finish();
        zip.flush();
    }

    synchronized Doc importDoc(InputStream in) throws Exception {
        File staging = new File(context.getFilesDir(), "import-" + UUID.randomUUID());
        if (!staging.mkdir()) throw new IOException("无法创建临时目录");
        ArrayList<File> installed = new ArrayList<>();
        boolean success = false;
        try {
            HashMap<String, String> names = new HashMap<>();
            File document = new File(staging, "doc.zm");
            ZipInputStream zip = new ZipInputStream(in);
            ZipEntry entry;
            long total = 0;
            int entries = 0;
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) throw new IOException("备份条目过多");
                String path = entry.getName();
                File output;
                long limit = MAX_IMAGE;
                if (path.equals("doc.zm") && !document.exists()) {
                    output = document;
                    limit = MAX_DOC;
                } else if (path.startsWith("images/") && path.substring(7).matches(IMAGE_NAME)
                        && !names.containsKey(path.substring(7))) {
                    String fresh = UUID.randomUUID() + ".img";
                    names.put(path.substring(7), fresh);
                    output = new File(staging, fresh);
                } else {
                    throw new IOException("备份包含无效条目");
                }
                try (FileOutputStream out = new FileOutputStream(output)) {
                    total += copy(zip, out, Math.min(limit, MAX_TOTAL - total));
                    out.getFD().sync();
                }
            }
            if (!document.exists()) throw new IOException("不是有效的导图备份");
            Doc d = read(document);
            d.id = UUID.randomUUID().toString();
            HashSet<String> used = new HashSet<>();
            for (Item it : d.items) {
                if (it.kind != 3) continue;
                String fresh = names.get(it.image);
                if (fresh == null) throw new IOException("备份缺少图片");
                it.image = fresh;
                used.add(fresh);
            }
            for (String name : used) {
                File destination = new File(images(), name);
                if (destination.exists() || !new File(staging, name).renameTo(destination))
                    throw new IOException("图片导入失败");
                installed.add(destination);
            }
            success = true;
            return d;
        } finally {
            if (!success) for (File f : installed) f.delete();
            File[] left = staging.listFiles();
            if (left != null) for (File f : left) f.delete();
            staging.delete();
        }
    }

    static Doc snapshot(Doc doc) {
        Doc d = new Doc(doc.name);
        d.id = doc.id;
        d.cx = doc.cx;
        d.cy = doc.cy;
        d.zoom = doc.zoom;
        IdentityHashMap<Node, Node> map = new IdentityHashMap<>();
        for (Node n : doc.roots) d.roots.add(copyNode(n, map));
        for (Item a : doc.items) {
            Item b = new Item(a.id);
            b.id = a.id;
            b.kind = a.kind;
            b.color = a.color;
            b.width = a.width;
            b.sensitivity = a.sensitivity;
            b.pts = a.pts;
            b.image = a.image;
            b.text = a.text;
            b.x = a.x;
            b.y = a.y;
            b.w = a.w;
            b.h = a.h;
            b.owner = map.get(a.owner);
            if (a.owner != null && b.owner == null) {
                b.owner = a.owner;
                b.rebind(null);
            } else if (a.bounds != null && b.bounds != null) {
                b.bounds.set(a.bounds);
            } else {
                b.update();
            }
            d.items.add(b);
        }
        return d;
    }

    private static Node copyNode(Node a, Map<Node, Node> map) {
        Node b = new Node(a.title,a.id);
        b.id = a.id;
        b.episode = a.episode;
        b.collapsed = a.collapsed;
        b.visible = a.visible;
        b.x = a.x;
        b.y = a.y;
        b.w = a.w;
        b.h = a.h;
        b.rx = a.rx;
        b.ry = a.ry;
        b.color = a.color;
        for (Node k : a.kids) b.add(copyNode(k, map));
        b.depth = a.depth;
        map.put(a, b);
        return b;
    }

    private File file(String id, String suffix) {
        return new File(docs, id + ".zm" + suffix);
    }

    private static void checkId(String id) throws IOException {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}")) throw new IOException("无效的文件编号");
    }

    private static long copy(InputStream in, OutputStream out, long limit) throws IOException {
        byte[] buffer = new byte[65536];
        long total = 0;
        int n;
        while ((n = in.read(buffer)) != -1) {
            total += n;
            if (total > limit) throw new IOException("文件过大");
            out.write(buffer, 0, n);
        }
        return total;
    }

    private static void write(Doc d, OutputStream target) throws IOException {
        CheckedOutputStream checked = new CheckedOutputStream(target, new CRC32());
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(checked, 65536));
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        writeString(out, d.name);
        out.writeFloat(d.cx);
        out.writeFloat(d.cy);
        out.writeFloat(d.zoom);
        if (d.roots.size() > MAX_NODES || d.items.size() > MAX_ITEMS) throw new IOException("内容超出上限");
        int[] count = {0};
        out.writeInt(d.roots.size());
        for (Node n : d.roots) writeNode(out, n, 0, count);
        out.writeInt(d.items.size());
        ByteBuffer buffer = ByteBuffer.allocate(65536);
        long floats = 0;
        for (Item it : d.items) {
            writeString(out, it.id);
            writeString(out, it.owner == null ? "" : it.owner.id);
            out.writeInt(it.kind);
            out.writeInt(it.color);
            for (float v : new float[]{it.width, it.sensitivity, it.x, it.y, it.w, it.h}) out.writeFloat(v);
            writeString(out, it.kind == 4 ? (it.text == null ? "" : it.text) : (it.image == null ? "" : it.image));
            int length = it.pts == null ? 0 : it.pts.length;
            floats += length;
            if (length > MAX_ITEM_FLOATS || floats > MAX_FLOATS) throw new IOException("笔迹超出上限");
            out.writeInt(length);
            for (int i = 0; i < length; ) {
                int n = Math.min(16384, length - i);
                buffer.clear();
                buffer.asFloatBuffer().put(it.pts, i, n);
                out.write(buffer.array(), 0, n * 4);
                i += n;
            }
        }
        out.flush();
        long crc = checked.getChecksum().getValue();
        out.writeLong(crc);
        out.flush();
    }

    private static void writeNode(DataOutputStream out, Node n, int depth, int[] count) throws IOException {
        if (depth > MAX_DEPTH || ++count[0] > MAX_NODES) throw new IOException("节点超出上限");
        writeString(out, n.id);
        writeString(out, n.title);
        out.writeInt(n.episode);
        out.writeBoolean(n.collapsed);
        for (float v : new float[]{n.x, n.y, n.w, n.h, n.rx, n.ry}) out.writeFloat(v);
        out.writeInt(n.color);
        out.writeInt(n.kids.size());
        for (Node k : n.kids) writeNode(out, k, depth + 1, count);
    }

    private static void writeString(DataOutputStream out, String s) throws IOException {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_STRING) throw new IOException("文字过长");
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readString(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_STRING) throw new IOException("文字长度无效");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void verify(File f) throws IOException {
        long remaining = f.length() - 8;
        if (remaining < 8 || f.length() > MAX_DOC) throw new IOException("文件大小无效");
        CRC32 crc = new CRC32();
        byte[] buffer = new byte[65536];
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
            while (remaining > 0) {
                int n = (int) Math.min(buffer.length, remaining);
                in.readFully(buffer, 0, n);
                crc.update(buffer, 0, n);
                remaining -= n;
            }
            if (in.readLong() != crc.getValue()) throw new IOException("文件校验失败");
        }
    }

    private static Doc read(File f) throws IOException {
        verify(f);
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 65536))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) throw new IOException("不支持的文件格式");
            Doc d = new Doc(readString(in));
            d.roots.clear();
            d.items.clear();
            d.cx = number(in);
            d.cy = number(in);
            d.zoom = Math.max(0, number(in));
            HashMap<String, Node> nodes = new HashMap<>();
            int rootCount = count(in, MAX_NODES);
            for (int i = 0; i < rootCount; i++) d.roots.add(readNode(in, 0, nodes));
            int itemCount = count(in, MAX_ITEMS);
            byte[] buffer = new byte[65536];
            long floats = 0;
            for (int i = 0; i < itemCount; i++) {
                Item it = new Item();
                it.id = readString(in);
                String owner = readString(in);
                it.owner = nodes.get(owner);
                if (owner.length() > 0 && it.owner == null) throw new IOException("归属节点缺失");
                it.kind = in.readInt();
                if (it.kind < 0 || it.kind > 4) throw new IOException("元素类型无效");
                it.color = in.readInt();
                it.width = number(in);
                it.sensitivity = number(in);
                it.x = number(in);
                it.y = number(in);
                it.w = number(in);
                it.h = number(in);
                String payload = readString(in);
                if (it.kind == 3) {
                    if (!payload.matches(IMAGE_NAME)) throw new IOException("图片名称无效");
                    it.image = payload;
                } else if (it.kind == 4) {
                    it.text = payload;
                } else {
                    it.image = payload.length() == 0 ? null : payload;
                }
                int length = count(in, MAX_ITEM_FLOATS);
                floats += length;
                if (length % 3 != 0 || floats > MAX_FLOATS) throw new IOException("笔迹数据无效");
                it.pts = new float[length];
                for (int p = 0; p < length; ) {
                    int n = Math.min(16384, length - p);
                    in.readFully(buffer, 0, n * 4);
                    ByteBuffer.wrap(buffer, 0, n * 4).asFloatBuffer().get(it.pts, p, n);
                    p += n;
                }
                for (int p = 0; p < length; p++) {
                    if (Float.isNaN(it.pts[p]) || Float.isInfinite(it.pts[p])) throw new IOException("坐标无效");
                }
                it.update();
                d.items.add(it);
            }
            return d;
        }
    }

    private static Node readNode(DataInputStream in, int depth, Map<String, Node> nodes) throws IOException {
        if (depth > MAX_DEPTH || nodes.size() >= MAX_NODES) throw new IOException("节点超出上限");
        String id = readString(in);
        Node n = new Node(readString(in));
        n.id = id;
        if (nodes.put(id, n) != null) throw new IOException("节点编号重复");
        n.episode = in.readInt();
        n.collapsed = in.readBoolean();
        n.x = number(in);
        n.y = number(in);
        n.w = number(in);
        n.h = number(in);
        n.rx = number(in);
        n.ry = number(in);
        n.color = in.readInt();
        n.depth = depth;
        int kids = count(in, MAX_NODES);
        for (int i = 0; i < kids; i++) {
            Node k = readNode(in, depth + 1, nodes);
            n.add(k);
            k.depth = depth + 1;
        }
        return n;
    }

    private static int count(DataInputStream in, int max) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > max) throw new IOException("数量无效");
        return n;
    }

    private static float number(DataInputStream in) throws IOException {
        float v = in.readFloat();
        if (Float.isNaN(v) || Float.isInfinite(v)) throw new IOException("数值无效");
        return v;
    }
}
