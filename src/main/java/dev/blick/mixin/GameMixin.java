package dev.blick.mixin;
import dev.blick.LiveView;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameMixin {
    @Inject(method="renderWorld", at=@At("HEAD"))
    private void blick$orbit(float delta,long time,MatrixStack matrices,CallbackInfo ci){
        LiveView.captureOrbit(delta,time);
    }
    @Inject(method="renderHand", at=@At("HEAD"), cancellable=true)
    private void blick$hideDetachedHand(CallbackInfo ci) {
        if(LiveView.near(net.minecraft.client.MinecraftClient.getInstance())!=null)ci.cancel();
    }
    @Inject(method="renderWorld", at=@At("TAIL"))
    private void blick$capture(float delta, long time, MatrixStack matrices, CallbackInfo ci) { LiveView.capture(); }
}
