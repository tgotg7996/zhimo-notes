package cn.zhimo.study;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 文件夹索引 filesDir/library.json。笔记内容只认 .zm：索引里没有的笔记显示在根目录，
 * 索引丢了最多丢分类。每次操作都重新读盘，不缓存，避免旧状态覆盖新状态。
 */
final class Shelf {
    static final int MAX_DEPTH = 20, COLORS = 7;
    /** 本进程里彻底删除过的笔记，任何迟到的自动保存都要跳过它们。 */
    static final Set<String> purged = Collections.synchronizedSet(new HashSet<String>());
    private static final Object LOCK = new Object();

    static final class Folder {
        String id, name, parent = "";
        int color;
        long time, gone;
        boolean trashed;
    }

    static final class Entry {
        String folder = "";
        long gone;
        boolean trashed;
    }

    static final class Index {
        final LinkedHashMap<String, Folder> folders = new LinkedHashMap<>();
        final LinkedHashMap<String, Entry> notes = new LinkedHashMap<>();

        /** 笔记所在文件夹，根目录为 ""。 */
        String folderOf(String note) {
            Entry e = notes.get(note);
            return e == null || !folders.containsKey(e.folder) ? "" : e.folder;
        }
        /** 文件夹本身和所有上级都没进回收站。 */
        boolean alive(String folder) {
            for (Folder f = folders.get(folder); f != null; f = folders.get(f.parent))
                if (f.trashed) return false;
            return folder.isEmpty() || folders.containsKey(folder);
        }
        boolean hidden(String note) {
            Entry e = notes.get(note);
            return e != null && (e.trashed || !alive(folderOf(note)));
        }
        /** 从根到该文件夹的路径。 */
        ArrayList<Folder> path(String folder) {
            ArrayList<Folder> out = new ArrayList<>();
            for (Folder f = folders.get(folder); f != null && out.size() <= folders.size(); f = folders.get(f.parent))
                out.add(0, f);
            return out;
        }
        boolean within(String folder, String ancestor) {
            for (Folder f : path(folder)) if (f.id.equals(ancestor)) return true;
            return false;
        }
        private int height(String folder) {
            int h = 0;
            for (Folder f : folders.values())
                if (f.parent.equals(folder)) h = Math.max(h, height(f.id));
            return h + 1;
        }
        boolean canMoveFolder(String folder, String target) {
            if (!folders.containsKey(folder) || !alive(target)) return false;
            return !within(target, folder) && path(target).size() + height(folder) <= MAX_DEPTH;
        }
        boolean canCreateIn(String parent) {
            return alive(parent) && path(parent).size() < MAX_DEPTH;
        }
        /** 跟着这个文件夹一起走的子文件夹和笔记；单独删除过的另算。 */
        void under(String folder, Collection<String> allNotes, Set<String> subFolders, Set<String> inside) {
            subFolders.add(folder);
            for (Folder f : folders.values())
                if (f.parent.equals(folder) && !f.trashed) under(f.id, allNotes, subFolders, inside);
            for (String id : allNotes) {
                Entry e = notes.get(id);
                if (e != null && !e.trashed && folderOf(id).equals(folder)) inside.add(id);
            }
        }
    }

    private interface Change { void run(Index index) throws IOException; }

    private final File main, backup, temp;

    Shelf(Context c) {
        File dir = c.getFilesDir();
        main = new File(dir, "library.json");
        backup = new File(dir, "library.json.bak");
        temp = new File(dir, "library.json.tmp");
    }

    Index read() {
        synchronized (LOCK) {
            Index index = parse(main);
            if (index == null) index = parse(backup);
            return index == null ? new Index() : index;
        }
    }

    private static Index parse(File file) {
        if (!file.isFile() || file.length() > (8L << 20)) return null;
        try {
            byte[] bytes = new byte[(int) file.length()];
            try (DataInputStream in = new DataInputStream(new FileInputStream(file))) {
                in.readFully(bytes);
            }
            JSONObject top = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            Index index = new Index();
            JSONArray folders = top.getJSONArray("folders");
            for (int i = 0; i < folders.length(); i++) {
                JSONObject o = folders.getJSONObject(i);
                Folder f = new Folder();
                f.id = o.getString("id");
                f.name = o.optString("name", "文件夹");
                f.parent = o.optString("parent", "");
                f.color = Math.max(0, Math.min(COLORS - 1, o.optInt("color")));
                f.time = o.optLong("time");
                f.gone = o.optLong("gone");
                f.trashed = o.optBoolean("trashed");
                if (!f.id.isEmpty()) index.folders.put(f.id, f);
            }
            JSONObject notes = top.getJSONObject("notes");
            for (Iterator<String> keys = notes.keys(); keys.hasNext(); ) {
                String id = keys.next();
                JSONObject o = notes.getJSONObject(id);
                Entry e = new Entry();
                e.folder = o.optString("folder", "");
                e.trashed = o.optBoolean("trashed");
                e.gone = o.optLong("gone");
                index.notes.put(id, e);
            }
            // 上级不存在或成环的文件夹一律回到根目录
            for (Folder f : index.folders.values()) {
                HashSet<String> seen = new HashSet<>();
                seen.add(f.id);
                for (String p = f.parent; !p.isEmpty(); p = index.folders.get(p).parent)
                    if (!index.folders.containsKey(p) || !seen.add(p)) {
                        f.parent = "";
                        break;
                    }
            }
            return index;
        } catch (Exception e) {
            return null;
        }
    }

    private void update(Change change) throws IOException {
        synchronized (LOCK) {
            Index index = read();
            change.run(index);
            write(index);
        }
    }

    private void write(Index index) throws IOException {
        try {
            JSONObject top = new JSONObject();
            JSONArray folders = new JSONArray();
            for (Folder f : index.folders.values())
                folders.put(new JSONObject().put("id", f.id).put("name", f.name).put("parent", f.parent)
                        .put("color", f.color).put("time", f.time).put("gone", f.gone).put("trashed", f.trashed));
            JSONObject notes = new JSONObject();
            for (Map.Entry<String, Entry> n : index.notes.entrySet())
                notes.put(n.getKey(), new JSONObject().put("folder", n.getValue().folder)
                        .put("trashed", n.getValue().trashed).put("gone", n.getValue().gone));
            top.put("v", 1).put("folders", folders).put("notes", notes);
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(top.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            // 只有完好的主文件才能顶替备份；坏文件另存一份
            if (main.exists() && !main.renameTo(parse(main) != null ? backup : new File(main.getPath() + ".broken")))
                throw new IOException("索引备份失败");
            if (!temp.renameTo(main)) throw new IOException("索引保存失败");
        } catch (org.json.JSONException e) {
            throw new IOException(e);
        } finally {
            temp.delete();
        }
    }

    private static Entry entry(Index index, String note) {
        Entry e = index.notes.get(note);
        if (e == null) index.notes.put(note, e = new Entry());
        return e;
    }

    private static void touch(Index index, String folder) {
        Folder f = index.folders.get(folder);
        if (f != null) f.time = System.currentTimeMillis();
    }

    String newFolder(String name, String parent, int color) throws IOException {
        Folder f = new Folder();
        f.id = UUID.randomUUID().toString();
        f.name = name;
        f.color = color;
        f.time = System.currentTimeMillis();
        update(index -> {
            if (!index.canCreateIn(parent)) throw new IOException("文件夹层级太深");
            f.parent = parent;
            index.folders.put(f.id, f);
        });
        return f.id;
    }

    void editFolder(String id, String name, int color) throws IOException {
        update(index -> {
            Folder f = index.folders.get(id);
            if (f == null) throw new IOException("文件夹不在了");
            f.name = name;
            f.color = color;
            f.time = System.currentTimeMillis();
        });
    }

    /** 把笔记放进文件夹；目标已不在时落到根目录。 */
    void place(String note, String folder) throws IOException {
        update(index -> {
            entry(index, note).folder = index.alive(folder) ? folder : "";
            touch(index, folder);
        });
    }

    void move(Collection<String> folders, Collection<String> notes, String target) throws IOException {
        update(index -> {
            if (!index.alive(target)) throw new IOException("目标文件夹不在了");
            for (String id : folders) {
                if (!index.canMoveFolder(id, target)) throw new IOException("不能移到这里");
                index.folders.get(id).parent = target;
            }
            for (String id : notes) entry(index, id).folder = target;
            touch(index, target);
        });
    }

    void trash(Collection<String> folders, Collection<String> notes) throws IOException {
        long now = System.currentTimeMillis();
        update(index -> {
            for (String id : folders) {
                Folder f = index.folders.get(id);
                if (f == null) continue;
                f.trashed = true;
                f.gone = now;
            }
            for (String id : notes) {
                Entry e = entry(index, id);
                e.trashed = true;
                e.gone = now;
            }
        });
    }

    /** 从回收站恢复；原位置已不在则回根目录。 */
    void restore(Collection<String> folders, Collection<String> notes) throws IOException {
        update(index -> {
            for (String id : folders) {
                Folder f = index.folders.get(id);
                if (f == null) continue;
                f.trashed = false;
                if (!index.alive(f.parent)) f.parent = "";
            }
            for (String id : notes) {
                Entry e = entry(index, id);
                e.trashed = false;
                if (!index.alive(e.folder)) e.folder = "";
            }
        });
    }

    /** 彻底删除后清掉索引项（笔记文件由调用方先删）。 */
    void forget(Collection<String> folders, Collection<String> notes) throws IOException {
        update(index -> {
            for (String id : notes) index.notes.remove(id);
            for (String id : folders) index.folders.remove(id);
        });
    }
}
