package dev.blick;

import java.util.List;
import dev.blick.BlickClient.HudBox;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.*;
import static dev.blick.TacticalUi.*;

/** Two sizes of label, then a compact icon for crowded screen edges. */
final class SignalHud {
    private SignalHud(){}
    private static void arrow(DrawContext c,int x,int y,float angle,int color){
        var m=c.getMatrices();
        m.push();
        m.translate(x+.5f,y+.5f,0);
        m.multiply(RotationAxis.POSITIVE_Z.rotation(angle));
        for(int i=-4;i<=4;i++){
            int a=Math.abs(i);
            c.fill(1-a,i,4-a,i+1,color);
        }
        m.pop();
    }
    private static long gap(HudBox slot,SignalLayout.Aim aim){
        if(slot==null)return Long.MAX_VALUE;
        int x=Math.max(0,Math.max(slot.left()-aim.x(),aim.x()-slot.right()));
        int y=Math.max(0,Math.max(slot.top()-aim.y(),aim.y()-slot.bottom()));
        return (long)x*x+(long)y*y;
    }

    static void draw(DrawContext c,MinecraftClient mc,int w,int h,boolean remote,Vec3d eye,List<HudBox> occupied){
        if(BlickClient.pings.isEmpty() || LocalView.moving() || !Lens.swapped && LiveView.transitioning())return;
        // Protect the action bar and the editing controls without reserving the entire lower screen.
        occupied.add(new HudBox(w/2-99,h-(mc.interactionManager.hasStatusBars()?74:54),w/2+99,h));
        occupied.add(new HudBox(0,h-21,w,h));
        if(mc.currentScreen instanceof CornerMap corner)corner.reserve(occupied);
        if(mc.currentScreen instanceof InsetEditor editor){
            var bar=editor.toolbar();
            occupied.add(new HudBox(bar.x(),bar.y(),bar.x()+bar.width(),bar.y()+20));
            var window=mc.getWindow();
            int x=(int)(mc.mouse.getX()*w/window.getWidth()),y=(int)(mc.mouse.getY()*h/window.getHeight());
            occupied.add(new HudBox(x-8,y-8,x+9,y+9));
        }
        var cam=mc.gameRenderer.getCamera();
        var axes=remote?LiveView.remoteAxes:LiveView.localAxes;
        if(axes==null)axes=remote?FrameAxes.perspective(LiveView.remoteYaw,LiveView.remotePitch,LiveView.remoteFov,LiveView.remoteAspect)
                :FrameAxes.perspective(cam.getYaw(),cam.getPitch(),mc.options.getFov().getValue(),(float)w/h);
        var screen=new SignalLayout(w,h,axes,remote?LocalView.picture:null,occupied);
        var font=mc.textRenderer;
        var pending=Party.incoming(mc);
        long now=Util.getMeasuringTimeMs();
        for(int i=BlickClient.pings.size()-1;i>=0;i--){
            var p=BlickClient.pings.get(i);
            if(p.expires()<=now)continue;
            BlockPos target=p.pos();
            Vec3d d=Vec3d.ofCenter(target).subtract(eye);
            var aim=screen.project(d);
            int alt=target.getY()-MathHelper.floor(eye.y);
            String distance=Math.round(d.length())+"m";
            String hint=distance+(Math.abs(alt)>3?(alt>0?" ↑":" ↓")+Math.abs(alt):"");
            String reply=p==pending?"  ["+BlickClient.reply.getBoundKeyLocalizedText().getString()+"]":"";
            String full=p.label(mc)+"  "+hint+Party.receipt(mc,p)+reply+(reply.isEmpty()?"":" 回应");
            int base=aim.edge()?32:18;
            full=font.trimToWidth(full,Math.min(w-base-8,Math.max(156,w/2)));
            HudBox slot=screen.nearest(aim,base+font.getWidth(full)+4);
            String label=full;
            if(gap(slot,aim)>32*32){
                var shorter=distance+reply;
                var small=screen.nearest(aim,base+font.getWidth(shorter)+4);
                if(gap(small,aim)<gap(slot,aim)-14*14){slot=small;label=shorter;}
            }
            if(gap(slot,aim)>47*47){
                var tiny=screen.nearest(aim,base);
                if(gap(tiny,aim)<gap(slot,aim)-24*24){slot=tiny;label="";}
            }
            if(slot==null)continue;
            int color=0xff000000|Wire.COLORS[p.type()];
            int left=slot.left(),top=slot.top(),right=slot.right(),mid=top+8;
            boolean east=aim.edge() && Math.cos(aim.angle())>.1;
            int icon=left+(aim.edge() && !east?23:9);
            if(!aim.edge() && screen.clear(aim.x(),aim.y(),4)){
                pulse(c,p,aim.x(),aim.y(),29);
                if(gap(slot,aim)>25)corners(c,aim.x()-4,aim.y()-4,9,9,3,color);
            }else pulse(c,p,icon,mid,17);
            screen.reserve(slot);
            c.fill(left,top,right,top+18,alpha(PANEL,235));
            c.fill(icon-7,top+2,icon+7,top+15,mix(PANEL,color,.17f));
            glyph(c,p.type(),icon,mid,1,color);
            if(aim.edge())arrow(c,east?right-8:left+7,mid,aim.angle(),color);
            if(!label.isEmpty())c.drawTextWithShadow(font,label,icon+10,top+4,color);
            int life=Math.round((right-left)*MathHelper.clamp((p.expires()-now)/(float)p.lifetime(),0,1));
            c.fill(left,top+17,left+life,top+18,color);
        }
    }
}
