package dev.blick;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

/** Local viewing controls only. Never update the body rotation or the player's FOV option. */
final class Lens {
    static boolean swapped, orbit;
    static float yaw,pitch;
    private static float near=1,far=1,goalNear=1,goalFar=1;
    private static long last,showUntil;
    static void reset(){
        RemoteOrbit.reset();
        swapped=false;orbit=false;
        near=far=goalNear=goalFar=1;
        last=showUntil=0;
    }
    static void update(){
        long now=Util.getMeasuringTimeMs();
        float t=Feedback.reducedMotion?1:(float)(1-Math.exp(-Math.min(100,now-last)*Feedback.motionRate()/98.0));
        last=now;
        near=MathHelper.lerp(t,near,goalNear);
        far=MathHelper.lerp(t,far,goalFar);
        RemoteOrbit.update(t);
    }
    static float zoom(boolean remote){return remote?(RemoteOrbit.active()?1:far):near;}
    static String value(boolean remote){return remote && RemoteOrbit.active()?RemoteOrbit.distance():Math.round(100*zoom(remote))+"%";}
    static boolean visible(){return Util.getMeasuringTimeMs()<showUntil;}
    static void adjust(boolean remote,double steps){
        float factor=(float)Math.pow(1.13,steps);
        if(remote && RemoteOrbit.active())RemoteOrbit.dolly(steps);
        else if(remote)goalFar=MathHelper.clamp(goalFar*factor,1,2.5f);
        else goalNear=MathHelper.clamp(goalNear*factor,.5f,2.5f);
        showUntil=Util.getMeasuringTimeMs()+1050;
    }
    static float nearGoal(){return goalNear;}
    static void restoreNear(float goal){goalNear=goal;}
    static void restore(){
        goalNear=goalFar=1;orbit=false;
        LiveView.panX=LiveView.panZ=0;
        showUntil=Util.getMeasuringTimeMs()+1050;
    }
    static void rotate(MinecraftClient mc,double dx,double dy){
        var target=LiveView.near(mc);
        if(target==null)return;
        if(!orbit){
            yaw=target.getYaw();pitch=26.565f;
            LiveView.panX=LiveView.panZ=0;
            orbit=true;
        }
        yaw=MathHelper.wrapDegrees(yaw+(float)dx*.85f);
        pitch=MathHelper.clamp(pitch+(float)dy*.6f,-45,78);
    }
    static void swap(MinecraftClient mc){
        if(LiveView.watching==null || mc.player==null || LiveView.watching.equals(mc.player.getUuid()))return;
        swapped=!swapped;
        LiveView.syncSubscription(mc);
        if(mc.currentScreen==null)BlickClient.hint(mc,swapped?"本体主画面   ·   队友实况已移至小窗":"队友主画面");
    }
}
