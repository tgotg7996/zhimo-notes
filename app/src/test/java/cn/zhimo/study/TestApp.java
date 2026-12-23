package cn.zhimo.study;

import android.app.Application;
import android.graphics.ImageDecoder;
import java.nio.ByteBuffer;
import java.nio.file.Files;

/** 测试用的 Application：把真机行为里测试环境做不到的部分换掉。由 robolectric.properties 指定。 */
public class TestApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Tiles.inline = true;
        MainActivity.fileSource = f -> ImageDecoder.createSource(ByteBuffer.wrap(Files.readAllBytes(f.toPath())));
    }
}
