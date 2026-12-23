package cn.zhimo.study;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

class PenPanel extends Dialog {
    private static final int SLOT_COUNT = PenKeys.COUNT;
    private static final int PAPER = Color.WHITE;
    private static final int CARD = 0xFFF3F6FA;
    private static final int SOFT = 0xFFE5ECF5;
    private static final String HINT = "短按笔上的按键即可测试。此窗口打开时不会执行画布动作。";
    private static final String LEARN_HINT =
            "请将笔悬停在屏幕上方，短按要识别的按键。再点“取消识别”可退出。";

    private final MainActivity activity;
    private final PenKeys keys;
    private final TextView[] names = new TextView[SLOT_COUNT];
    private final TextView[] actions = new TextView[SLOT_COUNT];
    private final TextView[] learns = new TextView[SLOT_COUNT];
    private TextView feedback;

    private boolean touchDelivered;
    private boolean touchSwallowed;

    PenPanel(MainActivity a, PenKeys keys) {
        super(a);
        this.activity = a;
        this.keys = keys;
        keys.learn = -1;
        keys.feedback = HINT;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        keys.testing = true;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCanceledOnTouchOutside(false);
        setContentView(buildContent());

        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        keys.testing = true;
    }

    @Override
    protected void onStop() {
        keys.learn = -1;
        keys.testing = false;
        keys.lostFocus();
        super.onStop();
    }

    private View buildContent() {
        FrameLayout root = new FrameLayout(activity);
        int margin = activity.dp(12);
        root.setPadding(margin, margin, margin, margin);

        ScrollView scroll = new ScrollView(activity) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int max = activity.dp(560);
                if (MeasureSpec.getSize(widthSpec) > max) {
                    widthSpec = MeasureSpec.makeMeasureSpec(max, MeasureSpec.getMode(widthSpec));
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        scroll.setBackground(activity.toolbar.round(PAPER));
        scroll.setClipToOutline(true);
        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL));

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        int padding = activity.dp(18);
        body.setPadding(padding, padding, padding, padding);
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = text("手写笔", 18, MainActivity.INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        body.addView(title, block(0));

        for (int i = 0; i < SLOT_COUNT; i++) {
            body.addView(buildRow(i), block(10));
        }

        feedback = text("", 14, MainActivity.INK);
        feedback.setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10));
        feedback.setBackground(activity.toolbar.round(SOFT));
        feedback.setMinLines(2);
        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(feedback, block(12));

        Switch cue = new Switch(activity);
        cue.setText("悬空笔影（影尖即落点）");
        cue.setTextSize(15);
        cue.setTextColor(MainActivity.INK);
        cue.setMinHeight(activity.dp(46));
        cue.setPadding(activity.dp(12), activity.dp(4), activity.dp(12), activity.dp(4));
        cue.setBackground(activity.toolbar.round(CARD));
        cue.setChecked(activity.board.hover.enabled);
        cue.setOnCheckedChangeListener((view, on) -> {
            activity.board.hover.toggle(on);
            activity.toolbar.saveBrushPrefs();
        });
        body.addView(cue, block(10));
        body.addView(buildDepth(), block(10));

        LinearLayout bottom = new LinearLayout(activity);
        bottom.setOrientation(LinearLayout.HORIZONTAL);

        TextView reset = button("恢复默认", SOFT, MainActivity.INK);
        reset.setOnClickListener(v -> {
            keys.learn = -1;
            keys.reset();
            keys.feedback = "已恢复默认设置。";
            refresh();
        });
        bottom.addView(reset, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView done = button("完成", MainActivity.BLUE, Color.WHITE);
        done.setOnClickListener(v -> dismiss());
        LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        doneParams.leftMargin = activity.dp(10);
        bottom.addView(done, doneParams);

        body.addView(bottom, block(14));
        return root;
    }

    /** 笔影深浅：左边滑条，右边按当前深浅画一支斜握的笔影。 */
    private View buildDepth() {
        final HoverCue sample = new HoverCue(activity.board, activity.getResources().getDisplayMetrics().density);
        for (int i = 0; i < 40; i++) sample.pose(.85f, -1.2f, .05f, 20);
        sample.inside = true;
        sample.shade = 1f;
        final View preview = new View(activity) {
            @Override
            protected void onDraw(Canvas c) {
                sample.x = activity.dp(14);
                sample.y = activity.dp(14);
                sample.depth = activity.board.hover.depth;
                // 跟随当前的笔；正在用橡皮等工具时显示最近用过的笔
                int pen = activity.board.tool <= HoverCue.MARKER ? activity.board.tool : activity.toolbar.lastPen;
                sample.shown = pen;
                sample.draw(c, pen, activity.board.color, 0, false);
            }
        };
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(activity.dp(12), activity.dp(6), activity.dp(4), activity.dp(6));
        row.setBackground(activity.toolbar.round(CARD));
        LinearLayout left = new LinearLayout(activity);
        left.setOrientation(LinearLayout.VERTICAL);
        final TextView label = text("", 15, MainActivity.INK);
        SeekBar bar = new SeekBar(activity);
        bar.setMax(30);
        bar.setProgress(Math.round((activity.board.hover.depth - .5f) * 20));
        bar.setContentDescription("笔影深浅");
        label.setText("笔影深浅 " + Math.round(activity.board.hover.depth * 100) + "%");
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (!user) return;
                activity.board.hover.depth = .5f + p / 20f;
                label.setText("笔影深浅 " + Math.round(activity.board.hover.depth * 100) + "%");
                preview.invalidate();
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) { }

            @Override
            public void onStopTrackingTouch(SeekBar s) { activity.toolbar.saveBrushPrefs(); }
        });
        left.addView(label);
        left.addView(bar, new LinearLayout.LayoutParams(-1, activity.dp(40)));
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(preview, new LinearLayout.LayoutParams(activity.dp(150), activity.dp(76)));
        return row;
    }

    private View buildRow(final int slot) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        int padding = activity.dp(12);
        card.setPadding(padding, padding, padding, padding);
        card.setBackground(activity.toolbar.round(CARD));

        names[slot] = text("", 15, MainActivity.INK);
        card.addView(names[slot], block(0));

        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.HORIZONTAL);

        actions[slot] = button("", PAPER, MainActivity.BLUE);
        actions[slot].setOnClickListener(v -> {
            keys.learn = -1;
            keys.feedback = HINT;
            refresh();
            activity.dialogs.choose("按键 " + (slot + 1) + " 的动作", keys.actions, index -> {
                keys.setAction(slot, index);
                keys.feedback = "按键 " + (slot + 1) + " 的动作已更新。";
                refresh();
            });
        });
        controls.addView(actions[slot], new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1));

        learns[slot] = button("重新识别", SOFT, MainActivity.INK);
        learns[slot].setOnClickListener(v -> {
            if (keys.learn == slot) {
                keys.learn = -1;
                keys.feedback = "已取消识别。";
            } else {
                keys.learn = slot;
                keys.feedback = LEARN_HINT;
            }
            refresh();
        });
        LinearLayout.LayoutParams learnParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
        learnParams.leftMargin = activity.dp(8);
        controls.addView(learns[slot], learnParams);

        card.addView(controls, block(8));
        return card;
    }

    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        return view;
    }

    private TextView button(String value, int background, int color) {
        TextView view = text(value, 15, color);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(activity.dp(46));
        view.setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8));
        view.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x333B6EA8), activity.toolbar.round(background), null));
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    private LinearLayout.LayoutParams block(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = activity.dp(top);
        return params;
    }

    private void refresh() {
        if (feedback == null) {
            return;
        }
        for (int i = 0; i < SLOT_COUNT; i++) {
            int choice = keys.choice[i];
            String action = choice >= 0 && choice < keys.actions.length
                    ? keys.actions[choice] : "选择动作";
            update(names[i], "按键 " + (i + 1) + "  ·  " + keys.label(i));
            update(actions[i], action + "  ▾");
            update(learns[i], keys.learn == i ? "取消识别" : "重新识别");
        }
        String message = keys.feedback;
        update(feedback, message == null || message.length() == 0 ? HINT : message);
    }

    private void update(TextView view, String value) {
        if (!value.contentEquals(view.getText())) {
            view.setText(value);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (keys.key(event)) {
            refresh();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (keys.motion(event)) {
            refresh();
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touchDelivered = false;
            touchSwallowed = false;
        }
        if (keys.motion(event)) {
            if (touchDelivered) {
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                touchDelivered = false;
            }
            touchSwallowed = true;
            refresh();
            return true;
        }
        if (touchSwallowed) {
            return true;
        }
        touchDelivered = action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL;
        return super.dispatchTouchEvent(event);
    }
}
