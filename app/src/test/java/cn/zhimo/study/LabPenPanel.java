package cn.zhimo.study;
import android.graphics.*; import android.view.*; import android.widget.*; import org.junit.*; import org.junit.runner.RunWith; import org.robolectric.*; import org.robolectric.annotation.*; import java.io.*;
/** 笔按键面板截图与笔影深浅滑条，输出 out/penpanel.png。 */
@RunWith(RobolectricTestRunner.class) @Config(sdk=35, qualifiers="w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabPenPanel {
  static SeekBar bar(View v){if(v instanceof SeekBar)return (SeekBar)v;if(v instanceof ViewGroup)for(int i=0;i<((ViewGroup)v).getChildCount();i++){SeekBar b=bar(((ViewGroup)v).getChildAt(i));if(b!=null)return b;}return null;}
  @Test public void go()throws Exception{MainActivity a=Robolectric.buildActivity(MainActivity.class).setup().get();
    PenPanel p=new PenPanel(a,a.penKeys);p.show();Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
    View root=p.getWindow().getDecorView();SeekBar b=bar(root);Assert.assertEquals(10,b.getProgress());
    root.measure(View.MeasureSpec.makeMeasureSpec(1500,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(2000,View.MeasureSpec.EXACTLY));root.layout(0,0,1500,2000);
    Bitmap m=Bitmap.createBitmap(1500,2000,Bitmap.Config.ARGB_8888);m.eraseColor(0xffcccccc);root.draw(new Canvas(m));
    try(FileOutputStream o=new FileOutputStream(System.getProperty("out")+"/penpanel.png")){m.compress(Bitmap.CompressFormat.PNG,100,o);}
    a.board.hover.depth=1.4f;a.toolbar.saveBrushPrefs();Assert.assertEquals(1.4f,a.getPreferences(0).getFloat("hoverDepth",0),.001f);
    p.dismiss();}
}
