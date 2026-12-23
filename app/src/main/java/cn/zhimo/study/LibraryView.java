package cn.zhimo.study;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/** 全屏文件界面：文件夹 + 笔记封面网格。磁盘操作都走 a.io。 */
final class LibraryView extends FrameLayout {
    private static final int BLUE = MainActivity.BLUE, INK = MainActivity.INK;
    private static final String ROOT = "我的笔记";

    private static final class Entry {
        boolean folder, current;
        String id, name, sub;
        int color, count;
        long time, gone;
        String key() { return (folder ? "f:" : "n:") + id; }
    }

    private static final class Data {
        Shelf.Index index = new Shelf.Index();
        LinkedHashMap<String, String> names = new LinkedHashMap<>();
        HashMap<String, Long> times = new HashMap<>();
    }

    private final MainActivity a;
    private Data data = new Data();
    private final ArrayList<Entry> entries = new ArrayList<>();
    private final LinkedHashSet<String> selected = new LinkedHashSet<>();
    private String folder = "";
    private boolean open, searching, trash, opening, loaded;
    private MainActivity.DocAction picking;
    private int serial;

    private final LinearLayout column, bar, searchRow, crumbRow, actions, empty;
    private final EditText query;
    private final TextView emptyText;
    private final ImageView emptyIcon, fab;
    private final Grid grid;
    private final Adapter adapter = new Adapter();

    private final LruCache<String, Bitmap> covers = new LruCache<String, Bitmap>(48 << 10) {
        @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount() / 1024; }
    };
    private final HashSet<String> decoding = new HashSet<>(), coverless = new HashSet<>();

    LibraryView(MainActivity activity) {
        super(activity);
        a = activity;
        setBackgroundColor(Color.WHITE);
        setClickable(true);
        setVisibility(GONE);

        column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        addView(column, new LayoutParams(-1, -1));

        bar = row();
        column.addView(bar, new LinearLayout.LayoutParams(-1, dp(64)));
        searchRow = row();
        ImageView leave = Pop.icon(a, Art.BACK, INK, "返回");
        leave.setOnClickListener(v -> back());
        searchRow.addView(leave, square(48));
        query = Pop.field(a, "", "搜索笔记和文件夹");
        query.setSelectAllOnFocus(false);
        query.setContentDescription("搜索框");
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) { }
            @Override public void onTextChanged(CharSequence s, int x, int y, int z) { if (searching) rebuild(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(0, dp(44), 1);
        wide.setMargins(dp(6), 0, dp(8), 0);
        searchRow.addView(query, wide);
        ImageView clear = Pop.icon(a, Art.CLOSE, Pop.GRAY, "清除搜索");
        clear.setOnClickListener(v -> query.setText(""));
        searchRow.addView(clear, square(48));
        column.addView(searchRow, new LinearLayout.LayoutParams(-1, dp(64)));

        crumbRow = row();
        crumbRow.setPadding(dp(20), 0, dp(20), 0);
        column.addView(crumbRow, new LinearLayout.LayoutParams(-1, dp(44)));

        FrameLayout body = new FrameLayout(a);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        grid = new Grid(a);
        grid.setAdapter(adapter);
        body.addView(grid, new LayoutParams(-1, -1));

        empty = new LinearLayout(a);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(24), 0, dp(24), dp(96));
        emptyIcon = new ImageView(a);
        empty.addView(emptyIcon, new LinearLayout.LayoutParams(dp(96), dp(96)));
        emptyText = Pop.text(a, "", 15, Pop.GRAY);
        emptyText.setGravity(Gravity.CENTER);
        emptyText.setPadding(0, dp(10), 0, 0);
        empty.addView(emptyText);
        body.addView(empty, new LayoutParams(-1, -1));

        fab = new ImageView(a);
        fab.setImageDrawable(new Art.Icon(Art.PLUS, Color.WHITE, dp(26)));
        fab.setScaleType(ImageView.ScaleType.CENTER);
        fab.setBackground(new Art.Card(BLUE, dp(12), dp(28), dp(8)));
        fab.setContentDescription("新建");
        fab.setOnClickListener(v -> addMenu());
        LayoutParams at = new LayoutParams(dp(80), dp(80), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        at.bottomMargin = dp(12);
        addView(fab, at);

        actions = new LinearLayout(a);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.setBackground(new Art.Card(Color.WHITE, dp(14), dp(28), dp(10)));
        actions.setPadding(dp(26), dp(18), dp(20), dp(18));
        actions.setClickable(true);
        LayoutParams low = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        low.bottomMargin = dp(10);
        addView(actions, low);
    }

    private int dp(float v) { return a.dp(v); }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), 0, dp(16), 0);
        return r;
    }

    private LinearLayout.LayoutParams square(int size) {
        return new LinearLayout.LayoutParams(dp(size), dp(size));
    }

    // ---- 打开与返回 ----

    boolean isOpen() { return open; }

    void show(String at, boolean animate) {
        folder = at;
        picking = null;
        reveal(animate);
    }

    /** 挑一个别的笔记（并排合并用）。 */
    void pick(String at, MainActivity.DocAction then) {
        folder = at;
        picking = then;
        reveal(true);
    }

    private void reveal(boolean animate) {
        open = true;
        opening = searching = trash = false;
        selected.clear();
        query.setText("");
        animate().cancel();
        setVisibility(VISIBLE);
        rebuild();
        grid.setSelection(0);
        refresh();
        if (animate) {
            setAlpha(0);
            animate().alpha(1).setDuration(180).withEndAction(this::coverBoard);
        } else {
            setAlpha(1);
            coverBoard();
        }
    }

    private void coverBoard() {
        if (open) a.main.setVisibility(INVISIBLE);
    }

    void hide() {
        if (!open || a.isBlank()) return;
        open = false;
        picking = null;
        hideKeys();
        Pop.closeAll(a);
        a.main.setVisibility(VISIBLE);
        animate().cancel();
        animate().alpha(0).setDuration(180).withEndAction(() -> {
            if (!open) setVisibility(GONE);
        });
        a.toolbar.status();
    }

    private void hideKeys() {
        InputMethodManager keys = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keys != null && getWindowToken() != null) keys.hideSoftInputFromWindow(getWindowToken(), 0);
    }

    /** 返回键：搜索 → 多选 → 回收站 / 上级文件夹 → 回到笔记。到头了返回 false。 */
    boolean back() {
        if (searching) {
            searching = false;
            hideKeys();
            query.setText("");
            rebuild();
        } else if (!selected.isEmpty()) {
            selected.clear();
            updateChrome();
            marks();
        } else if (trash) {
            trash = false;
            rebuild();
        } else if (!folder.isEmpty()) {
            ArrayList<Shelf.Folder> path = data.index.path(folder);
            enter(path.size() < 2 ? "" : path.get(path.size() - 2).id);
        } else if (!a.isBlank()) {
            hide();
        } else return false;
        return true;
    }

    private void enter(String id) {
        folder = id;
        trash = false;
        if (searching) {
            searching = false;
            hideKeys();
            query.setText("");
        }
        selected.clear();
        rebuild();
        grid.setSelection(0);
    }

    // ---- 数据 ----

    private <T> void work(Callable<T> job, Consumer<T> then) {
        if (a.io.isShutdown()) return;
        a.io.execute(() -> {
            T result;
            try {
                result = job.call();
            } catch (Exception e) {
                a.ui.post(() -> {
                    if (a.isDestroyed()) return;
                    opening = false;
                    a.toast(e instanceof IOException && e.getMessage() != null ? e.getMessage() : "操作没有完成");
                    refresh();
                });
                return;
            }
            a.ui.post(() -> {
                if (!a.isDestroyed()) then.accept(result);
            });
        });
    }

    void refresh() {
        if (!open) return;
        int mine = ++serial;
        work(() -> {
            Data d = new Data();
            d.names = a.store.list();
            d.index = a.shelf.read();
            for (String id : d.names.keySet()) d.times.put(id, a.store.modified(id));
            return d;
        }, d -> {
            if (mine != serial) return;
            data = d;
            loaded = true;
            if (!folder.isEmpty() && (!d.index.folders.containsKey(folder) || !d.index.alive(folder))) folder = "";
            rebuild();
        });
    }

    private Entry folderEntry(Shelf.Folder f, Map<String, Integer> counts) {
        Entry e = new Entry();
        e.folder = true;
        e.id = f.id;
        e.name = f.name;
        e.color = f.color;
        e.time = f.time;
        e.gone = f.gone;
        Integer n = counts.get(f.id);
        e.count = n == null ? 0 : n;
        return e;
    }

    private Entry noteEntry(String id) {
        Entry e = new Entry();
        e.id = id;
        e.name = data.names.get(id);
        Long t = data.times.get(id);
        e.time = t == null ? 0 : t;
        Shelf.Entry kept = data.index.notes.get(id);
        e.gone = kept == null ? 0 : kept.gone;
        e.current = !a.isBlank() && id.equals(a.board.doc.id);
        if (e.current) e.name = a.board.doc.name;
        return e;
    }

    private String pathName(String id) {
        StringBuilder s = new StringBuilder(ROOT);
        for (Shelf.Folder f : data.index.path(id)) s.append(" › ").append(f.name);
        return s.toString();
    }

    private Map<String, Integer> counts() {
        HashMap<String, Integer> counts = new HashMap<>();
        for (Shelf.Folder f : data.index.folders.values())
            if (!f.trashed) counts.merge(f.parent, 1, Integer::sum);
        for (String id : data.names.keySet()) {
            Shelf.Entry e = data.index.notes.get(id);
            if (e == null || !e.trashed) counts.merge(data.index.folderOf(id), 1, Integer::sum);
        }
        return counts;
    }

    private boolean byName() {
        return a.getPreferences(Context.MODE_PRIVATE).getBoolean("libraryByName", false);
    }

    private void rebuild() {
        Shelf.Index index = data.index;
        ArrayList<Entry> folders = new ArrayList<>(), notes = new ArrayList<>();
        Map<String, Integer> counts = counts();
        String q = query.getText().toString().trim().toLowerCase(Locale.ROOT);
        for (Shelf.Folder f : index.folders.values()) {
            boolean show;
            if (searching) show = !q.isEmpty() && index.alive(f.id) && f.name.toLowerCase(Locale.ROOT).contains(q);
            else if (trash) show = f.trashed;
            else show = !f.trashed && f.parent.equals(folder);
            if (!show) continue;
            Entry e = folderEntry(f, counts);
            if (searching) e.sub = pathName(f.parent);
            folders.add(e);
        }
        for (Map.Entry<String, String> n : data.names.entrySet()) {
            String id = n.getKey();
            Shelf.Entry kept = index.notes.get(id);
            boolean show;
            if (searching) show = !q.isEmpty() && !index.hidden(id) && n.getValue().toLowerCase(Locale.ROOT).contains(q);
            else if (trash) show = kept != null && kept.trashed;
            else show = (kept == null || !kept.trashed) && index.folderOf(id).equals(folder);
            if (!show || picking != null && id.equals(a.board.doc.id)) continue;
            Entry e = noteEntry(id);
            if (searching) e.sub = pathName(index.folderOf(id));
            notes.add(e);
        }
        Collator collator = Collator.getInstance(Locale.CHINA);
        Comparator<Entry> order = trash ? (x, y) -> Long.compare(y.gone, x.gone)
                : byName() ? (x, y) -> collator.compare(x.name, y.name)
                : (x, y) -> Long.compare(y.time, x.time);
        folders.sort(order);
        notes.sort(order);
        entries.clear();
        entries.addAll(folders);
        entries.addAll(notes);
        HashSet<String> present = new HashSet<>();
        for (Entry e : entries) present.add(e.key());
        if (!data.names.isEmpty() || !index.folders.isEmpty()) selected.retainAll(present);
        adapter.notifyDataSetChanged();
        updateChrome();
    }

    // ---- 顶栏与底部 ----

    private void updateChrome() {
        boolean selecting = !selected.isEmpty();
        bar.setVisibility(searching ? GONE : VISIBLE);
        searchRow.setVisibility(searching ? VISIBLE : GONE);
        crumbRow.setVisibility(picking != null && !searching ? VISIBLE : GONE);
        bar.removeAllViews();
        crumbRow.removeAllViews();
        boolean atTop = folder.isEmpty() && !trash && picking == null && a.isBlank();
        ImageView back = Pop.icon(a, Art.BACK, INK, "返回");
        back.setOnClickListener(v -> back());
        back.setVisibility(atTop ? INVISIBLE : VISIBLE);
        bar.addView(back, new LinearLayout.LayoutParams(dp(atTop ? 14 : 48), dp(48)));

        if (trash || picking != null) {
            TextView title = Pop.text(a, trash ? "回收站" : "选一个笔记合并到右侧", 20, INK);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setPadding(dp(6), 0, 0, 0);
            bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            if (picking != null) crumbs(crumbRow, false);
        } else {
            HorizontalScrollView scroll = new HorizontalScrollView(a);
            scroll.setHorizontalScrollBarEnabled(false);
            LinearLayout path = new LinearLayout(a);
            path.setGravity(Gravity.CENTER_VERTICAL);
            crumbs(path, true);
            scroll.addView(path);
            bar.addView(scroll, new LinearLayout.LayoutParams(0, -2, 1));
            scroll.post(() -> scroll.scrollTo(path.getWidth(), 0));
        }

        if (trash) {
            if (!entries.isEmpty()) {
                TextView clear = Pop.pill(a, "清空", 0xfffdeeee, Pop.RED);
                clear.setOnClickListener(v -> purge(new ArrayList<>(entries), "清空回收站"));
                bar.addView(clear, new LinearLayout.LayoutParams(-2, dp(40)));
            }
        } else {
            ImageView search = Pop.icon(a, Art.SEARCH, INK, "搜索");
            search.setOnClickListener(v -> {
                searching = true;
                selected.clear();
                rebuild();
                Pop.focus(a, query);
            });
            bar.addView(search, square(48));
            TextView sort = Pop.text(a, byName() ? "名称" : "最近", 14, INK);
            sort.setGravity(Gravity.CENTER);
            sort.setCompoundDrawablesWithIntrinsicBounds(new Art.Icon(Art.SORT, INK, dp(20)), null, null, null);
            sort.setCompoundDrawablePadding(dp(6));
            sort.setPadding(dp(12), 0, dp(12), 0);
            sort.setBackground(Pop.press(a, 0, 22));
            sort.setContentDescription("排序");
            sort.setOnClickListener(v -> Pop.menu(a, v,
                    new Pop.Row(byName() ? -1 : Art.CHECK, "最近", () -> sortBy(false)),
                    new Pop.Row(byName() ? Art.CHECK : -1, "名称", () -> sortBy(true))));
            bar.addView(sort, new LinearLayout.LayoutParams(-2, dp(48)));
            if (picking == null) {
                ImageView bin = Pop.icon(a, Art.TRASH, INK, "回收站");
                bin.setOnClickListener(v -> {
                    trash = true;
                    selected.clear();
                    rebuild();
                    grid.setSelection(0);
                });
                bar.addView(bin, square(48));
            }
        }

        fab.setVisibility(!selecting && !trash && !searching && picking == null ? VISIBLE : GONE);
        actions.setVisibility(selecting ? VISIBLE : GONE);
        actions.removeAllViews();
        if (selecting) {
            TextView count = Pop.text(a, "已选 " + selected.size() + " 项", 15, INK);
            count.setTypeface(Typeface.DEFAULT_BOLD);
            count.setPadding(0, 0, dp(18), 0);
            actions.addView(count);
            action(Art.MOVE, "移动到", BLUE, () -> movePanel(picked(true), picked(false)));
            action(Art.TRASH, "删除", Pop.RED, () -> trashItems(picked(true), picked(false)));
            action(Art.CLOSE, "取消", Pop.GRAY, this::back);
        }

        String hint = null;
        if (entries.isEmpty() && loaded) {
            if (searching) hint = query.getText().toString().trim().isEmpty() ? "输入名字来找笔记和文件夹"
                    : "没找到「" + query.getText().toString().trim() + "」";
            else if (trash) hint = "回收站是空的";
            else if (picking != null) hint = "这里没有可以合并的笔记";
            else hint = "这里还是空的，点下面的 ＋ 新建";
        }
        empty.setVisibility(hint == null ? GONE : VISIBLE);
        if (hint != null) {
            emptyText.setText(hint);
            emptyIcon.setImageDrawable(new Art.Icon(searching ? Art.SEARCH : trash ? Art.TRASH : Art.FOLDER,
                    0xffc3cde4, dp(72)));
        }
    }

    private void action(int icon, String label, int color, Runnable run) {
        TextView v = Pop.text(a, label, 15, color);
        v.setGravity(Gravity.CENTER);
        v.setCompoundDrawablesWithIntrinsicBounds(new Art.Icon(icon, color, dp(20)), null, null, null);
        v.setCompoundDrawablePadding(dp(6));
        v.setPadding(dp(14), 0, dp(14), 0);
        v.setBackground(Pop.press(a, 0, 20));
        v.setContentDescription(label);
        v.setOnClickListener(x -> run.run());
        actions.addView(v, new LinearLayout.LayoutParams(-2, dp(44)));
    }

    private void crumbs(LinearLayout into, boolean large) {
        ArrayList<Shelf.Folder> path = data.index.path(folder);
        for (int i = -1; i < path.size(); i++) {
            String id = i < 0 ? "" : path.get(i).id, name = i < 0 ? ROOT : path.get(i).name;
            boolean last = i == path.size() - 1;
            if (i >= 0) {
                ImageView arrow = new ImageView(a);
                arrow.setImageDrawable(new Art.Icon(Art.RIGHT, 0xffa5adc0, dp(16)));
                into.addView(arrow);
            }
            TextView v = Pop.text(a, name, large ? (last ? 20 : 16) : (last ? 15 : 14), last ? INK : Pop.GRAY);
            if (last) v.setTypeface(Typeface.DEFAULT_BOLD);
            v.setSingleLine();
            v.setEllipsize(TextUtils.TruncateAt.END);
            v.setMaxWidth(dp(220));
            v.setGravity(Gravity.CENTER);
            v.setPadding(dp(8), 0, dp(8), 0);
            v.setBackground(Pop.press(a, 0, 10));
            v.setContentDescription("目录 " + name);
            v.setOnClickListener(x -> enter(id));
            v.setOnDragListener((x, event) -> drop(x, event, id));
            into.addView(v, new LinearLayout.LayoutParams(-2, dp(40)));
        }
    }

    private void sortBy(boolean name) {
        a.getPreferences(Context.MODE_PRIVATE).edit().putBoolean("libraryByName", name).apply();
        rebuild();
    }

    // ---- 网格 ----

    private final class Grid extends GridView {
        int column = a.dp(168), object = a.dp(140);

        Grid(Context c) {
            super(c);
            setSelector(new android.graphics.drawable.ColorDrawable(0));
            setVerticalSpacing(dp(14));
            setStretchMode(NO_STRETCH);
            setClipToPadding(false);
            setVerticalScrollBarEnabled(false);
        }

        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            if (width > 0) {
                // 图形左右边缘距屏幕 28dp，列宽随屏幕自适应
                int margin = dp(28), n = Math.max(2, Math.round((width - 2f * margin) / dp(168)));
                int obj = Math.min(dp(140), (width - 2 * margin) / n - dp(14));
                // 列数少时不让两列离得太开，整体居中
                int col = Math.min(obj + 2 * margin, (width - 2 * margin - obj) / (n - 1));
                int pad = Math.max(0, (width - n * col) / 2);
                if (col != column || n != getNumColumns()) {
                    column = col;
                    object = obj;
                    setNumColumns(n);
                    setColumnWidth(col);
                    setPadding(pad, 0, pad, dp(104));
                    post(adapter::notifyDataSetChanged);
                }
            }
            super.onMeasure(w, h);
        }
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return entries.size(); }
        @Override public Object getItem(int i) { return entries.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View old, ViewGroup parent) {
            Cell cell = old instanceof Cell ? (Cell) old : new Cell();
            cell.bind(entries.get(i));
            return cell;
        }
    }

    private final class Cell extends LinearLayout {
        Entry entry;
        private final Face face;
        private final TextView name, sub;
        private final ImageView more;
        private final LinearLayout line;

        Cell() {
            super(a);
            setOrientation(VERTICAL);
            setClipChildren(false);
            setClipToPadding(false);
            face = new Face();
            addView(face, new LinearLayout.LayoutParams(-1, dp(126)));
            line = new LinearLayout(a);
            line.setClipChildren(false);
            line.setClipToPadding(false);
            name = Pop.text(a, "", 14, INK);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setLineSpacing(dp(3), 1);
            name.setPadding(0, dp(9), 0, 0);
            line.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            more = Pop.icon(a, Art.CARET, 0xff5b6479, "更多");
            LinearLayout.LayoutParams corner = new LinearLayout.LayoutParams(dp(40), dp(40));
            corner.rightMargin = -dp(12);
            // 触摸区 40dp，但不撑高名字这一行
            corner.topMargin = -dp(2);
            corner.bottomMargin = -dp(12);
            line.addView(more, corner);
            addView(line, new LinearLayout.LayoutParams(-1, -2));
            sub = Pop.text(a, "", 12, 0xff959cae);
            sub.setSingleLine();
            sub.setEllipsize(TextUtils.TruncateAt.START);
            sub.setPadding(0, dp(5), 0, dp(6));
            addView(sub);
            setOnClickListener(v -> tapped(this));
            setOnLongClickListener(v -> held(this));
            more.setOnClickListener(v -> itemMenu(entry, v));
        }

        void bind(Entry e) {
            entry = e;
            int side = (grid.column - grid.object) / 2;
            line.setPadding(side, 0, side, 0);
            sub.setPadding(side, sub.getPaddingTop(), side, sub.getPaddingBottom());
            // 只能改宽度：换掉整个 LayoutParams 会让回收的格子点不动
            ViewGroup.LayoutParams size = getLayoutParams();
            if (size == null) setLayoutParams(new AbsListView.LayoutParams(grid.column, -2));
            else size.width = grid.column;
            name.setText(e.name);
            sub.setText(e.sub != null ? e.sub : trash ? when(e.gone) + " 删除" : when(e.time));
            boolean menu = picking == null && selected.isEmpty();
            more.setVisibility(menu ? VISIBLE : INVISIBLE);
            more.setContentDescription("更多 " + e.name);
            setContentDescription((e.folder ? "文件夹 " : "笔记 ") + e.name);
            setOnDragListener(e.folder && !trash ? (v, event) -> drop(v, event, e.id) : null);
            setBackground(null);
            mark();
        }

        void mark() {
            boolean on = selected.contains(entry.key());
            face.invalidate();
            setActivated(on);
            more.setVisibility(picking == null && selected.isEmpty() ? VISIBLE : INVISIBLE);
        }

        private final class Face extends View {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            private final RectF r = new RectF();
            boolean over;

            Face() { super(a); }

            @Override protected void onDraw(Canvas c) {
                if (entry == null) return;
                float u = dp(1), w = grid.object, left = (getWidth() - w) / 2f, bottom = getHeight() - 4 * u;
                float h = w * (entry.folder ? 108f : 105f) / 140f;
                r.set(left, bottom - h, left + w, bottom);
                boolean on = selected.contains(entry.key());
                if (on || over) {
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(over ? 0x331f4fd8 : 0x171f4fd8);
                    c.drawRoundRect(r.left - 7 * u, r.top - 7 * u, r.right + 7 * u, r.bottom + 4 * u, 16 * u, 16 * u, p);
                }
                if (entry.folder) Art.folder(c, r, entry.color, String.valueOf(entry.count), p);
                else page(c, u);
                if (over) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(2 * u);
                    p.setColor(BLUE);
                    c.drawRoundRect(r.left - 7 * u, r.top - 7 * u, r.right + 7 * u, r.bottom + 4 * u, 16 * u, 16 * u, p);
                }
                if (!selected.isEmpty()) {
                    float x = r.right - 15 * u, y = r.top + (entry.folder ? 27 : 15) * u;
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(on ? BLUE : 0xeeffffff);
                    c.drawCircle(x, y, 11 * u, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(1.5f * u);
                    p.setColor(on ? Color.WHITE : 0xffaab3c8);
                    c.drawCircle(x, y, 11 * u, p);
                    if (on) {
                        p.setStrokeWidth(2.2f * u);
                        p.setStrokeCap(Paint.Cap.ROUND);
                        c.drawLine(x - 5 * u, y, x - 1.5f * u, y + 4 * u, p);
                        c.drawLine(x - 1.5f * u, y + 4 * u, x + 5.5f * u, y - 3.5f * u, p);
                    }
                }
                p.setStyle(Paint.Style.FILL);
            }

            private void page(Canvas c, float u) {
                float round = 10 * u;
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.WHITE);
                p.setShadowLayer(7 * u, 0, 2 * u, 0x24182a55);
                c.drawRoundRect(r, round, round, p);
                p.clearShadowLayer();
                Bitmap cover = cover(entry.id);
                if (cover != null) {
                    BitmapShader shader = new BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    Matrix m = new Matrix();
                    float s = Math.max(r.width() / cover.getWidth(), r.height() / cover.getHeight());
                    m.setScale(s, s);
                    m.postTranslate(r.centerX() - cover.getWidth() * s / 2, r.centerY() - cover.getHeight() * s / 2);
                    shader.setLocalMatrix(m);
                    p.setShader(shader);
                    c.drawRoundRect(r, round, round, p);
                    p.setShader(null);
                } else {
                    p.setColor(0xfff5f8ff);
                    c.drawRoundRect(r, round, round, p);
                    p.setColor(0xffcbd8f5);
                    for (float x = r.left + 12 * u; x < r.right - 6 * u; x += 14 * u)
                        for (float y = r.top + 11 * u; y < r.bottom - 6 * u; y += 14 * u) c.drawCircle(x, y, u, p);
                    String first = entry.name.isEmpty() ? "记"
                            : entry.name.substring(0, entry.name.offsetByCodePoints(0, 1));
                    p.setColor(0xff7e9ae8);
                    p.setTextSize(34 * u);
                    p.setTextAlign(Paint.Align.CENTER);
                    p.setTypeface(Typeface.DEFAULT_BOLD);
                    c.drawText(first, r.centerX(), r.centerY() - (p.ascent() + p.descent()) / 2, p);
                    p.setTypeface(null);
                    p.setTextAlign(Paint.Align.LEFT);
                }
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(entry.current ? 2.5f * u : u);
                p.setColor(entry.current ? BLUE : 0xffdde3ef);
                c.drawRoundRect(r, round, round, p);
                p.setStyle(Paint.Style.FILL);
                if (entry.current) {
                    p.setTextSize(11 * u);
                    float tw = p.measureText("正在编辑");
                    p.setColor(BLUE);
                    c.drawRoundRect(r.left + 7 * u, r.bottom - 27 * u, r.left + 21 * u + tw, r.bottom - 7 * u,
                            10 * u, 10 * u, p);
                    p.setColor(Color.WHITE);
                    c.drawText("正在编辑", r.left + 14 * u, r.bottom - 17 * u - (p.ascent() + p.descent()) / 2, p);
                }
            }
        }
    }

    private void marks() {
        for (int i = 0; i < grid.getChildCount(); i++) ((Cell) grid.getChildAt(i)).mark();
    }

    private static String when(long time) {
        if (time <= 0) return "";
        Calendar now = Calendar.getInstance(), then = Calendar.getInstance();
        then.setTimeInMillis(time);
        String clock = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(time));
        if (sameDay(now, then)) return "今天 " + clock;
        now.add(Calendar.DAY_OF_MONTH, -1);
        if (sameDay(now, then)) return "昨天 " + clock;
        now.add(Calendar.DAY_OF_MONTH, 1);
        String format = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) ? "M月d日" : "yyyy年M月d日";
        return new SimpleDateFormat(format, Locale.CHINA).format(new Date(time));
    }

    private static boolean sameDay(Calendar x, Calendar y) {
        return x.get(Calendar.YEAR) == y.get(Calendar.YEAR) && x.get(Calendar.DAY_OF_YEAR) == y.get(Calendar.DAY_OF_YEAR);
    }

    // ---- 点击与拖动 ----

    private void toggle(Entry e) {
        if (!selected.remove(e.key())) selected.add(e.key());
        updateChrome();
        marks();
    }

    private void tapped(Cell cell) {
        Entry e = cell.entry;
        if (!selected.isEmpty()) toggle(e);
        else if (trash) itemMenu(e, cell);
        else if (e.folder) enter(e.id);
        else openNote(e.id);
    }

    private boolean held(Cell cell) {
        if (trash || searching || picking != null) return false;
        selected.add(cell.entry.key());
        updateChrome();
        marks();
        cell.startDragAndDrop((ClipData) null, new DragShadowBuilder(cell.face), new ArrayList<>(selected), 0);
        return true;
    }

    private boolean accepts(List<?> keys, String target) {
        boolean moves = false;
        for (Object o : keys) {
            String key = (String) o, id = key.substring(2);
            boolean isFolder = key.startsWith("f:");
            if (isFolder && !data.index.canMoveFolder(id, target)) return false;
            Shelf.Folder f = data.index.folders.get(id);
            String now = isFolder ? (f == null ? "" : f.parent) : data.index.folderOf(id);
            moves |= !now.equals(target);
        }
        return moves;
    }

    private boolean drop(View view, DragEvent event, String target) {
        if (!(event.getLocalState() instanceof List)) return false;
        List<?> keys = (List<?>) event.getLocalState();
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED: return accepts(keys, target);
            case DragEvent.ACTION_DRAG_ENTERED: over(view, true); return true;
            case DragEvent.ACTION_DRAG_EXITED:
            case DragEvent.ACTION_DRAG_ENDED: over(view, false); return true;
            case DragEvent.ACTION_DROP:
                over(view, false);
                ArrayList<String> folders = new ArrayList<>(), notes = new ArrayList<>();
                for (Object o : keys) (((String) o).startsWith("f:") ? folders : notes).add(((String) o).substring(2));
                move(folders, notes, target);
                return true;
            default: return true;
        }
    }

    private void over(View view, boolean on) {
        if (view instanceof Cell) {
            ((Cell) view).face.over = on;
            ((Cell) view).face.invalidate();
        } else view.setBackground(on ? Pop.round(a, 0x331f4fd8, 10) : Pop.press(a, 0, 10));
    }

    /** 文件界面盖住画布时，拖拽不能漏到下面。 */
    @Override public boolean onDragEvent(DragEvent event) {
        return event.getAction() != DragEvent.ACTION_DROP;
    }

    @Override public boolean onHoverEvent(MotionEvent event) { return true; }

    private ArrayList<String> picked(boolean folders) {
        ArrayList<String> out = new ArrayList<>();
        for (String key : selected) if (key.startsWith(folders ? "f:" : "n:")) out.add(key.substring(2));
        return out;
    }

    // ---- 菜单 ----

    private void itemMenu(Entry e, View from) {
        List<String> none = Collections.emptyList(), one = Collections.singletonList(e.id);
        List<String> folders = e.folder ? one : none, notes = e.folder ? none : one;
        if (trash) {
            Pop.menu(a, from,
                    new Pop.Row(Art.RESTORE, "恢复", () -> restore(folders, notes)),
                    new Pop.Row(Art.TRASH, "彻底删除",
                            () -> purge(Collections.singletonList(e), "彻底删除")).danger());
        } else if (e.folder) {
            Pop.menu(a, from,
                    new Pop.Row(Art.PEN, "重命名和颜色", () -> folderPanel(e.id, e.name, e.color)),
                    new Pop.Row(Art.MOVE, "移动到", () -> movePanel(folders, notes)),
                    new Pop.Row(Art.TRASH, "删除", () -> trashItems(folders, notes)).danger());
        } else {
            Pop.menu(a, from,
                    new Pop.Row(Art.PEN, "重命名", () -> renameNote(e.id, e.name)),
                    new Pop.Row(Art.MOVE, "移动到", () -> movePanel(folders, notes)),
                    new Pop.Row(Art.COPY, "复制副本", () -> copyNote(e.id)),
                    new Pop.Row(Art.EXPORT, "导出备份", () -> export(e.id, e.name)),
                    new Pop.Row(Art.TRASH, "删除", () -> trashItems(folders, notes)).danger());
        }
    }

    private void addMenu() {
        String here = folder;
        Pop.menu(a, fab,
                new Pop.Row(Art.NOTE, "新建笔记", () -> Pop.name(a, "新建笔记", "未命名笔记", "创建",
                        s -> create(() -> new Doc(s), here))),
                new Pop.Row(Art.FOLDER_PLUS, "新建文件夹", () -> newFolder(here, null)),
                new Pop.Row(Art.COURSE, "课程导图副本", () -> create(() -> {
                    Doc d = a.store.template();
                    if (Shelf.purged.contains(d.id) || a.store.list().containsKey(d.id))
                        d.id = UUID.randomUUID().toString();
                    return d;
                }, here)),
                new Pop.Row(Art.ARCHIVE, "从备份恢复", () -> a.restoreInto(here)));
    }

    // ---- 操作 ----

    private void create(Callable<Doc> make, String into) {
        if (opening) return;
        opening = true;
        work(() -> {
            Doc d = make.call();
            a.store.save(d);
            a.shelf.place(d.id, into);
            return d;
        }, this::switchTo);
    }

    private void switchTo(Doc d) {
        opening = false;
        a.openDoc(d, true);
        hide();
    }

    private void openNote(String id) {
        if (opening) return;
        MainActivity.DocAction then = picking;
        if (then == null && !a.isBlank() && id.equals(a.board.doc.id)) {
            hide();
            return;
        }
        opening = true;
        work(() -> a.store.load(id), d -> {
            if (!open) return;
            if (then == null) switchTo(d);
            else {
                opening = false;
                hide();
                then.run(d);
            }
        });
    }

    void renameNote(String id, String old) {
        Pop.name(a, "重命名", old, "确定", s -> {
            if (!a.isBlank() && id.equals(a.board.doc.id)) {
                a.board.doc.name = s;
                a.toolbar.status();
                a.save();
                refresh();
            } else work(() -> {
                Doc d = a.store.load(id);
                d.name = s;
                a.store.save(d);
                return d;
            }, d -> refresh());
        });
    }

    private void copyNote(String id) {
        if (!a.isBlank() && id.equals(a.board.doc.id)) a.save();
        work(() -> {
            String into = a.shelf.read().folderOf(id);
            Doc d = a.store.load(id);
            d.id = UUID.randomUUID().toString();
            d.name += " 副本";
            a.store.save(d);
            a.shelf.place(d.id, into);
            try (InputStream in = new FileInputStream(thumb(id)); OutputStream out = new FileOutputStream(thumb(d.id))) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            } catch (IOException ignored) {
                // 没有封面不影响副本
            }
            return d;
        }, d -> {
            a.toast("已复制");
            refresh();
        });
    }

    void export(String id, String name) {
        a.getPreferences(Context.MODE_PRIVATE).edit().putString("exportId", id).apply();
        Intent in = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        in.addCategory(Intent.CATEGORY_OPENABLE);
        in.setType("application/zip");
        in.putExtra(Intent.EXTRA_TITLE, name.replaceAll("[\\\\/:*?\"<>|]", "_") + ".zip");
        a.launch(in, MainActivity.EXPORT);
    }

    private void move(List<String> folders, List<String> notes, String target) {
        work(() -> {
            a.shelf.move(folders, notes, target);
            Shelf.Folder f = a.shelf.read().folders.get(target);
            return f == null ? ROOT : f.name;
        }, to -> {
            selected.clear();
            a.toast("已移到「" + to + "」");
            refresh();
            updateChrome();
            marks();
        });
    }

    private void trashItems(List<String> folders, List<String> notes) {
        // 先把正在编辑的内容存好，再改标记
        a.save();
        String current = a.board.doc.id;
        work(() -> {
            a.shelf.trash(folders, notes);
            return a.shelf.read().hidden(current);
        }, gone -> {
            selected.clear();
            if (gone && current.equals(a.board.doc.id)) a.blankOut();
            a.toast("已移到回收站");
            refresh();
            updateChrome();
            marks();
        });
    }

    private void restore(List<String> folders, List<String> notes) {
        work(() -> {
            a.shelf.restore(folders, notes);
            return true;
        }, ok -> {
            a.toast("已恢复");
            refresh();
        });
    }

    /** 只有这里会真正删掉笔记文件；images 目录不动，图片可能被别的笔记共用。 */
    private void purge(List<Entry> targets, String heading) {
        ArrayList<String> folderIds = new ArrayList<>(), noteIds = new ArrayList<>();
        for (Entry e : targets) (e.folder ? folderIds : noteIds).add(e.id);
        HashSet<String> subs = new HashSet<>(), inside = new HashSet<>(noteIds);
        for (String id : folderIds) data.index.under(id, data.names.keySet(), subs, inside);
        String what = targets.size() == 1 ? "「" + targets.get(0).name + "」" : " " + targets.size() + " 项内容";
        String message = "将彻底删除" + what + "，共 " + inside.size() + " 个笔记"
                + (subs.isEmpty() ? "" : "、" + subs.size() + " 个文件夹") + "。删掉就找不回来了。";
        Pop.confirm(a, heading, message, "彻底删除", () -> {
            String current = a.isBlank() ? null : a.board.doc.id;
            work(() -> {
                Shelf.Index index = a.shelf.read();
                Set<String> all = a.store.list().keySet();
                HashSet<String> folders = new HashSet<>(), notes = new HashSet<>();
                // 以磁盘现状为准：只删仍在回收站里的
                for (String id : folderIds) {
                    Shelf.Folder f = index.folders.get(id);
                    if (f != null && f.trashed) index.under(id, all, folders, notes);
                }
                for (String id : noteIds) {
                    Shelf.Entry e = index.notes.get(id);
                    if (e != null && e.trashed) notes.add(id);
                }
                if (current != null) notes.remove(current);
                ArrayList<String> done = new ArrayList<>();
                for (String id : notes) {
                    Shelf.purged.add(id);
                    try {
                        a.store.delete(id);
                        thumb(id).delete();
                        done.add(id);
                    } catch (Exception e) {
                        Shelf.purged.remove(id);
                    }
                }
                // 有删不掉的就保留文件夹，留在回收站里下次再清
                a.shelf.forget(done.size() == notes.size() ? folders : Collections.emptySet(), done);
                if (done.size() != notes.size()) throw new IOException("有笔记没删掉，请再试一次");
                return done;
            }, done -> {
                for (String id : done) covers.remove(id);
                a.toast("已彻底删除");
                refresh();
            });
        });
    }

    // ---- 文件夹面板 ----

    /** editing 为 null 时新建在 parent 里；否则改名改色。 */
    private void folderPanel(String editing, String name, int color) {
        folderForm(editing, folder, name, color, null);
    }

    private void newFolder(String parent, Consumer<String> then) {
        folderForm(null, parent, "新文件夹", 0, then);
    }

    private void folderForm(String editing, String parent, String name, int color, Consumer<String> then) {
        int[] chosen = {color};
        LinearLayout body = new LinearLayout(a);
        body.setGravity(Gravity.CENTER_VERTICAL);
        body.setPadding(dp(24), dp(24), dp(20), dp(26));
        // 分屏太窄时上下排，颜色点才按得准
        boolean narrow = a.frame.getWidth() < dp(520);
        if (narrow) {
            body.setOrientation(LinearLayout.VERTICAL);
            body.setGravity(Gravity.CENTER_HORIZONTAL);
        }
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        View preview = new View(a) {
            @Override protected void onDraw(Canvas c) {
                float w = dp(132), h = w * 108 / 140;
                Art.folder(c, new RectF((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2,
                        (getHeight() + h) / 2), chosen[0], null, p);
            }
        };
        body.addView(preview, new LinearLayout.LayoutParams(dp(148), dp(120)));
        LinearLayout right = new LinearLayout(a);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(narrow ? 0 : dp(16), narrow ? dp(12) : 0, 0, 0);
        EditText edit = Pop.field(a, name, "文件夹名字");
        right.addView(edit, new LinearLayout.LayoutParams(-1, dp(48)));
        LinearLayout dots = new LinearLayout(a);
        dots.setPadding(0, dp(12), 0, 0);
        for (int i = 0; i < Shelf.COLORS; i++) {
            final int k = i;
            View dot = new View(a) {
                @Override protected void onDraw(Canvas c) {
                    float x = getWidth() / 2f, y = getHeight() / 2f;
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(Art.COLORS[k][0]);
                    c.drawCircle(x, y, dp(12), p);
                    if (chosen[0] == k) {
                        p.setStyle(Paint.Style.STROKE);
                        p.setStrokeWidth(dp(2));
                        p.setColor(Art.COLORS[k][2]);
                        c.drawCircle(x, y, dp(16), p);
                        p.setStyle(Paint.Style.FILL);
                        Art.Icon tick = new Art.Icon(Art.CHECK, Color.WHITE, dp(16));
                        tick.setBounds(0, 0, getWidth(), getHeight());
                        tick.draw(c);
                    }
                }
            };
            dot.setContentDescription(Art.COLOR_NAMES[i]);
            dot.setOnClickListener(v -> {
                chosen[0] = k;
                preview.invalidate();
                for (int j = 0; j < dots.getChildCount(); j++) dots.getChildAt(j).invalidate();
            });
            dots.addView(dot, new LinearLayout.LayoutParams(0, dp(44), 1));
        }
        right.addView(dots, new LinearLayout.LayoutParams(-1, -2));
        body.addView(right, narrow ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1));
        Pop.Panel[] panel = new Pop.Panel[1];
        Runnable done = () -> {
            if (panel[0].pop.getParent() == null) return;
            String s = edit.getText().toString().trim();
            if (s.isEmpty()) s = "新文件夹";
            String title = s;
            int tone = chosen[0];
            panel[0].pop.dismiss();
            work(() -> {
                if (editing == null) return a.shelf.newFolder(title, parent, tone);
                a.shelf.editFolder(editing, title, tone);
                return editing;
            }, id -> {
                refresh();
                if (then != null) then.accept(id);
            });
        };
        panel[0] = Pop.panel(a, editing == null ? "新建文件夹" : "编辑文件夹", editing == null ? "创建" : "保存",
                false, body, 520, done);
        edit.setOnEditorActionListener((v, id, e) -> {
            done.run();
            return true;
        });
        // 新建时直接打字；改颜色时不弹键盘
        if (editing == null) Pop.focus(a, edit);
    }

    // ---- 移动到 ----

    void movePanel(List<String> folders, List<String> notes) {
        work(() -> a.shelf.read(), index -> new Mover(index, folders, notes).show());
    }

    private final class Mover {
        private Shelf.Index index;
        private final List<String> folders, notes;
        private final Set<String> expanded = new HashSet<>(), from = new HashSet<>();
        private final LinearLayout list = new LinearLayout(a);
        private final ScrollView scroll = new ScrollView(a);
        private String target;
        private Pop.Panel panel;

        Mover(Shelf.Index index, List<String> folders, List<String> notes) {
            this.index = index;
            this.folders = folders;
            this.notes = notes;
            for (String id : folders) {
                Shelf.Folder f = index.folders.get(id);
                if (f != null) from.add(f.parent);
            }
            for (String id : notes) from.add(index.folderOf(id));
            expanded.add("");
            for (String at : from) for (Shelf.Folder f : index.path(at)) expanded.add(f.id);
        }

        void show() {
            LinearLayout body = new LinearLayout(a);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(12), dp(8), dp(12), dp(12));
            TextView add = Pop.text(a, "新建文件夹", 15, BLUE);
            add.setGravity(Gravity.CENTER_VERTICAL);
            add.setPadding(dp(14), 0, dp(14), 0);
            add.setCompoundDrawablesWithIntrinsicBounds(new Art.Icon(Art.FOLDER_PLUS, BLUE, dp(22)), null, null, null);
            add.setCompoundDrawablePadding(dp(12));
            add.setBackground(Pop.press(a, 0, 12));
            add.setContentDescription("在这里新建文件夹");
            add.setOnClickListener(v -> {
                String in = target != null ? target : from.size() == 1 ? from.iterator().next() : "";
                newFolder(in, id -> work(() -> a.shelf.read(), fresh -> {
                    index = fresh;
                    expanded.add(in);
                    for (Shelf.Folder f : index.path(in)) expanded.add(f.id);
                    target = legal(id) ? id : target;
                    fill();
                }));
            });
            body.addView(add, new LinearLayout.LayoutParams(-1, dp(48)));
            list.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(list);
            body.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
            panel = Pop.panel(a, "移动到", "移到这里", false, body, 440, () -> {
                if (target == null) return;
                panel.pop.dismiss();
                move(folders, notes, target);
            });
            fill();
        }

        private boolean legal(String id) {
            for (String f : folders) if (!index.canMoveFolder(f, id)) return false;
            return !(from.size() == 1 && from.contains(id));
        }

        private boolean inMoved(String id) {
            for (String f : folders) if (index.within(id, f)) return true;
            return false;
        }

        private int rows;

        private void fill() {
            list.removeAllViews();
            rows = 0;
            add("", ROOT, 0, -1);
            int room = Math.max(dp(144), a.frame.getHeight() - a.insets.top - a.insets.bottom - dp(230));
            scroll.getLayoutParams().height = rows * dp(48) > room ? room : -2;
            scroll.requestLayout();
            panel.ok.setEnabled(target != null);
            panel.ok.setAlpha(target != null ? 1f : .4f);
        }

        private void add(String id, String name, int depth, int color) {
            rows++;
            ArrayList<Shelf.Folder> kids = new ArrayList<>();
            for (Shelf.Folder f : index.folders.values())
                if (!f.trashed && f.parent.equals(id)) kids.add(f);
            Collator collator = Collator.getInstance(Locale.CHINA);
            kids.sort((x, y) -> collator.compare(x.name, y.name));
            boolean banned = inMoved(id), can = legal(id), openRow = expanded.contains(id) && !banned;
            LinearLayout line = new LinearLayout(a);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(4) + dp(22) * Math.min(depth, 8), 0, dp(14), 0);
            ImageView fold = Pop.icon(a, openRow ? Art.DOWN : Art.RIGHT, Pop.GRAY, (openRow ? "收起 " : "展开 ") + name);
            fold.setVisibility(kids.isEmpty() || banned || id.isEmpty() ? INVISIBLE : VISIBLE);
            fold.setOnClickListener(v -> {
                if (!expanded.remove(id)) expanded.add(id);
                fill();
            });
            line.addView(fold, square(40));
            View glyph = new View(a) {
                private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas c) {
                    Art.folder(c, new RectF(0, dp(2), getWidth(), getHeight() - dp(2)), color < 0 ? 0 : color, null, p);
                }
            };
            line.addView(glyph, new LinearLayout.LayoutParams(dp(30), dp(26)));
            TextView label = Pop.text(a, name, 15, INK);
            label.setSingleLine();
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setPadding(dp(12), 0, dp(8), 0);
            line.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            boolean here = from.contains(id), on = id.equals(target);
            if (here) line.addView(Pop.text(a, "当前位置", 12, Pop.GRAY));
            if (on) {
                ImageView tick = new ImageView(a);
                tick.setImageDrawable(new Art.Icon(Art.CHECK, BLUE, dp(20)));
                line.addView(tick);
            }
            if (!can) {
                glyph.setAlpha(.45f);
                label.setTextColor(0xffa5adc0);
            }
            line.setBackground(on ? Pop.round(a, 0xffe9efff, 12) : Pop.press(a, 0, 12));
            line.setContentDescription("放到 " + name);
            line.setEnabled(can);
            line.setOnClickListener(v -> {
                target = id;
                expanded.add(id);
                fill();
            });
            list.addView(line, new LinearLayout.LayoutParams(-1, dp(48)));
            if (openRow) for (Shelf.Folder f : kids) add(f.id, f.name, depth + 1, f.color);
        }
    }

    // ---- 封面 ----

    File thumb(String id) {
        File dir = new File(a.getFilesDir(), "thumbs");
        dir.mkdirs();
        return new File(dir, id + ".webp");
    }

    void saveCover(String id, Bitmap picture) {
        covers.put(id, picture);
        coverless.remove(id);
        if (a.io.isShutdown()) return;
        a.io.execute(() -> {
            File target = thumb(id), temp = new File(target.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                if (!picture.compress(Bitmap.CompressFormat.WEBP_LOSSY, 82, out)) return;
            } catch (IOException e) {
                return;
            }
            temp.renameTo(target);
        });
    }

    private Bitmap cover(String id) {
        Bitmap ready = covers.get(id);
        if (ready != null || coverless.contains(id) || a.pictures.decoder.isShutdown() || !decoding.add(id)) return ready;
        a.pictures.decoder.execute(() -> {
            File f = thumb(id);
            Bitmap b = f.isFile() ? BitmapFactory.decodeFile(f.getPath()) : null;
            a.ui.post(() -> {
                decoding.remove(id);
                if (b == null) coverless.add(id);
                else {
                    if (covers.get(id) == null) covers.put(id, b);
                    for (int i = 0; i < grid.getChildCount(); i++) ((Cell) grid.getChildAt(i)).face.invalidate();
                }
            });
        });
        return null;
    }
}
