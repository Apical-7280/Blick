package dev.blick.mixin;

import dev.blick.LiveView;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.*;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class CameraMixin {
    @Shadow private boolean thirdPerson;
    @Shadow protected abstract void setPos(Vec3d pos);
    @Shadow protected abstract void setRotation(float yaw, float pitch);
    @Unique private Vec3d blick$previous;
    @Unique private float blick$yaw, blick$pitch;
    @Unique private long blick$last;
    @Unique private BlockView blick$world;
    @Inject(method="update", at=@At("TAIL"))
    private void blick$follow(BlockView world, Entity body, boolean third, boolean reverse, float delta, CallbackInfo ci) {
        var mc = MinecraftClient.getInstance();
        if ((Object)this!=mc.gameRenderer.getCamera())return;
        LiveView.cameraFrame();
        if (LiveView.remote(mc)) { blick$previous=null; return; }
        Camera camera = (Camera)(Object)this;
        Vec3d destination = LiveView.cameraDestination(mc, delta);
        var target = LiveView.near(mc);
        long now = System.nanoTime();
        if (world != blick$world || now-blick$last > 1_000_000_000L) blick$previous = null;
        blick$world = world;
        double smoothing = LiveView.reducedMotion()?1:1 - Math.exp(-12 * LiveView.motionRate() * Math.min(.2, Math.max(.001,(now-blick$last)/1e9)));
        blick$last = now;
        if (destination == null && blick$previous == null) return;
        if (blick$previous == null) {
            blick$previous = camera.getPos(); blick$yaw = camera.getYaw(); blick$pitch = camera.getPitch();
        }
        Vec3d end = destination == null ? camera.getPos() : destination;
        float yaw = target == null ? camera.getYaw() : LiveView.viewYaw(target,delta);
        float pitch = target == null ? camera.getPitch() : LiveView.viewPitch(target,delta);
        blick$previous = LiveView.clipOrbit(mc,target,blick$previous.lerp(end, smoothing),delta);
        blick$yaw += MathHelper.wrapDegrees(yaw - blick$yaw) * (float)smoothing;
        blick$pitch = MathHelper.lerp((float)smoothing, blick$pitch, pitch);
        if (destination == null && (LiveView.isBroadcasting() || (blick$previous.squaredDistanceTo(end) < .01
                && Math.abs(MathHelper.wrapDegrees(yaw-blick$yaw)) < 1 && Math.abs(pitch-blick$pitch)<1))) {
            blick$previous = null;
            return;
        }
        thirdPerson = true;
        setPos(blick$previous); setRotation(blick$yaw,blick$pitch);
    }
}
