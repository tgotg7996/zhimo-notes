package cn.zhimo.study;

import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.util.LruCache;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 图片的缓存与后台解码。 */
final class Pictures {
    private final MainActivity a;
    final ExecutorService decoder = Executors.newFixedThreadPool(2);
    /** 正在解码或解码失败过的；排不上队、等着重新要的。 */
    final HashSet<String> loading = new HashSet<>(), starved = new HashSet<>();
    private int decoding;
    final LruCache<String, Bitmap> cache;

    Pictures(MainActivity a) {
        this.a = a;
        cache = new LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 6144)) {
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
            b = decode(new File(a.store.images(), filename), pixels, null);
        } catch (Exception | OutOfMemoryError e) {
            // 保留 loading 标记，避免损坏的图片被反复解码
        }
        Bitmap got = b;
        a.ui.post(() -> {
            decoding--;
            if (got != null) {
                cache.put(key, got);
                loading.remove(key);
                a.board.imageReady(filename);
            }
            // 刚才排不上队的，让画布重新来要一次
            ArrayList<String> again = new ArrayList<>(starved);
            starved.clear();
            for (String name : again) a.board.imageReady(name);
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
}
