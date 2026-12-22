package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import java.io.IOException;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import static dev.blick.TacticalUi.*;

final class EmoteWheel extends Screen {
    private final int[] order=Emotes.wheelOrder();
    private int item(int sector){return order[page*8+sector];}
    private final Identifier[] images=new Identifier[8];
    private final WheelMotion motion=new WheelMotion();
    private int page,hover=-1;
    private final int[] counts=new int[8];
    EmoteWheel(){super(Text.literal("快捷表情"));}
    @Override public boolean shouldPause(){return false;}
    @Override protected void init(){page=Emotes.favorites().isEmpty()?Emotes.selected()/8:0;loadPage();}
    private int count(){return Math.min(8,Emotes.count()-8*page);}
    private int pages(){return (Emotes.count()+7)/8;}
    private void loadPage(){
        removed();
        for(int i=0;i<count();i++){
            Identifier id=new Identifier("blick","wheel/"+i);
            try { counts[i]=Emotes.upload(id,Emotes.pixels(item(i)));images[i]=id; }
            catch(IOException ignored) {}
        }
        hover=-1;
    }
    @Override public void removed(){
        for(int i=0;i<8;i++)if(images[i]!=null){
            client.getTextureManager().destroyTexture(images[i]);
            images[i]=null;
        }
    }
    private void drawIcon(DrawContext c,int i,int x,int y,int size) {
        if(images[i]==null){c.drawCenteredTextWithShadow(textRenderer,"?",x,y-4,MUTED);return;}
        RenderSystem.enableBlend();
        int frame=Emotes.frame(net.minecraft.util.Util.getMeasuringTimeMs(),counts[i]);
        c.drawTexture(images[i],x-size/2,y-size/2,size,size,0,frame*32,32,32,32,32*counts[i]);
        RenderSystem.disableBlend();
    }
    @Override public void render(DrawContext c,int mx,int my,float delta) {
        int x=width/2,y=height/2,r=PingWheel.radius(width,height),inner=r/3;
        double step=Math.PI*2/count();
        hover=WheelMotion.sectorAt(mx-x,my-y,count(),16);
        c.fill(0,0,width,height,0x54101a24);
        c.getMatrices().push();
        c.getMatrices().translate(0,0,100);
        motion.begin(c,x,y,r,inner,hover,page,ACCENT);
        for(int i=0;i<count();i++){
            double a=i*step-Math.PI/2;
            boolean over=i==hover;
            int offset=motion.sector(c,x,y,r,inner,a,step,over,item(i)==Emotes.selected()?GOLD:ACCENT);
            int ix=x+(int)Math.round(offset*Math.cos(a)),iy=y+(int)Math.round(offset*Math.sin(a));
            drawIcon(c,i,ix,iy,over?36:28);
            if(page*8+i<Emotes.favorites().size())star(c,ix+11,iy-11,GOLD);
        }
        if(hover>=0) {
            drawIcon(c,hover,x,y-7,26);
            String name=images[hover]==null?"无法读取":Emotes.caption(item(hover));
            c.drawCenteredTextWithShadow(textRenderer,textRenderer.trimToWidth(name,inner*2-10),x,y+10,WHITE);
        } else c.drawCenteredTextWithShadow(textRenderer,"取消",x,y-4,MUTED);
        motion.end(c);
        String tip=(pages()>1?(page+1)+"/"+pages()+"  滚轮换页   ":"")+"松键发送   回中取消";
        WheelMotion.hint(c,x,y+r+6,width,tip,ACCENT);
        c.getMatrices().pop();
    }
    private void finish(){
        hover=WheelMotion.pointerSector(client,width/2,height/2,count(),16);
        if(hover>=0 && images[hover]!=null)Emotes.send(item(hover));
        close();
    }
    @Override public boolean mouseScrolled(double x,double y,double amount){
        if(pages()>1){page=Math.floorMod(page+(amount>0?-1:1),pages());loadPage();}
        return true;
    }
    @Override public boolean keyReleased(int key,int scan,int mods) {
        if(BlickClient.emote.matchesKey(key,scan)){finish();return true;}
        return super.keyReleased(key,scan,mods);
    }
    @Override public boolean mouseReleased(double x,double y,int button) {
        if(BlickClient.emote.matchesMouse(button)){finish();return true;}
        return super.mouseReleased(x,y,button);
    }
}
