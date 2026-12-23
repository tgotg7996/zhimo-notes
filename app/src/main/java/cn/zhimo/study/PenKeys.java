package cn.zhimo.study;

import android.content.SharedPreferences;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import java.util.Locale;

// All shortcuts are foreground-only. Never consume page keys from a normal keyboard.
final class PenKeys {
    static final int COUNT = 2;
    final String[] actions={"橡皮 ↔ 上一支笔","框选 ↔ 上一支笔","撤销","重做","像素擦","整笔擦",
            "切换擦除方式","钢笔","铅笔","马克笔","浏览 ↔ 上一支笔","全景","红笔","黑笔","蓝笔",
            "放大","缩小","绑定所选内容","复制选区","取消选择","无操作"};
    final int[] choice=new int[COUNT];
    private final int[] codes=new int[COUNT];
    private final MainActivity a;
    private final SharedPreferences prefs;
    private static final int PRIMARY=308, SECONDARY=309;
    int learn=-1;
    boolean testing;
    String feedback;
    private int buttons,lastCode;
    private boolean lastMotion;
    private long lastTime;
    PenKeys(MainActivity activity,SharedPreferences store){
        a=activity;prefs=store;
        for(int i=0;i<COUNT;i++){
            codes[i]=prefs.getInt("penKey"+i,PRIMARY+i);
            choice[i]=prefs.getInt("penAction"+i,i);
        }
    }
    private void save(){
        SharedPreferences.Editor ed=prefs.edit();
        for(int i=0;i<COUNT;i++)ed.putInt("penKey"+i,codes[i]).putInt("penAction"+i,choice[i]);
        ed.apply();a.toolbar.status();
    }
    void reset(){
        for(int i=0;i<COUNT;i++){choice[i]=i;codes[i]=PRIMARY+i;}
        learn=-1;save();
    }
    void setAction(int i,int action){choice[i]=action;save();}
    private String describe(int code){
        if(code==PRIMARY)return "主键 · 靠近笔尖";
        if(code==SECONDARY)return "中键";
        if(code<0)return "扫描码 "+(-code);
        return KeyEvent.keyCodeToString(code).replace("KEYCODE_","");
    }
    String label(int slot){return describe(codes[slot]);}
    private static boolean fromPen(InputDevice dev){
        if(dev==null)return false;
        String name=dev.getName().toLowerCase(Locale.ROOT);
        return name.contains("stylus")||name.contains("focus pen")||name.contains("smart pen")
                ||name.contains("xiaomi pen")||name.contains("capacitivepen")||name.contains("手写笔");
    }
    boolean key(KeyEvent e){
        int k=e.getKeyCode();
        if(k<PRIMARY||k>SECONDARY){
            if(!fromPen(e.getDevice())&&!e.isFromSource(InputDevice.SOURCE_STYLUS))return false;
            if(k==KeyEvent.KEYCODE_POWER||k==KeyEvent.KEYCODE_HOME||k==KeyEvent.KEYCODE_WAKEUP
                    ||k==KeyEvent.KEYCODE_SLEEP||k==KeyEvent.KEYCODE_BACK
                    ||k==KeyEvent.KEYCODE_BUTTON_6||k==KeyEvent.KEYCODE_NUMPAD_ADD)return false;
            if(k==KeyEvent.KEYCODE_PAGE_DOWN)k=PRIMARY;
            else if(k==KeyEvent.KEYCODE_PAGE_UP)k=SECONDARY;
            else if(k==KeyEvent.KEYCODE_UNKNOWN)k=-e.getScanCode();
            if(k==0)return false;
        }
        if(e.getAction()!=KeyEvent.ACTION_DOWN||e.getRepeatCount()!=0)return testing||slot(k)>=0;
        return received(k,e.getEventTime(),false);
    }
    void lostFocus(){
        buttons=lastCode=0;
    }
    boolean motion(MotionEvent e){
        int mask=MotionEvent.BUTTON_STYLUS_PRIMARY|MotionEvent.BUTTON_STYLUS_SECONDARY;
        if(buttons==0 && ((e.getButtonState()|e.getActionButton())&mask)==0)return false;
        if(e.getToolType(0)!=MotionEvent.TOOL_TYPE_STYLUS && !e.isFromSource(InputDevice.SOURCE_STYLUS)
                && (e.getButtonState()&mask)==0)return false;
        int state=e.getButtonState()&mask;
        if(e.getActionMasked()==MotionEvent.ACTION_BUTTON_PRESS)state|=e.getActionButton()&mask;
        if(e.getActionMasked()==MotionEvent.ACTION_BUTTON_RELEASE)state&=~e.getActionButton();
        if(e.getActionMasked()==MotionEvent.ACTION_CANCEL)state=0;
        int down=state&~buttons;buttons=state;
        boolean handled=false;
        if((down&MotionEvent.BUTTON_STYLUS_PRIMARY)!=0)handled=received(PRIMARY,e.getEventTime(),true);
        if((down&MotionEvent.BUTTON_STYLUS_SECONDARY)!=0)handled|=received(SECONDARY,e.getEventTime(),true);
        return handled;
    }
    private int slot(int code){for(int i=0;i<COUNT;i++)if(codes[i]==code)return i;return -1;}
    private boolean received(int code,long now,boolean motion){
        if(lastCode==code&&lastMotion!=motion&&Math.abs(now-lastTime)<120)return true;
        lastCode=code;lastTime=now;lastMotion=motion;
        int at=slot(code);
        if(testing){
            if(learn>=0){
                if(at>=0)codes[at]=codes[learn];
                codes[learn]=code;at=learn;learn=-1;save();
            }
            feedback=at<0?"收到 "+describe(code)+"，点「重新识别」可指定按键。":
                    "检测到按键 "+(at+1)+" · "+describe(code)+"   →   "+actions[choice[at]];
            return true;
        }
        if(at<0)return false;
        run(at);
        return true;
    }
    void run(int slot){
        BoardView b=a.board;
        if(b==null||b.doc==null)return;
        if(a.library.isOpen()||Pop.top(a)!=null)return;
        if(b.busy()){a.toast("请先抬笔再使用快捷键");return;}
        int id=choice[slot];
        switch(id){
            case 0: a.toolbar.useTool(b.tool==3?a.toolbar.lastPen:3);break;
            case 1: a.toolbar.useTool(b.tool==4?a.toolbar.lastPen:4);break;
            case 2: b.undo();break;
            case 3: b.redo();break;
            case 4: case 5: a.toolbar.eraser(id==5);break;
            case 6: a.toolbar.eraser(!b.whole);break;
            case 7: case 8: case 9: a.toolbar.useTool(id-7);break;
            case 10:a.toolbar.useTool(b.tool==5?a.toolbar.lastPen:5);break;
            case 11:b.overview();break;
            case 12:case 13:case 14:b.color=a.toolbar.swatches[id-12];a.toolbar.useTool(a.toolbar.lastPen);break;
            case 15:b.zoomBy(1.25f);break;
            case 16:b.zoomBy(.8f);break;
            case 17:if(b.selected.isEmpty())a.toast("请先框选笔迹或图片");else b.menu.arm();break;
            case 18:if(b.selected.isEmpty())a.toast("请先框选笔迹或图片");else b.copySelected();break;
            case 19:b.clearSelection();break;
        }
    }
}
