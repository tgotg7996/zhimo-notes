package cn.zhimo.study;

import android.app.*;
import android.util.LruCache;
import android.content.*;
import android.content.res.AssetFileDescriptor;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    BoardView board;
    PenKeys penKeys;
    int lastPen;
    TextView pixel,stroke;
    final TextView[] quick=new TextView[PenKeys.COUNT];
    float pendingPasteX, pendingPasteY;
    boolean hasPendingPaste;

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
        else if(board.adjustNodes)setAdjustMode(false);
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
    private final ArrayList<Intent> held = new ArrayList<>();

    static final int BLUE = 0xff1f4fd8, INK = 0xff202637;
    static final int PICK_IMAGE = 1, EXPORT = 2, RESTORE = 3, MERGE_FILE = 4;
    static final String ACTION_USB_PASTE = "cn.zhimo.study.USB_PASTE";
    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService io = Executors.newSingleThreadExecutor();
    final ExecutorService decoder = Executors.newFixedThreadPool(2);
    /** 正在解码或解码失败过的；排不上队、等着重新要的。 */
    final HashSet<String> loading = new HashSet<>(), starved = new HashSet<>();
    private int decoding;
    final float[] widths = {2.4f, 2f, 14f};
    final TextView[] tools = new TextView[6];
    final int[] swatches = {0xffd93636, 0xff17191f, BLUE};
    final GradientDrawable[] dots = new GradientDrawable[4];
    TextView title, zoomText, undoButton, redoButton, fingerButton, pinButton;
    TextView brushChip, adjustChip, cascadeChip, soloChip, autoSpaceChip;
    LinearLayout adjustBar;
    LruCache<String, Bitmap> cache;
    final Runnable saveTask = () -> save();

    interface TextAction { void run(String text); }
    interface NodeAction { void run(Node node); }
    interface DocAction { void run(Doc d); }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("枝墨笔记");
        store = new Store(this);
        cache = new LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 6144)) {
            @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount() / 1024; }
        };
        shelf = new Shelf(this);
        buildViews();
        startUp();
        updater = new Updater(this);
        board.post(() -> handleShareIntent(getIntent()));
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
        status();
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

    private void titleMenu() {
        if (isBlank() || board.busy()) return;
        String id = board.doc.id;
        Pop.menu(this, title,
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
                new Pop.Row(Art.ARCHIVE, "并排合并备份文件", () -> pickFile(MERGE_FILE, "*/*")));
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
        handleShareIntent(intent);
    }

    void buildViews() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        board = new BoardView(this);
        board.color = swatches[1];
        SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        for(int i=0;i<3;i++)widths[i]=prefs.getFloat("width"+i,widths[i]);
        penKeys=new PenKeys(this,getSharedPreferences("pen",MODE_PRIVATE));
        lastPen=prefs.getInt("lastPen",0);
        board.tool=lastPen;
        board.width = widths[lastPen];
        board.color=prefs.getInt("inkColor",board.color);
        board.sensitivity=prefs.getFloat("sensitivity",board.sensitivity);
        board.whole=prefs.getBoolean("whole",false);
        board.eraserSize=prefs.getFloat("eraserSize",board.eraserSize);
        board.maps.autoSpace=prefs.getBoolean("autoSpace",true);
        board.hover.enabled=prefs.getBoolean("hoverCue",true);
        board.hover.depth=prefs.getFloat("hoverDepth",1f);

        LinearLayout top = bar(root);
        ImageView logo = new ImageView(this);
        int markId = getResources().getIdentifier("mark", "drawable", getPackageName());
        logo.setImageResource(markId != 0 ? markId : getApplicationInfo().icon);
        top.addView(logo,new LinearLayout.LayoutParams(dp(30),dp(30)));
        title = new TextView(this);
        title.setTextSize(17);
        title.setTextColor(BLUE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setMaxWidth(dp(200));
        title.setPadding(dp(8), 0, dp(8), 0);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setCompoundDrawablesWithIntrinsicBounds(null, null, new Art.Icon(Art.DOWN, BLUE, dp(16)), null);
        title.setCompoundDrawablePadding(dp(2));
        title.setBackground(Pop.press(this, 0, 10));
        title.setContentDescription("当前笔记菜单");
        title.setOnClickListener(v -> titleMenu());
        top.addView(title, new LinearLayout.LayoutParams(-2, dp(40)));
        chip(top, "文件", () -> showLibrary());
        chip(top, "搜索", () -> pickNode("搜索讲次或知识点", true, null, n -> reveal(n)));
        divider(top);
        chip(top, "新增根节点", () -> addNode(null, board.doc.roots.size()));
        chip(top, "主干", () -> choose("查看层级", new String[]{"五章主干", "专题层级"},
                i -> board.levels(i + 1)));
        chip(top, "全部展开", () -> board.levels(99));
        adjustChip = chip(top, "调节点", () -> setAdjustMode(!board.adjustNodes));
        chip(top, "全景", () -> board.overview());
        chip(top, "－", () -> board.zoomBy(0.8f));
        zoomText = chip(top, "100%", () -> board.overview());
        // 宽度固定，缩放途中数字一直变也不用重排工具栏
        zoomText.setWidth(dp(66));
        chip(top, "＋", () -> board.zoomBy(1.25f));
        divider(top);
        chip(top, "图片", () -> { hasPendingPaste = false; pickFile(PICK_IMAGE, "image/*"); });
        undoButton = chip(top, "撤销", () -> { board.undo(); status(); });
        redoButton = chip(top, "重做", () -> { board.redo(); status(); });
        chip(top, "帮助", () -> help());

        View hair=new View(this);hair.setBackgroundColor(0xffebeff6);
        root.addView(hair,new LinearLayout.LayoutParams(-1,dp(.6f)));
        LinearLayout brushes = bar(root);
        String[] names = {"钢笔", "铅笔", "马克笔", "橡皮", "框选", "浏览"};
        for (int i = 0; i < names.length; i++) {
            final int t = i;
            tools[i] = chip(brushes, names[i], () -> selectTool(t));
            if(i==3){
                pixel=chip(brushes,"像素擦",()->eraser(false));
                stroke=chip(brushes,"整笔擦",()->eraser(true));
            }
        }
        divider(brushes);
        for (int i = 0; i < 4; i++) {
            final int k = i;
            View dot = new View(this);
            dots[i] = new GradientDrawable();
            dots[i].setShape(GradientDrawable.OVAL);
            dot.setBackground(dots[i]);
            dot.setContentDescription(new String[]{"红色", "黑色", "蓝色", "自定义颜色"}[i]);
            dot.setOnClickListener(v -> {
                if (k == 3) colorDialog();
                else { board.color = swatches[k]; status(); }
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(30), dp(30));
            p.setMargins(dp(7), 0, dp(7), 0);
            brushes.addView(dot, p);
        }
        brushChip = chip(brushes, "", () -> {
            int t = board.tool < 4 ? board.tool : lastPen;
            new BrushPanel(this, t).show();
        });
        brushChip.setTextColor(BLUE);
        brushChip.setTextSize(13);
        divider(brushes);
        fingerButton = chip(brushes, "手指书写", () -> { board.finger = !board.finger; status(); });
        chip(brushes, "选区操作", () -> selectionMenu());
        divider(brushes);
        chip(brushes,"笔按键",()->new PenPanel(this,penKeys).show());
        for(int i=0;i<PenKeys.COUNT;i++){
            final int k=i;
            quick[i]=chip(brushes,"",()->penKeys.run(k));
            quick[i].setPadding(dp(6),0,dp(6),0);
            quick[i].setTextColor(BLUE);
            quick[i].setTextSize(13);
            quick[i].setOnLongClickListener(v->{new PenPanel(this,penKeys).show();return true;});
        }
        pinButton = chip(brushes, "解除锁定", () -> { board.pinned = null; status(); });

        View line = new View(this);
        line.setBackgroundColor(0xffe1e5ef);
        root.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));

        // 节点上下调节模式条（平时隐藏，点击「调节点」或长按节点「上下调节位置」显示）
        adjustBar = new LinearLayout(this);
        adjustBar.setOrientation(LinearLayout.HORIZONTAL);
        adjustBar.setGravity(Gravity.CENTER_VERTICAL);
        adjustBar.setBackgroundColor(0xffedf3ff);
        adjustBar.setPadding(dp(12), dp(4), dp(12), dp(4));
        adjustBar.setVisibility(View.GONE);
        TextView hint = new TextView(this);
        hint.setText("拖动节点上下调距");
        hint.setTextSize(13);
        hint.setTypeface(Typeface.DEFAULT_BOLD);
        hint.setTextColor(0xff153675);
        hint.setPadding(0, 0, dp(10), 0);
        adjustBar.addView(hint);
        cascadeChip = chip(adjustBar, "联动后方", () -> { board.adjustCascade = true; status(); board.invalidate(); });
        soloChip = chip(adjustBar, "仅移此节点", () -> { board.adjustCascade = false; status(); board.invalidate(); });
        divider(adjustBar);
        autoSpaceChip = chip(adjustBar, "", () -> {
            board.setAutoSpace(!board.maps.autoSpace);
            saveBrushPrefs();
        });
        divider(adjustBar);
        chip(adjustBar, "重置手动位置", () -> board.resetAllManualOffsets());
        TextView doneAdj = chip(adjustBar, "完成", () -> setAdjustMode(false));
        doneAdj.setSelected(true);
        HorizontalScrollView adjustScroll = new HorizontalScrollView(this);
        adjustScroll.setHorizontalScrollBarEnabled(false);
        adjustScroll.setBackgroundColor(0xffedf3ff);
        adjustScroll.addView(adjustBar);
        // 用 adjustBar 自身父容器控制整体显隐
        adjustScroll.setVisibility(View.GONE);
        adjustBar.setTag(adjustScroll);
        adjustBar.setVisibility(View.VISIBLE);
        root.addView(adjustScroll, new LinearLayout.LayoutParams(-1, -2));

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

    void divider(LinearLayout parent){
        View v=new View(this);v.setBackgroundColor(0xffdce5f1);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(.7f),dp(20));p.setMargins(dp(9),0,dp(9),0);parent.addView(v,p);
    }
    LinearLayout bar(LinearLayout parent) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(4), dp(8), dp(4));
        scroll.addView(row);
        parent.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    TextView chip(LinearLayout row, String text, Runnable action) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(14);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(11), 0, dp(11), 0);
        String[] buttons={"钢笔","铅笔","马克笔","橡皮","框选","浏览","文件","搜索","全景","图片","撤销","重做"};
        String[] icons={"pen","pencil","marker","erase","select","pan","folder","search","fit","image","undo","redo"};
        int icon=Arrays.asList(buttons).indexOf(text);
        if(icon>=0){
            int id=getResources().getIdentifier("ic_"+icons[icon],"drawable",getPackageName());
            Drawable mark=getDrawable(id).mutate();
            mark.setTintList(new ColorStateList(new int[][]{{android.R.attr.state_selected},{}},new int[]{Color.WHITE,0xff334c6c}));
            v.setCompoundDrawablesWithIntrinsicBounds(mark,null,null,null);
            v.setCompoundDrawablePadding(dp(6));
        }
        v.setMinWidth(dp(44));
        v.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_selected}, {}}, new int[]{Color.WHITE, INK}));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_selected}, round(BLUE));
        bg.addState(new int[]{android.R.attr.state_pressed}, round(0xffdce5fc));
        bg.addState(new int[]{}, round(Color.WHITE));
        v.setBackground(bg);
        v.setOnClickListener(x -> action.run());
        row.addView(v, new LinearLayout.LayoutParams(-2, dp(40)));
        return v;
    }

    GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(10));
        return g;
    }

    /** 文字没变就不设：setText 会让整条工具栏重新排版。 */
    private static void label(TextView v, String text) { if (!text.contentEquals(v.getText())) v.setText(text); }

    void updateZoom() {
        if (zoomText == null || board.doc == null) return;
        float z = board.doc.zoom;
        label(zoomText, z <= 0 ? "适配" : z < .1f ? String.format(Locale.ROOT, "%.1f%%", z * 100) : Math.round(z * 100) + "%");
    }

    void status() {
        if (board == null || board.doc == null || pinButton == null) return;
        label(title, board.doc.name);
        updateZoom();

        for (int i = 0; i < tools.length; i++) tools[i].setSelected(board.tool == i);
        for (int i = 0; i < 4; i++) {
            int c = i < 3 ? swatches[i] : board.color;
            if(i==3 && board.color!=swatches[0]&&board.color!=swatches[1]&&board.color!=swatches[2]){
                dots[i].setGradientType(GradientDrawable.LINEAR_GRADIENT);dots[i].setColor(c);
            }else if(i==3){
                dots[i].setColors(new int[]{0xffff6363,0xffffc74a,0xff16b691,0xff3a86fa,0xff8d50d3,0xffff6363});
                dots[i].setGradientType(GradientDrawable.SWEEP_GRADIENT);
            }else dots[i].setColor(c);
            boolean on = i < 3 && board.color == c;
            dots[i].setStroke(dp(on || i == 3 ? 3 : 1), on ? 0xff8faaf5 : 0xffd5d9e3);
        }
        pixel.setVisibility(board.tool==3?View.VISIBLE:View.GONE);
        stroke.setVisibility(board.tool==3?View.VISIBLE:View.GONE);
        pixel.setSelected(!board.whole);
        stroke.setSelected(board.whole);
        if (brushChip != null) {
            int t = board.tool < 4 ? board.tool : lastPen;
            String bText;
            if (t == 0) bText = String.format(Locale.CHINA, "粗细 %.1f · 压感 %d%%", widths[0], Math.round(board.sensitivity * 100f));
            else if (t == 1) bText = String.format(Locale.CHINA, "铅笔 %.1f", widths[1]);
            else if (t == 2) bText = String.format(Locale.CHINA, "马克笔 %.0f", widths[2]);
            else bText = String.format(Locale.CHINA, "橡皮 %.0f", board.eraserSize);
            label(brushChip, bText);
        }
        if (adjustChip != null) {
            adjustChip.setSelected(board.adjustNodes);
            View holder = adjustBar != null ? (View) adjustBar.getTag() : null;
            if (holder != null) holder.setVisibility(board.adjustNodes ? View.VISIBLE : View.GONE);
            if (cascadeChip != null) cascadeChip.setSelected(board.adjustCascade);
            if (soloChip != null) soloChip.setSelected(!board.adjustCascade);
            if (autoSpaceChip != null) {
                label(autoSpaceChip, board.maps.autoSpace ? "自动避让：开" : "自动避让：关");
                autoSpaceChip.setSelected(board.maps.autoSpace);
            }
        }
        for(int i=0;i<PenKeys.COUNT;i++){
            int action=penKeys.choice[i];
            String name=penKeys.actions[action];
            if(action==0)name=board.tool==3?"回笔":"橡皮";
            if(action==1)name=board.tool==4?"回笔":"框选";
            if(action==10)name=board.tool==5?"回笔":"浏览";
            if(action==6)name=board.whole?"像素擦":"整笔擦";
            if(action==17)name="绑定";
            String text=(i+1)+" · "+name;
            label(quick[i], text);
        }
        fingerButton.setSelected(board.finger);
        pinButton.setVisibility(board.pinned == null ? View.GONE : View.VISIBLE);
        if(board.pinned!=null){
            String t=board.pinned.title;
            label(pinButton, "解除锁定 · "+(t.length()>10?t.substring(0,10)+"…":t));
            pinButton.setSelected(true);
        }
        undoButton.setAlpha(board.canUndo() ? 1f : 0.35f);
        redoButton.setAlpha(board.canRedo() ? 1f : 0.35f);
    }

    void setAdjustMode(boolean enabled) {
        if (board.busy()) return;
        if (enabled) board.settleNow();
        board.adjustNodes = enabled;
        if (enabled && !board.selected.isEmpty()) board.clearSelection();
        board.invalidate();
        status();
    }

    void selectTool(int t) {
        if (board.adjustNodes) setAdjustMode(false);
        if(board.tool==t && t<4)toolSettings(t);
        else useTool(t);
    }

    void useTool(int t){
        if(board.busy())return;
        if(board.adjustNodes) board.adjustNodes = false;
        board.tool=t;
        if(t<3){lastPen=t;board.width=widths[t];}
        if(t!=4 && !board.selected.isEmpty())board.clearSelection();
        board.invalidate();
        status();
    }
    void eraser(boolean whole){
        board.whole=whole;
        useTool(3);
    }

    void toolSettings(int t) {
        new BrushPanel(this, t).show();
    }

    void saveBrushPrefs() {
        SharedPreferences.Editor e = getPreferences(MODE_PRIVATE).edit();
        for (int i = 0; i < 3; i++) e.putFloat("width" + i, widths[i]);
        e.putInt("lastPen", lastPen)
                .putInt("inkColor", board.color)
                .putFloat("sensitivity", board.sensitivity)
                .putFloat("eraserSize", board.eraserSize)
                .putBoolean("whole", board.whole)
                .putBoolean("autoSpace", board.maps.autoSpace)
                .putBoolean("hoverCue", board.hover.enabled)
                .putFloat("hoverDepth", board.hover.depth)
                .apply();
    }

    interface FloatAction { void run(float value); }

    void slider(LinearLayout box, String label, float min, float max, float now, FloatAction action) {
        TextView text = new TextView(this);
        text.setText(String.format(Locale.CHINA, "%s  %.1f", label, now));
        SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setProgress(Math.round((now - min) / (max - min) * 100));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (!user) return;
                float v = min + (max - min) * p / 100f;
                text.setText(String.format(Locale.CHINA, "%s  %.1f", label, v));
                action.run(v);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        box.addView(text);
        box.addView(bar, new LinearLayout.LayoutParams(-1, dp(48)));
    }

    LinearLayout column() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(12), dp(24), dp(4));
        return box;
    }

    void colorDialog() {
        HsvView picker = new HsvView(this, board.color);
        LinearLayout box = column();
        box.addView(picker, new LinearLayout.LayoutParams(-1, dp(260)));
        new AlertDialog.Builder(this).setTitle("选择颜色").setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("使用", (d, w) -> {
                    board.color = Color.HSVToColor(picker.hsv);
                    status();
                }).show();
    }

    class HsvView extends View {
        final float[] hsv = new float[3];
        final Paint white = new Paint(), black = new Paint(), rainbow = new Paint();
        final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG), preview = new Paint();
        boolean onHue;

        HsvView(Context c, int color) {
            super(c);
            Color.colorToHSV(color, hsv);
        }

        float square() { return getHeight() - dp(72); }

        void rebuild() {
            int pure = Color.HSVToColor(new float[]{hsv[0], 1, 1});
            white.setShader(new LinearGradient(0, 0, getWidth(), 0, Color.WHITE, pure, Shader.TileMode.CLAMP));
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            black.setShader(new LinearGradient(0, 0, 0, square(), 0, Color.BLACK, Shader.TileMode.CLAMP));
            rainbow.setShader(new LinearGradient(0, 0, w, 0, new int[]{Color.RED, Color.YELLOW,
                    Color.GREEN, Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED}, null, Shader.TileMode.CLAMP));
            rebuild();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), s = square();
            c.drawRect(0, 0, w, s, white);
            c.drawRect(0, 0, w, s, black);
            c.drawRect(0, s + dp(12), w, s + dp(40), rainbow);
            preview.setColor(Color.HSVToColor(hsv));
            c.drawRect(0, s + dp(50), w, getHeight(), preview);
            mark.setStyle(Paint.Style.STROKE);
            mark.setStrokeWidth(dp(3));
            mark.setColor(hsv[2] > 0.6f && hsv[1] < 0.4f ? Color.BLACK : Color.WHITE);
            c.drawCircle(hsv[1] * w, (1 - hsv[2]) * s, dp(8), mark);
            mark.setColor(Color.BLACK);
            float x = hsv[0] / 360 * w;
            c.drawRect(x - dp(3), s + dp(10), x + dp(3), s + dp(42), mark);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                onHue = e.getY() > square();
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            float x = Math.max(0, Math.min(1, e.getX() / getWidth()));
            if (onHue) {
                hsv[0] = x * 359.9f;
                rebuild();
            } else {
                hsv[1] = x;
                hsv[2] = 1 - Math.max(0, Math.min(1, e.getY() / square()));
            }
            invalidate();
            return true;
        }
    }

    interface IndexAction { void run(int index); }

    void choose(String heading, String[] labels, IndexAction action) {
        new AlertDialog.Builder(this).setTitle(heading)
                .setItems(labels, (d, i) -> action.run(i)).show();
    }

    void inputMultiline(String heading, String initial, TextAction action) {
        EditText edit = new EditText(this);
        edit.setText(initial);
        edit.setMinLines(3);
        edit.setMaxLines(10);
        edit.setGravity(Gravity.TOP | Gravity.START);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        if (initial != null && initial.length() > 0) edit.setSelection(initial.length());
        LinearLayout box = column();
        box.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this).setTitle(heading).setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String s = edit.getText().toString().trim();
                    if (s.length() > 0) action.run(s);
                    else toast("内容不能为空");
                }).show();
    }

    void input(String heading, String initial, TextAction action) {
        EditText edit = new EditText(this);
        edit.setText(initial);
        edit.setSelectAllOnFocus(true);
        LinearLayout box = column();
        box.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this).setTitle(heading).setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                    String s = edit.getText().toString().trim();
                    if (s.length() > 0) action.run(s);
                    else toast("内容不能为空");
                }).show();
    }

    void pickNode(String heading, boolean lessons, Set<Node> excluded, NodeAction action) {
        LinearLayout box = column();
        EditText query = new EditText(this);
        query.setSingleLine();
        query.setHint(lessons ? "输入标题或讲次数字" : "输入节点标题");
        ListView list = new ListView(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1);
        list.setAdapter(adapter);
        box.addView(query);
        box.addView(list, new LinearLayout.LayoutParams(-1, dp(360)));
        ArrayList<Object> results = new ArrayList<>();
        ArrayList<Node> all = board.doc.all();
        TreeMap<Integer,String> episodes = new TreeMap<>();
        for (Node n : all) if (n.episode > 0) episodes.put(n.episode,n.title);
        Runnable filter = () -> {
            String q = query.getText().toString().trim().toLowerCase(Locale.ROOT);
            results.clear();
            adapter.setNotifyOnChange(false);
            adapter.clear();
            if (lessons) for (int p : episodes.keySet()) {
                if (q.length() == 0 || q.equals(String.valueOf(p)) || q.equals("第" + p + "讲") || q.equals("p" + p) || q.equals("p0" + p) || episodes.get(p).toLowerCase(Locale.ROOT).contains(q)) {
                    results.add(p);
                    adapter.add("P" + (p<10?"0":"") + p + "    " + episodes.get(p));
                }
            }
            for (Node n : all) {
                if (results.size() >= 300) break;
                if (excluded != null && excluded.contains(n)) continue;
                if (n.title.toLowerCase(Locale.ROOT).contains(q)) {
                    results.add(n);
                    adapter.add(n.parent == null ? n.title : n.title + "  ‹ " + n.parent.title);
                }
            }
            adapter.notifyDataSetChanged();
        };
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { filter.run(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        filter.run();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(heading).setView(box)
                .setNegativeButton("关闭", null).show();
        list.setOnItemClickListener((parent, view, i, id) -> {
            dialog.dismiss();
            Object o = results.get(i);
            if (o instanceof Node) action.run((Node) o);
            else board.showLesson((Integer) o);
        });
    }

    void reveal(Node n) {
        for (Node p = n.parent; p != null; p = p.parent) p.collapsed = false;
        board.refresh();
        board.focus(n);
    }

    void nodeMenu(Node n) {
        ArrayList<Node> siblings = n.parent == null ? board.doc.roots : n.parent.kids;
        int at = siblings.indexOf(n);
        boolean hasOffset = n.parent != null && (Math.abs(n.ry) > 0.5f || Math.abs(n.rx) > 0.5f);
        ArrayList<String> items = new ArrayList<>(Arrays.asList(
                "编辑标题", "添加子节点", "添加同级节点", "粘贴到此节点",
                "上下调节位置（联动/单移）", "上移顺序", "下移顺序", "移动到其他节点",
                n.collapsed ? "展开" : "折叠",
                board.pinned == n ? "解除手动锁定" : "锁定：新笔迹归属此节点",
                "将选区绑定到此节点"));
        if (hasOffset) items.add("恢复此节点默认位置");
        items.add("删除节点");
        choose(n.title, items.toArray(new String[0]), i -> {
            if (i == 0) input("编辑标题", n.title, s -> {
                String old = n.title;
                board.edit(() -> n.title = s, () -> n.title = old);
            });
            else if (i == 1) addNode(n, n.kids.size());
            else if (i == 2) addNode(n.parent, at + 1);
            else if (i == 3) pasteIntoNode(n);
            else if (i == 4) setAdjustMode(true);
            else if (i == 5 || i == 6) {
                int to = at + (i == 5 ? -1 : 1);
                if (to < 0 || to >= siblings.size()) toast("已经到头了");
                else {
                    Runnable swap = () -> Collections.swap(siblings, at, to);
                    board.edit(swap, swap);
                }
            } else if (i == 7) moveNode(n);
            else if (i == 8) {
                boolean old = n.collapsed;
                board.edit(() -> n.collapsed = !old, () -> n.collapsed = old, n);
            } else if (i == 9) {
                board.pinned = board.pinned == n ? null : n;
                status();
            } else if (i == 10) {
                if (board.selected.isEmpty()) toast("请先框选内容");
                else board.bindSelected(n);
            } else if (hasOffset && i == 11) {
                board.resetNodeOffset(n);
            } else confirm("删除节点", "将删除该节点、全部下级及其笔迹和图片，可撤销。", () -> deleteNode(n));
        });
    }

    void canvasMenu(float wx, float wy) {
        ClipPaste.Payload clip = ClipPaste.read(this);
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        if (clip.hasImages()) {
            String suffix = clip.imageCount() > 1 ? "（" + clip.imageCount() + " 张）" : "";
            labels.add("粘贴图片" + suffix);
            actions.add(() -> pasteImages(clip, wx, wy, null));
        }
        if (clip.hasText()) {
            labels.add("粘贴文字 · " + clip.textPreview());
            actions.add(() -> pasteText(clip, wx, wy, null));
            labels.add("粘贴为导图节点");
            actions.add(() -> pasteTextAsNode(clip, wx, wy, null));
        }
        if (clip.hasImages() && clip.hasText()) {
            labels.add("全部粘贴（图片 + 文字）");
            actions.add(() -> {
                pasteImages(clip, wx, wy, null);
                pasteText(clip, wx, wy + 40, null);
            });
        }
        labels.add("新建文字批注");
        actions.add(() -> inputMultiline("新建文字批注", "", s -> board.insertTextAt(s, wx, wy, null)));
        labels.add("从相册插入图片");
        actions.add(() -> {
            pendingPasteX = wx;
            pendingPasteY = wy;
            hasPendingPaste = true;
            pickFile(PICK_IMAGE, "image/*");
        });
        choose(clip.isEmpty() ? "画布（剪贴板为空）" : "粘贴到此处",
                labels.toArray(new String[0]), i -> actions.get(i).run());
    }

    void textItemMenu(Item it) {
        String preview = it.text == null ? "" : it.text.replace('\n', ' ').trim();
        if (preview.length() > 16) preview = preview.substring(0, 16) + "…";
        String[] labels = {"编辑文字", "修改文字颜色", "复制文字到剪贴板", "选中 / 调整大小与绑定", "在此处粘贴", "删除文字批注"};
        choose(preview.isEmpty() ? "文字批注" : preview, labels, i -> {
            if (i == 0) inputMultiline("编辑文字", it.text == null ? "" : it.text, s -> board.editTextItem(it, s));
            else if (i == 1) choose("选择文字颜色", new String[]{"深墨黑", "重点蓝", "醒目红", "自定义颜色"}, c -> {
                if (c == 0) board.recolorItem(it, INK);
                else if (c == 1) board.recolorItem(it, BLUE);
                else if (c == 2) board.recolorItem(it, swatches[0]);
                else colorDialogForItem(it);
            });
            else if (i == 2) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("枝墨文字", it.text == null ? "" : it.text));
                    toast("已复制文字");
                }
            } else if (i == 3) board.selectOne(it);
            else if (i == 4) {
                RectF r = it.world();
                canvasMenu(r.right + 28, r.centerY());
            } else board.deleteOne(it);
        });
    }

    void colorDialogForItem(Item it) {
        HsvView picker = new HsvView(this, it.color);
        LinearLayout box = column();
        box.addView(picker, new LinearLayout.LayoutParams(-1, dp(260)));
        new AlertDialog.Builder(this).setTitle("选择文字颜色").setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("使用", (d, w) -> board.recolorItem(it, Color.HSVToColor(picker.hsv))).show();
    }

    void pasteIntoNode(Node n) {
        ClipPaste.Payload clip = ClipPaste.read(this);
        if (clip.isEmpty()) {
            toast("剪贴板为空，请先复制文字或图片");
            return;
        }
        float wx = n.x + n.w + 48, wy = n.y;
        if (clip.hasImages() && !clip.hasText()) {
            pasteImages(clip, wx, wy, n);
            return;
        }
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        if (clip.hasImages()) {
            String suffix = clip.imageCount() > 1 ? "（" + clip.imageCount() + " 张）" : "";
            labels.add("粘贴图片" + suffix + "（绑定此节点）");
            actions.add(() -> pasteImages(clip, wx, wy, n));
        }
        if (clip.hasText()) {
            labels.add("粘贴为文字批注（绑定此节点）");
            actions.add(() -> pasteText(clip, wx, wy, n));
            labels.add("粘贴为子节点");
            actions.add(() -> pasteTextAsNode(clip, wx, wy, n));
        }
        if (clip.hasImages() && clip.hasText()) {
            labels.add("图片和文字全部粘贴");
            actions.add(() -> {
                pasteImages(clip, wx, wy, n);
                pasteText(clip, wx, wy + 40, n);
            });
        }
        String heading = n.title.length() > 12 ? n.title.substring(0, 12) + "…" : n.title;
        choose("粘贴到「" + heading + "」", labels.toArray(new String[0]), i -> actions.get(i).run());
    }

    void pasteImages(ClipPaste.Payload clip, float wx, float wy, Node owner) {
        int index = 0;
        for (byte[] bytes : clip.inlineImages) {
            float dx = index * 24f, dy = index * 24f;
            importImageBytes(bytes, wx + dx, wy + dy, owner);
            index++;
        }
        for (Uri uri : clip.imageUris) {
            float dx = index * 24f, dy = index * 24f;
            importClipUri(uri, wx + dx, wy + dy, owner);
            index++;
        }
    }

    void pasteText(ClipPaste.Payload clip, float wx, float wy, Node owner) {
        if (clip.text != null && !clip.text.isEmpty()) {
            board.insertTextAt(clip.text, wx, wy, owner);
        }
        int offset = (clip.text != null && !clip.text.isEmpty()) ? 1 : 0;
        for (Uri uri : clip.textUris) {
            importTextUri(uri, wx, wy + offset * 48f, owner, false);
            offset++;
        }
    }

    void pasteTextAsNode(ClipPaste.Payload clip, float wx, float wy, Node forcedParent) {
        if (clip.text != null && !clip.text.isEmpty()) {
            addPastedNode(clip.text, wx, wy, forcedParent);
            return;
        }
        if (!clip.textUris.isEmpty()) {
            importTextUri(clip.textUris.get(0), wx, wy, forcedParent, true);
        }
    }

    void addPastedNode(String raw, float wx, float wy, Node forcedParent) {
        String clean = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (clean.isEmpty()) return;
        Node parent = forcedParent != null ? forcedParent : board.maps.nearest(wx, wy);
        Node child = new Node(clean);
        ArrayList<Node> list = parent == null ? board.doc.roots : parent.kids;
        boolean collapsed = parent != null && parent.collapsed;
        int at = list.size();
        if (parent == null) {
            child.rx = wx;
            child.ry = wy;
        }
        board.edit(() -> {
            child.parent = parent;
            if (parent != null) parent.collapsed = false;
            list.add(at, child);
        }, () -> {
            list.remove(child);
            if (parent != null) parent.collapsed = collapsed;
            if (board.pinned == child) board.pinned = null;
        });
        board.focus(child);
    }

    void addNode(Node parent, int index) {
        input("新节点标题", "新节点", s -> {
            Node child = new Node(s);
            ArrayList<Node> list = parent == null ? board.doc.roots : parent.kids;
            boolean collapsed = parent != null && parent.collapsed;
            int at = Math.min(index, list.size());
            board.edit(() -> {
                child.parent = parent;
                if (parent != null) parent.collapsed = false;
                list.add(at, child);
            }, () -> {
                list.remove(child);
                if (parent != null) parent.collapsed = collapsed;
                if (board.pinned == child) board.pinned = null;
            });
            board.focus(child);
        });
    }

    void collect(Node n, Set<Node> out) {
        out.add(n);
        for (Node k : n.kids) collect(k, out);
    }

    void moveNode(Node n) {
        HashSet<Node> excluded = new HashSet<>();
        collect(n, excluded);
        pickNode("移动到（作为其子节点）", false, excluded, target -> {
            Node old = n.parent;
            ArrayList<Node> from = old == null ? board.doc.roots : old.kids;
            int at = from.indexOf(n);
            boolean collapsed = target.collapsed;
            board.settleNow();
            float rx = n.rx, ry = n.ry;
            board.edit(() -> {
                // 根节点的 rx/ry 是画布坐标，挂到别的节点下后不能当作手动间距
                if (old == null) { n.rx = 0f; n.ry = 0f; }
                from.remove(n);
                target.collapsed = false;
                target.kids.add(n);
                n.parent = target;
            }, () -> {
                target.kids.remove(n);
                target.collapsed = collapsed;
                from.add(at, n);
                n.parent = old;
                n.rx = rx;
                n.ry = ry;
            });
            board.focus(n);
        });
    }

    void deleteNode(Node n) {
        Doc d = board.doc;
        ArrayList<Node> list = n.parent == null ? d.roots : n.parent.kids;
        int at = list.indexOf(n);
        if (at < 0) return;
        HashSet<Node> gone = new HashSet<>();
        collect(n, gone);
        ArrayList<Item> before = new ArrayList<>(d.items), after = new ArrayList<>();
        for (Item it : before) if (it.owner == null || !gone.contains(it.owner)) after.add(it);
        if (gone.contains(board.pinned)) board.pinned = null;
        board.clearSelection();
        board.edit(() -> {
            list.remove(n);
            d.items.clear();
            d.items.addAll(after);
        }, () -> {
            list.add(at, n);
            d.items.clear();
            d.items.addAll(before);
        });
    }

    void confirm(String heading, String message, Runnable action) {
        new AlertDialog.Builder(this).setTitle(heading).setMessage(message)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> action.run()).show();
    }

    void selectionMenu() {
        if (board.selected == null || board.selected.isEmpty()) {
            toast("请先用“框选”选择内容");
            return;
        }
        choose("已选 " + board.selected.size() + " 项",
                new String[]{"绑定节点 · 拖到目标","复制","解绑","删除","取消选择"}, board.menu::action);
    }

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
        status();
        changed();
        if (!held.isEmpty()) {
            ArrayList<Intent> waiting = new ArrayList<>(held);
            held.clear();
            board.post(() -> {
                for (Intent in : waiting) handleShareIntent(in);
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
        saveBrushPrefs();
        super.onPause();
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (board != null && level >= TRIM_MEMORY_RUNNING_LOW) board.trim();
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
        decoder.shutdown();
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
        boolean usePending = request == PICK_IMAGE && hasPendingPaste;
        if (request == PICK_IMAGE) hasPendingPaste = false;
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == PICK_IMAGE) {
            if (usePending) importImageAt(uri, pendingPasteX, pendingPasteY, null);
            else importImage(uri);
        }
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

    void importImage(Uri uri) {
        importImageAt(uri, board.doc == null ? 0 : board.doc.cx, board.doc == null ? 0 : board.doc.cy, null);
    }

    void importImageAt(Uri uri, float wx, float wy, Node owner) {
        Doc target = board.doc;
        InputStream opened;
        try {
            opened = getContentResolver().openInputStream(uri);
        } catch (Throwable e) {
            toast("无法读取该图片");
            return;
        }
        if (opened == null) {
            toast("无法读取该图片");
            return;
        }
        decoder.execute(() -> {
            String name = UUID.randomUUID().toString() + ".img";
            File folder = store.images(), file = new File(folder, name);
            try {
                folder.mkdirs();
                try (InputStream in = opened;
                     FileOutputStream out = new FileOutputStream(file)) {
                    byte[] buffer = new byte[65536];
                    long total = 0;
                    for (int n; (n = in.read(buffer)) > 0; ) {
                        total += n;
                        if (total > (64L << 20)) throw new IOException("图片过大");
                        out.write(buffer, 0, n);
                    }
                    out.getFD().sync();
                }
                int[] size = new int[2];
                Bitmap preview = decode(file, 1024, size);
                ui.post(() -> {
                    if (board.doc == target && !isDestroyed()) {
                        cache.put(name + "@1024", preview);
                        board.insertImageAt(name, size[0], size[1], wx, wy, owner);
                    } else file.delete();
                });
            } catch (Exception | OutOfMemoryError e) {
                file.delete();
                ui.post(() -> toast("图片导入失败"));
            }
        });
    }

    boolean handleDrop(DragEvent event) {
        if (board == null || board.doc == null || isBlank() || event == null) return false;
        ClipData clip = event.getClipData();
        if (clip == null || clip.getItemCount() == 0) return false;
        float wx = board.screenToWorldX(event.getX());
        float wy = board.screenToWorldY(event.getY());
        DragAndDropPermissions perms = null;
        try {
            perms = requestDragAndDropPermissions(event);
            ClipPaste.Payload payload = new ClipPaste.Payload();
            ClipPaste.parseClip(this, clip, payload);
            if (payload.isEmpty()) return false;
            if (payload.hasImages()) pasteImages(payload, wx, wy, null);
            if (payload.hasText()) pasteText(payload, wx, payload.hasImages() ? wy + 40f : wy, null);
            return true;
        } finally {
            if (perms != null) {
                try { perms.release(); } catch (Throwable ignored) { }
            }
        }
    }

    void handleShareIntent(Intent intent) {
        if (intent == null || board == null || board.doc == null) return;
        if (updater != null && updater.handle(intent)) return;
        String action = intent.getAction();
        if (ACTION_USB_PASTE.equals(action) || Intent.ACTION_SEND.equals(action)
                || Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            if (isBlank()) {
                // 先记下来，打开笔记后再插入
                held.add(new Intent(intent));
                intent.setAction(Intent.ACTION_MAIN);
                toast("先打开一个笔记，内容会插进去");
                return;
            }
            Pop.closeAll(this);
            library.hide();
        }
        if (ACTION_USB_PASTE.equals(action)) {
            String fileName = intent.getStringExtra("file");
            intent.setAction(Intent.ACTION_MAIN);
            importInboxFile(fileName);
            return;
        }
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
        float wx = board.doc.cx, wy = board.doc.cy;
        boolean handled = false;
        if (Intent.ACTION_SEND.equals(action)) {
            Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream != null) {
                importClipUri(stream, wx, wy, null);
                handled = true;
            }
            CharSequence extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (extraText != null && extraText.toString().trim().length() > 0) {
                board.insertTextAt(extraText.toString(), wx, handled ? wy + 48f : wy, null);
                handled = true;
            }
        } else {
            ArrayList<Uri> streams = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (streams != null) {
                int idx = 0;
                for (Uri u : streams) {
                    if (u == null) continue;
                    importClipUri(u, wx + idx * 28f, wy + idx * 28f, null);
                    idx++;
                    handled = true;
                }
            }
        }
        if (handled) intent.setAction(Intent.ACTION_MAIN);
    }

    void importInboxFile(String fileName) {
        if (fileName == null || !fileName.matches("[A-Za-z0-9._-]{1,80}")) {
            toast("电脑推送文件名无效");
            return;
        }
        File extCache = getExternalCacheDir();
        if (extCache == null) {
            toast("无法访问应用缓存目录");
            return;
        }
        File inbox = new File(extCache, "inbox");
        File src = new File(inbox, fileName);
        if (!src.isFile()) {
            toast("未找到推送的文件");
            return;
        }
        Doc target = board.doc;
        float wx = target.cx, wy = target.cy;
        boolean asText = fileName.toLowerCase(Locale.ROOT).endsWith(".txt");
        decoder.execute(() -> {
            try {
                if (!src.getCanonicalPath().startsWith(inbox.getCanonicalPath() + File.separator)) {
                    return;
                }
                if (asText) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    try (InputStream in = new FileInputStream(src)) {
                        byte[] buf = new byte[16384];
                        int total = 0;
                        for (int n; (n = in.read(buf)) > 0; ) {
                            total += n;
                            if (total > 262144) break;
                            bos.write(buf, 0, n);
                        }
                    } finally {
                        src.delete();
                    }
                    String text = ClipPaste.tryUtf8Text(bos.toByteArray());
                    ui.post(() -> {
                        if (board.doc != target || isDestroyed()) return;
                        if (text == null) toast("推送文字为空或无法识别");
                        else {
                            board.insertTextAt(text, wx, wy, null);
                            toast("已从电脑插入文字");
                        }
                    });
                    return;
                }
                String name = UUID.randomUUID().toString() + ".img";
                File folder = store.images(), dest = new File(folder, name);
                try {
                    folder.mkdirs();
                    try (InputStream in = new FileInputStream(src);
                         FileOutputStream out = new FileOutputStream(dest)) {
                        byte[] buf = new byte[65536];
                        long total = 0;
                        for (int n; (n = in.read(buf)) > 0; ) {
                            total += n;
                            if (total > (64L << 20)) throw new IOException("图片过大");
                            out.write(buf, 0, n);
                        }
                        out.getFD().sync();
                    } finally {
                        src.delete();
                    }
                    int[] size = new int[2];
                    Bitmap preview = decode(dest, 1024, size);
                    ui.post(() -> {
                        if (board.doc == target && !isDestroyed()) {
                            cache.put(name + "@1024", preview);
                            board.insertImageAt(name, size[0], size[1], wx, wy, null);
                            toast("已从电脑插入图片");
                        } else dest.delete();
                    });
                } catch (Exception | OutOfMemoryError e) {
                    dest.delete();
                    ui.post(() -> toast("电脑图片解码失败"));
                }
            } catch (Exception e) {
                src.delete();
                ui.post(() -> toast("读取电脑推送内容失败"));
            }
        });
    }

    InputStream openClipStream(Uri uri) {
        ContentResolver resolver = getContentResolver();
        LinkedHashSet<String> mimes = new LinkedHashSet<>();
        try {
            String[] streamTypes = resolver.getStreamTypes(uri, "image/*");
            if (streamTypes != null) for (String m : streamTypes) if (m != null && !m.isEmpty()) mimes.add(m);
        } catch (Throwable ignored) { }
        try {
            String direct = resolver.getType(uri);
            if (direct != null && !direct.isEmpty()) mimes.add(direct);
        } catch (Throwable ignored) { }
        mimes.add("image/*");
        mimes.add("*/*");
        for (String mime : mimes) {
            AssetFileDescriptor afd = null;
            try {
                afd = resolver.openTypedAssetFileDescriptor(uri, mime, null);
                if (afd != null) return afd.createInputStream();
            } catch (Throwable ignored) {
                if (afd != null) try { afd.close(); } catch (Throwable ignored2) { }
            }
        }
        try {
            InputStream in = resolver.openInputStream(uri);
            if (in != null) return in;
        } catch (Throwable ignored) { }
        try {
            ParcelFileDescriptor pfd = resolver.openFileDescriptor(uri, "r");
            if (pfd != null) return new ParcelFileDescriptor.AutoCloseInputStream(pfd);
        } catch (Throwable ignored) { }
        return null;
    }

    void importClipUri(Uri uri, float wx, float wy, Node owner) {
        Doc target = board.doc;
        InputStream opened = openClipStream(uri);
        if (opened == null) {
            if ("com.xiaomi.continuity.universal.clipboard".equals(uri.getAuthority())) {
                toast("小米互联跨设备图片受系统白名单限制，请拖入画布或用「分享 → 枝墨笔记」插入");
            } else {
                toast("无法读取剪贴板内容");
            }
            return;
        }
        decoder.execute(() -> {
            String name = UUID.randomUUID().toString() + ".img";
            File folder = store.images(), file = new File(folder, name);
            try {
                folder.mkdirs();
                long total = 0;
                try (InputStream in = opened;
                     FileOutputStream out = new FileOutputStream(file)) {
                    byte[] buffer = new byte[65536];
                    for (int n; (n = in.read(buffer)) > 0; ) {
                        total += n;
                        if (total > (64L << 20)) throw new IOException("内容过大");
                        out.write(buffer, 0, n);
                    }
                    out.getFD().sync();
                }
                try {
                    int[] size = new int[2];
                    Bitmap preview = decode(file, 1024, size);
                    ui.post(() -> {
                        if (board.doc == target && !isDestroyed()) {
                            cache.put(name + "@1024", preview);
                            board.insertImageAt(name, size[0], size[1], wx, wy, owner);
                        } else file.delete();
                    });
                    return;
                } catch (Exception notImage) {
                    if (total > 0 && total <= 262144) {
                        byte[] raw = new byte[(int) total];
                        try (InputStream fis = new FileInputStream(file)) {
                            int off = 0;
                            while (off < raw.length) {
                                int r = fis.read(raw, off, raw.length - off);
                                if (r < 0) break;
                                off += r;
                            }
                        }
                        file.delete();
                        String asText = ClipPaste.tryUtf8Text(raw);
                        if (asText != null) {
                            ui.post(() -> {
                                if (board.doc == target && !isDestroyed()) board.insertTextAt(asText, wx, wy, owner);
                            });
                            return;
                        }
                    } else file.delete();
                    ui.post(() -> toast("不支持该剪贴板格式"));
                }
            } catch (Exception | OutOfMemoryError e) {
                file.delete();
                ui.post(() -> toast("粘贴失败"));
            }
        });
    }

    void importImageBytes(byte[] bytes, float wx, float wy, Node owner) {
        if (bytes == null || bytes.length == 0) return;
        Doc target = board.doc;
        decoder.execute(() -> {
            String name = UUID.randomUUID().toString() + ".img";
            File folder = store.images(), file = new File(folder, name);
            try {
                folder.mkdirs();
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(bytes);
                    out.getFD().sync();
                }
                int[] size = new int[2];
                Bitmap preview = decode(file, 1024, size);
                ui.post(() -> {
                    if (board.doc == target && !isDestroyed()) {
                        cache.put(name + "@1024", preview);
                        board.insertImageAt(name, size[0], size[1], wx, wy, owner);
                    } else file.delete();
                });
            } catch (Exception | OutOfMemoryError e) {
                file.delete();
                ui.post(() -> toast("图片粘贴失败"));
            }
        });
    }

    void importTextUri(Uri uri, float wx, float wy, Node owner, boolean asNode) {
        Doc target = board.doc;
        InputStream opened;
        try {
            opened = getContentResolver().openInputStream(uri);
        } catch (Throwable e) {
            toast("无法读取剪贴板文本");
            return;
        }
        if (opened == null) return;
        decoder.execute(() -> {
            try (InputStream in = opened; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[16384];
                int total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    total += n;
                    if (total > 262144) break;
                    bos.write(buf, 0, n);
                }
                String text = ClipPaste.tryUtf8Text(bos.toByteArray());
                if (text == null) {
                    ui.post(() -> toast("剪贴板文本无法识别"));
                    return;
                }
                ui.post(() -> {
                    if (board.doc != target || isDestroyed()) return;
                    if (asNode) addPastedNode(text, wx, wy, owner);
                    else board.insertTextAt(text, wx, wy, owner);
                });
            } catch (Exception e) {
                ui.post(() -> toast("粘贴文字失败"));
            }
        });
    }

    interface FileSource { ImageDecoder.Source of(File f) throws IOException; }

    /** 测试环境的 ImageDecoder 不认文件来源，由 TestApp 换成内存来源；正式运行不改。 */
    static FileSource fileSource = ImageDecoder::createSource;

    Bitmap decode(File file, int pixels, int[] size) throws IOException {
        return ImageDecoder.decodeBitmap(fileSource.of(file), (dec, info, source) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            if (size != null) {
                size[0] = w;
                size[1] = h;
            }
            float ratio = Math.min(1f, (float)pixels / Math.max(w,h));
            dec.setTargetSize(Math.max(1,Math.round(w*ratio)),Math.max(1,Math.round(h*ratio)));
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
    }

    /** 取图片，没有合适清晰度的就后台解码，好了通知画布；先用手头别的清晰度顶着，一张都没有时返回 null。 */
    Bitmap image(String filename, int desiredPixels) {
        int bucket = 256;
        while (bucket < desiredPixels && bucket < 4096) bucket *= 2;
        int pixels = bucket==4096 && cache.maxSize()<80000?2048:bucket;
        String key = filename + "@" + pixels;
        Bitmap ready = cache.get(key);
        if (ready != null) return ready;
        if (!loading.contains(key) && !decoder.isShutdown()) {
            if (decoding >= 10) starved.add(filename);
            else {
                loading.add(key);
                decoding++;
                decoder.execute(() -> decodeFor(filename, pixels, key));
            }
        }
        return anyImage(filename);
    }

    private void decodeFor(String filename, int pixels, String key) {
        Bitmap b = null;
        try {
            b = decode(new File(store.images(), filename), pixels, null);
        } catch (Exception | OutOfMemoryError e) {
            // 保留 loading 标记，避免损坏的图片被反复解码
        }
        Bitmap got = b;
        ui.post(() -> {
            decoding--;
            if (got != null) {
                cache.put(key, got);
                loading.remove(key);
                board.imageReady(filename);
            }
            // 刚才排不上队的，让画布重新来要一次
            ArrayList<String> again = new ArrayList<>(starved);
            starved.clear();
            for (String name : again) board.imageReady(name);
        });
    }

    /** 已解码的任意清晰度，优先大的。 */
    Bitmap anyImage(String filename) {
        for (int s = 4096; s >= 256; s /= 2) {
            Bitmap other = cache.get(filename + "@" + s);
            if (other != null) return other;
        }
        return null;
    }

    void help() {
        new AlertDialog.Builder(this).setTitle("使用帮助").setMessage(
                "书写：手写笔直接书写；开启“手指书写”后可单指作画，双指缩放平移。\n\n"
                + "笔刷：点工具栏「粗细 / 压感」入口（或再点一次当前笔刷/橡皮）可打开实时预览面板，调整钢笔、铅笔、马克笔和橡皮的粗细，以及钢笔按压力度敏感度；点橡皮后可直接切像素擦或整笔擦。\n\n"
                + "节点排布：开启「自动避让」后，节点下挂较大手写内容/图片时会自动给后续节点让位（停笔约 1.5 秒后；只有二维真实碰到相邻内容才让位；手动留出的空位会先被用掉）；点顶部「调节点」可上下拖动节点微调间距（支持「联动后方」整组顺移或「仅移此节点」），关联的手写批注会同步跟随并自动保存记忆。\n\n"
                + "点「笔按键」设置两个手写笔快捷键，可短按实体键测试或点击工具栏同编号按钮。\n\n"
                + "手指点分支展开或折叠，长按节点可修改、增删、粘贴、调序、移动和锁定；手指长按画布空白处可直接粘贴剪贴板中的文字或图片，长按文字批注可编辑、改色或复制。也支持从分屏/相册直接拖入图片或文字，或通过系统「分享 → 枝墨笔记」快速插入。\n\n"
                + "归属：笔迹会自动跟随附近节点；锁定节点后，新笔迹固定归属该节点。\n\n"
                + "拖出矩形框选，拖框内移动，拖蓝色角点缩放。从浮条的「绑定节点」拖到目标，变绿后松手。也可先点绑定，再点目标。批注位置不变。\n\n"
                + "文件：点「文件」进入文件夹和笔记封面，底部＋新建；长按可多选或拖进文件夹；删除先进回收站。点左上角标题可重命名、移动、导出备份或并排合并。笔记自动保存在本机，请定期导出备份，卸载应用会删除本机数据。")
                .setPositiveButton("知道了", null).show();
    }
}
