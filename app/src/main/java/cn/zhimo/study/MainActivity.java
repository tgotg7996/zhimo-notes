package cn.zhimo.study;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** 应用唯一的界面：生命周期、文档打开保存、按键分发和各部分的组装。 */
public class MainActivity extends Activity {
    BoardView board;
    PenKeys penKeys;

    @Override public boolean dispatchKeyEvent(KeyEvent e){
        return (penKeys!=null && penKeys.key(e))||super.dispatchKeyEvent(e);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e){
        if(penKeys!=null && penKeys.motion(e))return true;
        return super.dispatchGenericMotionEvent(e);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent e){
        if(penKeys!=null)penKeys.motion(e);
        return super.dispatchTouchEvent(e);
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(!focus && penKeys!=null)penKeys.lostFocus();
    }
    @Override public void onBackPressed(){
        Pop pop = Pop.top(this);
        if(pop != null)pop.dismiss();
        else if(library.isOpen()){if(!library.back())super.onBackPressed();}
        else if(board.adjustNodes)toolbar.setAdjustMode(false);
        else if(board.menu.linking)board.menu.reset();
        else if(!board.selected.isEmpty())board.clearSelection();
        else super.onBackPressed();
    }

    Store store;
    Updater updater;
    Shelf shelf;
    LibraryView library;
    FrameLayout frame;
    LinearLayout main;
    final Rect insets = new Rect();
    /** 当前笔记进了回收站时垫在画布上的占位文档，永不保存。 */
    private final Doc blank = new Doc("未打开笔记");

    static final int BLUE = 0xff1f4fd8, INK = 0xff202637;
    static final int PICK_IMAGE = 1, EXPORT = 2, RESTORE = 3, MERGE_FILE = 4, SLIDES = 5;
    static final String ACTION_USB_PASTE = "cn.zhimo.study.USB_PASTE";
    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newSingleThreadExecutor();
    final Toolbar toolbar = new Toolbar(this);
    Pictures pictures;
    final Imports imports = new Imports(this);
    final Slides slides = new Slides(this);
    final NodeMenus nodes = new NodeMenus(this);
    final Dialogs dialogs = new Dialogs(this);
    final ColorPicker colors = new ColorPicker(this);
    final Runnable saveTask = () -> save();

    interface TextAction { void run(String text); }
    interface DocAction { void run(Doc d); }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("枝墨笔记");
        store = new Store(this);
        pictures = new Pictures(this);
        shelf = new Shelf(this);
        buildViews();
        startUp();
        updater = new Updater(this);
        board.post(() -> imports.handleShareIntent(getIntent()));
    }

    /** 恢复上次的笔记；它进了回收站或一个笔记都没有时停在文件界面。 */
    private void startUp() {
        SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        String last = prefs.getString("last", null);
        LinkedHashMap<String, String> notes = store.list();
        Shelf.Index index = shelf.read();
        Doc d = null;
        boolean fallback = true;
        if (last != null) {
            if (index.hidden(last)) fallback = false;
            else try { d = store.load(last); }
            catch (Exception e) {
                // 文件还在却读不出来才换一个打开；文件没了就停在文件界面
                if (store.modified(last) > 0) toast("上次的笔记无法读取");
                else fallback = false;
            }
        }
        if (d == null && fallback) {
            for (String id : notes.keySet()) {
                if (index.hidden(id)) continue;
                try { d = store.load(id); break; } catch (Exception ignored) { }
            }
            if (d == null && notes.isEmpty() && !prefs.getBoolean("courseMade", false)) {
                try { d = store.course(); }
                catch (Exception e) { toast("课程导图加载失败：" + e.getMessage()); }
            }
        }
        if (d != null || !notes.isEmpty()) prefs.edit().putBoolean("courseMade", true).apply();
        if (d != null) openDoc(d, false);
        else {
            blankOut();
            library.show("", false);
        }
    }

    boolean isBlank() { return board.doc == blank; }

    /** 画布换成占位文档。 */
    void blankOut() {
        ui.removeCallbacks(saveTask);
        board.pinned = null;
        board.open(blank);
        toolbar.status();
    }

    void showLibrary() {
        if (board.busy()) return;
        capture();
        save();
        library.show(shelf.read().folderOf(board.doc.id), true);
    }

    /** 记下离开时画布的样子，当作封面。 */
    void capture() {
        if (board == null || board.doc == null || isBlank()) return;
        board.settleNow();
        Bitmap picture = board.cover();
        if (picture != null) library.saveCover(board.doc.id, picture);
    }

    void titleMenu() {
        if (isBlank() || board.busy()) return;
        String id = board.doc.id;
        Pop.menu(this, toolbar.title,
                new Pop.Row(Art.PEN, "重命名", () -> library.renameNote(id, board.doc.name)),
                new Pop.Row(Art.MOVE, "移动到", () -> {
                    save();
                    library.movePanel(Collections.emptyList(), Collections.singletonList(id));
                }),
                new Pop.Row(Art.EXPORT, "导出备份", () -> library.export(id, board.doc.name)),
                new Pop.Row(Art.MERGE, "并排合并其他笔记", () -> {
                    capture();
                    save();
                    library.pick(shelf.read().folderOf(id), d -> board.merge(d));
                }),
                new Pop.Row(Art.ARCHIVE, "并排合并备份文件", () -> pickFile(MERGE_FILE, "*/*")),
                new Pop.Row(Art.COURSE, "放入课件包", () -> pickFile(SLIDES, "*/*")));
    }

    void restoreInto(String folder) {
        getPreferences(MODE_PRIVATE).edit().putString("restoreInto", folder).apply();
        pickFile(RESTORE, "*/*");
    }

    @Override protected void onResume() {
        super.onResume();
        updater.check(false);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        imports.handleShareIntent(intent);
    }

    void buildViews() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        board = new BoardView(this);
        board.color = toolbar.swatches[1];
        penKeys=new PenKeys(this,getSharedPreferences("pen",MODE_PRIVATE));
        toolbar.loadPrefs();

        toolbar.build(root);

        root.addView(board, new LinearLayout.LayoutParams(-1, 0, 1));
        main = root;
        frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.WHITE);
        frame.addView(main, new FrameLayout.LayoutParams(-1, -1));
        library = new LibraryView(this);
        frame.addView(library, new FrameLayout.LayoutParams(-1, -1));
        frame.setOnApplyWindowInsetsListener((v, in) -> {
            insets.set(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            for (int i = 0; i < frame.getChildCount(); i++)
                frame.getChildAt(i).setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return in.consumeSystemWindowInsets();
        });
        getWindow().setStatusBarColor(Color.WHITE);
        getWindow().setNavigationBarColor(Color.WHITE);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        setContentView(frame);
    }

    int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void openDoc(Doc d, boolean saveCurrent) {
        if (saveCurrent) {
            board.settleNow();
            if (!library.isOpen()) capture();
            save();
        }
        ui.removeCallbacks(saveTask);
        board.pinned = null;
        Shelf.purged.remove(d.id);
        board.open(d);
        getPreferences(MODE_PRIVATE).edit().putString("last", d.id).apply();
        toolbar.status();
        changed();
        if (!imports.held.isEmpty()) {
            ArrayList<Intent> waiting = new ArrayList<>(imports.held);
            imports.held.clear();
            board.post(() -> {
                for (Intent in : waiting) imports.handleShareIntent(in);
            });
        }
    }

    void changed() {
        ui.removeCallbacks(saveTask);
        ui.postDelayed(saveTask, 1200);
    }

    Future<?> save() {
        ui.removeCallbacks(saveTask);
        if (board == null || board.doc == null || isBlank() || io.isShutdown()) return null;
        Doc copy = Store.snapshot(board.doc);
        return io.submit(() -> {
            try {
                // 彻底删除过的笔记不能被迟到的自动保存写回来
                if (!Shelf.purged.contains(copy.id)) store.save(copy);
            } catch (Exception e) {
                ui.post(() -> toast("保存失败，请检查存储空间"));
            }
        });
    }

    @Override protected void onPause() {
        toolbar.saveBrushPrefs();
        super.onPause();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (board != null && level >= TRIM_MEMORY_RUNNING_LOW) {
            board.trim();
            pictures.trim();
        }
    }

    @Override protected void onStop() {
        if (board != null) board.settleNow();
        if (library != null && !library.isOpen()) capture();
        Future<?> task = save();
        if (task != null) {
            try { task.get(4, TimeUnit.SECONDS); } catch (Exception ignored) { }
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(saveTask);
        if (updater != null) updater.destroy();
        io.shutdown();
        pictures.decoder.shutdown();
        super.onDestroy();
    }

    void pickFile(int request, String type) {
        Intent in = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        in.addCategory(Intent.CATEGORY_OPENABLE);
        in.setType(type);
        launch(in, request);
    }

    void launch(Intent in, int request) {
        try { startActivityForResult(in, request); }
        catch (ActivityNotFoundException e) { toast("系统没有可用的文件选择器"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        boolean usePending = request == PICK_IMAGE && imports.hasPendingPaste;
        if (request == PICK_IMAGE) imports.hasPendingPaste = false;
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == PICK_IMAGE) {
            if (usePending) imports.importImageAt(uri, imports.pendingPasteX, imports.pendingPasteY, null);
            else imports.importImage(uri);
        }
        else if (request == SLIDES) slides.pick(uri);
        else if (request == EXPORT) {
            String id = getPreferences(MODE_PRIVATE).getString("exportId", null);
            if (id == null) return;
            Doc current = !isBlank() && id.equals(board.doc.id) ? Store.snapshot(board.doc) : null;
            io.execute(() -> {
                String message = "备份已导出";
                try {
                    Doc copy = current != null ? current : store.load(id);
                    try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                        store.exportDoc(copy, out);
                    }
                } catch (Exception e) { message = "导出失败"; }
                String shown = message;
                ui.post(() -> toast(shown));
            });
        } else if (request == RESTORE || request == MERGE_FILE) {
            if (request == MERGE_FILE && isBlank()) return;
            String folder = getPreferences(MODE_PRIVATE).getString("restoreInto", "");
            io.execute(() -> {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    Doc d = store.importDoc(in);
                    if (request == RESTORE) {
                        if (store.list().containsKey(d.id)) {
                            d.id = UUID.randomUUID().toString();
                            d.name += "（恢复）";
                        }
                        store.save(d);
                        shelf.place(d.id, folder);
                    }
                    ui.post(() -> {
                        if (isDestroyed()) return;
                        if (request == RESTORE) {
                            openDoc(d, true);
                            library.hide();
                        } else if (!isBlank()) board.merge(d);
                    });
                } catch (Exception e) {
                    ui.post(() -> toast("文件无法识别或已损坏"));
                }
            });
        }
    }
}
