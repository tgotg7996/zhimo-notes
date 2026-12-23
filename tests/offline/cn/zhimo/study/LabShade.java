package cn.zhimo.study;
import android.graphics.*; import org.junit.*; import org.junit.runner.RunWith; import org.robolectric.*; import org.robolectric.annotation.*; import java.io.*;
/** 笔影效果图：三行高度（贴屏/中/最高）× 五种倾角，输出 out/shade.png。 */
@RunWith(RobolectricTestRunner.class) @Config(sdk=35, qualifiers="w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabShade {
  @Test public void go()throws Exception{BoardView v=Robolectric.buildActivity(MainActivity.class).setup().get().board;
    int[] ts={0,20,35,50,62};float[] hs={0f,.25f,.6f};Bitmap m=Bitmap.createBitmap(1250,720,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(m);c.drawColor(0xfffbfcff);
    for(int r=0;r<3;r++)for(int k=0;k<5;k++){HoverCue h=new HoverCue(v,2.5f);h.inside=true;h.x=50+k*240;h.y=35+r*240;h.shade=1f;
      for(int i=0;i<60;i++)h.pose((float)Math.toRadians(ts[k]),(float)Math.toRadians(-48),hs[r],20);h.draw(c,0,0xff17191f,5.4f,false);}
    try(FileOutputStream o=new FileOutputStream(System.getProperty("out")+"/shade.png")){m.compress(Bitmap.CompressFormat.PNG,100,o);}}
}
