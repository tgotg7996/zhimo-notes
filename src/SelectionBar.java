package cn.zhimo.study;

import android.graphics.*;

// Kept in screen units, outside the zoomed bitmap cache.
final class SelectionBar {
    static final int LINK=0, COPY=1, DETACH=2, DELETE=3, CLOSE=4, CANCEL=5;
    private static final String[] labels={"绑定节点", "复制", "解绑", "删除", "×"};
    private static final int[] widths={94,60,60,60,44};
    private final RectF[] buttons=new RectF[5];
    private final RectF bar=new RectF(), rect=new RectF(), screen=new RectF();
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final BoardView b;
    private final float d;
    private final PathEffect dash;
    private float x,y;
    private int pressed=-1;
    boolean linking;
    Node target;
    SelectionBar(BoardView board,float density){
        b=board;d=density;
        for(int i=0;i<buttons.length;i++) buttons[i]=new RectF();
        dash=new DashPathEffect(new float[]{6*d,4*d},0);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
    }
    void reset(){linking=false;pressed=-1;target=null;b.invalidate();}
    void arm(){
        if(b.selected.isEmpty())return;
        reset();linking=true;
    }
    private float sx(float v){return b.getWidth()/2f+(v-b.doc.cx)*d*b.doc.zoom;}
    private float sy(float v){return b.getHeight()/2f+(v-b.doc.cy)*d*b.doc.zoom;}
    private void layout(RectF box){
        screen.set(sx(box.left),sy(box.top),sx(box.right),sy(box.bottom));
        float w=Math.min(d,(b.getWidth()-16*d)/326f);
        float left=Math.max(8*d,Math.min(b.getWidth()-8*d-326*w,screen.centerX()-163*w));
        float top=screen.top-70*d;
        if(top<6*d)top=screen.bottom+18*d;
        top=Math.max(6*d,Math.min(b.getHeight()-58*d,top));
        bar.set(left,top,left+326*w,top+52*d);
        left+=4*w;
        for(int i=0;i<widths.length;i++){
            buttons[i].set(left,top+4*d,left+widths[i]*w,top+48*d);
            left+=widths[i]*w;
        }
        if(linking){
            float bw=Math.min(b.getWidth()-16*d,340*d);
            bar.set((b.getWidth()-bw)/2,10*d,(b.getWidth()+bw)/2,58*d);
            buttons[CLOSE].set(bar.right-60*d,bar.top,bar.right,bar.bottom);
        }
    }
    private int hit(float px,float py){
        if(linking)return buttons[CLOSE].contains(px,py)?CANCEL:LINK;
        for(int i=0;i<buttons.length;i++)if(buttons[i].contains(px,py))return i;
        return -1;
    }
    boolean begin(RectF box,float px,float py){
        layout(box);
        if(!linking && !RectF.intersects(screen,new RectF(0,0,b.getWidth(),b.getHeight())))return false;
        pressed=hit(px,py);x=px;y=py;
        target=null;
        if(pressed<0)return false;
        if(pressed==LINK && linking)move(px,py,false);
        b.invalidate();return true;
    }
    void move(float px,float py,boolean moved){
        x=px;y=py;
        if(pressed==LINK && moved)linking=true;
        target=pressed==LINK && linking ? b.maps.hit(b.doc.cx+(px-b.getWidth()/2f)/(b.doc.zoom*d),
                b.doc.cy+(py-b.getHeight()/2f)/(b.doc.zoom*d),Math.min(12/b.doc.zoom,18)) : null;
    }
    void finish(float px,float py,boolean moved){
        int index=pressed;
        move(px,py,moved);
        pressed=-1;
        if(index==LINK){
            if(!linking){arm();return;}
            if(target!=null){
                Node n=target;reset();b.bindSelected(n);
                b.message("已绑定 · "+shortName(n));
            } else b.message("未选中节点，请拖到高亮处松手");
        }else if(index==hit(px,py)) action(index);
        b.invalidate();
    }
    void action(int index){
        reset();
        switch(index){
            case LINK: arm();break;
            case COPY: b.copySelected();break;
            case DETACH: b.bindSelected(null);b.message("已解绑，选区保留在画布上");break;
            case DELETE: b.removeSelected();break;
            case CLOSE: b.clearSelection();break;
        }
    }
    private String shortName(Node n){
        String t=n.title.replace('\n',' ');
        return t.length()>12?t.substring(0,12)+"…":t;
    }
    private void fill(Canvas c,RectF r,float radius,int color){
        p.setStyle(Paint.Style.FILL);p.setColor(color);c.drawRoundRect(r,radius*d,radius*d,p);
    }
    private void text(Canvas c,String s,float cx,float cy,float size,int color){
        p.setStyle(Paint.Style.FILL);p.setColor(color);p.setTextSize(size*d);
        c.drawText(s,cx,cy-(p.ascent()+p.descent())*.5f,p);
    }
    void draw(Canvas c,RectF box,boolean touching){
        layout(box);
        if(!linking && !RectF.intersects(screen,new RectF(0,0,b.getWidth(),b.getHeight())))return;
        if(linking && touching && pressed==LINK){
            int color=target==null?0xff2456de:0xff008461;
            if(target!=null){
                Node n=target;
                rect.set(sx(n.x)-5*d,sy(n.y-n.h/2)-5*d,sx(n.x+n.w)+5*d,sy(n.y+n.h/2)+5*d);
                fill(c,rect,8,0x2420c396);
                p.setStyle(Paint.Style.STROKE);p.setColor(color);p.setStrokeWidth(2*d);
                c.drawRoundRect(rect,8*d,8*d,p);
            }
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2*d);p.setColor(color);p.setPathEffect(dash);
            c.drawLine(screen.centerX(),screen.centerY(),x,y,p);p.setPathEffect(null);
            p.setStyle(Paint.Style.FILL);c.drawCircle(x,y,6*d,p);
        }
        rect.set(bar);rect.inset(-1*d,-1*d);rect.offset(0,d);
        fill(c,rect,14,0x3611264e);
        if(linking){
            fill(c,bar,13,target==null?0xff153675:0xff006c51);
            text(c,target==null?"拖到节点或轻点节点绑定":"松手绑定 · "+shortName(target),bar.centerX()-30*d,bar.centerY(),13,Color.WHITE);
            text(c,"取消",buttons[CLOSE].centerX(),bar.centerY(),14,Color.WHITE);
        } else {
            fill(c,bar,13,Color.WHITE);
            for(int i=0;i<buttons.length;i++){
                RectF r=buttons[i];
                if(i==LINK||i==pressed)fill(c,r,10,i==LINK?MainActivity.BLUE:0xffe7effd);
                text(c,labels[i],r.centerX(),r.centerY(),i==CLOSE?20:14,
                        i==LINK?Color.WHITE:i==DELETE?0xffbe3042:MainActivity.INK);
            }
        }
    }
}
