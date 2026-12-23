package cn.zhimo.study;
import android.app.*; import android.content.*; import android.os.*;
import org.junit.*; import org.junit.runner.RunWith;
import org.robolectric.*; import org.robolectric.annotation.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=35, qualifiers="w1280dp-h855dp-land-400dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) @LooperMode(LooperMode.Mode.PAUSED)
public class LabQA {
  static class Q extends QA {
    int code=99; String out="";
    void idle(){Shadows.shadowOf(Looper.getMainLooper()).idle();}
    @Override public Activity startActivitySync(Intent i){return Robolectric.buildActivity(MainActivity.class,i).setup().get();}
    @Override public void waitForIdleSync(){idle();}
    @Override public Context getTargetContext(){return RuntimeEnvironment.getApplication();}
    @Override void ui(Step s)throws Throwable{
      for(int k=0;k<4;k++){try{Thread.sleep(120);}catch(InterruptedException e){} idle();}
      s.execute(); idle(); String t=org.robolectric.shadows.ShadowToast.getTextOfLatestToast(); if(t!=null){System.out.println("toast: "+t);org.robolectric.shadows.ShadowToast.reset();}}
    @Override public void finish(int c,Bundle b){code=c;out=b.getString("stream");}
  }
  @Test public void qa(){
    Q q=new Q();q.onStart();System.out.println(q.out);
    int ok=0;for(String l:q.out.split("\n"))if(l.endsWith(" OK"))ok++;
    System.out.println("QA code="+q.code+" checksOK="+ok);
    Assert.assertEquals(Activity.RESULT_OK,q.code);
  }
}
