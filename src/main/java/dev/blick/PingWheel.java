package dev.blick;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import static dev.blick.TacticalUi.*;
import net.minecraft.util.math.BlockPos;

final class PingWheel extends Screen {
    private final BlockPos pos;
    private final boolean releaseToSend;
    private final WheelMotion motion=new WheelMotion();
    private int page;
    PingWheel(BlockPos pos,boolean release) { super(Text.literal("信号轮盘")); this.pos=pos; releaseToSend=release; }
    @Override public boolean shouldPause(){return false;}
    @Override public void render(DrawContext c,int mx,int my,float dt) {
        c.fill(0,0,width,height,alpha(PANEL,98));
        draw(motion,c,textRenderer,width,height,width/2,height/2,mx,my,page,releaseToSend?"松键发送":"点击发送");
    }
    static int radius(int width,int height) {
        return Math.min(98,Math.min(width/2-8,height/2-27));
    }
    static int centerX(int width,int radius,int x) {
        return Math.max(radius+4,Math.min(width-radius-4,x));
    }
    static int centerY(int height,int radius,int y) {
        return Math.max(radius+4,Math.min(height-radius-27,y));
    }
    static void draw(WheelMotion motion,DrawContext c, net.minecraft.client.font.TextRenderer textRenderer,int width,int height,
                    int cx,int cy,int mx,int my,int page,String action) {
        int radius=radius(width,height);
        int count=page==0?8:5, start=page==0?0:8;
        double sector=2*Math.PI/count;
        int hover=signal(WheelMotion.sectorAt(mx-cx,my-cy,count,14),page);
        cx=centerX(width,radius,cx);
        cy=centerY(height,radius,cy);
        int inner=Math.max(27,radius/3);
        int accent=hover<0?MUTED:0xff000000|Wire.COLORS[hover];
        motion.begin(c,cx,cy,radius,inner,hover,page,accent);
        for(int i=0;i<count;i++){
            double a=sector*i-Math.PI/2;
            int id=start+i,color=0xff000000|Wire.COLORS[id];
            int offset=motion.sector(c,cx,cy,radius,inner,a,sector,id==hover,color);
            int x=cx+(int)Math.round(offset*Math.cos(a)),y=cy+(int)Math.round(offset*Math.sin(a));
            boolean compact=radius<88;
            SignalIcon.draw(c,id,x,y-(compact?0:6),color);
            if(!compact)c.drawCenteredTextWithShadow(textRenderer,Wire.NAMES[id],x,y+6,id==hover?WHITE:MUTED);
        }
        if(hover>=0){
            SignalIcon.draw(c,hover,cx,cy-7,accent);
            c.drawCenteredTextWithShadow(textRenderer,Wire.NAMES[hover],cx,cy+5,WHITE);
        }else{
            c.drawCenteredTextWithShadow(textRenderer,page==0?"战术":"更多",cx,cy-10,ACCENT);
            c.drawCenteredTextWithShadow(textRenderer,"取消",cx,cy+3,MUTED);
        }
        for(int i=0;i<2;i++)c.fill(cx-6+i*7,cy+17,cx-1+i*7,cy+19,page==i?accent:LINE);
        motion.end(c);
        WheelMotion.hint(c,cx,cy+radius+6,width,(page+1)+" / 2    滚轮换页    "+action+"    回中取消",accent);
    }
    static int signal(int sector,int page){return sector<0?-1:sector+(page==0?0:8);}
    private void finish(){
        int chosen=signal(WheelMotion.pointerSector(client,width/2,height/2,page==0?8:5,14),page);
        if(chosen>=0){BlickClient.kind=chosen;BlickClient.send(client,pos,chosen);}
        close();
    }
    @Override public boolean mouseScrolled(double x,double y,double n){page=1-page;return true;}
    @Override public boolean keyReleased(int key,int scan,int mods) {
        if(releaseToSend && BlickClient.signal.matchesKey(key,scan)){finish();return true;}
        return super.keyReleased(key,scan,mods);
    }
    @Override public boolean mouseReleased(double x,double y,int button) {
        if(releaseToSend && BlickClient.signal.matchesMouse(button)){finish();return true;}
        return super.mouseReleased(x,y,button);
    }
    @Override public boolean mouseClicked(double x,double y,int button){if(button==0)finish();else close();return true;}
}
