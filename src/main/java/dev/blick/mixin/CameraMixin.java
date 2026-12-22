package dev.blick.mixin;

import dev.blick.LiveView;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class CameraMixin {
    @Shadow
    private boolean thirdPerson;
    @Unique
    private Vec3d blick$previous;
    @Unique
    private float blick$yaw;
    @Unique
    private float blick$pitch;
    @Unique
    private long blick$last;
    @Unique
    private BlockView blick$world;

    @Shadow
    protected abstract void setPos(Vec3d pos);

    @Shadow
    protected abstract void setRotation(float yaw, float pitch);

    @Inject(method = "update", at = @At("TAIL"))
    private void blick$follow(BlockView world, Entity body, boolean third, boolean reverse, float delta, CallbackInfo ci) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (LiveView.remote(mc)) {
            this.blick$previous = null;
        } else {
            Camera camera = (Camera) (Object) this;
            Vec3d destination = LiveView.cameraDestination(mc, delta);
            PlayerEntity target = LiveView.near(mc);
            long now = System.nanoTime();
            if (world != this.blick$world || now - this.blick$last > 1000000000L) {
                this.blick$previous = null;
            }

            this.blick$world = world;
            double smoothing = LiveView.reducedMotion() ? 1.0 : 1.0 - Math.exp(-12.0 * Math.min(0.2, Math.max(0.001, (now - this.blick$last) / 1.0E9)));
            this.blick$last = now;
            if (destination != null || this.blick$previous != null) {
                if (this.blick$previous == null) {
                    this.blick$previous = camera.getPos();
                    this.blick$yaw = camera.getYaw();
                    this.blick$pitch = camera.getPitch();
                }

                Vec3d end = destination == null ? camera.getPos() : destination;
                float yaw = target == null ? camera.getYaw() : target.getYaw(delta);
                float pitch = target == null ? camera.getPitch() : MathHelper.clamp(target.getPitch(delta) + 12.0F, -89.0F, 89.0F);
                this.blick$previous = this.blick$previous.lerp(end, smoothing);
                this.blick$yaw += MathHelper.wrapDegrees(yaw - this.blick$yaw) * (float)smoothing;
                this.blick$pitch = MathHelper.lerp((float)smoothing, this.blick$pitch, pitch);
                if (destination != null
                    || !LiveView.isBroadcasting()
                        && (
                            !(this.blick$previous.squaredDistanceTo(end) < 0.01)
                                || !(Math.abs(MathHelper.wrapDegrees(yaw - this.blick$yaw)) < 1.0F)
                                || !(Math.abs(pitch - this.blick$pitch) < 1.0F)
                        )) {
                    this.thirdPerson = true;
                    this.setPos(this.blick$previous);
                    this.setRotation(this.blick$yaw, this.blick$pitch);
                } else {
                    this.blick$previous = null;
                }
            }
        }
    }
}
