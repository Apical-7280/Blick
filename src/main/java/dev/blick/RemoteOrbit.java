package dev.blick;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

/** Viewer-owned goals. Only the camera pose actually received with a frame is used for aiming. */
final class RemoteOrbit {
    private static OrbitPose goal,current;
    private static long noticeUntil;
    private static String notice="";
    static boolean active(){return goal!=null;}
    static OrbitPose goal(){return goal;}
    static OrbitPose pose(){return current;}
    static String notice(){return Util.getMeasuringTimeMs()<noticeUntil?notice:"";}
    static String distance(){return Math.round(goal.radius()*10)/10f+"m";}
    static void reset(){goal=current=null;noticeUntil=0;}
    static void set(MinecraftClient mc,OrbitPose pose){
        reset();
        if(pose!=null && LiveView.remote(mc))goal=current=pose.onSide(shoulder());
        LiveView.syncSubscription(mc);
    }
    static boolean begin(MinecraftClient mc){
        if(active())return true;
        if(!LiveView.remote(mc) || !LiveView.fresh() || LiveView.transitioning()){
            notify(mc,"正在接收画面，稍后再试");return false;
        }
        if(!ClientPlayNetworking.canSend(Wire.ORBIT_DEMAND)){
            notify(mc,"服务器未启用远程环绕");return false;
        }
        set(mc,new OrbitPose(MathHelper.wrapDegrees(LiveView.remoteYaw),21,4.4f));
        return true;
    }
    static void turn(double dx,double dy){
        if(goal==null)return;
        goal=new OrbitPose(MathHelper.wrapDegrees(goal.yaw()+(float)dx*.8f),
                MathHelper.clamp(goal.pitch()+(float)dy*.55f,OrbitPose.MIN_PITCH,OrbitPose.MAX_PITCH),goal.radius());
    }
    static void dolly(double steps){
        if(goal==null)return;
        goal=new OrbitPose(goal.yaw(),goal.pitch(),
                MathHelper.clamp(goal.radius()*(float)Math.pow(1.13,-steps),OrbitPose.MIN_RADIUS,OrbitPose.MAX_RADIUS));
    }
    // Keep the subject opposite the inset. Ease across the center during a drag.
    private static float shoulder(){
        var window=MinecraftClient.getInstance().getWindow();
        int w=window.getScaledWidth();
        var box=InsetEditor.bounds(w,window.getScaledHeight());
        return MathHelper.clamp((2*box.x()+box.w()-w)/(float)Math.max(1,w/3),-1,1);
    }
    static void update(float t){
        if(goal==null)return;
        current=new OrbitPose(MathHelper.wrapDegrees(MathHelper.lerpAngleDegrees(t,current.yaw(),goal.yaw())),
                MathHelper.lerp(t,current.pitch(),goal.pitch()),MathHelper.lerp(t,current.radius(),goal.radius()),
                MathHelper.lerp(t,current.shoulder(),shoulder()));
    }
    private static void notify(MinecraftClient mc,String reason){
        notice=reason;noticeUntil=Util.getMeasuringTimeMs()+2600;
        if(mc.currentScreen==null)BlickClient.hint(mc,notice);
    }
    static void decline(MinecraftClient mc,int reason){
        set(mc,null);
        notify(mc,switch(reason){
            case Wire.ORBIT_DISABLED -> "对方已关闭环绕共享";
            case Wire.ORBIT_BLOCKED -> "镜头受阻，已返回实况";
            case Wire.ORBIT_BUSY -> "环绕名额已满，已返回实况";
            default -> "对方暂不支持环绕，已返回实况";
        });
    }
}
