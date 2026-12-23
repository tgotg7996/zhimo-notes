package cn.zhimo.study;
import android.app.*;
import android.view.*;
import android.graphics.*;
import android.widget.*;
import android.os.*;
import android.content.*;
import java.io.*;
import java.util.*;

public class QA extends Instrumentation {
    Bundle report=new Bundle();
    MainActivity a; BoardView b; Canvas cv; Bitmap bmp; Doc d; Node leaf;
    StringBuilder log=new StringBuilder();
    Throwable failure;
    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    interface Step {void execute() throws Exception;}
    void ui(Step s)throws Throwable{runOnMainSync(()->{try{s.execute();}catch(Throwable t){failure=t;}});if(failure!=null)throw failure;}
    void check(boolean ok,String name){if(!ok)throw new AssertionError(name); log.append(name).append(" OK\n");}
    public void onStart(){
      try{
        a=(MainActivity)startActivitySync(new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        waitForIdleSync();
        ui(()->{
          b=new BoardView(a);new FrameLayout(a).addView(b);b.layout(0,0,3200,1750);
          bmp=Bitmap.createBitmap(3200,1750,Bitmap.Config.ARGB_8888);cv=new Canvas(bmp);
          d=a.store.template();b.open(d);b.draw(cv);
          HashSet<Integer> eps=new HashSet<>();for(Node n:d.all())if(n.episode>0)eps.add(n.episode);
          check(d.all().size()==1257&&eps.size()==85&&d.roots.get(0).kids.size()==5,"1257 nodes 85 episodes 5 chapters");
          for(Node n:b.maps.shown)if(n.title.contains("传递结构化"))leaf=n;
          check(leaf!=null,"P15 visible");
          b.focus(leaf);b.draw(cv);
          float y=875f,x=800f+50*d.zoom*a.getResources().getDisplayMetrics().density;
          line(0,x,y,x+70,y);
          check(d.items.size()==1&&d.items.get(0).owner==leaf,"auto branch owner");
          Item ink=d.items.get(0);check(ink.pts[2]<ink.pts[ink.pts.length-1],"pressure");
          float rel=ink.pts[0];Node parent=leaf.parent;
          b.edit(()->parent.collapsed=true,()->parent.collapsed=false);check(!leaf.visible,"fold");
          b.undo();check(leaf.visible&&ink.pts[0]==rel&&ink.owner==leaf,"undo and restore binding");
          b.redo();check(!leaf.visible,"redo");b.undo();
          line(1,x,y+80,x+70,y+110);line(2,x,y+160,x+70,y+180);b.draw(cv);
          check(d.items.size()==3&&d.items.get(2).kind==2,"three brushes");
          line(4,x-20,y-30,x+100,y+205);check(b.selected.size()==3,"selection");
          float left=d.items.get(0).world().left;
          line(4,x+35,y+85,x+180,y+220);check(d.items.get(0).world().left>left,"move selected");
          b.undo();b.clearSelection();
          line(4,x-20,y-30,x+100,y+205);
          float oldW=d.items.get(0).world().width();
          line(4,x+64,y+178,x+124,y+280);
          check(d.items.get(0).world().width()>oldW*1.15f, "resize selected");
          b.undo();b.clearSelection();
          b.whole=true;line(3,x+25,y-40,x+25,y+33);check(d.items.size()==2,"whole erase");b.undo();
          Item sample=new Item();sample.pts=new float[]{0,0,.5f,120,0,1};sample.width=3;sample.update();
          ArrayList<Item> cut=new Ink().cut(sample,60,-20,60,20,7,false);check(cut!=null&&cut.size()==2,"partial erase");
          b.levels(99);b.draw(cv);check(b.maps.shown.size()==1257&&d.zoom<.05,"dynamic overview "+d.zoom);
          b.zoomBy(50000);check(d.zoom==64,"64x upper limit");b.showLesson(15);
          Doc dd=new Doc("merge");dd.roots.add(new Node("second"));b.merge(dd);
          check(d.roots.size()==2&&dd.roots.get(0).x>0,"merge");b.undo();check(d.roots.size()==1,"merge undo");
          Node child=new Node("temporary");
          b.edit(()->leaf.add(child),()->leaf.kids.remove(child));
          check(child.visible && leaf.kids.contains(child),"edit node");b.undo();
          check(!leaf.kids.contains(child),"undo edit");
          int[] tools={0,1,2};
          for(int k:tools){Item it=d.items.get(k);check(it.pts.length>=3,"samples "+k);}
          b.showLesson(15);b.draw(cv);
          // --- v0.2 SelectionBar: drag-to-empty, cancel, tap-bind, drag-bind, undo, fold/unfold, copy, detach, delete, close ---
          Node other=null;
          for(Node n:b.maps.shown){
            if(n==leaf||n.parent==null||n.parent==leaf.parent||anc(n,leaf)||anc(leaf,n))continue;
            float nx=sx(n.x+n.w/2),ny=sy(n.y);
            if(nx>120&&nx<3080&&ny>140&&ny<1600){other=n;break;}
          }
          check(other!=null,"second target node visible");
          Item s0=d.items.get(0);
          RectF beforeBind=s0.world();
          b.tool=4;b.selected.clear();b.selected.add(s0);b.draw(cv);
          float[] linkPt=barBtn(beforeBind,0);
          // 1) Drag from 绑定节点 to empty area -> stays linking, owner unchanged
          drag(linkPt[0],linkPt[1],10f,1740f);
          check(b.menu.linking&&d.items.get(0).owner==leaf,"drag to empty keeps linking");
          // 2) Tap 取消 on linking banner -> exits linking, keeps selection
          float den=a.getResources().getDisplayMetrics().density;
          float bw=Math.min(b.getWidth()-16*den,340*den);
          tap(b.getWidth()/2f+bw/2f-30*den,34*den);
          check(!b.menu.linking&&b.selected.size()==1,"cancel linking keeps selection");
          // 3) Tap 绑定节点 then tap target node -> binds and preserves world rect
          tap(linkPt[0],linkPt[1]);
          check(b.menu.linking,"tap arms linking");
          tap(sx(other.x+other.w/2),sy(other.y));
          check(!b.menu.linking&&d.items.get(0).owner==other&&sameRect(d.items.get(0).world(),beforeBind),"tap bind preserves pos");
          // 4) Undo restores previous owner and position
          b.undo();
          check(d.items.get(0).owner==leaf&&sameRect(d.items.get(0).world(),beforeBind),"undo bind");
          // 5) Direct drag from 绑定节点 to target node
          b.tool=4;b.selected.clear();b.selected.add(d.items.get(0));b.draw(cv);
          linkPt=barBtn(beforeBind,0);
          drag(linkPt[0],linkPt[1],sx(other.x+other.w/2),sy(other.y));
          check(!b.menu.linking&&d.items.get(0).owner==other&&sameRect(d.items.get(0).world(),beforeBind),"drag bind preserves pos");
          // 6) Fold old parent (keeps rebound stroke) & fold new parent (hides then restores)
          Node oldP=leaf.parent, newP=other.parent;
          b.edit(()->oldP.collapsed=true,()->oldP.collapsed=false);
          check(!leaf.visible&&other.visible,"fold old parent keeps target");
          b.undo();
          b.edit(()->newP.collapsed=true,()->newP.collapsed=false);
          check(!other.visible&&b.selected.isEmpty(),"fold bound parent hides annotation");
          b.undo();
          check(other.visible&&d.items.get(0).owner==other&&sameRect(d.items.get(0).world(),beforeBind),"unfold restores bound annotation");
          // 7) Floating bar copy, detach, delete, close
          b.tool=4;b.selected.clear();b.selected.add(d.items.get(0));b.draw(cv);
          int beforeCopy=d.items.size();
          float[] copyPt=barBtn(beforeBind,1);
          tap(copyPt[0],copyPt[1]);
          check(d.items.size()==beforeCopy+1&&b.selected.size()==1,"bar copy");
          b.undo();
          check(d.items.size()==beforeCopy,"bar copy undo");
          b.tool=4;b.selected.clear();b.selected.add(d.items.get(0));b.draw(cv);
          float[] detachPt=barBtn(beforeBind,2);
          tap(detachPt[0],detachPt[1]);
          check(d.items.get(0).owner==null&&sameRect(d.items.get(0).world(),beforeBind),"bar detach preserves pos");
          b.undo();
          check(d.items.get(0).owner==other,"bar detach undo");
          b.tool=4;b.selected.clear();b.selected.add(d.items.get(0));b.draw(cv);
          float[] delPt=barBtn(beforeBind,3);
          tap(delPt[0],delPt[1]);
          check(d.items.size()==beforeCopy-1,"bar delete");
          b.undo();
          check(d.items.size()==beforeCopy,"bar delete undo");
          b.tool=4;b.selected.clear();b.selected.add(d.items.get(0));b.draw(cv);
          float[] closePt=barBtn(beforeBind,4);
          tap(closePt[0],closePt[1]);
          check(b.selected.isEmpty(),"bar close");
          b.undo();
          check(d.items.get(0).owner==leaf,"restore leaf owner");

          Bitmap rendered=Bitmap.createBitmap(200,160,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(rendered);
          for(int k:tools){
            Item it=new Item();it.kind=k;it.color=Color.BLUE;it.width=14;it.sensitivity=1;it.pts=new float[]{20,k*50+25,.1f,170,k*50+25,1};it.update();
            new Ink().draw(c,it,1);
            int leftN=0,rightN=0;
            for(int row=k*50;row<(k+1)*50;row++){if(Color.alpha(rendered.getPixel(25,row))>45)leftN++;if(Color.alpha(rendered.getPixel(165,row))>45)rightN++;}
            if(k==0)check(rightN>leftN,"variable fountain");
            if(k==1)check(Color.alpha(rendered.getPixel(100,75))<255&&Color.alpha(rendered.getPixel(100,75))>0,"pencil alpha");
            if(k==2)check(leftN==rightN&&leftN>0,"fixed marker");
          }
        });
        // --- v0.3 Two-key PenKeys (no 3rd key), Eraser toggle, PenPanel test mode ---
        ui(()->{
          Doc tmpDoc=new Doc("qa-pen");
          tmpDoc.roots.add(new Node("QA Root"));
          a.openDoc(tmpDoc,false);
          a.penKeys.reset();
          check(PenKeys.COUNT==2&&a.toolbar.quick.length==2,"two pen keys only");
          a.toolbar.useTool(0);
          BoardView ab=a.board;
          lineOn(ab,0,260,260,360,260);
          check(ab.doc.items.size()==1,"pen test stroke");
          long now=SystemClock.uptimeMillis();
          // Normal keyboard page keys and 3rd pen keycodes must NOT be consumed
          KeyEvent kb=new KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_PAGE_DOWN,0,0,-1,0,0,InputDevice.SOURCE_KEYBOARD);
          check(!a.penKeys.key(kb),"normal keyboard page key ignored");
          KeyEvent third310=new KeyEvent(now,now,KeyEvent.ACTION_DOWN,310,0);
          KeyEvent third193=new KeyEvent(now,now,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_BUTTON_6,0,0,-1,0,0,InputDevice.SOURCE_STYLUS);
          check(!a.penKeys.key(third310)&&!a.penKeys.key(third193),"third key disabled");
          // Primary pen key toggles eraser <-> pen + shows pixel/whole chips
          sendKey(308,now,80);
          check(ab.tool==3&&a.toolbar.pixel.getVisibility()==View.VISIBLE&&a.toolbar.stroke.getVisibility()==View.VISIBLE,"primary key to eraser");
          a.toolbar.eraser(true);
          check(ab.whole&&a.toolbar.stroke.isSelected()&&!a.toolbar.pixel.isSelected(),"whole eraser chip");
          a.toolbar.eraser(false);
          check(!ab.whole&&a.toolbar.pixel.isSelected()&&!a.toolbar.stroke.isSelected(),"pixel eraser chip");
          sendKey(308,now+150,80);
          check(ab.tool==0,"primary key back to pen");
          // Secondary pen key switches IMMEDIATELY (zero double-tap delay) to lasso and back
          sendKey(309,now+300,60);
          check(ab.tool==4,"middle key immediate to lasso");
          sendKey(309,now+420,60);
          check(ab.tool==0,"middle key immediate back to pen");
          // PenPanel testing mode captures key without executing action
          PenPanel panel=new PenPanel(a,a.penKeys);
          panel.show();
          check(a.penKeys.testing,"pen panel testing on");
          KeyEvent pk=new KeyEvent(now+600,now+600,KeyEvent.ACTION_DOWN,308,0);
          check(panel.dispatchKeyEvent(pk)&&a.board.tool==0&&a.penKeys.feedback.contains("检测到按键 1"),"pen panel test mode captures key");
          panel.dismiss();
          check(!a.penKeys.testing,"pen panel testing off on dismiss");

          // --- v0.3 Multi-format Clipboard Paste & Text Box ---
          // 1) Plain text clipboard parse & insert
          ClipPaste.Payload pText=new ClipPaste.Payload();
          ClipPaste.parseClip(a,ClipData.newPlainText("t","临界区互斥原则\n空闲让进、忙则等待"),pText);
          check(pText.hasText()&&!pText.hasImages()&&pText.text.contains("空闲让进"),"clip plain text parse");
          // 2) HTML clipboard with embedded data:image PNG + formatted text
          Bitmap tiny=Bitmap.createBitmap(16,12,Bitmap.Config.ARGB_8888);
          tiny.eraseColor(Color.BLUE);
          ByteArrayOutputStream pngOut=new ByteArrayOutputStream();
          tiny.compress(Bitmap.CompressFormat.PNG,100,pngOut);
          String b64=android.util.Base64.encodeToString(pngOut.toByteArray(),android.util.Base64.NO_WRAP);
          String html="<p><b>页表项</b>包含有效位</p><img src=\"data:image/png;base64,"+b64+"\"/>";
          ClipPaste.Payload pHtml=new ClipPaste.Payload();
          ClipPaste.parseClip(a,ClipData.newHtmlText("h","页表项包含有效位",html),pHtml);
          check(pHtml.hasText()&&pHtml.hasImages()&&pHtml.inlineImages.size()==1,"clip html text+image parse");
          // 3) Pure data:image string in plain text clipboard
          ClipPaste.Payload pData=new ClipPaste.Payload();
          ClipPaste.parseClip(a,ClipData.newPlainText("d","data:image/png;base64,"+b64),pData);
          check(pData.hasImages()&&!pData.hasText(),"clip data-uri image parse");
          // 4) HTML-only fallback (empty plain text)
          ClipPaste.Payload pHtmlOnly=new ClipPaste.Payload();
          ClipPaste.parseClip(a,ClipData.newHtmlText("ho","","<div>信号量 <b>PV</b> 操作</div>"),pHtmlOnly);
          check(pHtmlOnly.hasText()&&pHtmlOnly.text.contains("PV"),"clip html-only fallback");
          // 5) Insert canvas text box, render, hit-test, edit, recolor, scale, bind/fold, undo
          Item tItem=ab.insertTextAt(pText.text,180,120,tmpDoc.roots.get(0));
          check(tItem!=null&&tItem.kind==4&&tItem.owner==tmpDoc.roots.get(0)&&tItem.w>40&&tItem.h>20,"insert text item");
          ab.draw(cv);
          RectF tr=tItem.world();
          check(ab.hitText(tr.centerX(),tr.centerY())==tItem,"hitTest text item");
          ab.editTextItem(tItem,"修改后的互斥原则");
          Item edited=ab.doc.items.get(ab.doc.items.size()-1);
          check("修改后的互斥原则".equals(edited.text),"edit text item");
          ab.undo();
          check(ab.doc.items.get(ab.doc.items.size()-1).text.contains("空闲让进"),"undo edit text item");
          ab.recolorItem(ab.doc.items.get(ab.doc.items.size()-1),Color.RED);
          check(ab.doc.items.get(ab.doc.items.size()-1).color==Color.RED,"recolor text item");
          ab.undo();
          // Scale text item proportionally scales font size (width)
          Item curText=ab.doc.items.get(ab.doc.items.size()-1);
          float oldFont=curText.width;
          curText.transform(0,0,1.5f,0,0);
          check(Math.abs(curText.width-oldFont*1.5f)<.02f,"scale text font proportionally");
          // Paste text as mind-map node + undo
          int oldKids=tmpDoc.roots.get(0).kids.size();
          a.imports.addPastedNode("动态分区分配",200,200,tmpDoc.roots.get(0));
          check(tmpDoc.roots.get(0).kids.size()==oldKids+1,"paste as node");
          ab.undo();
          check(tmpDoc.roots.get(0).kids.size()==oldKids,"undo paste as node");
          // Import image bytes from clipboard
          int beforeImg=ab.doc.items.size();
          a.imports.importImageBytes(pData.inlineImages.get(0),300,220,tmpDoc.roots.get(0));
        });
        SystemClock.sleep(500);
        ui(()->{
          Doc cur=a.board.doc;
          Item lastImg=cur.items.get(cur.items.size()-1);
          check(lastImg.kind==3&&lastImg.image!=null&&lastImg.owner==cur.roots.get(0),"paste inline image async");
          // Persistence & ZIP roundtrip for Doc containing kind==4 text + kind==3 pasted image
          Doc snap=Store.snapshot(cur);
          try{
            a.store.save(snap);
            Doc loaded=a.store.load(snap.id);
            boolean foundTxt=false, foundImg=false;
            for(Item it:loaded.items){
              if(it.kind==4&&it.text!=null&&it.text.contains("空闲让进"))foundTxt=true;
              if(it.kind==3&&lastImg.image.equals(it.image))foundImg=true;
            }
            check(foundTxt&&foundImg,"text+pasted image disk persistence");
            ByteArrayOutputStream zout=new ByteArrayOutputStream();
            a.store.exportDoc(loaded,zout);
            Doc zloaded=a.store.importDoc(new ByteArrayInputStream(zout.toByteArray()));
            boolean zTxt=false, zImg=false;
            try{
              for(Item it:zloaded.items){
                if(it.kind==4&&it.text!=null&&it.text.contains("空闲让进"))zTxt=true;
                if(it.kind==3){zImg=true;new File(a.store.images(),it.image).delete();}
              }
              check(zTxt&&zImg,"text+pasted image ZIP roundtrip");
            }finally{a.store.delete(zloaded.id);}
          }finally{
            a.store.delete(snap.id);
            new File(a.store.images(),lastImg.image).delete();
          }
          // Adaptive launcher icon resolves cleanly
          int iconId=a.getApplicationInfo().icon;
          check(iconId!=0&&a.getDrawable(iconId) instanceof android.graphics.drawable.AdaptiveIconDrawable,"adaptive launcher icon");
          // Share intent (ACTION_SEND text) and drag-hover visual draw
          int beforeShare=a.board.doc.items.size();
          Intent shareTxt=new Intent(Intent.ACTION_SEND);
          shareTxt.setType("text/plain");
          shareTxt.putExtra(Intent.EXTRA_TEXT,"页面置换算法：LRU 与 Clock");
          a.imports.handleShareIntent(shareTxt);
          check(a.board.doc.items.size()==beforeShare+1&&a.board.doc.items.get(beforeShare).kind==4,"share text intent");
          a.board.dragHover=true;a.board.draw(cv);a.board.dragHover=false;
          check(!a.board.dragHover,"drag hover draw");
          // openClipStream on local file URI
          File tmpImg=new File(a.getCacheDir(),"qa_share.png");
          try{
            Bitmap sBmp=Bitmap.createBitmap(12,12,Bitmap.Config.ARGB_8888);sBmp.eraseColor(Color.GREEN);
            try(FileOutputStream fos=new FileOutputStream(tmpImg)){sBmp.compress(Bitmap.CompressFormat.PNG,100,fos);}
            try(InputStream in=a.imports.openClipStream(android.net.Uri.fromFile(tmpImg))){check(in!=null&&in.read()>=0,"openClipStream file uri");}
          }finally{tmpImg.delete();}
          // USB_PASTE inbox text & image
          File inbox=new File(a.getExternalCacheDir(),"inbox");inbox.mkdirs();
          File uTxt=new File(inbox,"qa_usb.txt");
          try(FileOutputStream fos=new FileOutputStream(uTxt)){fos.write("来自 Mac USB 推送的笔记".getBytes("UTF-8"));}
          File uImg=new File(inbox,"qa_usb.png");
          Bitmap uBmp=Bitmap.createBitmap(24,18,Bitmap.Config.ARGB_8888);uBmp.eraseColor(Color.MAGENTA);
          try(FileOutputStream fos=new FileOutputStream(uImg)){uBmp.compress(Bitmap.CompressFormat.PNG,100,fos);}
          a.imports.handleShareIntent(new Intent(MainActivity.ACTION_USB_PASTE).putExtra("file","qa_usb.txt"));
          a.imports.handleShareIntent(new Intent(MainActivity.ACTION_USB_PASTE).putExtra("file","qa_usb.png"));
        });
        SystemClock.sleep(500);
        ui(()->{
          File inbox=new File(a.getExternalCacheDir(),"inbox");
          check(!new File(inbox,"qa_usb.txt").exists()&&!new File(inbox,"qa_usb.png").exists(),"usb inbox cleaned up");
          boolean hasUsbTxt=false; Item usbImg=null;
          for(Item it:a.board.doc.items){
            if(it.kind==4&&it.text!=null&&it.text.contains("来自 Mac USB"))hasUsbTxt=true;
            if(it.kind==3)usbImg=it;
          }
          check(hasUsbTxt&&usbImg!=null,"usb paste text and image inserted");
          if(usbImg!=null&&usbImg.image!=null)new File(a.store.images(),usbImg.image).delete();

          // --- v0.4 Fountain pen pressure curve, BrushPanel, Auto-Space & Vertical Node Adjust + Cascade + Persistence ---
          // 1) Fountain pen curve: sensitivity=0 is uniform, sensitivity=1 varies smoothly, centered near 0.5
          float wMono0=Ink.strokeWidth(0,3f,0f,0.1f), wMono1=Ink.strokeWidth(0,3f,0f,1.0f);
          check(Math.abs(wMono0-3f)<.01f&&Math.abs(wMono1-3f)<.01f,"fountain 0% sensitivity monoline");
          float wLight=Ink.strokeWidth(0,3f,1f,0.1f), wMid=Ink.strokeWidth(0,3f,1f,0.5f), wHeavy=Ink.strokeWidth(0,3f,1f,1f);
          check(wLight<wMid&&wMid<wHeavy&&wHeavy>wLight*2.5f,"fountain 100% sensitivity dynamic range");
          // 2) BrushPanel opens & closes cleanly for all 4 tools
          for(int bt=0;bt<4;bt++){
            BrushPanel bp=new BrushPanel(a,bt);bp.show();bp.dismiss();
          }
          check(true,"brush panel all 4 tools");
          // 3) Auto-space + manual vertical cascade & solo adjust + bound annotation follow + disk persistence
          Doc ld=new Doc("layout-qa");
          Node r0=new Node("Root");
          Node nA=new Node("Node A"), nB=new Node("Node B"), nC=new Node("Node C");
          r0.add(nA); r0.add(nB); r0.add(nC); ld.roots.add(r0);
          b.maps.autoSpace=true;
          b.open(ld); b.draw(cv);
          float baseGapAB=nB.y-nA.y, baseGapBC=nC.y-nB.y;
          // Bind a tall 180px handwritten stroke below nA -> autoSpace pushes nB and nC down!
          Item tall=new Item(); tall.kind=0; tall.width=3; tall.color=Color.BLACK;
          tall.pts=new float[]{20,10,0.5f,20,180,0.5f}; tall.owner=nA; tall.update();
          ld.items.add(tall);
          b.refresh();
          float autoGapAB=nB.y-nA.y;
          check(autoGapAB>baseGapAB+120f,"autoSpace expands gap for tall annotation");
          check(Math.abs((nC.y-nB.y)-baseGapBC)<1f,"autoSpace preserves downstream sibling spacing");
          // Bind an annotation to nB and cascade-drag nB down by +90 -> nB, its stroke, AND nC all move +90!
          Item bStroke=new Item(); bStroke.kind=0; bStroke.width=3; bStroke.color=Color.BLUE;
          bStroke.pts=new float[]{30,0,0.5f,80,0,0.5f}; bStroke.owner=nB; bStroke.update();
          ld.items.add(bStroke);
          b.refresh();
          float gapAB_before=nB.y-nA.y, gapBC_before=nC.y-nB.y;
          float bStrokeRelBefore=bStroke.world().centerY()-nB.y;
          // ry 现在表示“实际偏移”，手动空位与自动让位取大者；用换算函数模拟拖动 +90
          nB.ry=b.maps.ryFor(nB,b.maps.offsetOf(nB)+90f); b.refresh();
          final float wantRy=nB.ry;
          check(Math.abs((nB.y-nA.y)-(gapAB_before+90f))<.5f,"cascade shift expands gap above nB");
          check(Math.abs((nC.y-nB.y)-gapBC_before)<.5f,"cascade shift moves downstream nC together");
          check(Math.abs((bStroke.world().centerY()-nB.y)-bStrokeRelBefore)<.5f,"bound annotation stays locked to nB");
          // Solo shift on nB (nB.rx = +40) moves ONLY nB & its stroke, NOT nC!
          float nC_beforeSolo=nC.y, nB_beforeSolo=nB.y, bStroke_beforeSolo=bStroke.world().centerY();
          nB.rx+=40f; b.refresh();
          check(Math.abs((nB.y-nB_beforeSolo)-40f)<.5f&&Math.abs((bStroke.world().centerY()-bStroke_beforeSolo)-40f)<.5f,"solo shift moves nB and annotation");
          check(Math.abs(nC.y-nC_beforeSolo)<.5f,"solo shift keeps nC fixed");
          // Persistence: save & reload restores exact ry, rx, and final y coordinates!
          float expectedBy=nB.y, expectedCy=nC.y;
          Doc lSnap=Store.snapshot(ld);
          try{
            a.store.save(lSnap);
            Doc lLoad=a.store.load(lSnap.id);
            b.open(lLoad);
            Node loadedB=lLoad.roots.get(0).kids.get(1), loadedC=lLoad.roots.get(0).kids.get(2);
            check(Math.abs(loadedB.ry-wantRy)<.01f&&Math.abs(loadedB.rx-40f)<.01f,"manual offsets persisted on disk");
            check(Math.abs(loadedB.y-expectedBy)<.5f&&Math.abs(loadedC.y-expectedCy)<.5f,"persisted layout positions restored");
            // Reset manual offsets + undo
            b.resetAllManualOffsets();
            check(loadedB.ry==0f&&loadedB.rx==0f,"reset manual offsets");
            b.undo();
            check(Math.abs(loadedB.ry-wantRy)<.01f&&Math.abs(loadedB.rx-40f)<.01f,"undo reset manual offsets");
          }finally{a.store.delete(lSnap.id);b.open(d);b.showLesson(15);}
        });
        // --- v0.5 自动避让零弹跳回归 ---
        ui(()->{
          try{
            // S1 行尾连续写：逐笔零位移、单一归属、无碰撞则停笔后也不动
            Node[] n=openRows();
            ArrayList<Item> w=note(n[1].x+n[1].w+12,n[1].y,22,1,8,1);
            check(noteJump<.1f,"row-end writing never moves anything "+noteJump);
            check(ownedBy(w,n[1]),"row-end writing stays on its row");
            HashMap<Object,Float> p=screen();b.settleNow();
            check(drift(p,null)<.1f,"no collision no shift");
            // S2 行尾写 4 行：书写中零位移；停笔后只有下游让开
            n=openRows();float ab=n[2].y-n[1].y,bc=n[3].y-n[2].y;
            w=note(n[1].x+n[1].w+12,n[1].y,26,4,8,2);
            check(noteJump<.1f&&b.settling(),"long note never moves while writing "+noteJump);
            check(ownedBy(w,n[1]),"long note has one owner");
            ArrayList<Object> keep=new ArrayList<>(w);keep.add(n[0]);keep.add(n[1]);
            p=screen();b.settleNow();
            check(drift(p,keep)<.1f,"settle keeps ink and rows above "+drift(p,keep));
            float low=-1e9f;for(Item it:w)low=Math.max(low,it.world().bottom);
            check(n[2].y-n[2].h/2>=low&&Math.abs(n[3].y-n[2].y-bc)<.1f,"next row clears the note, later gaps kept");
            p=screen();b.settleNow();b.refresh();
            check(drift(p,null)<.1f,"layout idempotent");
            // S3 重开（落定后 / 未落定就退出）
            Doc saved=Store.snapshot(b.doc);
            try{
              a.store.save(saved);float[] ys=new float[b.maps.shown.size()];for(int i=0;i<ys.length;i++)ys[i]=by(b.maps.shown.get(i).y);
              b.open(a.store.load(saved.id));float worst=0;for(int i=0;i<ys.length;i++)worst=Math.max(worst,Math.abs(by(b.maps.shown.get(i).y)-ys[i]));
              check(worst<.2f,"reopen restores identical screen "+worst);
            }finally{a.store.delete(saved.id);}
            n=openRows();w=note(n[1].x+n[1].w+12,n[1].y,26,4,8,2);saved=Store.snapshot(b.doc);
            try{
              a.store.save(saved);b.settleNow();float[] ys=new float[b.maps.shown.size()];for(int i=0;i<ys.length;i++)ys[i]=by(b.maps.shown.get(i).y);
              b.open(a.store.load(saved.id));float worst=0;for(int i=0;i<ys.length;i++)worst=Math.max(worst,Math.abs(by(b.maps.shown.get(i).y)-ys[i]));
              check(worst<.2f,"reopen after unsettled save matches "+worst);
            }finally{a.store.delete(saved.id);}
            // S4 撤销 / 重做 / 擦除：书写行不动，间距可逆
            n=openRows();w=note(n[1].x+n[1].w+12,n[1].y,26,4,8,2);b.settleNow();
            float ya=by(n[1].y);p=screen();
            for(int i=0;i<w.size();i++)b.undo();
            check(Math.abs(by(n[1].y)-ya)<.1f,"undo does not move the row");b.settleNow();
            check(Math.abs(by(n[1].y)-ya)<.1f&&Math.abs(n[2].y-n[1].y-ab)<.1f,"undo collapses the reserved gap");
            for(int i=0;i<w.size();i++)b.redo();b.settleNow();
            check(drift(p,null)<.3f,"redo restores the same screen "+drift(p,null));
            // S5 逐行批注 + 圈划标题
            n=openRows();noteJump=0;boolean rows=true;
            for(int i=1;i<4;i++){penClock+=1200;rows&=ownedBy(note(n[i].x+n[i].w+10,n[i].y,20,1,4,4),n[i]);}
            p=screen();b.settleNow();check(rows&&drift(p,null)<.1f,"row by row notes keep their rows");
            n=openRows();note(n[1].x+n[1].w+12,n[1].y,22,1,4,1);
            Item mark=pen(bx(n[2].x+6),by(n[2].y+11),bx(n[2].x+n[2].w-30),by(n[2].y+12),200);
            p=screen();b.settleNow();check(mark.owner==n[2]&&drift(p,null)<.1f,"quick underline stays with its title");
            // S6 无主笔迹不随避让漂移
            n=openRows();Item free=new Item();free.width=2;free.pts=new float[]{n[1].x+n[1].w+700,n[1].y,.5f,n[1].x+n[1].w+760,n[1].y+9,.5f};free.update();b.doc.items.add(free);b.refresh();
            note(n[1].x+n[1].w+12,n[1].y,26,4,8,2);p=screen();b.settleNow();
            check(drift(p,Arrays.asList((Object)free,n[1]))<.1f,"free ink keeps its place beside the row");
            // S7 手动空位优先使用；调距 1:1
            n=openRows();n[2].ry=200;b.refresh();b.doc.cy=n[1].y;float gap=n[2].y-n[1].y;
            note(n[1].x+20,n[1].y+45,24,4,6,3);b.settleNow();
            check(Math.abs(n[2].y-n[1].y-gap)<.1f,"writing inside a manual gap pushes nothing");
            n=openRows();note(n[1].x+n[1].w+12,n[1].y,26,4,8,2);b.settleNow();
            float o0=b.maps.offsetOf(n[2]),g0=n[2].y-n[1].y,err=0;
            for(float dy=-300;dy<=200;dy+=10){n[2].ry=b.maps.ryFor(n[2],o0+dy);b.refresh();err=Math.max(err,Math.abs(n[2].y-n[1].y-g0-Math.max(-o0,dy)));}
            check(err<.1f,"manual adjust tracks the finger "+err);
            // S8 改绑到远处不撑开；折叠展开复原
            n=openRows();Item far=new Item();far.width=2;far.owner=n[1];far.pts=new float[]{0,500,.5f,60,540,.5f};far.update();p=screen();b.doc.items.add(far);b.refresh();
            check(drift(p,null)<.1f,"far bound ink reserves nothing");
            n=openRows();note(n[1].x+n[1].w+12,n[1].y,26,4,8,2);b.settleNow();p=screen();Node par=n[1].parent;
            b.edit(()->par.collapsed=true,()->par.collapsed=false,par);b.undo();
            check(drift(p,null)<.3f,"fold and undo restores layout");
          }finally{b.open(d);b.showLesson(15);}
        });
        // S9 真实消息循环：停笔约 1.5 秒后自动落定，正在写的内容不动
        final Node[] live=new Node[2];final float[] liveY=new float[2];final Item[] liveInk=new Item[1];
        ui(()->{
          Doc t=new Doc("qa-settle");Node root=new Node("根");live[0]=new Node("短标题");live[1]=new Node("这是一条明显更长的下一行标题用于制造碰撞");
          root.add(live[0]);root.add(live[1]);t.roots.add(root);a.openDoc(t,false);
          BoardView v=a.board;t.zoom=1;t.cx=live[0].x+live[0].w;t.cy=live[0].y;v.draw(cv);
          float k=a.getResources().getDisplayMetrics().density,cx=v.getWidth()/2f,cy=v.getHeight()/2f;
          liveY[1]=live[1].y-live[0].y;
          for(int i=0;i<5;i++)lineOn(v,0,cx+20*k,cy+(i*12-6)*k,cx+90*k,cy+(i*12+6)*k);
          liveInk[0]=t.items.get(0);liveY[0]=liveInk[0].world().top-t.cy;
          check(v.settling()&&live[1].y-live[0].y==liveY[1],"live board defers spacing");
        });
        SystemClock.sleep(2600);
        ui(()->{
          check(!a.board.settling()&&live[1].y-live[0].y>liveY[1]+20f,"live board settles after pause");
          check(Math.abs(liveInk[0].world().top-a.board.doc.cy-liveY[0])<.05f,"live ink stays put on settle");
        });
        // --- v0.5 钢笔笔锋 + 悬空笔影 ---
        ui(()->{
          // P1 曲线：单调、低段灵敏、旧笔记不会进入笔尖区、反函数准确
          boolean mono=true;float before=0;
          for(int i=0;i<=200;i++){float w=Ink.strokeWidth(0,1f,1f,i/200f);mono&=w>=before-1e-5f;before=w;}
          check(mono,"pen width monotonic");
          check(Ink.strokeWidth(0,1f,1f,.6f)>Ink.strokeWidth(0,1f,1f,.15f)*2.3f,"daily pressure range is expressive");
          check(Ink.strokeWidth(0,1f,1f,0f)<.02f&&Ink.strokeWidth(0,1f,1f,.05f)>.18f,"tip zone only below pressure floor");
          check(Math.abs(Ink.strokeWidth(0,1f,.65f,Ink.pressureFor(0,.65f,.7f))-.7f)<.005f,"pressure inverse");
          // P2 收笔：快速撇出成尖；慢速顿笔保持饱满；0% 压感始终等宽
          Nib flick=stroke(1f,1.5f,true),press=stroke(1f,.2f,false),flat=stroke(0f,1.5f,true);
          float fEnd=Ink.strokeWidth(0,3f,1f,flick.pts[flick.size*3-1]),pEnd=Ink.strokeWidth(0,3f,1f,press.pts[press.size*3-1]);
          check(flick.size==flick.count+1&&fEnd<.12f,"flick ends in a sharp tip "+fEnd);
          check(press.size==press.count&&pEnd>2f,"pressed end stays full "+pEnd);
          check(Ink.strokeWidth(0,3f,0f,flat.pts[flat.size*3-1])==3f,"monoline has no taper");
          float over=flick.pts[flick.size*3-3]-flick.raw[flick.count*3-3];
          check(over>0f&&over<=.81f*3f,"tip extension bounded "+over);
          // P3 正文只追加：造型不改 raw，重复造型结果一致
          float[] once=Arrays.copyOf(flick.pts,flick.size*3);flick.shape(true);
          check(Arrays.equals(once,Arrays.copyOf(flick.pts,flick.size*3)),"shape is repeatable");
          // P4 横折保角：折角顶点仍在墨迹内，且内侧没有镂空
          Item fold=new Item();fold.kind=0;fold.width=3;fold.sensitivity=1;fold.color=Color.BLACK;fold.pts=new float[90];
          for(int i=0;i<30;i++){fold.pts[i*3]=i<15?20+i*2:48;fold.pts[i*3+1]=i<15?30:30+(i-14)*2;fold.pts[i*3+2]=.4f;}
          fold.update();Bitmap fb=Bitmap.createBitmap(400,400,Bitmap.Config.ARGB_8888);Canvas fc=new Canvas(fb);fc.scale(5,5);new Ink().draw(fc,fold,1);
          check(Color.alpha(fb.getPixel(240,150))==255&&Color.alpha(fb.getPixel(243,147))==255,"corner kept sharp");
          boolean solid=true;for(int i=0;i<=28;i++)solid&=Color.alpha(fb.getPixel(100+i*5,150))==255&&Color.alpha(fb.getPixel(240,150+i*5))==255;
          check(solid,"outline has no holes");
          // P5 局部擦除不影响剩余部分的尖端，切口不产生假笔锋
          Item f=new Item();f.kind=0;f.width=3;f.sensitivity=1;f.pts=Arrays.copyOf(flick.pts,flick.size*3);f.update();
          float mid=(f.pts[0]+f.pts[f.pts.length-3])/2;ArrayList<Item> parts=new Ink().cut(f,mid,-20,mid,20,2,false);
          check(parts!=null&&parts.size()==2&&parts.get(1).pts[parts.get(1).pts.length-1]==f.pts[f.pts.length-1]
                  &&Ink.strokeWidth(0,3f,1f,parts.get(0).pts[parts.get(0).pts.length-1])>1f,"cut keeps real tip and adds none");
          // P6 所见即所得：抬笔前后画面逐像素一致
          BoardView v=a.board;v.setAutoSpace(false);Doc t=new Doc("qa-live");t.roots.add(new Node("根"));a.openDoc(t,false);t.zoom=1;v.tool=0;v.sensitivity=1;
          Bitmap m0=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888),m1=m0.copy(Bitmap.Config.ARGB_8888,true);
          long now=SystemClock.uptimeMillis();float x0=v.getWidth()*.6f,y0=v.getHeight()*.2f;
          for(int i=0;i<=20;i++){stylus(v,i==0?0:2,x0-i*i*.5f,y0+i*i*.6f,i<14?.4f:.4f-(i-13)*.05f,0,0,0,now,now+i*4);if(i%2==0)v.draw(new Canvas(m0));}
          v.draw(new Canvas(m0));stylus(v,1,x0-200,y0+240,0,0,0,0,now,now+82);v.draw(new Canvas(m1));
          int thinner=0,behind=0;
          for(int y=0;y<m0.getHeight();y++)for(int x=0;x<m0.getWidth();x++){int g=Color.green(m1.getPixel(x,y))-Color.green(m0.getPixel(x,y));if(g>24)thinner++;if(Math.abs(g)>24&&Math.hypot(x-(x0-200),y-(y0+240))>62)behind++;}
          check(t.items.size()==1&&thinner<=6&&behind==0,"pen up never thins or moves ink on screen: thinner="+thinner+" behind="+behind);
          v.setAutoSpace(true);
        });
        ui(()->{
          BoardView v=a.board;HoverCue h=v.hover;h.toggle(true);long now=SystemClock.uptimeMillis();
          // H1 方位换算：笔尖朝左上（-45°）时笔尾朝右下
          hover(v,MotionEvent.ACTION_HOVER_ENTER,900,500,(float)Math.toRadians(40),(float)-Math.PI/4,.5f,now);
          check(h.inside&&h.x==900&&h.tailX>.4f&&h.tailY>.4f,"hover azimuth points to pen tail");
          // H2 单帧 0/0 不跳变；±π 附近不绕圈
          float tx=h.tailX,ty=h.tailY;hover(v,MotionEvent.ACTION_HOVER_MOVE,905,500,0,0,.5f,now+8);
          check(Math.abs(h.tailX-tx)<.01f&&Math.abs(h.tailY-ty)<.01f,"missing tilt keeps last pose");
          for(int i=0;i<60;i++)h.pose(.8f,i%2==0?3.13f:-3.13f,.2f,8);
          check(h.tailY<-.6f&&Math.abs(h.tailX)<.05f,"no wrap jump near pi");
          HoverCue plain=new HoverCue(v,2.5f);for(int i=0;i<20;i++)plain.pose(0,0,.3f,8);
          check(plain.tailX>.4f&&plain.tailY>.35f,"default lower-right pose without tilt");
          // H3 每种工具都能绘制，且不触发布局、不改文档
          v.pinned=v.doc.roots.get(0);int items=v.doc.items.size();boolean every=true;Bitmap m=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);
          SystemClock.sleep(500);
          for(int k=0;k<7;k++){v.adjustNodes=k==6;v.tool=k%6;v.whole=k%2==0;for(int i=0;i<6;i++){SystemClock.sleep(40);v.draw(new Canvas(m));}every&=h.shade>0&&h.shown==k;}
          v.adjustNodes=false;v.tool=0;v.whole=false;
          check(v.doc.items.size()==items&&!v.settling()&&every,"hover draws for every tool without side effects");
          // H6 影尖即落点：书写工具无圆点，任何方位、任何高度零偏移；越低越深、越锐
          boolean clean=true,aimed=true,stronger=true,sharper=true;float worst=0;
          for(int k=0;k<3;k++)for(int q=0;q<8;q++){
            float dark=0,wide=1e9f;
            for(float d:new float[]{.6f,.4f,.25f,.12f,0f}){
              float[] at=aim(v,k,.6f,q*(float)Math.PI/4+.2f,d);
              // 钢笔、铅笔是尖头：影尖就是落点。马克笔是斜切的平头：切面中点过落点，切角最多探出半个笔头宽
              if(k<2){clean&=at[0]<.01f;worst=Math.max(worst,Math.max(at[1],at[2]));aimed&=at[1]<=1.2f&&at[2]<=.5f;}
              else{clean&=at[7]<.01f;worst=Math.max(worst,Math.abs(at[6]));aimed&=Math.abs(at[6])<=1f;}
              if(d<.6f){stronger&=at[3]>dark+8;sharper&=at[4]<=wide+.05f;}dark=at[3];wide=at[4];
            }
          }
          check(clean,"writing tools draw nothing but the shadow");
          check(aimed,"shadow tip sits on the landing point at every height "+worst);
          // 三支笔的剪影各不相同：笔尖处马克笔最宽、铅笔最细；钢笔有收腰，另外两支没有
          float[] w4=new float[3],w9=new float[3],w14=new float[3];for(int k=0;k<3;k++){w4[k]=HoverCue.outline(k,3f);w9[k]=HoverCue.outline(k,10f);w14[k]=HoverCue.outline(k,15f);}
          check(w4[2]>w4[0]*1.5f&&w4[0]>w4[1]*1.5f&&w14[0]<w9[0]*.9f&&w14[1]>w9[1]&&w14[2]>w9[2],"each pen has its own silhouette");
          float edge=0,tail=0;for(int k=0;k<3;k++)for(float u2=0;u2<130;u2+=.25f){float w0=HoverCue.outline(k,u2),w1=HoverCue.outline(k,u2+.25f);if(u2>2.5f)edge=Math.max(edge,Math.abs(w1-w0));if(u2>35)tail=Math.max(tail,Math.abs(w1-w0));}
          check(edge<.35f&&tail<.02f,"silhouettes stay smooth "+edge+" "+tail);
          check(stronger,"shadow deepens as the pen comes down");check(sharper,"shadow tip sharpens as the pen comes down");
          // H7 接近垂直时方位抖动不带偏影轴；倾斜时影轴严格沿笔身
          HoverCue up=new HoverCue(v,2.5f);for(int i=0;i<40;i++)up.pose(.7f,-.8f,.2f,8);
          check(Math.abs(up.dirX*up.tailY-up.dirY*up.tailX)<.001f,"shadow axis follows the pen body");
          float ux=up.dirX,uy=up.dirY;for(int i=0;i<40;i++)up.pose(.03f,i%2*2.5f,.2f,8);
          check(up.dirX*ux+up.dirY*uy>.95f,"upright pen keeps a steady axis");
          // H8 高度零点按落笔前读数自动校准；读数恒定的设备收敛为始终清晰
          HoverCue fix=new HoverCue(v,2.5f);
          for(int i=0;i<16;i++){long at=SystemClock.uptimeMillis();MotionEvent he=cue(MotionEvent.ACTION_HOVER_MOVE,50,50,.6f,-.7f,.4f,at);fix.event(he,0);he.recycle();fix.land(true);}
          fix.pose(.6f,-.7f,.4f,1000);check(fix.height<.12f&&fix.contact>.38f,"contact height self calibrates");
          float kept=fix.contact;MotionEvent palm=cue(MotionEvent.ACTION_HOVER_MOVE,50,50,.6f,-.7f,.9f,SystemClock.uptimeMillis());fix.event(palm,0);palm.recycle();fix.land(false);
          check(fix.contact==kept,"palm touch does not calibrate");
          // H9 连写不出影：每次间隙 250ms，反复落笔会重置静默；期间不请求重绘
          final int[] asks=new int[1];View host=new View(a){@Override public void invalidate(){asks[0]++;super.invalidate();}};
          HoverCue w=new HoverCue(host,2.5f);boolean quiet=true;
          for(int k=0;k<4;k++){w.land(true);frames(w,0,60);w.lift();asks[0]=0;near(w,MotionEvent.ACTION_HOVER_ENTER);for(int i=0;i<5;i++){near(w,MotionEvent.ACTION_HOVER_MOVE);frames(w,0,50);quiet&=w.shade==0f;}quiet&=asks[0]==0;}
          check(quiet,"fast writing gaps stay free of shadow and redraws");
          // H10 停笔悬停：超过静默后从 0 平滑淡入，中间态存在，约 240ms 到位
          frames(w,0,80);check(w.shade==0f,"still quiet before the rest time");
          float jump=fade(w,0,220);check(w.alpha()>.02f&&w.alpha()<.98f&&jump<.2f,"rest hover fades in through middle states "+w.alpha());
          fade(w,0,300);check(w.shade==1f,"rest hover reaches full shade");
          // H11 离屏淡出，中途再悬停从当前值接续；淡入中途落笔同样连续
          near(w,MotionEvent.ACTION_HOVER_EXIT);jump=fade(w,0,110);
          float half=w.alpha();check(half>.05f&&half<.95f&&jump<.2f,"leaving fades out through middle states "+half);
          w.leave(true);fade(w,0,40);check(w.alpha()<half&&w.alpha()>0f,"touch continues the fade from its current value");
          fade(w,0,200);check(w.shade==0f,"fade out completes");
          SystemClock.sleep(1300);near(w,MotionEvent.ACTION_HOVER_ENTER);frames(w,0,60);check(w.shade==0f,"approach waits briefly");
          fade(w,0,180);half=w.alpha();check(half>.02f&&half<.98f,"approach appears quickly "+half);
          w.land(true);check(w.alpha()==half,"pen down does not cut the shade");jump=fade(w,0,40);
          check(w.alpha()>0f&&w.alpha()<half&&jump<.25f,"pen down fades out smoothly "+w.alpha());
          w.lift();float mid=w.alpha();near(w,MotionEvent.ACTION_HOVER_ENTER);check(w.alpha()==mid,"re-entering never jumps");frames(w,0,200);check(w.shade==0f,"quiet time wins over a leftover shade");
          // H12 橡皮等辅助工具不等静默，但同样淡入；换工具先出后进
          fade(w,3,60);check(w.shade>0f&&w.shade<1f&&w.shown==3,"eraser cue starts at once and fades in");
          fade(w,3,300);fade(w,4,60);check(w.shown==3&&w.shade<1f&&w.shade>0f,"tool switch fades the old cue first");
          fade(w,4,400);check(w.shown==4&&w.shade==1f,"tool switch fades the new cue in");
          // H13 0.6.0 应用户要求整体加深 1.4 倍：贴屏峰值约 110/255，仍低对比度；最高处可辨
          float deep=aim(v,0,.6f,.98f,0f)[3],high=aim(v,0,.6f,.98f,.6f)[3];
          check(deep>85&&deep<135&&high>22&&high<deep*.5f,"deeper shade keeps a clear height gradient "+deep+" "+high);
          cueDepth=.5f;float lightest=aim(v,0,.6f,.98f,0f)[3];cueDepth=2f;float darkest=aim(v,0,.6f,.98f,0f)[3];cueDepth=1f;
          check(lightest<deep*.65f&&lightest>20&&darkest>deep*1.5f&&darkest<=255,"shade depth slider lightens and darkens "+lightest+" "+darkest);
          // H14 倾角透视：立笔到斜握，影长随 sin(倾角) 连续伸展；影尖始终锁定落点
          float[] len=new float[8];boolean grow=true,locked=true;
          for(int i=0;i<8;i++){float[] at=aim(v,0,(float)Math.toRadians(new int[]{0,5,10,20,30,42,55,65}[i]),.98f,.05f);len[i]=at[5];grow&=i==0||len[i]>len[i-1]*1.08f;locked&=at[0]<.03f&&at[1]<1.6f&&at[2]<1.3f;}
          check(grow,"shadow stretches steadily with tilt "+java.util.Arrays.toString(len));
          check(len[6]>len[0]*4f&&len[0]<14f,"upright shadow is far shorter than at 55 degrees "+len[6]/len[0]);
          check(locked,"tip stays locked at every tilt");
          HoverCue u=new HoverCue(v,2.5f);u.pose(.96f,.98f,.1f,1000);u.pose(.96f,.98f,.1f,1000);float last=(float)Math.hypot(u.tailX,u.tailY),step=0;
          for(int i=0;i<30;i++){u.pose(0f,0f,.1f,8);float at=(float)Math.hypot(u.tailX,u.tailY);step=Math.max(step,Math.abs(at-last));last=at;}
          check(last<.02f&&step<.2f,"standing the pen up shortens smoothly to the end "+last);
          // H15 面光源半影：同一段笔杆，立起或抬高时更宽更淡；放低斜握时收拢到笔杆粗细（10.8dp）
          float r=(float)Math.PI/180;float[] flat=scatter(v,60*r,0f),write=scatter(v,42*r,0f),lift=scatter(v,42*r,.6f),steep=scatter(v,20*r,0f),stand=scatter(v,5*r,0f);
          check(Math.abs(flat[0]-10.8f)<1.6f,"low slanted shadow closes in on the barrel width "+flat[0]);
          check(write[0]>flat[0]&&steep[0]>write[0]*1.15f&&stand[0]>flat[0]*1.5f,"standing the pen up scatters the shadow wider "+stand[0]);
          check(write[1]<=flat[1]&&steep[1]<write[1]*.9f&&stand[1]<flat[1]*.78f,"scattered shadow gets fainter "+stand[1]/flat[1]);
          check(lift[0]>write[0]*1.2f&&lift[1]<write[1]*.75f,"lifting the pen widens and lightens the shadow "+lift[0]);
          boolean smooth=true;float[] was=flat;for(int i=58;i>=6;i-=2){float[] at=scatter(v,i*r,.05f);smooth&=Math.abs(at[1]-was[1])<was[1]*.2f;was=at;}check(smooth,"scatter changes gradually with tilt");
          // H16 笔尖后部（离落点 14dp）与笔杆同步散射：立起或抬高时更宽更淡；最前端始终最清楚
          float[] low=axis(v,55,0f),high10=axis(v,10,0f),stand0=axis(v,0,0f),up42=axis(v,42,.6f),low42=axis(v,42,0f);
          check(high10[14+80]>low[14+80]*1.15f&&stand0[14+80]>low[14+80]*1.45f&&high10[14]<low[14]*.85f&&stand0[14]<low[14]*.75f,"tip rear scatters wider and fainter as the pen stands up "+stand0[14+80]/low[14+80]);
          check(up42[14+80]>low42[14+80]*1.4f&&up42[14]<low42[14]*.5f,"tip rear scatters wider and fainter as the pen lifts "+up42[14+80]/low42[14+80]);
          check(high10[1]>high10[14]*2f&&up42[1]>up42[14]*1.5f&&up42[1]>18,"only the very front stays distinct "+up42[1]);
          // H17 从落点到笔杆一体：沿轴只会平滑变淡，任意 4dp 内没有突降或突宽的接缝
          float drop=1,swell=0;boolean falling=true;
          for(float[] at:new float[][]{low,low42,high10,stand0,axis(v,55,.6f),up42}){boolean slant=at==low||at==low42;
            for(int i=slant?8:12;i<=46;i++){drop=Math.min(drop,(at[i+4]+1)/at[i]);falling&=at[i+4]<=at[i]+1;if(slant)swell=Math.max(swell,at[i+84]-at[i+80]);}}
          for(int k=1;k<3;k++){axisTool=k;for(float[] at:new float[][]{axis(v,55,0f),axis(v,42,0f),axis(v,42,.6f)})for(int i=12;i<=46;i++){drop=Math.min(drop,(at[i+4]+1)/at[i]);falling&=at[i+4]<=at[i]+1;}}axisTool=0;
          check(falling&&drop>.76f,"shadow fades along the pen without a seam "+drop+" "+falling);
          check(swell<2.2f,"tip widens into the barrel without a shoulder "+swell);
          // H4 落笔立即让开，抬笔后恢复；开关生效
          stylus(v,0,900,500,.3f,0,0,0,now+20,now+20);check(!h.inside,"pen down hides cue");
          stylus(v,1,900,500,0,0,0,0,now+20,now+60);
          hover(v,MotionEvent.ACTION_HOVER_ENTER,902,500,.6f,-.7f,.2f,now+70);check(h.inside,"cue returns after pen up");
          h.shade=0;for(int i=0;i<5;i++){SystemClock.sleep(40);v.draw(new Canvas(m));}check(h.shade==0f,"board keeps quiet right after a stroke");
          // H5 与自动避让共存：悬停仍推迟落定
          check(v.settling(),"stroke pending");long hold=SystemClock.uptimeMillis();
          hover(v,MotionEvent.ACTION_HOVER_EXIT,902,500,.6f,-.7f,1f,now+90);check(!h.inside&&v.settling(),"hover exit fades and layout stays deferred");
          h.toggle(false);hover(v,MotionEvent.ACTION_HOVER_ENTER,902,500,.6f,-.7f,.2f,now+120);check(!h.inside&&h.shade==0f,"cue switch off");h.toggle(true);v.pinned=null;v.sensitivity=.65f;
          a.toolbar.saveBrushPrefs();check(a.getPreferences(Context.MODE_PRIVATE).getBoolean("hoverCue",false),"cue switch persisted");
          PenPanel pp=new PenPanel(a,a.penKeys);pp.show();pp.dismiss();
        });
        Doc copy=Store.snapshot(d);
        try{a.store.save(copy);Doc restored=a.store.load(copy.id);check(restored.items.size()==3&&restored.items.get(0).owner.title.equals(leaf.title),"disk persistence");}finally{a.store.delete(copy.id);}
        File f=new File(a.store.images(),UUID.randomUUID()+".img");
        try{
          try(FileOutputStream out=new FileOutputStream(f)){bmp.compress(Bitmap.CompressFormat.PNG,100,out);}
          ui(()->{b.pinned=leaf;b.insertImage(f.getName(),3200,1750);b.draw(cv);check(b.selected.size()==1&&b.selected.get(0).owner==leaf,"image bound");});
          ByteArrayOutputStream out=new ByteArrayOutputStream();a.store.exportDoc(d,out);
          Doc r=a.store.importDoc(new ByteArrayInputStream(out.toByteArray()));
          try{Item i=r.items.get(3);File img=new File(a.store.images(),i.image);check(!i.image.equals(f.getName())&&img.length()==f.length()&&i.owner.title.equals(leaf.title),"ZIP roundtrip with image");img.delete();}finally{a.store.delete(r.id);}
        }finally{f.delete();}
        Doc heavy=new Doc("stress");Random rnd=new Random(83);
        for(int k=0;k<50000;k++){
          Item it=new Item("t"+k);it.kind=k%3;it.width=2;it.color=0xff153278;it.pts=new float[300];
          float xx=k%250*90,yy=k/250*90;
          for(int j=0;j<100;j++){it.pts[j*3]=xx+j*.7f;it.pts[j*3+1]=yy+(float)(8*Math.sin(j*.1));it.pts[j*3+2]=.5f;}
          it.update();heavy.items.add(it);
        }
        ui(()->{
          long t=System.nanoTime();b.open(heavy);b.draw(cv);log.append("50000 strokes x100 points layout + full preview ms="+(System.nanoTime()-t)/1000000+"\n");
          heavy.zoom=1;heavy.cx=5000;heavy.cy=5000;b.draw(cv);
          long[] ts=new long[40];for(int j=0;j<ts.length;j++){heavy.cx+=6;long start=System.nanoTime();b.draw(cv);ts[j]=(System.nanoTime()-start)/1000;}
          Arrays.sort(ts);log.append("normal zoom render median us="+ts[20]+" p95 us="+ts[37]+"\n");
          for(int k=0;k<40;k++){long start=System.nanoTime();line(0,400,240+k*10,800,250+k*10);b.draw(cv);ts[k]=(System.nanoTime()-start)/1000;}
          Arrays.sort(ts);log.append("incremental stroke + render median us="+ts[20]+" p95 us="+ts[37]+"\n");
          check(heavy.items.size()==50040,"stress append");
        });
        // 落定耗时（仅记录）：课程模板全展开 + 5 万笔分散归属到各节点，写一笔造成碰撞后计时 settleNow
        ui(()->{
          heavy.items.clear();
          Doc big=a.store.template();b.maps.autoSpace=true;b.tool=0;b.pinned=null;b.open(big);b.levels(99);
          ArrayList<Node> all=new ArrayList<>(b.maps.shown);
          for(int k=0;k<50000;k++){
            Node n=all.get(k%all.size());Item it=new Item("s"+k);it.width=2;it.color=0xff153278;it.owner=n;it.pts=new float[48];
            for(int j=0;j<16;j++){it.pts[j*3]=n.w+8+(k/all.size())%12*6+j;it.pts[j*3+1]=(float)(6*Math.sin(j*.4));it.pts[j*3+2]=.5f;}
            it.update();big.items.add(it);
          }
          b.open(big);
          Node row=null,next=null;
          for(Node n:b.maps.shown){
            if(n.parent==null||!n.kids.isEmpty())continue;ArrayList<Node> s=n.parent.kids;int i=s.indexOf(n);
            if(i+1<s.size()&&s.get(i+1).kids.isEmpty()&&s.get(i+1).w>=n.w+40){row=n;next=s.get(i+1);break;}
          }
          check(row!=null,"settle timing rows");
          big.zoom=1;big.cx=row.x+row.w;big.cy=row.y;b.draw(cv);penClock=SystemClock.uptimeMillis();
          float gap=next.y-row.y;
          Item tall=pen(bx(row.x+row.w+12),by(row.y),bx(row.x+row.w+40),by(row.y+120),400);
          check(tall.owner==row&&b.settling(),"settle timing stroke pending");
          long t=System.nanoTime();b.settleNow();long settle=(System.nanoTime()-t)/1000;
          check(next.y-row.y>gap+20f,"settle timing moved rows");
          long[] ts=new long[5];for(int j=0;j<ts.length;j++){long start=System.nanoTime();b.maps.layout(big);ts[j]=(System.nanoTime()-start)/1000;}
          Arrays.sort(ts);log.append("settleNow "+all.size()+" nodes 50000 strokes us="+settle+" layout-only median us="+ts[2]+"\n");
          b.open(d);
        });
        report.putString("stream",log.toString());finish(Activity.RESULT_OK,report);
      }catch(Throwable e){report.putString("stream",log.toString()+android.util.Log.getStackTraceString(e));finish(Activity.RESULT_CANCELED,report);}
    }
    /** 直接驱动笔尖模型：4ms 一个采样，speed 单位 dp/ms。 */
    Nib stroke(float sens,float speed,boolean lift){
      Nib n=new Nib();n.begin(0,3f,sens,1f,2.5f);float x=0;
      for(int i=0;i<30;i++){n.add(x,0,lift&&i>22?.4f-(i-22)*.05f:.4f,1000+i*4);x+=lift||i<24?speed*4:0;}
      n.shape(true);return n;
    }
    void stylus(BoardView v,int action,float x,float y,float pressure,float tilt,float orientation,float distance,long down,long time){
      MotionEvent.PointerProperties p=new MotionEvent.PointerProperties();p.id=0;p.toolType=MotionEvent.TOOL_TYPE_STYLUS;
      MotionEvent.PointerCoords c=new MotionEvent.PointerCoords();c.x=x;c.y=y;c.pressure=pressure;c.orientation=orientation;
      c.setAxisValue(MotionEvent.AXIS_TILT,tilt);c.setAxisValue(MotionEvent.AXIS_DISTANCE,distance);
      MotionEvent e=MotionEvent.obtain(down,time,action,1,new MotionEvent.PointerProperties[]{p},new MotionEvent.PointerCoords[]{c},0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0);
      if(action>=MotionEvent.ACTION_HOVER_MOVE)v.onHoverEvent(e);else v.onTouchEvent(e);e.recycle();
    }
    void hover(BoardView v,int action,float x,float y,float tilt,float orientation,float distance,long time){stylus(v,action,x,y,0,tilt,orientation,distance,time,time);}
    MotionEvent cue(int action,float x,float y,float tilt,float orientation,float distance,long time){
      MotionEvent.PointerProperties p=new MotionEvent.PointerProperties();p.id=0;p.toolType=MotionEvent.TOOL_TYPE_STYLUS;
      MotionEvent.PointerCoords c=new MotionEvent.PointerCoords();c.x=x;c.y=y;c.orientation=orientation;
      c.setAxisValue(MotionEvent.AXIS_TILT,tilt);c.setAxisValue(MotionEvent.AXIS_DISTANCE,distance);
      return MotionEvent.obtain(time,time,action,1,new MotionEvent.PointerProperties[]{p},new MotionEvent.PointerCoords[]{c},0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0);
    }
    /** 虚拟时钟前进 10ms：把 HoverCue 的时间戳整体前移。真机上 sleep(10) 实际更长且抖动，会让淡入淡出的时间窗口失准。 */
    void tick(HoverCue h){
      try{
        for(String n:new String[]{"restUntil","wroteAt","lastEvent","lastFrame"}){
          java.lang.reflect.Field f=HoverCue.class.getDeclaredField(n);f.setAccessible(true);
          if(!n.equals("lastFrame"))f.setLong(h,f.getLong(h)-10);
          else if(f.getLong(h)!=0)f.setLong(h,SystemClock.uptimeMillis()-10);
        }
      }catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    /** 推进 ms 毫秒，每 10ms 一帧；返回相邻帧不透明度的最大变化。 */
    float fade(HoverCue h,int tool,int ms){
      Canvas c=new Canvas(Bitmap.createBitmap(200,200,Bitmap.Config.ARGB_8888));float worst=0;
      for(int t=0;t<ms;t+=10){tick(h);float was=h.alpha();h.draw(c,tool,Color.BLACK,60,false);worst=Math.max(worst,Math.abs(h.alpha()-was));}return worst;
    }
    void frames(HoverCue h,int tool,int ms){fade(h,tool,ms);}
    void near(HoverCue h,int action){MotionEvent e=cue(action,100,100,.6f,-.7f,.2f,SystemClock.uptimeMillis());h.event(e,0);e.recycle();}
    /** 画一帧影子并量像素，长度单位 dp：{落点背向笔身一侧的最大暗度 0~1，可见影尖沿轴偏差，侧向偏差，落点附近暗度 0~255，影尖处宽度，影长，轴线上最前端的位置，探出 4dp 以外的最大暗度}。 */
    float cueDepth=1f;
    float[] aim(BoardView v,int tool,float tilt,float azimuth,float distance){
      float den=2.5f;int S=400;HoverCue h=new HoverCue(v,den);h.depth=cueDepth;h.pose(tilt,azimuth,distance,1000);h.pose(tilt,azimuth,distance,1000);
      h.x=h.y=S/2f;h.inside=true;h.shade=1;h.shown=tool;Bitmap m=Bitmap.createBitmap(S,S,Bitmap.Config.ARGB_8888);m.eraseColor(Color.WHITE);h.draw(new Canvas(m),tool,Color.BLACK,0,false);
      int[] p=new int[S*S];m.getPixels(p,0,S,0,0,S,S);float ahead=0,first=1e9f,side=0,dark=0,peak=0,wide=0,len=0,local=0,face=1e9f,corner=0;
      for(int pass=0;pass<2;pass++)for(int i=0;i<p.length;i++){
        float dx=(i%S+.5f-S/2f)/den,dy=(i/S+.5f-S/2f)/den,a=dx*h.dirX+dy*h.dirY,l=dy*h.dirX-dx*h.dirY,k=255-Color.green(p[i]);
        if(pass==0){peak=Math.max(peak,k);if(a<-1.5f)ahead=Math.max(ahead,k/255f);if(a<-4f)corner=Math.max(corner,k/255f);if(Math.hypot(a,l)<2.5f)dark=Math.max(dark,k);if(a>3.5f&&a<4.5f)local=Math.max(local,k);}
        else{if(k>peak*.35f&&a<first){first=a;side=l;}if(k>peak*.35f&&Math.abs(l)<.4f)face=Math.min(face,a);if(a>3.5f&&a<4.5f&&k>local*.5f)wide=Math.max(wide,2*Math.abs(l));if(k>peak*.2f)len=Math.max(len,a);}
      }
      return new float[]{ahead,Math.abs(first),Math.abs(side),dark,wide,len,face,corner};
    }
    /** 离笔尖 45dp 处笔杆影子的横截面：{等效宽度 dp（总量/峰值）, 峰值}。叠画 6 遍以压低 8 位量化误差。 */
    float[] scatter(BoardView v,float tilt,float distance){
      float den=2.5f;int S=500;HoverCue h=new HoverCue(v,den);h.pose(tilt,.98f,distance,1000);h.pose(tilt,.98f,distance,1000);
      h.x=h.y=S/2f;h.inside=true;h.shade=1;Bitmap m=Bitmap.createBitmap(S,S,Bitmap.Config.ARGB_8888);m.eraseColor(Color.WHITE);for(int i=0;i<6;i++)h.draw(new Canvas(m),0,Color.BLACK,0,false);
      int[] p=new int[S*S];m.getPixels(p,0,S,0,0,S,S);float at=45*HoverCue.stretch((float)Math.hypot(h.tailX,h.tailY)),sum=0,peak=0;
      for(int i=0;i<p.length;i++){float dx=(i%S+.5f-S/2f)/den,dy=(i/S+.5f-S/2f)/den;if(Math.abs(dx*h.dirX+dy*h.dirY-at)<1f){float k=255-Color.green(p[i]);sum+=k;peak=Math.max(peak,k);}}
      return new float[]{sum/(2*den*den)/peak,peak};
    }
    /** 笔影沿轴剖面：下标 u 为离落点 u dp（笔身长度）处的峰值暗度，u+80 为该处等效宽度 dp。 */
    int axisTool;
    float[] axis(BoardView v,int degrees,float distance){
      float den=8;int W=700,S=400;HoverCue h=new HoverCue(v,den);for(int i=0;i<2;i++)h.pose((float)Math.toRadians(Math.max(degrees,.1f)),-(float)Math.PI/2,distance,1000);
      h.x=20;h.y=S/2f;h.inside=true;h.shade=1;h.shown=axisTool;Bitmap m=Bitmap.createBitmap(W,S,Bitmap.Config.ARGB_8888);m.eraseColor(Color.WHITE);h.draw(new Canvas(m),axisTool,Color.BLACK,0,false);
      float sx=HoverCue.stretch((float)Math.hypot(h.tailX,h.tailY));float[] out=new float[160];int[] c=new int[S];
      for(int u=0;u<=60;u++){m.getPixels(c,0,1,20+Math.round(u*sx*den),0,1,S);float sum=0;for(int p:c){float k=255-Color.green(p);sum+=k;out[u]=Math.max(out[u],k);}out[u+80]=out[u]==0?0:sum/out[u]/den;}
      return out;
    }
    boolean closeTo(Bitmap m,Bitmap n){
      int[] p=new int[m.getWidth()*m.getHeight()],q=p.clone();m.getPixels(p,0,m.getWidth(),0,0,m.getWidth(),m.getHeight());n.getPixels(q,0,m.getWidth(),0,0,m.getWidth(),m.getHeight());
      for(int i=0;i<p.length;i++)if(Math.abs(Color.green(p[i])-Color.green(q[i]))>12)return false;return true;
    }
    void line(int tool,float x,float y,float ex,float ey){ lineOn(b,tool,x,y,ex,ey); }
    void lineOn(BoardView view,int tool,float x,float y,float ex,float ey){
      view.tool=tool; long now=SystemClock.uptimeMillis();
      MotionEvent.PointerProperties p=new MotionEvent.PointerProperties();p.id=0;p.toolType=MotionEvent.TOOL_TYPE_STYLUS;
      for(int j=0;j<=12;j++){
        MotionEvent.PointerCoords co=new MotionEvent.PointerCoords();co.x=x+(ex-x)*j/12;co.y=y+(ey-y)*j/12;co.pressure=.1f+j*.07f;
        MotionEvent e=MotionEvent.obtain(now,now+j*5,j==0?0:j==12?1:2,1,new MotionEvent.PointerProperties[]{p},new MotionEvent.PointerCoords[]{co},0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0);view.onTouchEvent(e);e.recycle();
      }
    }
    long penClock; float noteJump;
    float bx(float v){return b.getWidth()/2f+(v-b.doc.cx)*a.getResources().getDisplayMetrics().density*b.doc.zoom;}
    float by(float v){return b.getHeight()/2f+(v-b.doc.cy)*a.getResources().getDisplayMetrics().density*b.doc.zoom;}
    /** 打开课程模板，返回同一父节点下连续四个叶子 {上一行, 本行, 更宽的下一行, 再下一行}，视口对准本行行尾。 */
    Node[] openRows()throws Exception{
      b.maps.autoSpace=true;b.tool=0;b.pinned=null;Doc t=a.store.template();b.open(t);b.showLesson(15);
      for(Node n:b.maps.shown){
        if(n.parent==null)continue;ArrayList<Node> k=n.parent.kids;int i=k.indexOf(n);
        if(i<1||i+2>=k.size()||!k.get(i-1).kids.isEmpty()||!n.kids.isEmpty()||!k.get(i+1).kids.isEmpty()||!k.get(i+2).kids.isEmpty()||k.get(i+1).w<n.w+40)continue;
        t.zoom=1;t.cx=n.x+n.w;t.cy=n.y;b.draw(cv);penClock=SystemClock.uptimeMillis();
        return new Node[]{k.get(i-1),n,k.get(i+1),k.get(i+2)};
      }
      throw new AssertionError("no suitable rows");
    }
    Item pen(float x,float y,float ex,float ey,long gap){
      penClock+=gap;MotionEvent.PointerProperties p=new MotionEvent.PointerProperties();p.id=0;p.toolType=MotionEvent.TOOL_TYPE_STYLUS;
      for(int j=0;j<=6;j++){
        MotionEvent.PointerCoords co=new MotionEvent.PointerCoords();co.x=x+(ex-x)*j/6;co.y=y+(ey-y)*j/6;co.pressure=.5f;
        MotionEvent e=MotionEvent.obtain(penClock,penClock+j*8,j==0?0:j==6?1:2,1,new MotionEvent.PointerProperties[]{p},new MotionEvent.PointerCoords[]{co},0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0);b.onTouchEvent(e);e.recycle();
      }
      penClock+=48;return b.doc.items.get(b.doc.items.size()-1);
    }
    /** 模拟手写：lines 行 x chars 字，每字 4 笔；noteJump 记录逐笔的最大屏幕位移。坐标为世界坐标。 */
    ArrayList<Item> note(float x,float y,float h,int lines,int chars,long seed){
      Random r=new Random(seed);float k=a.getResources().getDisplayMetrics().density*b.doc.zoom,ox=bx(x),oy=by(y);noteJump=0;ArrayList<Item> out=new ArrayList<>();
      for(int l=0;l<lines;l++)for(int c=0;c<chars;c++)for(int s=0;s<4;s++){
        float px=c*h*1.05f+r.nextFloat()*h*.8f,py=l*h*1.35f-h/2+r.nextFloat()*h*.6f,qx=px+r.nextFloat()*h*.3f,qy=py+r.nextFloat()*h*.4f;
        HashMap<Object,Float> p=screen();out.add(pen(ox+px*k,oy+py*k,ox+qx*k,oy+qy*k,s==0?400:130));noteJump=Math.max(noteJump,drift(p,null));
      }
      return out;
    }
    HashMap<Object,Float> screen(){
      HashMap<Object,Float> r=new HashMap<>();for(Node n:b.maps.shown)r.put(n,by(n.y));
      for(Item it:b.doc.items)if(it.owner==null||it.owner.visible)r.put(it,by(it.world().top));return r;
    }
    float drift(HashMap<Object,Float> p,List<Object> only){
      HashMap<Object,Float> q=screen();float m=0;for(Object o:only==null?p.keySet():only){Float u=p.get(o),v=q.get(o);if(u!=null&&v!=null)m=Math.max(m,Math.abs(u-v));}return m;
    }
    boolean ownedBy(ArrayList<Item> l,Node n){for(Item it:l)if(it.owner!=n)return false;return true;}
    void tap(float x,float y){
      long now=SystemClock.uptimeMillis();
      MotionEvent.PointerProperties p=new MotionEvent.PointerProperties();p.id=0;p.toolType=MotionEvent.TOOL_TYPE_STYLUS;
      MotionEvent.PointerCoords co=new MotionEvent.PointerCoords();co.x=x;co.y=y;co.pressure=.5f;
      MotionEvent e0=MotionEvent.obtain(now,now,0,1,new MotionEvent.PointerProperties[]{p},new MotionEvent.PointerCoords[]{co},0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0);b.onTouchEvent(e0);e0.recycle();
      MotionEvent e1=MotionEvent.obtain(now,now+25,1,1,new MotionEvent.PointerProperties[]{p},new MotionEvent.PointerCoords[]{co},0,0,1f,1f,0,0,InputDevice.SOURCE_STYLUS,0);b.onTouchEvent(e1);e1.recycle();
    }
    void drag(float x,float y,float ex,float ey){ lineOn(b,b.tool,x,y,ex,ey); }
    void sendKey(int code,long downAt,long holdMs){
      KeyEvent d0=new KeyEvent(downAt,downAt,KeyEvent.ACTION_DOWN,code,0);
      KeyEvent u0=new KeyEvent(downAt,downAt+holdMs,KeyEvent.ACTION_UP,code,0);
      a.dispatchKeyEvent(d0);a.dispatchKeyEvent(u0);
    }
    float sx(float v){return b.getWidth()/2f+(v-d.cx)*a.getResources().getDisplayMetrics().density*d.zoom;}
    float sy(float v){return b.getHeight()/2f+(v-d.cy)*a.getResources().getDisplayMetrics().density*d.zoom;}
    boolean anc(Node a,Node b){for(Node p=b.parent;p!=null;p=p.parent)if(p==a)return true;return false;}
    boolean sameRect(RectF m,RectF n){return Math.abs(m.left-n.left)<.02f&&Math.abs(m.top-n.top)<.02f&&Math.abs(m.right-n.right)<.02f&&Math.abs(m.bottom-n.bottom)<.02f;}
    float[] barBtn(RectF box,int idx){
      float den=a.getResources().getDisplayMetrics().density;
      RectF sc=new RectF(sx(box.left),sy(box.top),sx(box.right),sy(box.bottom));
      float w=Math.min(den,(b.getWidth()-16*den)/326f);
      float left=Math.max(8*den,Math.min(b.getWidth()-8*den-326*w,sc.centerX()-163*w));
      float top=sc.top-70*den;
      if(top<6*den)top=sc.bottom+18*den;
      top=Math.max(6*den,Math.min(b.getHeight()-58*den,top));
      int[] ws={94,60,60,60,44};
      float x=left+4*w;
      for(int i=0;i<idx;i++)x+=ws[i]*w;
      return new float[]{x+ws[idx]*w/2f,top+26*den};
    }
}
