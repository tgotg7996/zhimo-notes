package cn.zhimo.study;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;

/**
 * 悬空笔影。只负责画，不读写文档、不触发布局。
 * 钢笔、铅笔、马克笔各有自己的剪影、浓淡和颜色（见 outline / ink / tone）。
 * 书写工具没有任何圆点或光环：影尖本身就是落点，始终锁定在 (x, y)，任何高度都不偏移。
 * 从落点到笔尾是一整条连续的影子，没有单独的笔尖图层：最前端清晰，往后随离纸高度一路散开。
 * 光来自一整片面光源：笔杆上某点离纸越高，它的影子散得越宽、越淡（见 blur()）。
 * 因此立起或抬高时笔影宽而虚，放低斜握时收拢到笔杆本身的粗细；长度按 sin(倾角) 伸缩。
 * 连续书写的笔画间隙完全不出现；停笔悬停片刻后才淡入。出现与消失全程渐变，可随时中途反转。
 */
final class HoverCue {
    static final int PEN = 0, PENCIL = 1, MARKER = 2, ERASER = 3, SELECT = 4, PAN = 5, ADJUST = 6;

    /** 笔尾方向的符号。若真机上影子朝反方向，两个都改成 -1；只有左右（上下）相反时只改 X（Y）。 */
    private static final float SIGN_X = 1f, SIGN_Y = 1f;
    /** 写完抬笔后静默多久才显示；多久以内算“刚写过”；从远处靠近时的短延迟。单位毫秒。 */
    private static final int REST_MS = 420, RECENT_MS = 1200, APPROACH_MS = 120;
    /** 淡入、落笔淡出、离屏淡出的时长（毫秒）。 */
    private static final float IN_MS = 240f, TOUCH_MS = 140f, LEAVE_MS = 220f;
    private static final float REACH = 132f;
    /** 影长比例：STUB 为完全垂直时的最短影，STRETCH 为 sin(倾角) 的系数。 */
    private static final float STUB = .24f, STRETCH = 1.25f;
    /** 半影：SHARP 为贴纸处的最小模糊；LIFT 为抬到最高时多出的模糊；SCATTER 为笔身每升高 1dp 增加的模糊。单位 dp。 */
    private static final float SHARP = .35f, LIFT = 3.4f, SCATTER = .20f;
    /** 落点对焦：模糊从影尖的 0 起，沿纸面平滑长到应有的大小，只让最前端看得清。影子越短，对焦范围越小。 */
    private static final float FOCUS = 6f;
    /** 不透明度：BODY 笔杆，TIP 落点额外加深的量，沿影子平滑衰减。整体想再淡或再深，等比改这两个数。 */
    private static final float BODY = .21f, TIP = .294f;
    /** 贴图：沿笔身 COLS 列（靠近落点更密），横向 ROWS 行；画在 MESH_X × MESH_Y 的扇形网格上。 */
    private static final int COLS = 128, ROWS = 48, MESH_X = 32, MESH_Y = 8;
    /** 不上报倾角时的默认持笔姿势：笔尾朝右下 42°。 */
    private static final float IDLE_X = .60f * .743f, IDLE_Y = .60f * .669f;

    boolean enabled = true;
    /** 用户在「笔按键」面板里调的深浅倍数，1 为默认。 */
    float depth = 1f;
    float x, y;
    /** 笔身在屏幕上的投影向量：方向指向笔尾，长度为 sin(倾角)。滤波直接作用于向量，没有 ±π 跳变。 */
    float tailX = IDLE_X, tailY = IDLE_Y;
    /** 影轴单位向量，由落点指向笔尾。接近垂直握笔时方位不可靠，保持上一个稳定方向。 */
    float dirX = .743f, dirY = .669f;
    /** 视觉高度：0 贴屏，1 最高。由 lift() 从硬件读数换算，低处更灵敏。 */
    float height = .15f;
    /** 贴屏时的硬件读数（每次落笔自动校准）与常见最高读数。 */
    float contact = 0f, ceiling = .6f;
    /** 显隐相位 0~1，影子与辅助光标共用；实际不透明度为 alpha()。反转时只改方向，数值连续。 */
    float shade;
    /** 正在显示的工具。悬停中换工具时，先淡出旧的再淡入新的。 */
    int shown;
    boolean inside, eraserEnd;

    private final View view;
    private final float den;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint sprite = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final DashPathEffect dash;
    private final int[] pixels = new int[COLS * ROWS];
    /** 轮流使用，避免改写渲染线程可能还在读的上一帧贴图。 */
    private final Bitmap[] soft = new Bitmap[3];
    private final float[] mesh = new float[(MESH_X + 1) * (MESH_Y + 1) * 2];
    private int softAt, softKind = -1, softColor;
    private float softLift, softLean, softTop;
    private boolean posed, quick;
    private int asked;
    private int deviceId = Integer.MIN_VALUE;
    private float distanceMax, raw = -1f, blank;
    private long lastEvent, lastFrame, wroteAt = -RECENT_MS, restUntil;

    HoverCue(View view, float den) {
        this.view = view;
        this.den = den;
        dash = new DashPathEffect(new float[]{4 * den, 3 * den}, 0);
    }

    void event(MotionEvent e, int i) {
        if (!enabled) return;
        if (e.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) {
            leave(false);
            return;
        }
        long now = e.getEventTime();
        boolean fresh = !inside && shade < .02f;
        x = e.getX(i);
        y = e.getY(i);
        eraserEnd = e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER;
        raw = distance(e, i);
        pose(e.getAxisValue(MotionEvent.AXIS_TILT, i), e.getAxisValue(MotionEvent.AXIS_ORIENTATION, i),
                raw, fresh ? 1000f : Math.max(1f, Math.min(100f, now - lastEvent)));
        lastEvent = now;
        if (!inside) {
            long clock = SystemClock.uptimeMillis();
            restUntil = clock + (clock - wroteAt < RECENT_MS ? REST_MS : APPROACH_MS);
            if (shade <= 0f) lastFrame = 0;
            // 笔若静止不动可能没有后续事件，到点主动唤醒一次
            view.postInvalidateDelayed(restUntil - clock + 1);
        }
        inside = true;
        // 静默期内没有东西可画，不为悬停事件重绘
        if (shade > 0f || eraserEnd || !resting(asked)) view.invalidate();
    }

    /** 倾角/方位/高度滤波；dt 很大时等于直接取新值。落点坐标不滤波，保证指哪落哪。distance 为负表示不支持。 */
    void pose(float tilt, float orientation, float distance, float dt) {
        float wantX = posed ? tailX : IDLE_X, wantY = posed ? tailY : IDLE_Y;
        // (0, 0) 有两种含义：偶发丢帧，或笔真的立直。给过倾角的笔若已接近立直，或持续约 50ms，就按真实 0° 处理
        boolean known = Math.abs(tilt) > .001f || Math.abs(orientation) > .001f;
        blank = known ? 0f : blank + dt;
        if (known || posed && (blank > 48f || Math.hypot(tailX, tailY) < .35f)) {
            // AOSP：orientation 是笔尖所指方向（0 朝上、顺时针为正），笔尾在反方向
            float s = (float) Math.sin(Math.max(0f, Math.min(1.45f, tilt)));
            wantX = -s * (float) Math.sin(orientation) * SIGN_X;
            wantY = s * (float) Math.cos(orientation) * SIGN_Y;
            posed = true;
        }
        float k = 1f - (float) Math.exp(-dt / 35f), h = 1f - (float) Math.exp(-dt / 30f);
        tailX += (wantX - tailX) * k;
        tailY += (wantY - tailY) * k;
        height += (lift(distance) - height) * h;
        float lean = (float) Math.hypot(tailX, tailY);
        if (lean < .02f) return;
        // 倾角约 13° 以上影轴严格等于笔身投影；更竖直时方位抖动大，只缓慢跟随
        float g = Nib.ramp(.04f, .22f, lean);
        if (g < 1f) g *= k;
        float x = dirX + (tailX / lean - dirX) * g, y = dirY + (tailY / lean - dirY) * g, n = (float) Math.hypot(x, y);
        dirX = n < .05f ? tailX / lean : x / n;
        dirY = n < .05f ? tailY / lean : y / n;
    }

    /** 硬件高度 -> 视觉高度。以贴屏读数为零点，0.7 次幂让最后几毫米的变化最明显。 */
    private float lift(float d) {
        if (d < 0f) return .15f;
        ceiling = Math.max(ceiling, Math.min(1f, d));
        float t = (d - contact) / Math.max(.15f, ceiling - contact);
        return (float) Math.pow(Math.max(0f, Math.min(1f, t)), .7f);
    }

    private float distance(MotionEvent e, int i) {
        if (e.getDeviceId() != deviceId) {
            deviceId = e.getDeviceId();
            InputDevice device = e.getDevice();
            InputDevice.MotionRange range = device == null ? null
                    : device.getMotionRange(MotionEvent.AXIS_DISTANCE, e.getSource());
            distanceMax = range == null ? 0f : range.getMax();
            range = device == null ? null : device.getMotionRange(MotionEvent.AXIS_TILT, e.getSource());
            posed = range != null && range.getMax() > 0f;
        }
        float d = e.getAxisValue(MotionEvent.AXIS_DISTANCE, i);
        return distanceMax > 0f ? d / distanceMax : d > 0f ? d : -1f;
    }

    /** 屏幕被触碰。pen=true 时，落笔前最后一个高度读数就是贴屏读数，用来校准零点。 */
    void land(boolean pen) {
        if (pen && raw >= 0f && Math.abs(SystemClock.uptimeMillis() - lastEvent) < 60)
            contact += (raw - contact) * (raw < contact ? .5f : .25f);
        raw = -1f;
        if (pen) wroteAt = SystemClock.uptimeMillis();
        leave(true);
    }

    /** 笔离开屏幕表面：静默时间从这一刻算起。 */
    void lift() { wroteAt = SystemClock.uptimeMillis(); }

    /** 书写工具在静默期内不显示；橡皮、框选、调节点等不受影响。 */
    private boolean resting(int kind) { return kind <= MARKER && SystemClock.uptimeMillis() < restUntil; }

    /** touch=true：落笔，较快淡出；否则为离开感应范围或失焦，缓慢淡出。 */
    void leave(boolean touch) {
        quick = touch;
        inside = false;
        if (shade > 0f) view.invalidate();
    }

    void toggle(boolean on) {
        enabled = on;
        if (!on) {
            inside = false;
            shade = 0f;
        }
        view.invalidate();
    }

    /** kind：见上方常量；color：当前墨色；size：橡皮在屏幕上的直径（像素）。画布坐标为视图像素。 */
    void draw(Canvas c, int kind, int color, float size, boolean whole) {
        asked = kind;
        if (shade <= 0f) shown = kind;
        boolean on = inside && shown == kind && !resting(kind);
        if (!on && shade <= 0f) {
            lastFrame = 0;
            return;
        }
        long now = SystemClock.uptimeMillis();
        float dt = lastFrame == 0 ? 8f : Math.max(0f, Math.min(50f, now - lastFrame));
        lastFrame = now;
        shade = on ? Math.min(1f, shade + dt / IN_MS) : Math.max(0f, shade - dt / (inside || quick ? TOUCH_MS : LEAVE_MS));
        if (shade > 0f) {
            shadow(c, shown, color);
            if (shown >= ERASER && shown != PAN) mark(c, shown, size, whole);
        }
        if (on ? shade < 1f : shade > 0f || inside && !resting(kind)) view.postInvalidateOnAnimation();
    }

    /** 当前不透明度：相位经平滑缓动，两端速度为零。 */
    float alpha() { return shade * shade * (3f - 2f * shade); }

    private void shadow(Canvas c, int kind, int color) {
        int k = kind > ERASER ? PEN : kind;
        float lean = Math.min(1f, (float) Math.hypot(tailX, tailY));
        bake(k, height, lean, color);
        sprite.setAlpha(Math.min(255, Math.round(alpha() * 255f * softTop * depth)));
        c.save();
        // 原点就是影尖，缩放和旋转都不会移动它
        c.translate(x, y);
        c.rotate((float) Math.toDegrees(Math.atan2(dirY, dirX)));
        c.scale(den, den);
        c.drawBitmapMesh(soft[softAt], MESH_X, MESH_Y, mesh, 0, null, 0, sprite);
        c.restore();
    }

    private static int blend(int a, int b, float t) {
        return Color.rgb(Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    /**
     * 各笔型在离笔尖 u（dp）处的半宽，三支笔的剪影各有特征：
     * 钢笔：叶形笔尖，根部收腰，再接上饱满的笔杆；铅笔：细笔芯、直削的长锥、细直笔杆；
     * 马克笔：宽而平的笔头，一级台阶后是最粗的笔杆。
     */
    static float outline(int kind, float u) {
        if (u <= 0f) return 0f;
        if (kind == ERASER) return u < 6f ? 6.4f * (float) Math.sqrt(1f - (1f - u / 6f) * (1f - u / 6f)) : 6.4f;
        if (kind == PENCIL) return .6f * (float) Math.tanh(u / .9f) + 3.2f * soft((u - 3.4f) / 14f);
        if (kind == MARKER) return 3.4f * (float) Math.pow(1f - Math.pow(1f - Math.min(1f, u / 1.6f), 4), .25)
                + 1.3f * Nib.ramp(5f, 8f, u) + 3.7f * Nib.ramp(9f, 22f, u);
        return 3.7f * (float) Math.sin(Math.min(1f, u / 10.5f) * 1.5708f) - .75f * Nib.ramp(9.5f, 14f, u) + 2.75f * Nib.ramp(11.5f, 29f, u);
    }

    /** 0~1 之间是直线，只在两端略微圆滑：铅笔削出来的锥面是直的。 */
    private static float soft(float t) {
        float k = .06f, low = .5f * (t + (float) Math.sqrt(t * t + k * k)), over = low - 1f;
        return low - .5f * (over + (float) Math.sqrt(over * over + k * k));
    }

    /** 投影后的半宽：立笔时笔身叠在落点上方，靠近落点处收窄，保证影尖仍是一个尖点而不是方角。马克笔本来就是平头。 */
    private static float span(int kind, float u, float sx) {
        float wide = outline(kind, u), room = .85f * (kind == MARKER ? u + 5f : u) * sx;
        return kind == ERASER || u <= 0f ? wide : wide * room / (float) Math.hypot(wide, room);
    }

    /** 影长比例，由 sin(倾角) 得到。 */
    static float stretch(float lean) { return (float) Math.hypot(STUB, STRETCH * lean); }

    /** 笔身升离纸面的程度，由 sin(倾角) 得到。真实几何是 cos(倾角)；取三次方是有意夸大，让斜握收拢、立起散开更分明。 */
    static float rise(float lean) {
        float cos = (float) Math.sqrt(Math.max(0f, 1f - lean * lean));
        return cos * cos * cos;
    }

    /** 离笔尖 u（dp）处的半影 sigma：正比于该点离纸高度 z(u) = 笔尖高度 + u·升离程度；在落点处对焦。 */
    static float blur(int kind, float u, float height, float lean) {
        float more = LIFT * height + SCATTER * rise(lean) * u;
        // 1.5 次方起步：最前端约 1dp 几乎不散，之后迅速追上
        float q = u * stretch(lean) / (.4f + FOCUS * stretch(lean));
        float grow = 1f - (float) Math.exp(-q * (float) Math.sqrt(q));
        if (kind == ERASER) return SHARP + more * grow;
        // 马克笔是平头，没有可对焦的尖点：抬高时笔头整体变虚，贴纸时才清楚
        float base = kind == MARKER ? .22f + 1.5f * height : .02f;
        return base + (SHARP + more) * grow;
    }

    /** 离笔尖 u（dp）处的不透明度（未计散射）：落点最深，向后单调平滑地降到笔杆，再淡出到笔尾。马克笔粗而短；铅笔细，散开后会显淡，略微补深。 */
    static float ink(int kind, float u, float height, float lean) {
        float sx = stretch(lean), up = height * (float) Math.sqrt(height), tip = kind == ERASER ? 0f : TIP * (1f - .45f * up) * (float) Math.exp(-u * sx / (1.2f + 7f * sx));
        float body = kind == PENCIL ? 1.08f * BODY : BODY, reach = kind == MARKER ? .80f * REACH : REACH;
        return (body + tip) * (1f - .30f * up) * (float) Math.pow(Math.max(0f, 1f - u / reach), 1.4f);
    }

    /** 影子的颜色。near：1 在落点，0 在笔尾。铅笔是石墨灰；钢笔在尖端透一点墨色；马克笔的墨半透明，整个笔头都映出颜色。 */
    private static int tone(int kind, int color, float near) {
        if (kind == PENCIL) return blend(0xff2A2F38, color, .18f * near);
        return blend(0xff141D30, color, kind == ERASER ? 0f : kind == MARKER ? .10f + .66f * near * near : .40f * near);
    }

    /**
     * 求解整条影子：宽度为 outline 的长条与面光源半影卷积。模糊超过笔杆粗细后峰值自然下降，
     * 所以散得越开就越淡。影子不越过落点，并从影尖起以圆润的扇形张开，立笔时是一小团柔影而不是横条。
     * 每列只覆盖自己需要的宽度，因此影尖处精度最高。姿势没有可见变化时沿用上一张。
     */
    private void bake(int kind, float height, float lean, int color) {
        if (kind == softKind && color == softColor && Math.abs(height - softLift) < .004f && Math.abs(lean - softLean) < .004f) return;
        softKind = kind;
        softColor = color;
        softLift = height;
        softLean = lean;
        softTop = ink(kind, 0f, height, lean);
        float sx = stretch(lean);
        // 橡皮是圆头：斜握时不收成尖角，立起时才从落点张开
        float blunt = kind == ERASER ? 1f + 12f * lean : kind == MARKER ? 5f : .5f;
        for (int i = 0; i < COLS; i++) {
            float t = (i + .5f) / COLS, u = REACH * t * t, s = 1.702f / blur(kind, u, height, lean), wide = span(kind, u, sx);
            float half = half(kind, u, height, lean), dark = ink(kind, u, height, lean), fade = 255f * dark / softTop;
            // 墨色只在落点附近微微透出，和浓淡一起渐变
            int rgb = tone(kind, color, Math.min(1f, dark / softTop)) & 0xffffff;
            for (int j = 0; j < ROWS / 2; j++) {
                float v = (j + .5f) * half * 2f / ROWS;
                float d = Math.max(0f, sigmoid((wide + v) * s) + sigmoid((wide - v) * s) - 1f);
                float open = v / (u * sx + blunt);
                if (open > .7f) d *= 1f - Nib.ramp(.7f, 2.2f, open);
                pixels[(ROWS / 2 + j) * COLS + i] = pixels[(ROWS / 2 - 1 - j) * COLS + i] = Math.round(fade * d) << 24 | rgb;
            }
        }
        softAt = (softAt + 1) % soft.length;
        if (soft[softAt] == null) soft[softAt] = Bitmap.createBitmap(COLS, ROWS, Bitmap.Config.ARGB_8888);
        soft[softAt].setPixels(pixels, 0, COLS, 0, 0, COLS, ROWS);
        for (int j = 0, n = 0; j <= MESH_Y; j++) for (int i = 0; i <= MESH_X; i++) {
            float t = (float) i / MESH_X, u = REACH * t * t;
            float y = half(kind, u, height, lean) * (2f * j / MESH_Y - 1f);
            // 马克笔的笔头是斜切的，切面过落点
            mesh[n++] = u * sx + (kind == MARKER ? .42f * y * Math.max(0f, 1f - u / 9f) : 0f);
            mesh[n++] = y;
        }
    }

    /** 离笔尖 u（dp）处影子连同半影的半宽。 */
    private static float half(int kind, float u, float height, float lean) {
        return span(kind, u, stretch(lean)) + 3f * blur(kind, u, height, lean);
    }

    /** 1 / (1 + e^-v)，查表线性插值；悬停时每帧要算上万次。 */
    private static float sigmoid(float v) {
        float t = (v + 8f) * 16f;
        if (t <= 0f) return 0f;
        if (t >= 255f) return 1f;
        int i = (int) t;
        return CURVE[i] + (CURVE[i + 1] - CURVE[i]) * (t - i);
    }

    private static final float[] CURVE = new float[257];
    static { for (int i = 0; i < 257; i++) CURVE[i] = 1f / (1f + (float) Math.exp(8f - i / 16f)); }

    private void ring(Canvas c, float r, float width, int color, float alpha) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setColor(color);
        paint.setAlpha(Math.round(255f * alpha * alpha()));
        c.drawCircle(x, y, r, paint);
    }

    /** 辅助光标：仅橡皮（擦除范围）、框选（十字）、调节点（上下箭头）。 */
    private void mark(Canvas c, int kind, float size, boolean whole) {
        if (kind == ERASER) {
            float r = Math.max(.6f * den, size / 2f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(whole ? 0xffd9544f : 0xff66758a);
            paint.setAlpha(Math.round(255f * alpha() * .10f));
            c.drawCircle(x, y, r, paint);
            ring(c, r, 2.4f * den, 0xffffffff, .75f);
            if (whole) paint.setPathEffect(dash);
            ring(c, r, 1.2f * den, whole ? 0xffd9544f : 0xff66758a, .90f);
            paint.setPathEffect(null);
        } else if (kind == SELECT) {
            cross(c, 2.6f * den, 0xffffffff, .8f);
            cross(c, 1.1f * den, 0xff2878e8, .95f);
        } else {
            arrows(c, 2.6f * den, 0xffffffff, .8f);
            arrows(c, 1.2f * den, 0xffde8b21, .95f);
        }
    }

    private void arrows(Canvas c, float width, int color, float alpha) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(width);
        paint.setColor(color);
        paint.setAlpha(Math.round(255f * alpha * alpha()));
        for (int d = -1; d <= 1; d += 2) {
            float at = y + d * 13f * den, back = y + d * 9.5f * den;
            c.drawLine(x - 3.5f * den, back, x, at, paint);
            c.drawLine(x + 3.5f * den, back, x, at, paint);
        }
    }

    private void cross(Canvas c, float width, int color, float alpha) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(width);
        paint.setColor(color);
        paint.setAlpha(Math.round(255f * alpha * alpha()));
        float a = 3f * den, b = 9f * den;
        c.drawLine(x - b, y, x - a, y, paint);
        c.drawLine(x + a, y, x + b, y, paint);
        c.drawLine(x, y - b, x, y - a, paint);
        c.drawLine(x, y + a, x, y + b, paint);
    }
}
