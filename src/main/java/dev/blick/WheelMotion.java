package dev.blick;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import static dev.blick.TacticalUi.*;

/** Each open wheel owns a clock. Geometry is cosmetic, input uses the unscaled sectors. */
final class WheelMotion {
    static int sectorAt(double dx,double dy,int count,int deadZone){
        if(dx*dx+dy*dy<deadZone*deadZone)return -1;
        double angle=Math.atan2(dy,dx)+Math.PI/2;
        return Math.floorMod((int)Math.round(angle*count/(Math.PI*2)),count);
    }
    // Event callbacks can arrive between rendered frames, including a whole flick in one tick.
    static int pointerSector(MinecraftClient mc,int x,int y,int count,int deadZone){
        var w=mc.getWindow();
        double dx=mc.mouse.getX()*w.getScaledWidth()/w.getWidth()-x;
        double dy=mc.mouse.getY()*w.getScaledHeight()/w.getHeight()-y;
        return sectorAt(dx,dy,count,deadZone);
    }
    private long opened,changed;
    private int last=-1,page=-1;
    private float enter,lift;
    private static float ease(long elapsed,int ms){
        float p=MathHelper.clamp(elapsed/(float)ms,0,1);
        return 1-(1-p)*(1-p)*(1-p);
    }
    void begin(DrawContext c,int x,int y,int radius,int inner,int hover,int currentPage,int color){
        long now=Util.getMeasuringTimeMs();
        if(currentPage!=page){opened=now;page=currentPage;last=-1;}
        if(last!=hover){changed=now;last=hover;}
        enter=Feedback.reducedMotion?1:ease(now-opened,155);
        lift=Feedback.reducedMotion?1:ease(now-changed,130);
        var mat=c.getMatrices();
        mat.push();mat.translate(x,y,0);
        mat.scale(.86f+.14f*enter,.86f+.14f*enter,1);
        mat.translate(-x,-y,0);
        c.draw();
        double tau=Math.PI*2;
        arc(c,x,y,0,radius+4,0,tau,alpha(PANEL,247));
        arc(c,x,y,radius+2,radius+3,0,tau,LINE);
        arc(c,x,y,inner-4,inner-3,0,tau,mix(SURFACE,color,.6f));
        arc(c,x,y,inner-2,inner,0,tau,LINE);
    }
    int sector(DrawContext c,int x,int y,int r,int inner,double a,double span,boolean hot,int ink){
        double edge=span/2-.016;
        int fill=hot?mix(SURFACE,ink,.13f+lift*.15f):SURFACE;
        arc(c,x,y,inner+1,r-2,a-edge,a+edge,fill);
        arc(c,x,y,r-3,r-1,a-edge,a+edge,hot?ink:mix(SURFACE,ink,.43f));
        double t=.072;
        arc(c,x,y,r-5,r-3,a-t,a+t,hot?WHITE:ink);
        if(hot){
            double glow=edge*(.35+lift*.65);
            arc(c,x,y,r-1,r+1,a-glow,a+glow,ink);
            arc(c,x,y,inner-2,inner+1,a-glow,a+glow,ink);
        }
        return Math.round((r+inner)*.5f+(hot?lift*3:0));
    }
    void end(DrawContext c){c.getMatrices().pop();}
    static void hint(DrawContext c,int cx,int y,int width,String text,int accent){
        var font=net.minecraft.client.MinecraftClient.getInstance().textRenderer;
        int half=font.getWidth(text)/2+9;
        int x=MathHelper.clamp(cx,half+1,width-half-1);
        c.fill(x-half,y,x+half,y+17,PANEL);
        c.fill(x-half,y,x-half+2,y+17,accent);
        c.drawCenteredTextWithShadow(font,text,x,y+4,WHITE);
    }
}
