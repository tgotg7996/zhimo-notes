package cn.zhimo.study;

import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.*;

/** 分屏窄宽度：网格和面板都要收得下。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="w420dp-h854dp-port-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabLibLookSplit {
    @Test public void shots() {
        Kit k = new Kit();
        String junior = k.folder("大三上", "", 0);
        k.folder("一个名字特别特别长的文件夹用来试省略", junior, 1);
        k.note("进程通信", junior, 15, 1000);
        k.tap("文件");
        k.shot("分屏-1-文件夹内");
        k.tap("新建");
        k.tap("新建文件夹");
        k.shot("分屏-2-新建文件夹");
    }
}
