package cn.zhimo.study;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import java.util.Locale;

// Brush thickness & fountain-pen pressure sensitivity panel with real-time Ink preview.
final class BrushPanel extends Dialog {
    private static final int CARD = 0xFFF3F6FA;
    private static final int SOFT = 0xFFE5ECF5;
    private static final int MUTED = 0xFF66758A;

    private final MainActivity a;
    private final int tool;
    private final float minW, maxW;
    private final float[] presets;

    private PreviewView preview;
    private TextView widthLabel, sensLabel;
    private SeekBar widthSeek, sensSeek;
    private TextView[] presetViews;
    private TextView[] sensPresetViews;

    BrushPanel(MainActivity activity, int toolIndex) {
        super(activity);
        this.a = activity;
        this.tool = toolIndex;
        if (toolIndex == 2) {
            minW = 4f; maxW = 48f;
            presets = new float[]{8f, 14f, 22f, 32f, 44f};
        } else if (toolIndex == 3) {
            minW = 6f; maxW = 64f;
            presets = new float[]{12f, 24f, 36f, 52f};
        } else if (toolIndex == 1) {
            minW = 0.5f; maxW = 12f;
            presets = new float[]{1.2f, 2.0f, 3.2f, 5.0f, 8.0f};
        } else {
            minW = 0.5f; maxW = 12f;
            presets = new float[]{1.0f, 1.8f, 2.5f, 3.8f, 6.0f};
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCanceledOnTouchOutside(true);
        setContentView(buildContent());
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        syncUi();
    }

    @Override
    protected void onStop() {
        a.toolbar.saveBrushPrefs();
        a.toolbar.status();
        super.onStop();
    }

    private float currentWidth() {
        return tool == 3 ? a.board.eraserSize : a.toolbar.widths[tool];
    }

    private void applyWidth(float v) {
        v = Math.max(minW, Math.min(maxW, v));
        if (tool == 3) {
            a.board.eraserSize = v;
        } else {
            a.toolbar.widths[tool] = v;
            if (a.board.tool == tool) a.board.width = v;
        }
        a.toolbar.saveBrushPrefs();
        a.toolbar.status();
        syncUi();
    }

    private void applySensitivity(float s) {
        a.board.sensitivity = Math.max(0f, Math.min(1f, s));
        a.toolbar.saveBrushPrefs();
        a.toolbar.status();
        syncUi();
    }

    private View buildContent() {
        FrameLayout root = new FrameLayout(a);
        int margin = a.dp(12);
        root.setPadding(margin, margin, margin, margin);

        ScrollView scroll = new ScrollView(a) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int max = a.dp(540);
                if (MeasureSpec.getSize(widthSpec) > max) {
                    widthSpec = MeasureSpec.makeMeasureSpec(max, MeasureSpec.getMode(widthSpec));
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        scroll.setBackground(a.toolbar.round(Color.WHITE));
        scroll.setClipToOutline(true);
        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));

        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = a.dp(18);
        body.setPadding(pad, pad, pad, pad);
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        String[] titles = {"钢笔调节", "铅笔调节", "马克笔调节", "橡皮调节"};
        TextView title = label(titles[Math.max(0, Math.min(3, tool))], 18, MainActivity.INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        body.addView(title, block(0));

        preview = new PreviewView(a);
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, a.dp(108));
        previewLp.topMargin = a.dp(12);
        body.addView(preview, previewLp);

        // 粗细调节卡片
        LinearLayout widthCard = card();
        widthLabel = label("", 15, MainActivity.INK);
        widthLabel.setTypeface(Typeface.DEFAULT_BOLD);
        widthCard.addView(widthLabel, block(0));

        LinearLayout presetRow = new LinearLayout(a);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetViews = new TextView[presets.length];
        for (int i = 0; i < presets.length; i++) {
            final float val = presets[i];
            String txt = tool >= 2 ? String.valueOf(Math.round(val)) : String.format(Locale.ROOT, "%.1f", val);
            TextView pill = chip(txt);
            pill.setOnClickListener(v -> applyWidth(val));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, a.dp(38), 1);
            if (i > 0) lp.leftMargin = a.dp(6);
            presetRow.addView(pill, lp);
            presetViews[i] = pill;
        }
        widthCard.addView(presetRow, block(10));

        widthSeek = new SeekBar(a);
        widthSeek.setMax(200);
        widthSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (!user) return;
                float raw = minW + (maxW - minW) * (p / 200f);
                float rounded = tool >= 2 ? Math.round(raw) : Math.round(raw * 10f) / 10f;
                applyWidth(rounded);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        widthCard.addView(widthSeek, new LinearLayout.LayoutParams(-1, a.dp(44)));
        body.addView(widthCard, block(12));

        // 钢笔专属：按压力度敏感度调节
        if (tool == 0) {
            LinearLayout sensCard = card();
            sensLabel = label("", 15, MainActivity.INK);
            sensLabel.setTypeface(Typeface.DEFAULT_BOLD);
            sensCard.addView(sensLabel, block(0));

            String[] sensNames = {"无压感", "轻柔", "标准", "强笔锋"};
            float[] sensVals = {0f, 0.35f, 0.65f, 1f};
            LinearLayout sensRow = new LinearLayout(a);
            sensRow.setOrientation(LinearLayout.HORIZONTAL);
            sensPresetViews = new TextView[sensNames.length];
            for (int i = 0; i < sensNames.length; i++) {
                final float sv = sensVals[i];
                TextView pill = chip(sensNames[i]);
                pill.setOnClickListener(v -> applySensitivity(sv));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, a.dp(38), 1);
                if (i > 0) lp.leftMargin = a.dp(6);
                sensRow.addView(pill, lp);
                sensPresetViews[i] = pill;
            }
            sensCard.addView(sensRow, block(10));

            sensSeek = new SeekBar(a);
            sensSeek.setMax(100);
            sensSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                    if (!user) return;
                    applySensitivity(p / 100f);
                }
                @Override public void onStartTrackingTouch(SeekBar s) { }
                @Override public void onStopTrackingTouch(SeekBar s) { }
            });
            sensCard.addView(sensSeek, new LinearLayout.LayoutParams(-1, a.dp(44)));

            TextView tip = label("敏感度越高，轻重粗细差越大，快速撇、捺、钩收成尖锋；慢速顿笔收尾保持饱满。0% 为等宽书写。", 12, MUTED);
            sensCard.addView(tip, block(4));
            body.addView(sensCard, block(12));
        }

        // 橡皮专属：擦除方式切换
        if (tool == 3) {
            LinearLayout eraseCard = card();
            Switch modeSwitch = new Switch(a);
            modeSwitch.setText("整笔擦除（关闭则为像素局部擦）");
            modeSwitch.setTextSize(15);
            modeSwitch.setTextColor(MainActivity.INK);
            modeSwitch.setChecked(a.board.whole);
            modeSwitch.setOnCheckedChangeListener((btn, checked) -> {
                a.board.whole = checked;
                a.toolbar.saveBrushPrefs();
                a.toolbar.status();
            });
            eraseCard.addView(modeSwitch, block(0));
            body.addView(eraseCard, block(12));
        }

        TextView done = new TextView(a);
        done.setText("完成");
        done.setTextSize(15);
        done.setTextColor(Color.WHITE);
        done.setGravity(Gravity.CENTER);
        done.setMinHeight(a.dp(44));
        done.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x33FFFFFF), a.toolbar.round(MainActivity.BLUE), null));
        done.setOnClickListener(v -> dismiss());
        body.addView(done, block(14));
        return root;
    }

    private void syncUi() {
        float w = currentWidth();
        if (widthLabel != null) {
            String title = tool == 3 ? "橡皮大小" : "笔刷粗细";
            String num = tool >= 2 ? String.format(Locale.CHINA, "%.0f", w) : String.format(Locale.CHINA, "%.1f", w);
            widthLabel.setText(title + "   " + num);
        }
        if (widthSeek != null) {
            int p = Math.round((w - minW) / (maxW - minW) * 200f);
            widthSeek.setProgress(Math.max(0, Math.min(200, p)));
        }
        if (presetViews != null) {
            for (int i = 0; i < presets.length; i++) {
                boolean active = Math.abs(presets[i] - w) < (tool >= 2 ? 0.6f : 0.12f);
                styleChip(presetViews[i], active);
            }
        }
        if (tool == 0 && sensLabel != null) {
            int pct = Math.round(a.board.sensitivity * 100f);
            sensLabel.setText("按压力度敏感度   " + pct + "%");
            if (sensSeek != null) sensSeek.setProgress(pct);
            float[] sensVals = {0f, 0.35f, 0.65f, 1f};
            for (int i = 0; i < sensPresetViews.length; i++) {
                styleChip(sensPresetViews[i], Math.abs(sensVals[i] - a.board.sensitivity) < 0.04f);
            }
        }
        if (preview != null) preview.invalidate();
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        int p = a.dp(14);
        c.setPadding(p, p, p, p);
        c.setBackground(a.toolbar.round(CARD));
        return c;
    }

    private TextView label(String text, int sp, int color) {
        TextView v = new TextView(a);
        v.setText(text);
        v.setTextSize(sp);
        v.setTextColor(color);
        return v;
    }

    private TextView chip(String text) {
        TextView v = label(text, 13, MainActivity.INK);
        v.setGravity(Gravity.CENTER);
        v.setClickable(true);
        v.setFocusable(true);
        return v;
    }

    private void styleChip(TextView v, boolean active) {
        v.setTextColor(active ? Color.WHITE : MainActivity.INK);
        v.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x333B6EA8), a.toolbar.round(active ? MainActivity.BLUE : Color.WHITE), null));
    }

    private LinearLayout.LayoutParams block(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = a.dp(topDp);
        return lp;
    }

    // Replays sampled strokes through the same Nib + Ink pipeline as the canvas, so taper and contrast match.
    private final class PreviewView extends View {
        private final Ink previewInk = new Ink();
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Nib nib = new Nib();
        // 每个关键点：x, y, 压感, 速度(dp/ms)。按 4ms 一个采样重放，和真实落笔走同一条路径
        private final float[][] YONG = {
                {45, 4, .15f, .2f, 51, 9, .40f, .2f, 56, 16, .55f, .12f},
                {30, 33, .22f, .4f, 42, 32, .30f, .5f, 53, 30, .45f, .25f, 53, 31, .55f, .2f, 53, 58, .40f, .6f,
                        52, 82, .42f, .4f, 50, 89, .50f, .3f, 47, 88, .40f, .8f, 38, 80, .06f, 1.7f},
                {11, 50, .22f, .4f, 24, 48, .32f, .5f, 34, 45, .45f, .3f, 34, 46, .45f, .4f, 27, 64, .32f, .9f, 8, 84, .05f, 1.8f},
                {82, 33, .50f, .3f, 72, 45, .38f, .7f, 55, 54, .05f, 1.4f},
                {55, 46, .14f, .4f, 65, 63, .34f, .6f, 80, 79, .62f, .5f, 98, 86, .05f, 1.7f}};
        private final float[] WAVE = {0, 18, .10f, .4f, 18, -30, .25f, .5f, 36, 28, .62f, .35f, 54, -30, .22f, .5f,
                72, 26, .50f, .5f, 100, -34, .05f, 1.8f};

        PreviewView(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), den = getResources().getDisplayMetrics().density;
            bg.setStyle(Paint.Style.FILL);
            bg.setColor(0xFFFAFCFF);
            c.drawRoundRect(0, 0, w, h, a.dp(10), a.dp(10), bg);
            bg.setStyle(Paint.Style.STROKE);
            bg.setStrokeWidth(a.dp(1));
            bg.setColor(0xFFDCE5F3);
            c.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, a.dp(10), a.dp(10), bg);

            if (tool == 3) {
                float r = Math.min(h * 0.42f, a.board.eraserSize * den * 0.5f);
                bg.setStyle(Paint.Style.FILL);
                bg.setColor(0x181F4FD8);
                c.drawCircle(w / 2f, h / 2f, r, bg);
                bg.setStyle(Paint.Style.STROKE);
                bg.setStrokeWidth(1.5f * den);
                bg.setColor(MainActivity.BLUE);
                c.drawCircle(w / 2f, h / 2f, r, bg);
                return;
            }

            float k = h / den * 0.0078f, left = w / den * 0.5f;
            float wave = Math.min(left - 24f, 220f) / 100f;
            c.save();
            c.scale(den, den);
            for (float[] stroke : YONG) play(c, stroke, left * 0.55f - 52f * k, h / den * 0.11f, k, k, den);
            play(c, WAVE, left * 0.92f, h / den * 0.5f, wave, h / den * 0.0055f, den);
            c.restore();
        }

        private void play(Canvas c, float[] key, float ox, float oy, float kx, float ky, float den) {
            nib.begin(tool, a.toolbar.widths[tool], a.board.sensitivity, 1f, den);
            float time = 0f;
            int n = key.length / 4;
            for (int i = 0; i < n - 1; i++) {
                int p = Math.max(0, i - 1) * 4, q = i * 4, r = q + 4, s = Math.min(n - 1, i + 2) * 4;
                double span = Math.hypot((key[r] - key[q]) * kx, (key[r + 1] - key[q + 1]) * ky);
                int steps = Math.max(1, (int) Math.ceil(span / (4f * (key[q + 3] + key[r + 3]) / 2f)));
                for (int j = i == 0 ? 0 : 1; j <= steps; j++) {
                    float t = j / (float) steps;
                    float x = curve(key[p], key[q], key[r], key[s], t), y = curve(key[p + 1], key[q + 1], key[r + 1], key[s + 1], t);
                    // 离纸时压力在最后一小段才骤降
                    float fall = i == n - 2 && key[r + 2] < .1f ? t * t * t * t : t;
                    nib.add(ox + x * kx, oy + y * ky, key[q + 2] + (key[r + 2] - key[q + 2]) * fall, (long) time);
                    time += 4f;
                }
            }
            previewInk.endLive();
            previewInk.drawLive(c, nib, a.board.color, 1f);
        }

        private float curve(float a, float b, float c, float d, float t) {
            return b + .5f * t * (c - a + t * (2f * a - 5f * b + 4f * c - d + t * (3f * (b - c) + d - a)));
        }
    }
}
