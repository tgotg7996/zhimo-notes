package cn.zhimo.study;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.Locale;

/** 取色对话框、色盘控件和带数值的滑块。 */
final class ColorPicker {
    private final MainActivity a;

    ColorPicker(MainActivity a) { this.a = a; }

    interface FloatAction { void run(float value); }

    void slider(LinearLayout box, String label, float min, float max, float now, FloatAction action) {
        TextView text = new TextView(a);
        text.setText(String.format(Locale.CHINA, "%s  %.1f", label, now));
        SeekBar bar = new SeekBar(a);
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
        box.addView(bar, new LinearLayout.LayoutParams(-1, a.dp(48)));
    }

    void colorDialog() {
        HsvView picker = new HsvView(a, a.board.color);
        LinearLayout box = a.dialogs.column();
        box.addView(picker, new LinearLayout.LayoutParams(-1, a.dp(260)));
        new AlertDialog.Builder(a).setTitle("选择颜色").setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("使用", (d, w) -> {
                    a.board.color = Color.HSVToColor(picker.hsv);
                    a.toolbar.status();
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

        float square() { return getHeight() - a.dp(72); }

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
            c.drawRect(0, s + a.dp(12), w, s + a.dp(40), rainbow);
            preview.setColor(Color.HSVToColor(hsv));
            c.drawRect(0, s + a.dp(50), w, getHeight(), preview);
            mark.setStyle(Paint.Style.STROKE);
            mark.setStrokeWidth(a.dp(3));
            mark.setColor(hsv[2] > 0.6f && hsv[1] < 0.4f ? Color.BLACK : Color.WHITE);
            c.drawCircle(hsv[1] * w, (1 - hsv[2]) * s, a.dp(8), mark);
            mark.setColor(Color.BLACK);
            float x = hsv[0] / 360 * w;
            c.drawRect(x - a.dp(3), s + a.dp(10), x + a.dp(3), s + a.dp(42), mark);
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
}
