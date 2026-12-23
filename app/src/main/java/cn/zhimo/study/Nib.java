package cn.zhimo.study;

import java.util.Arrays;

/**
 * 笔尖模型：采样 -> 按真实时间滤波 -> 压感与速度合成 -> 起收笔造型。
 * raw 只追加、不回改（末点原地加重除外）。
 * 已经画到屏幕上的墨只增不缩，否则写字时笔迹会像果冻一样抖：
 * 起笔只看“在起点停了多久”，与笔画将来多长无关；
 * 书写途中（shape(false)）笔尖就是最后一个采样点，不预测；只有压力真的在掉、快要离纸时才开始收细；
 * 每个点画出过的粗细记在 seen 里，之后只能更粗。抬笔（shape(true)）补上完整收锋，
 * 只允许动最后一两帧（约 16ms）刚落下的墨，看不出变化。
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

    private float zoom, den, smooth, speed, length, soak;
    private float[] force = new float[1024], pace = new float[1024], seen = new float[1024];
    long[] when = new long[1024];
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
        length = speed = soak = 0f;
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
        // 起点停留时间：离开起点一个笔宽后不再增加，因此只会让起笔变饱满，不会反悔
        if (length < width) soak = last - start;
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
            seen = Arrays.copyOf(seen, count * 2);
            when = Arrays.copyOf(when, count * 2);
            raw = Arrays.copyOf(raw, count * 6);
        }
        raw[count * 3] = x;
        raw[count * 3 + 1] = y;
        raw[count * 3 + 2] = p;
        force[count] = hard;
        pace[count] = speed;
        seen[count] = 0f;
        when[count++] = time;
    }

    /** 生成 pts，可重复调用。done：已抬笔，补上收锋和点的最小墨量；书写途中每帧传 false。 */
    void shape(boolean done) {
        size = count;
        if (pts.length < count * 3 + 3) pts = new float[raw.length + 3];
        System.arraycopy(raw, 0, pts, 0, count * 3);
        if (count == 0 || kind > 1 || sensitivity <= 0f) return;
        entry();
        dot(done);
        exit(done);
        for (int i = 0; i < count; i++) {
            float hold = done ? seen[i] * ramp(8f, 24f, last - when[i]) : seen[i];
            if (pts[i * 3 + 2] < hold) pts[i * 3 + 2] = hold;
            if (!done) seen[i] = pts[i * 3 + 2];
        }
    }

    /** 点：停留后逐步补足最小墨量，句号和点画不会细得看不见。书写途中等得更久，确认是点才洇开。 */
    private void dot(boolean done) {
        float k = done ? 1f - ramp(.8f * width, 1.6f * width, length) : 1f;
        float live = .30f * ramp(40f, 90f, soak), floor = Math.max(live, done ? .30f * k * Math.max(0f, Math.min(1f, (soak - 15f) / 35f)) : 0f);
        if (floor <= FLOOR) return;
        float d = 0f;
        for (int i = 0; i < count; i++) {
            int s = i * 3;
            if (i > 0) d += Math.hypot(pts[s] - pts[s - 3], pts[s + 1] - pts[s - 2]);
            // 拉长成笔画后，洇开的墨只留在起点一个笔宽之内
            float near = 1f - ramp(.3f * width, width, d);
            pts[s + 2] = Math.max(pts[s + 2], Math.max(floor * k * (done ? 1f : 0f), live * near));
        }
    }

    /** 起笔：一个笔宽内由细到足。落笔即走的尖，停过再走的饱满。 */
    private void entry() {
        float strength = 1f - ramp(25f, 70f, soak), d = 0f;
        if (strength <= 0f) return;
        for (int i = 0; i < count; i++) {
            int s = i * 3;
            if (i > 0) d += Math.hypot(pts[s] - pts[s - 3], pts[s + 1] - pts[s - 2]);
            if (d >= width) return;
            float k = 1f - strength * .5f * (1f - d / width);
            pts[s + 2] = Math.max(FLOOR, Ink.pressureFor(kind, sensitivity, mul(pts[s + 2]) * k));
        }
    }

    /** 收笔：力度取决于离纸速度与压力回落。慢速顿笔不出锋，快速撇、捺、钩、挑收成尖。 */
    private void exit(boolean done) {
        if (count < 2) return;
        int e = count - 1;
        float v = pace[e], peak = force[e];
        for (int i = e - 1; i >= 0 && when[e] - when[i] <= 80; i--) peak = Math.max(peak, force[i]);
        float fall = 1f - force[e] / Math.max(.02f, peak), drop = ramp(.15f, .6f, fall);
        // 4mm 小字的行笔约 0.15~0.35 dp/ms，撇捺离纸约 0.45~0.8 dp/ms（1 dp/ms ≈ 160 mm/s）
        float strength = ramp(.12f, .42f, v) * (.2f + .8f * Math.max(drop, ramp(.6f, 1.2f, v)))
                * ramp(width, 2.5f * width, length);
        // 还没抬笔：速度快不算数，压力掉到四成以下才像是要离纸；连笔时的轻提不会误判
        if (!done) strength *= ramp(.35f, .8f, fall);
        if (strength < .02f) return;
        float reach = Math.min(.45f * length, Math.max(1.5f * width, Math.min(5f * width, v * 12f / zoom)));

        // 惯性收锋：沿末段方向最多再走 0.8 个笔宽，方向取自约一个笔宽的弦，单点抖动带不偏
        float ext = !done ? 0f : Math.min(v * 3f / zoom, .8f * width) * ramp(.2f, .8f, strength);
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
