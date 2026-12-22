package dev.blick;

import java.util.*;
import dev.blick.BlickClient.HudBox;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;
import net.minecraft.util.math.*;

/** Local diagnostic indicators only. No artificial coordinates go to the server. */
final class HudChecks {
    private static Vec3d direction(FrameAxes axes,int i){
        double a=i*Math.PI/4;
        if(i==2)return axes.center().multiply(-80);
        return axes.right().normalize().multiply(Math.cos(a)*80)
                .subtract(axes.up().normalize().multiply(Math.sin(a)*80));
    }
    static void check(){
        for(int w:new int[]{320,427,480,640,854,960}){
            int h=Math.max(240,w*9/16);
            FrameAxes axes=FrameAxes.perspective(17,-18,76,(float)w/h);
            var boxes=new ArrayList<>(List.of(new HudBox(2,2,83,94),
                    new HudBox(w*65/100,4,w-5,h/3+22),
                    new HudBox(w/2-100,h-73,w/2+100,h),new HudBox(7,99,114,148),
                    new HudBox(w/2-10,h/2-10,w/2+10,h/2+10)));
            var layout=new SignalLayout(w,h,axes,null,boxes);
            var axis=layout.project(axes.center());
            if(axis.edge() || Math.abs(axis.x()-w*.5)>.51 || Math.abs(axis.y()-h*.5)>.51)throw new AssertionError("center "+axis);
            for(int i=0;i<8;i++){
                var a=layout.project(direction(axes,i));
                if(!a.edge() || Math.cos(a.angle()-i*Math.PI/4)<.999)throw new AssertionError("bearing "+a+" / "+i);
                HudBox b=layout.nearest(a,63);
                if(b==null)b=layout.nearest(a,32);
                if(b==null || b.left()<0 || b.right()>w || b.top()<0 || b.bottom()>h)throw new AssertionError("no room "+w+" "+i);
                for(var o:boxes)if(b.overlaps(o.left(),o.top(),o.right(),o.bottom()))throw new AssertionError("overlap "+b+" "+o);
                layout.reserve(b);boxes.add(b);
            }
            PicturePointer video=PicturePointer.fit(0,0,w,h,16f/9,1.53f);
            var replay=new SignalLayout(w,h,axes,video,List.of());
            for(float x:new float[]{-.65f,0,.48f})for(float y:new float[]{-.62f,0,.38f}){
                int u=(int)Math.round(w*.5+video.w()*x*.5),v=(int)Math.round(h*.5-video.h()*y*.5);
                var a=replay.project(axes.ray(video.nx(u),video.ny(v)).multiply(7));
                if(a.edge() || Math.abs(a.x()-u)>1 || Math.abs(a.y()-v)>1)throw new AssertionError("zoom projection "+a);
            }
        }
    }

    static void compass(MinecraftClient mc){
        check();
        if(LiveView.remoteAxes==null)throw new AssertionError("remote projection missing");
        var cam=mc.gameRenderer.getCamera();
        var axes=FrameAxes.perspective(cam.getYaw(),cam.getPitch(),70,16f/9);
        BlickClient.pings.clear();
        long now=Util.getMeasuringTimeMs();
        for(int i=0;i<8;i++){
            var p=BlockPos.ofFloored(cam.getPos().add(direction(axes,i)));
            BlickClient.pings.add(new BlickClient.Ping(-100-i,mc.player.getUuid(),i,p,"test",now+5500,new LinkedHashMap<>(),null));
        }
    }
}
