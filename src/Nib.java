package cn.zhimo.study;

import java.util.Arrays;

/**
 * 笔尖模型：采样 -> 按真实时间滤波 -> 压感与速度合成 -> 起收笔造型。
 * raw 只追加、不回改（末点原地加重除外）；shape() 是 raw 的纯函数，
 * 实时绘制与抬笔入库调用的是同一个 shape()，因此抬笔不会变形。
 */
final class Nib {
    /** 正文压感下限。低于它的数值只由收笔造型写入，表示笔尖收细；旧笔记不会出现。 */
    static final float FLOOR = .05f;
    private static final float RISE_MS = 6f, FALL_MS = 4f, SPEED_MS = 12f, STEP_PX = .5f;

    int count;
    float[] raw = new float[3072];
    /** 造型结果，长度 size 个点（末尾可能比 count 多一个收锋点）。 */
    float[] pts = new float[3072];
    int size;
    int kind;
    float width, sensitivity;

    private float zoom, den, smooth, speed, length;
    private float[] force = new float[1024], pace = new float[1024];
    private long[] when = new long[1024];
    private long start, last, moved;

    /** zoom：每世界单位多少 dp；den：每 dp 多少像素。 */
    void begin(int kind, float width, float sensitivity, float zoom, float den) {
        clear();
        this.kind = kind;
        this.width = width;
        this.sensitivity = sensitivity;
        this.zoom = zoom;
        this.den = den;
    }

    void clear() {
        count = size = 0;
        length = speed = 0f;
    }

    void add(float x, float y, float pressure, long time) {
        float hard = Math.max(0f, Math.min(1f, pressure)), p = Math.max(FLOOR, hard);
        if (count == 0) {
            smooth = p;
            start = last = moved = time;
            append(x, y, p, hard, time);
            return;
        }
        float dt = Math.max(1f, Math.min(40f, time - last));
        smooth += (p - smooth) * ease(dt, p > smooth ? RISE_MS : FALL_MS);
        last = Math.max(last, time);
        int s = count * 3 - 3;
        float dx = x - raw[s], dy = y - raw[s + 1], step = (float) Math.hypot(dx, dy), dp = step * zoom;
        if (dp * den < STEP_PX) {
            // 原地：墨只会洇开不会缩回；速度归零，顿笔收尾因此保持饱满
            speed *= 1f - ease(dt, SPEED_MS);
            pace[count - 1] = speed;
            raw[s + 2] = Math.max(raw[s + 2], smooth);
            force[count - 1] = Math.max(force[count - 1], hard);
            return;
        }
        // 抬笔瞬间压力近零时的回跳，是数字化仪噪声，不是笔画
        if (hard < .04f && count > 2 && dp * den < 4f
                && dx * (raw[s] - raw[s - 3]) + dy * (raw[s + 1] - raw[s - 2]) < 0f) return;
        float gap = Math.max(1f, Math.min(60f, time - moved)), v = dp / gap;
        speed = count == 1 ? v : speed + (v - speed) * ease(gap, SPEED_MS);
        moved = time;
        length += step;
        float thin = kind == 0 ? .35f * ramp(.30f, 1.6f, speed) : 0f;
        append(x, y, Math.max(FLOOR, smooth * (1f - thin)), hard, time);
    }

    /** 抬笔事件：只补上正常前进的一小步；压力为 0 的上报不当作真实压感。 */
    void end(float x, float y, float pressure, long time) {
        if (count == 0) return;
        int s = count * 3 - 3;
        double step = Math.hypot(x - raw[s], y - raw[s + 1]);
        if (count > 1) {
            float px = raw[s] - raw[s - 3], py = raw[s + 1] - raw[s - 2];
            if ((x - raw[s]) * px + (y - raw[s + 1]) * py < 0f
                    || step * zoom * den > 4 * Math.hypot(px, py) * zoom * den + 8) return;
        }
        if (step * zoom * den >= STEP_PX) add(x, y, pressure > .01f ? pressure : force[count - 1], time);
    }

    private void append(float x, float y, float p, float hard, long time) {
        if (count == force.length) {
            force = Arrays.copyOf(force, count * 2);
            pace = Arrays.copyOf(pace, count * 2);
            when = Arrays.copyOf(when, count * 2);
            raw = Arrays.copyOf(raw, count * 6);
        }
        raw[count * 3] = x;
        raw[count * 3 + 1] = y;
        raw[count * 3 + 2] = p;
        force[count] = hard;
        pace[count] = speed;
        when[count++] = time;
    }

    /** 生成 pts。每帧可重复调用。 */
    void shape() {
        size = count;
        if (pts.length < count * 3 + 3) pts = new float[raw.length + 3];
        System.arraycopy(raw, 0, pts, 0, count * 3);
        if (count == 0 || kind > 1 || sensitivity <= 0f) return;
        dot();
        entry();
        exit();
    }

    /** 点：停留 15~50ms 后逐步补足最小墨量，句号和点画不会细得看不见；一旦拉长立即撤销。 */
    private void dot() {
        float k = 1f - ramp(.8f * width, 1.6f * width, length);
        float floor = .30f * k * Math.max(0f, Math.min(1f, (last - start - 15) / 35f));
        if (floor > FLOOR) for (int i = 0; i < count; i++) pts[i * 3 + 2] = Math.max(pts[i * 3 + 2], floor);
    }

    /** 起笔：一个笔宽内由细到足，短笔画不处理。 */
    private void entry() {
        float strength = ramp(1.5f * width, 3.5f * width, length);
        if (strength <= 0f) return;
        float d = 0f;
        for (int i = 0; i < count; i++) {
            int s = i * 3;
            if (i > 0) d += Math.hypot(pts[s] - pts[s - 3], pts[s + 1] - pts[s - 2]);
            if (d >= width) return;
            float k = 1f - strength * .5f * (1f - d / width);
            pts[s + 2] = Math.max(FLOOR, Ink.pressureFor(kind, sensitivity, mul(pts[s + 2]) * k));
        }
    }

    /** 收笔：力度取决于离纸速度与压力回落。慢速顿笔不出锋，快速撇、捺、钩、挑收成尖。 */
    private void exit() {
        if (count < 2) return;
        int e = count - 1;
        float v = pace[e], peak = force[e];
        for (int i = e - 1; i >= 0 && when[e] - when[i] <= 80; i--) peak = Math.max(peak, force[i]);
        float drop = ramp(.15f, .6f, 1f - force[e] / Math.max(.02f, peak));
        // 4mm 小字的行笔约 0.15~0.35 dp/ms，撇捺离纸约 0.45~0.8 dp/ms（1 dp/ms ≈ 160 mm/s）
        float strength = ramp(.12f, .42f, v) * (.2f + .8f * Math.max(drop, ramp(.6f, 1.2f, v)))
                * ramp(width, 2.5f * width, length);
        if (strength < .02f) return;
        float reach = Math.min(.45f * length, Math.max(1.5f * width, Math.min(5f * width, v * 12f / zoom)));

        // 惯性收锋：沿末段方向最多再走 0.8 个笔宽，方向取自约一个笔宽的弦，单点抖动带不偏
        float ext = Math.min(v * 3f / zoom, .8f * width) * ramp(.2f, .8f, strength);
        if (ext > .05f * width) {
            int s = e * 3, b = s;
            double chord = 0;
            while (b > 0 && chord < .8f * width) {
                b -= 3;
                chord = Math.hypot(pts[s] - pts[b], pts[s + 1] - pts[b + 1]);
            }
            if (chord > 0) {
                pts[s + 3] = pts[s] + (float) ((pts[s] - pts[b]) / chord * ext);
                pts[s + 4] = pts[s + 1] + (float) ((pts[s + 1] - pts[b + 1]) / chord * ext);
                pts[s + 5] = pts[s + 2];
                size++;
            }
        }
        // 从末端往回找收锋起点，再用宽度包络压细；取较小值，不与自然回落叠加
        float total = reach + (size > count ? ext : 0f), d = 0f;
        int from = size - 1;
        while (from > 0 && d < total) {
            int s = from * 3;
            d += Math.hypot(pts[s] - pts[s - 3], pts[s + 1] - pts[s - 2]);
            from--;
        }
        float ref = mul(pts[from * 3 + 2]);
        d = 0f;
        for (int i = size - 1; i > from; i--) {
            int s = i * 3;
            float t = Math.min(1f, d / total), k = 1f - strength * (1f - t * (1.5f - .5f * t));
            float now = mul(pts[s + 2]), want = Math.min(now, ref * k);
            if (want < now) pts[s + 2] = Ink.pressureFor(kind, sensitivity, want);
            d += Math.hypot(pts[s] - pts[s - 3], pts[s + 1] - pts[s - 2]);
        }
    }

    private float mul(float p) { return Ink.strokeWidth(kind, 1f, sensitivity, p); }

    private static float ease(float dt, float tau) { return 1f - (float) Math.exp(-dt / tau); }

    static float ramp(float a, float b, float v) {
        float t = Math.max(0f, Math.min(1f, (v - a) / (b - a)));
        return t * t * (3f - 2f * t);
    }
}
