package dev.blick;

import java.util.Locale;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.*;
import static dev.blick.TacticalUi.*;
import static dev.blick.Atlas.*;

final class TraceReplay {
    final Fall fall;
    private long last=Util.getMeasuringTimeMs();
    private double progress;
    private boolean paused,dragging;
    TraceReplay(Fall fall){this.fall=fall;paused=Feedback.reducedMotion;if(paused)progress=1;}
    void toggle(){if(progress>=1)progress=0;paused=!paused;}
    void seek(double x,int width){progress=MathHelper.clamp((x-54)/(width-86),0,1);paused=true;}
    boolean click(double x,double y,int w,int h){
        if(y<h-50)return false;
        if(x<48)toggle();
        else{dragging=true;seek(x,w);}
        return true;
    }
    void drag(double x,int w){if(dragging)seek(x,w);}
    void release(){dragging=false;}
    private static String seconds(double ms){return String.format(Locale.ROOT,"%.1fs",ms/1000);}
    void draw(DrawContext c,int w,int h){
        var mc=MinecraftClient.getInstance();var font=mc.textRenderer;
        long now=Util.getMeasuringTimeMs();
        if(!paused){
            progress=Math.min(1,progress+(now-last)/(double)MathHelper.clamp(fall.span(),3000L,8000L));
            if(progress>=1)paused=true;
        }
        last=now;
        var path=fall.path();var end=fall.end();
        int minX=end.getX(),maxX=minX,minZ=end.getZ(),maxZ=minZ;
        for(var s:path){
            minX=Math.min(minX,s.pos().getX());maxX=Math.max(maxX,s.pos().getX());
            minZ=Math.min(minZ,s.pos().getZ());maxZ=Math.max(maxZ,s.pos().getZ());
        }
        double scale=Math.min(14,Math.min((w-90.0)/Math.max(maxX-minX,1),(h-154.0)/Math.max(maxZ-minZ,1)));
        int cx=w/2,cy=(h-10)/2;
        double bx=(maxX+minX)*.5,bz=(maxZ+minZ)*.5;
        c.fillGradient(0,0,w,h,SURFACE,PANEL);
        c.enableScissor(0,36,w,h-51);
        int step=Math.max(12,(int)Math.round(scale*4));
        for(int i=cx%step;i<w;i+=step)c.fill(i,36,i+1,h-51,alpha(MUTED,36));
        for(int i=cy%step;i<h;i+=step)c.fill(0,i,w,i+1,0x34447184);
        int ex=cx+(int)Math.round((end.getX()-bx)*scale),ey=cy+(int)Math.round((end.getZ()-bz)*scale);
        c.fill(0,ey,w,ey+1,0x35ff8279);c.fill(ex,36,ex+1,h-51,0x35ff8279);
        c.draw();
        for(int r=18;r<=90;r+=24)arc(c,ex,ey,r,r+1,0,Math.PI*2,0x35ff8279);
        long at=fall.at()-(long)((1-progress)*fall.span());
        int px=0,py=0,ax=ex,ay=ey;
        long prev=0;
        BlockPos current=path.get(0).pos();
        for(int i=0;i<path.size();i++){
            var s=path.get(i);
            int x=cx+(int)Math.round((s.pos().getX()-bx)*scale),y=cy+(int)Math.round((s.pos().getZ()-bz)*scale);
            if(i>0){
                line(c,px,py,x,y,6,0xff0c1922);
                line(c,px,py,x,y,3,s.at()<=at?ACCENT:0xff516e80);
                if(s.at()>at && prev<=at){
                    double f=(at-prev)/(double)(s.at()-prev);
                    ax=(int)Math.round(MathHelper.lerp(f,px,x));ay=(int)Math.round(MathHelper.lerp(f,py,y));
                    line(c,px,py,ax,ay,3,ACCENT);
                }
            }
            if(s.at()<=at || i==0){current=s.pos();ax=x;ay=y;}
            if(px!=x || py!=y)c.fill(x-1,y-1,x+2,y+2,s.at()<=at?WHITE:MUTED);
            px=x;py=y;prev=s.at();
        }
        if(progress<1 && Math.hypot(ex-ax,ey-ay)>8){
            c.fill(ax-7,ay-7,ax+7,ay+7,PANEL);face(c,fall.owner(),ax-5,ay-5,10);
            corners(c,ax-8,ay-8,16,16,5,ACCENT);
        }
        cross(c,ex,ey);
        String where="倒下  "+end.toShortString();
        int half=font.getWidth(where)/2+6;
        int tx=MathHelper.clamp(ex,half+4,w-half-4);
        c.fill(tx-half,ey-26,tx+half,ey-11,PANEL);
        c.drawCenteredTextWithShadow(font,where,tx,ey-23,CORAL);
        c.disableScissor();
        c.fill(0,0,w,36,PANEL);c.fill(0,35,w,36,LINE);
        face(c,fall.owner(),10,9,18);
        c.drawTextWithShadow(font,"倒下前的轨迹",36,6,CORAL);
        c.drawTextWithShadow(font,BlickClient.name(mc,fall.owner())+"  ·  "+seconds(fall.span()),36,20,WHITE);
        c.drawTextWithShadow(font,"C  切换    Esc  返回",w-106,13,MUTED);
        c.fill(0,h-51,w,h,PANEL);c.fill(0,h-51,w,h-50,LINE);
        int head=54+(int)((w-86)*progress);
        c.fill(54,h-32,w-32,h-29,LINE);c.fill(54,h-32,head,h-29,ACCENT);
        c.fill(head-2,h-35,head+2,h-26,WHITE);
        c.fill(9,h-40,44,h-21,SURFACE);
        c.drawCenteredTextWithShadow(font,paused?(progress>=1?"重播":"播放"):"暂停",26,h-35,ACCENT);
        c.drawTextWithShadow(font,"-"+seconds(fall.at()-at)+"   ·   "+current.toShortString(),54,h-18,WHITE);
        String hint="拖动回看";
        c.drawTextWithShadow(font,hint,w-32-font.getWidth(hint),h-18,MUTED);
    }
}
