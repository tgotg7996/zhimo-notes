package cn.zhimo.study;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Arrays;
import java.util.Locale;

/** 顶部两行工具栏和调节点栏的搭建与状态刷新，以及当前工具、笔刷粗细和色块。 */
final class Toolbar {
    private final MainActivity a;
    int lastPen;
    TextView pixel,stroke;
    final TextView[] quick=new TextView[PenKeys.COUNT];
    final float[] widths = {2.4f, 2f, 14f};
    final TextView[] tools = new TextView[6];
    final int[] swatches = {0xffd93636, 0xff17191f, MainActivity.BLUE};
    final GradientDrawable[] dots = new GradientDrawable[4];
    TextView title, zoomText, undoButton, redoButton, fingerButton, pinButton;
    TextView brushChip, adjustChip, cascadeChip, soloChip, autoSpaceChip;
    LinearLayout adjustBar;

    Toolbar(MainActivity a) { this.a = a; }

    /** 恢复上次用的笔刷、颜色和各项开关。 */
    void loadPrefs() {
        SharedPreferences prefs=a.getPreferences(Context.MODE_PRIVATE);
        for(int i=0;i<3;i++)widths[i]=prefs.getFloat("width"+i,widths[i]);
        lastPen=prefs.getInt("lastPen",0);
        a.board.tool=lastPen;
        a.board.width = widths[lastPen];
        a.board.color=prefs.getInt("inkColor",a.board.color);
        a.board.sensitivity=prefs.getFloat("sensitivity",a.board.sensitivity);
        a.board.whole=prefs.getBoolean("whole",false);
        a.board.eraserSize=prefs.getFloat("eraserSize",a.board.eraserSize);
        a.board.maps.autoSpace=prefs.getBoolean("autoSpace",true);
        a.board.hover.enabled=prefs.getBoolean("hoverCue",true);
        a.board.hover.depth=prefs.getFloat("hoverDepth",1f);
    }

    /** 依次把两行工具栏和调节点栏装进 root。 */
    void build(LinearLayout root) {
        LinearLayout top = bar(root);
        ImageView logo = new ImageView(a);
        int markId = a.getResources().getIdentifier("mark", "drawable", a.getPackageName());
        logo.setImageResource(markId != 0 ? markId : a.getApplicationInfo().icon);
        top.addView(logo,new LinearLayout.LayoutParams(a.dp(30),a.dp(30)));
        title = new TextView(a);
        title.setTextSize(17);
        title.setTextColor(MainActivity.BLUE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setMaxWidth(a.dp(200));
        title.setPadding(a.dp(8), 0, a.dp(8), 0);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setCompoundDrawablesWithIntrinsicBounds(null, null, new Art.Icon(Art.DOWN, MainActivity.BLUE, a.dp(16)), null);
        title.setCompoundDrawablePadding(a.dp(2));
        title.setBackground(Pop.press(a, 0, 10));
        title.setContentDescription("当前笔记菜单");
        title.setOnClickListener(v -> a.titleMenu());
        top.addView(title, new LinearLayout.LayoutParams(-2, a.dp(40)));
        chip(top, "文件", () -> a.showLibrary());
        chip(top, "搜索", () -> a.nodes.pickNode("搜索讲次或知识点", true, null, n -> a.nodes.reveal(n)));
        divider(top);
        chip(top, "新增根节点", () -> a.nodes.addNode(null, a.board.doc.roots.size()));
        chip(top, "主干", () -> a.dialogs.choose("查看层级", new String[]{"五章主干", "专题层级"},
                i -> a.board.levels(i + 1)));
        chip(top, "全部展开", () -> a.board.levels(99));
        adjustChip = chip(top, "调节点", () -> setAdjustMode(!a.board.adjustNodes));
        chip(top, "全景", () -> a.board.overview());
        chip(top, "－", () -> a.board.zoomBy(0.8f));
        zoomText = chip(top, "100%", () -> a.board.overview());
        // 宽度固定，缩放途中数字一直变也不用重排工具栏
        zoomText.setWidth(a.dp(66));
        chip(top, "＋", () -> a.board.zoomBy(1.25f));
        divider(top);
        chip(top, "图片", () -> { a.imports.hasPendingPaste = false; a.pickFile(MainActivity.PICK_IMAGE, "image/*"); });
        undoButton = chip(top, "撤销", () -> { a.board.undo(); status(); });
        redoButton = chip(top, "重做", () -> { a.board.redo(); status(); });
        chip(top, "帮助", () -> a.dialogs.help());

        View hair=new View(a);hair.setBackgroundColor(0xffebeff6);
        root.addView(hair,new LinearLayout.LayoutParams(-1,a.dp(.6f)));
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
            View dot = new View(a);
            dots[i] = new GradientDrawable();
            dots[i].setShape(GradientDrawable.OVAL);
            dot.setBackground(dots[i]);
            dot.setContentDescription(new String[]{"红色", "黑色", "蓝色", "自定义颜色"}[i]);
            dot.setOnClickListener(v -> {
                if (k == 3) a.colors.colorDialog();
                else { a.board.color = swatches[k]; status(); }
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(a.dp(30), a.dp(30));
            p.setMargins(a.dp(7), 0, a.dp(7), 0);
            brushes.addView(dot, p);
        }
        brushChip = chip(brushes, "", () -> {
            int t = a.board.tool < 4 ? a.board.tool : lastPen;
            new BrushPanel(a, t).show();
        });
        brushChip.setTextColor(MainActivity.BLUE);
        brushChip.setTextSize(13);
        divider(brushes);
        fingerButton = chip(brushes, "手指书写", () -> { a.board.finger = !a.board.finger; status(); });
        chip(brushes, "选区操作", () -> a.nodes.selectionMenu());
        divider(brushes);
        chip(brushes,"笔按键",()->new PenPanel(a,a.penKeys).show());
        for(int i=0;i<PenKeys.COUNT;i++){
            final int k=i;
            quick[i]=chip(brushes,"",()->a.penKeys.run(k));
            quick[i].setPadding(a.dp(6),0,a.dp(6),0);
            quick[i].setTextColor(MainActivity.BLUE);
            quick[i].setTextSize(13);
            quick[i].setOnLongClickListener(v->{new PenPanel(a,a.penKeys).show();return true;});
        }
        pinButton = chip(brushes, "解除锁定", () -> { a.board.pinned = null; status(); });

        View line = new View(a);
        line.setBackgroundColor(0xffe1e5ef);
        root.addView(line, new LinearLayout.LayoutParams(-1, a.dp(1)));

        // 节点上下调节模式条（平时隐藏，点击「调节点」或长按节点「上下调节位置」显示）
        adjustBar = new LinearLayout(a);
        adjustBar.setOrientation(LinearLayout.HORIZONTAL);
        adjustBar.setGravity(Gravity.CENTER_VERTICAL);
        adjustBar.setBackgroundColor(0xffedf3ff);
        adjustBar.setPadding(a.dp(12), a.dp(4), a.dp(12), a.dp(4));
        adjustBar.setVisibility(View.GONE);
        TextView hint = new TextView(a);
        hint.setText("拖动节点上下调距");
        hint.setTextSize(13);
        hint.setTypeface(Typeface.DEFAULT_BOLD);
        hint.setTextColor(0xff153675);
        hint.setPadding(0, 0, a.dp(10), 0);
        adjustBar.addView(hint);
        cascadeChip = chip(adjustBar, "联动后方", () -> { a.board.adjustCascade = true; status(); a.board.invalidate(); });
        soloChip = chip(adjustBar, "仅移此节点", () -> { a.board.adjustCascade = false; status(); a.board.invalidate(); });
        divider(adjustBar);
        autoSpaceChip = chip(adjustBar, "", () -> {
            a.board.setAutoSpace(!a.board.maps.autoSpace);
            saveBrushPrefs();
        });
        divider(adjustBar);
        chip(adjustBar, "重置手动位置", () -> a.board.resetAllManualOffsets());
        TextView doneAdj = chip(adjustBar, "完成", () -> setAdjustMode(false));
        doneAdj.setSelected(true);
        HorizontalScrollView adjustScroll = new HorizontalScrollView(a);
        adjustScroll.setHorizontalScrollBarEnabled(false);
        adjustScroll.setBackgroundColor(0xffedf3ff);
        adjustScroll.addView(adjustBar);
        // 用 adjustBar 自身父容器控制整体显隐
        adjustScroll.setVisibility(View.GONE);
        adjustBar.setTag(adjustScroll);
        adjustBar.setVisibility(View.VISIBLE);
        root.addView(adjustScroll, new LinearLayout.LayoutParams(-1, -2));
    }

    void divider(LinearLayout parent){
        View v=new View(a);v.setBackgroundColor(0xffdce5f1);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(a.dp(.7f),a.dp(20));p.setMargins(a.dp(9),0,a.dp(9),0);parent.addView(v,p);
    }

    LinearLayout bar(LinearLayout parent) {
        HorizontalScrollView scroll = new HorizontalScrollView(a);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(4));
        scroll.addView(row);
        parent.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    TextView chip(LinearLayout row, String text, Runnable action) {
        TextView v = new TextView(a);
        v.setText(text);
        v.setTextSize(14);
        v.setGravity(Gravity.CENTER);
        v.setPadding(a.dp(11), 0, a.dp(11), 0);
        String[] buttons={"钢笔","铅笔","马克笔","橡皮","框选","浏览","文件","搜索","全景","图片","撤销","重做"};
        String[] icons={"pen","pencil","marker","erase","select","pan","folder","search","fit","image","undo","redo"};
        int icon=Arrays.asList(buttons).indexOf(text);
        if(icon>=0){
            int id=a.getResources().getIdentifier("ic_"+icons[icon],"drawable",a.getPackageName());
            Drawable mark=a.getDrawable(id).mutate();
            mark.setTintList(new ColorStateList(new int[][]{{android.R.attr.state_selected},{}},new int[]{Color.WHITE,0xff334c6c}));
            v.setCompoundDrawablesWithIntrinsicBounds(mark,null,null,null);
            v.setCompoundDrawablePadding(a.dp(6));
        }
        v.setMinWidth(a.dp(44));
        v.setTextColor(new ColorStateList(
                new int[][]{{android.R.attr.state_selected}, {}}, new int[]{Color.WHITE, MainActivity.INK}));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_selected}, round(MainActivity.BLUE));
        bg.addState(new int[]{android.R.attr.state_pressed}, round(0xffdce5fc));
        bg.addState(new int[]{}, round(Color.WHITE));
        v.setBackground(bg);
        v.setOnClickListener(x -> action.run());
        row.addView(v, new LinearLayout.LayoutParams(-2, a.dp(40)));
        return v;
    }

    GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(a.dp(10));
        return g;
    }

    /** 文字没变就不设：setText 会让整条工具栏重新排版。 */
    private static void label(TextView v, String text) { if (!text.contentEquals(v.getText())) v.setText(text); }

    void updateZoom() {
        if (zoomText == null || a.board.doc == null) return;
        float z = a.board.doc.zoom;
        label(zoomText, z <= 0 ? "适配" : z < .1f ? String.format(Locale.ROOT, "%.1f%%", z * 100) : Math.round(z * 100) + "%");
    }

    void status() {
        if (a.board == null || a.board.doc == null || pinButton == null) return;
        label(title, a.board.doc.name);
        updateZoom();

        for (int i = 0; i < tools.length; i++) tools[i].setSelected(a.board.tool == i);
        for (int i = 0; i < 4; i++) {
            int c = i < 3 ? swatches[i] : a.board.color;
            if(i==3 && a.board.color!=swatches[0]&&a.board.color!=swatches[1]&&a.board.color!=swatches[2]){
                dots[i].setGradientType(GradientDrawable.LINEAR_GRADIENT);dots[i].setColor(c);
            }else if(i==3){
                dots[i].setColors(new int[]{0xffff6363,0xffffc74a,0xff16b691,0xff3a86fa,0xff8d50d3,0xffff6363});
                dots[i].setGradientType(GradientDrawable.SWEEP_GRADIENT);
            }else dots[i].setColor(c);
            boolean on = i < 3 && a.board.color == c;
            dots[i].setStroke(a.dp(on || i == 3 ? 3 : 1), on ? 0xff8faaf5 : 0xffd5d9e3);
        }
        pixel.setVisibility(a.board.tool==3?View.VISIBLE:View.GONE);
        stroke.setVisibility(a.board.tool==3?View.VISIBLE:View.GONE);
        pixel.setSelected(!a.board.whole);
        stroke.setSelected(a.board.whole);
        if (brushChip != null) {
            int t = a.board.tool < 4 ? a.board.tool : lastPen;
            String bText;
            if (t == 0) bText = String.format(Locale.CHINA, "粗细 %.1f · 压感 %d%%", widths[0], Math.round(a.board.sensitivity * 100f));
            else if (t == 1) bText = String.format(Locale.CHINA, "铅笔 %.1f", widths[1]);
            else if (t == 2) bText = String.format(Locale.CHINA, "马克笔 %.0f", widths[2]);
            else bText = String.format(Locale.CHINA, "橡皮 %.0f", a.board.eraserSize);
            label(brushChip, bText);
        }
        if (adjustChip != null) {
            adjustChip.setSelected(a.board.adjustNodes);
            View holder = adjustBar != null ? (View) adjustBar.getTag() : null;
            if (holder != null) holder.setVisibility(a.board.adjustNodes ? View.VISIBLE : View.GONE);
            if (cascadeChip != null) cascadeChip.setSelected(a.board.adjustCascade);
            if (soloChip != null) soloChip.setSelected(!a.board.adjustCascade);
            if (autoSpaceChip != null) {
                label(autoSpaceChip, a.board.maps.autoSpace ? "自动避让：开" : "自动避让：关");
                autoSpaceChip.setSelected(a.board.maps.autoSpace);
            }
        }
        for(int i=0;i<PenKeys.COUNT;i++){
            int action=a.penKeys.choice[i];
            String name=a.penKeys.actions[action];
            if(action==0)name=a.board.tool==3?"回笔":"橡皮";
            if(action==1)name=a.board.tool==4?"回笔":"框选";
            if(action==10)name=a.board.tool==5?"回笔":"浏览";
            if(action==6)name=a.board.whole?"像素擦":"整笔擦";
            if(action==17)name="绑定";
            String text=(i+1)+" · "+name;
            label(quick[i], text);
        }
        fingerButton.setSelected(a.board.finger);
        pinButton.setVisibility(a.board.pinned == null ? View.GONE : View.VISIBLE);
        if(a.board.pinned!=null){
            String t=a.board.pinned.title;
            label(pinButton, "解除锁定 · "+(t.length()>10?t.substring(0,10)+"…":t));
            pinButton.setSelected(true);
        }
        undoButton.setAlpha(a.board.canUndo() ? 1f : 0.35f);
        redoButton.setAlpha(a.board.canRedo() ? 1f : 0.35f);
    }

    void setAdjustMode(boolean enabled) {
        if (a.board.busy()) return;
        if (enabled) a.board.settleNow();
        a.board.adjustNodes = enabled;
        if (enabled && !a.board.selected.isEmpty()) a.board.clearSelection();
        a.board.invalidate();
        status();
    }

    void selectTool(int t) {
        if (a.board.adjustNodes) setAdjustMode(false);
        if(a.board.tool==t && t<4)toolSettings(t);
        else useTool(t);
    }

    void useTool(int t){
        if(a.board.busy())return;
        if(a.board.adjustNodes) a.board.adjustNodes = false;
        a.board.tool=t;
        if(t<3){lastPen=t;a.board.width=widths[t];}
        if(t!=4 && !a.board.selected.isEmpty())a.board.clearSelection();
        a.board.invalidate();
        status();
    }

    void eraser(boolean whole){
        a.board.whole=whole;
        useTool(3);
    }

    void toolSettings(int t) {
        new BrushPanel(a, t).show();
    }

    void saveBrushPrefs() {
        SharedPreferences.Editor e = a.getPreferences(Context.MODE_PRIVATE).edit();
        for (int i = 0; i < 3; i++) e.putFloat("width" + i, widths[i]);
        e.putInt("lastPen", lastPen)
                .putInt("inkColor", a.board.color)
                .putFloat("sensitivity", a.board.sensitivity)
                .putFloat("eraserSize", a.board.eraserSize)
                .putBoolean("whole", a.board.whole)
                .putBoolean("autoSpace", a.board.maps.autoSpace)
                .putBoolean("hoverCue", a.board.hover.enabled)
                .putFloat("hoverDepth", a.board.hover.depth)
                .apply();
    }
}
