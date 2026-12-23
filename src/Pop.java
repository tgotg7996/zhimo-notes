package cn.zhimo.study;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.ArrayList;

/** 画在本窗口里的弹层：圆角菜单和居中面板。点外面或按返回关闭。 */
final class Pop extends FrameLayout {
    static final int GRAY = 0xff7d869c, RED = 0xffd43d3d;

    private final MainActivity a;
    private final View card;
    private Rect anchor;

    private Pop(MainActivity a, View card, int scrim) {
        super(a);
        this.a = a;
        this.card = card;
        setBackgroundColor(scrim);
        setClickable(true);
        setOnClickListener(v -> dismiss());
        card.setClickable(true);
    }

    private void attach() {
        setPadding(a.insets.left, a.insets.top, a.insets.right, a.insets.bottom);
        a.frame.addView(this, new FrameLayout.LayoutParams(-1, -1));
        setAlpha(0);
        animate().alpha(1).setDuration(120);
    }

    void dismiss() {
        if (getParent() == null) return;
        InputMethodManager keys = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (keys != null && getWindowToken() != null) keys.hideSoftInputFromWindow(getWindowToken(), 0);
        a.frame.removeView(this);
    }

    static Pop top(MainActivity a) {
        for (int i = a.frame.getChildCount() - 1; i >= 0; i--)
            if (a.frame.getChildAt(i) instanceof Pop) return (Pop) a.frame.getChildAt(i);
        return null;
    }

    static void closeAll(MainActivity a) {
        for (Pop p = top(a); p != null; p = top(a)) p.dismiss();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        // 旋转后菜单的锚点不再可靠
        if (anchor != null && ow > 0 && ow != w) post(this::dismiss);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (anchor == null) {
            super.onLayout(changed, l, t, r, b);
            return;
        }
        int w = card.getMeasuredWidth(), h = card.getMeasuredHeight(), edge = a.dp(2), pad = a.dp(16);
        int minX = getPaddingLeft() + edge, maxX = getWidth() - getPaddingRight() - w - edge;
        int minY = getPaddingTop() + edge, maxY = getHeight() - getPaddingBottom() - h - edge;
        int x = anchor.centerX() - w / 2;
        if (anchor.left < getWidth() / 3) x = anchor.left - pad;
        else if (anchor.right > getWidth() * 2 / 3) x = anchor.right - w + pad;
        int y = anchor.bottom - pad + a.dp(6);
        if (y > maxY) y = anchor.top - h + pad - a.dp(6);
        x = Math.max(minX, Math.min(maxX, x));
        y = Math.max(minY, Math.min(maxY, y));
        card.layout(x, y, x + w, y + h);
    }

    private static LinearLayout sheet(MainActivity a) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = a.dp(16);
        box.setBackground(new Art.Card(Color.WHITE, pad, a.dp(18), a.dp(11)));
        box.setPadding(pad, pad, pad, pad);
        return box;
    }

    // ---- 菜单 ----

    static final class Row {
        final int icon;
        final String label;
        final Runnable action;
        boolean danger;
        Row(int icon, String label, Runnable action) {
            this.icon = icon;
            this.label = label;
            this.action = action;
        }
        Row danger() { danger = true; return this; }
    }

    static Pop menu(MainActivity a, View from, Row... rows) {
        LinearLayout box = sheet(a);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, a.dp(6), 0, a.dp(6));
        box.addView(list);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        scroll.setVerticalScrollBarEnabled(false);
        Pop pop = new Pop(a, scroll, 0x0a0d1633);
        for (Row row : rows) {
            TextView v = text(a, row.label, 15, row.danger ? RED : MainActivity.INK);
            v.setGravity(Gravity.CENTER_VERTICAL);
            v.setPadding(a.dp(18), 0, a.dp(24), 0);
            v.setCompoundDrawablesWithIntrinsicBounds(
                    new Art.Icon(row.icon, row.danger ? RED : MainActivity.BLUE, a.dp(20)), null, null, null);
            v.setCompoundDrawablePadding(a.dp(14));
            v.setBackground(press(a, 0, 0));
            v.setContentDescription(row.label);
            v.setOnClickListener(x -> {
                pop.dismiss();
                row.action.run();
            });
            list.addView(v, new LinearLayout.LayoutParams(-1, a.dp(46)));
        }
        list.setMinimumWidth(a.dp(188));
        pop.anchor = bounds(a, from);
        pop.addView(scroll, new FrameLayout.LayoutParams(-2, -2));
        pop.attach();
        return pop;
    }

    static Rect bounds(MainActivity a, View v) {
        int[] at = new int[2], base = new int[2];
        v.getLocationInWindow(at);
        a.frame.getLocationInWindow(base);
        int x = at[0] - base[0], y = at[1] - base[1];
        return new Rect(x, y, x + v.getWidth(), y + v.getHeight());
    }

    // ---- 面板 ----

    /** 标题栏（关闭 / 标题 / 主按钮）加内容，居中显示。 */
    static final class Panel {
        final Pop pop;
        final TextView ok;
        Panel(Pop pop, TextView ok) {
            this.pop = pop;
            this.ok = ok;
        }
    }

    static Panel panel(MainActivity a, String title, String action, boolean danger, View body, int width, Runnable run) {
        LinearLayout box = sheet(a);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(a.dp(8), a.dp(8), a.dp(12), a.dp(8));
        ImageView close = icon(a, Art.CLOSE, GRAY, "关闭");
        head.addView(close, new LinearLayout.LayoutParams(a.dp(44), a.dp(44)));
        TextView heading = text(a, title, 17, MainActivity.INK);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setGravity(Gravity.CENTER);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        TextView ok = pill(a, action, danger ? RED : MainActivity.BLUE, Color.WHITE);
        head.addView(ok, new LinearLayout.LayoutParams(-2, a.dp(40)));
        box.addView(head);
        View hair = new View(a);
        hair.setBackgroundColor(0xffeef1f7);
        box.addView(hair, new LinearLayout.LayoutParams(-1, a.dp(1)));
        box.addView(body);

        FrameLayout holder = new FrameLayout(a) {
            @Override protected void onMeasure(int w, int h) {
                box.getLayoutParams().width = Math.min(a.dp(width) + a.dp(32), MeasureSpec.getSize(w));
                super.onMeasure(w, h);
            }
        };
        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(box);
        holder.addView(scroll, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        Pop pop = new Pop(a, scroll, 0x66101828);
        holder.setOnClickListener(v -> pop.dismiss());
        scroll.setClickable(true);
        box.setClickable(true);
        close.setOnClickListener(v -> pop.dismiss());
        ok.setOnClickListener(v -> run.run());
        pop.addView(holder, new FrameLayout.LayoutParams(-1, -1));
        pop.attach();
        return new Panel(pop, ok);
    }

    static void confirm(MainActivity a, String title, String message, String action, Runnable run) {
        TextView body = text(a, message, 15, MainActivity.INK);
        body.setPadding(a.dp(24), a.dp(18), a.dp(24), a.dp(22));
        body.setLineSpacing(a.dp(4), 1);
        Panel[] p = new Panel[1];
        p[0] = panel(a, title, action, true, body, 380, () -> {
            p[0].pop.dismiss();
            run.run();
        });
    }

    /** 只填一个名字的小面板。 */
    static void name(MainActivity a, String title, String initial, String action, MainActivity.TextAction run) {
        LinearLayout body = new LinearLayout(a);
        body.setPadding(a.dp(20), a.dp(20), a.dp(20), a.dp(22));
        EditText edit = field(a, initial, "起个名字");
        body.addView(edit, new LinearLayout.LayoutParams(-1, a.dp(48)));
        Panel[] p = new Panel[1];
        Runnable done = () -> {
            if (p[0].pop.getParent() == null) return;
            String s = edit.getText().toString().trim();
            if (s.isEmpty()) {
                a.toast("名字不能为空");
                return;
            }
            p[0].pop.dismiss();
            run.run(s);
        };
        p[0] = panel(a, title, action, false, body, 380, done);
        edit.setOnEditorActionListener((v, id, e) -> {
            done.run();
            return true;
        });
        focus(a, edit);
    }

    static void focus(MainActivity a, EditText edit) {
        edit.post(() -> {
            edit.requestFocus();
            InputMethodManager keys = (InputMethodManager) a.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keys != null) keys.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    static EditText field(MainActivity a, String value, String hint) {
        EditText edit = new EditText(a);
        edit.setText(value);
        edit.setHint(hint);
        edit.setTextSize(16);
        edit.setTextColor(MainActivity.INK);
        edit.setHintTextColor(0xffa5adc0);
        edit.setSingleLine();
        edit.setInputType(InputType.TYPE_CLASS_TEXT);
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        edit.setSelectAllOnFocus(true);
        GradientDrawable bg = round(a, 0xfff2f4f9, 12);
        edit.setBackground(bg);
        edit.setPadding(a.dp(14), 0, a.dp(14), 0);
        edit.setContentDescription("名字输入框");
        return edit;
    }

    // ---- 小部件 ----

    static TextView text(Context c, String s, float size, int color) {
        TextView v = new TextView(c);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        return v;
    }

    static GradientDrawable round(MainActivity a, int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(a.dp(radius));
        return g;
    }

    static Drawable press(MainActivity a, int color, float radius) {
        GradientDrawable mask = round(a, Color.WHITE, radius);
        return new RippleDrawable(android.content.res.ColorStateList.valueOf(0x221f4fd8),
                color == 0 ? null : round(a, color, radius), mask);
    }

    static TextView pill(MainActivity a, String s, int fill, int color) {
        TextView v = text(a, s, 15, color);
        v.setGravity(Gravity.CENTER);
        v.setPadding(a.dp(20), 0, a.dp(20), 0);
        v.setMinWidth(a.dp(72));
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setBackground(press(a, fill, 20));
        v.setContentDescription(s);
        return v;
    }

    static ImageView icon(MainActivity a, int kind, int color, String description) {
        ImageView v = new ImageView(a);
        v.setImageDrawable(new Art.Icon(kind, color, a.dp(22)));
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setBackground(press(a, 0, 22));
        v.setContentDescription(description);
        return v;
    }
}
