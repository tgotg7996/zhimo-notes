package cn.zhimo.study;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.util.LruCache;
import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 图片的缓存与后台解码。 */
final class Pictures {
    private final MainActivity a;
    final ExecutorService decoder = Executors.newFixedThreadPool(2);
    private static final int SMALLEST = 64;
    /** 正在解码或解码失败过的；刚解码好、还没通知画布的。 */
    final HashSet<String> loading = new HashSet<>();
    private final HashSet<String> fresh = new HashSet<>();
    /** 排不上队的图片和要的清晰度，后要的排在后面。 */
    private final LinkedHashMap<String, Integer> waiting = new LinkedHashMap<>(64, .75f, true);
    private int decoding;
    final LruCache<String, Bitmap> cache;

    Pictures(MainActivity a) {
        this.a = a;
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        ((ActivityManager) a.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(m);
        // 位图不占 Java 堆，按整机内存给。整屏铺满图片时约要 110 MB，连同屏幕外预备的一圈约 170 MB，
        // 给少了会边解码边淘汰，永远停不下来
        long kb = Math.max(Runtime.getRuntime().maxMemory() / 6144, Math.min(m.totalMem / 1024 / 40, 256 << 10));
        cache = new LruCache<String, Bitmap>((int) kb) {
            @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount() / 1024; }
        };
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
        int bucket = SMALLEST;
        while (bucket < desiredPixels && bucket < 4096) bucket *= 2;
        int pixels = bucket==4096 && cache.maxSize()<80000?2048:bucket;
        String key = filename + "@" + pixels;
        Bitmap ready = cache.get(key);
        if (ready != null) return ready;
        if (!loading.contains(key) && !decoder.isShutdown()) {
            if (decoding >= 10) waiting.put(filename, pixels);
            else start(filename, pixels);
        }
        return anyImage(filename);
    }

    private void start(String filename, int pixels) {
        String key = filename + "@" + pixels;
        waiting.remove(filename);
        loading.add(key);
        decoding++;
        decoder.execute(() -> {
            Bitmap b = null;
            try {
                b = decode(new File(a.store.images(), filename), pixels, null);
            } catch (Exception | OutOfMemoryError e) {
                // 保留 loading 标记，避免损坏的图片被反复解码
            }
            Bitmap got = b;
            a.ui.post(() -> finished(filename, key, got));
        });
    }

    private void finished(String filename, String key, Bitmap got) {
        decoding--;
        if (got != null) {
            cache.put(key, got);
            loading.remove(key);
            // 一次来好几张时合在一起通知，不要每张都把画布翻一遍
            if (fresh.isEmpty()) a.ui.post(() -> {
                HashSet<String> names = new HashSet<>(fresh);
                fresh.clear();
                a.board.imageReady(names);
            });
            fresh.add(filename);
        }
        if (decoder.isShutdown()) return;
        // 最后要的最可能还在屏幕上，先解它
        while (decoding < 10 && !waiting.isEmpty()) {
            String next = null;
            for (String name : waiting.keySet()) next = name;
            int pixels = waiting.remove(next);
            String wanted = next + "@" + pixels;
            if (cache.get(wanted) == null && !loading.contains(wanted)) start(next, pixels);
        }
    }

    /** 已解码的任意清晰度，优先大的。 */
    Bitmap anyImage(String filename) {
        for (int s = 4096; s >= SMALLEST; s /= 2) {
            Bitmap other = cache.get(filename + "@" + s);
            if (other != null) return other;
        }
        return null;
    }

    /** 系统内存紧张：只留最近用到的一小部分。 */
    void trim() { cache.trimToSize(cache.maxSize() / 6); }
}
