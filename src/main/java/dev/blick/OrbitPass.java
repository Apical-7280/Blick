package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Util;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.RotationAxis;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.slf4j.LoggerFactory;

/** A small, separate world pass, immediately before the player's own world pass.
 * No change to the camera entity, perspective, crosshair, inventory or input. */
public final class OrbitPass {
    private static final float FOV=66;
    private static final class LensCamera extends Camera {
        void aim(MinecraftClient mc,Vec3d position,OrbitPose pose,float delta){
            super.update(mc.world,mc.player,true,false,delta);
            setRotation(pose.yaw(),pose.pitch());
            setPos(position);
        }
    }
    private static final LensCamera camera=new LensCamera();
    private static final class OrbitSurface extends SimpleFramebuffer {
        OrbitSurface(){super(Wire.WIDTH,Wire.HEIGHT,true,MinecraftClient.IS_SYSTEM_MAC);}
        // The vanilla outlines pass clears a full-window buffer then rebinds
        // the main target with beginWrite(false). Our target is smaller.
        @Override public void beginWrite(boolean resetViewport){super.beginWrite(true);}
    }
    private static SimpleFramebuffer surface;
    private static boolean active,failed;
    private static long lastCapture;
    private static UUID observer;
    private static int announced=-1;

    public static Framebuffer target(){
        return active && RenderSystem.isOnRenderThread()?surface:null;
    }
    static UUID currentViewer(){
        return LiveView.casting && Util.getMeasuringTimeMs()-lastCapture<900?observer:null;
    }

    static void offer(){
        int rate=failed?0:Feedback.orbitRate;
        boolean fast=ClientPlayNetworking.canSend(Wire.RATES);
        int stream=StreamBudget.configured(Feedback.streamRate,Feedback.bandwidth);
        int limits=fast?(stream<<8)|rate:Math.min(rate,20);
        if(announced==limits || !fast && !ClientPlayNetworking.canSend(Wire.ORBIT_OFFER))return;
        var out=PacketByteBufs.create();
        if(fast)out.writeShort(limits);else out.writeByte(limits);
        ClientPlayNetworking.send(fast?Wire.RATES:Wire.ORBIT_OFFER,out);
        announced=limits;
    }
    static void reset(){
        if(surface!=null)surface.delete();
        surface=null;announced=-1;active=failed=false;observer=null;lastCapture=0;
        camera.reset();
    }
    private static void decline(long seq,int reason){
        if(!ClientPlayNetworking.canSend(Wire.ORBIT_DECLINE))return;
        var out=PacketByteBufs.create();out.writeLong(seq);out.writeByte(reason);
        ClientPlayNetworking.send(Wire.ORBIT_DECLINE,out);
    }

    // Start each ray at the player. Check a small volume around the lens as well as its center.
    static Vec3d position(MinecraftClient mc,OrbitPose pose,float delta){
        if(!pose.valid())return null;
        Vec3d eye=mc.player.getCameraPosVec(delta);
        double radius=pose.radius();
        Vec3d aim=eye.add(0,-Math.min(.44,mc.player.getStandingEyeHeight()*.28),0);
        Vec3d desired=aim.subtract(Vec3d.fromPolar(pose.pitch(),pose.yaw()).multiply(radius))
                .add(Vec3d.fromPolar(0,pose.yaw()+90).multiply(radius*.22*pose.shoulder()));
        double distance=eye.distanceTo(desired),allowed=distance;
        for(int i=0;i<9;i++){
            Vec3d pad=i==8?Vec3d.ZERO:new Vec3d((i&1)==0?-.13:.13,(i&2)==0?-.13:.13,(i&4)==0?-.13:.13);
            Vec3d start=eye.add(pad);
            var wall=mc.world.raycast(new RaycastContext(start,desired.add(pad),RaycastContext.ShapeType.VISUAL,
                    RaycastContext.FluidHandling.NONE,mc.player));
            if(wall.getType()!=HitResult.Type.MISS)allowed=Math.min(allowed,wall.getPos().distanceTo(start)-.13);
        }
        if(allowed<1)return null;
        Vec3d point=eye.lerp(desired,Math.min(6,allowed)/distance);
        return mc.world.isChunkLoaded(net.minecraft.util.math.BlockPos.ofFloored(point))?point:null;
    }

    static void render(MinecraftClient mc,long seq,UUID viewer,OrbitPose pose,float delta,long limit){
        if(Feedback.orbitRate==0 || Feedback.sharing==Wire.PRIVATE || !Party.allowed(mc,viewer)){
            decline(seq,Wire.ORBIT_DISABLED);return;
        }
        if(failed || MinecraftClient.isFabulousGraphicsOrBetter() || mc.getCameraEntity()!=mc.player){
            decline(seq,Wire.ORBIT_UNSUPPORTED);return;
        }
        long now=Util.getMeasuringTimeMs();
        Vec3d pos=position(mc,pose,delta);
        if(pos==null){decline(seq,Wire.ORBIT_BLOCKED);return;}
        var original=mc.getFramebuffer();
        var profiler=mc.getProfiler();
        var renderer=mc.gameRenderer;
        var previousRotation=new Matrix3f(RenderSystem.getInverseViewRotationMatrix());
        RenderSystem.backupProjectionMatrix();
        profiler.push("blick_orbit");
        try{
            if(surface==null)surface=new OrbitSurface();
            active=true;
            camera.aim(mc,pos,pose,delta);
            surface.clear(MinecraftClient.IS_SYSTEM_MAC);
            surface.beginWrite(true);
            var projection=new Matrix4f().setPerspective((float)Math.toRadians(FOV),(float)Wire.WIDTH/Wire.HEIGHT,
                    .05f,mc.options.getClampedViewDistance()*64f);
            renderer.loadProjectionMatrix(projection);
            var matrices=new MatrixStack();
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(pose.pitch()));
            matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(pose.yaw()+180));
            RenderSystem.setInverseViewRotationMatrix(new Matrix3f(matrices.peek().getNormalMatrix()).invert());
            mc.worldRenderer.setupFrustum(matrices,pos,projection);
            mc.worldRenderer.render(matrices,delta,limit,false,camera,renderer,renderer.getLightmapTextureManager(),projection);
            LiveView.encode(mc,seq,surface,camera,FOV,FrameAxes.perspective(pose.yaw(),pose.pitch(),FOV,(float)Wire.WIDTH/Wire.HEIGHT));
            lastCapture=now;observer=viewer;
        }catch(RuntimeException error){
            failed=true;
            LoggerFactory.getLogger("Blick").warn("Orbit render unavailable, returning to normal capture",error);
            decline(seq,Wire.ORBIT_UNSUPPORTED);
        }finally{
            active=false;
            original.beginWrite(true);
            RenderSystem.restoreProjectionMatrix();
            RenderSystem.setInverseViewRotationMatrix(previousRotation);
            profiler.pop();
        }
    }
}
