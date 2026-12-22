package dev.blick.mixin;

import dev.blick.LiveView;
import dev.blick.OrbitPass;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftClient.class)
abstract class FramebufferMixin {
    // Full-screen maps can suppress renderWorld and the vanilla HUD together.
    @Inject(method="render",at=@At(value="INVOKE",target="Lnet/minecraft/client/render/GameRenderer;render(FJZ)V"))
    private void blick$video(boolean tick,CallbackInfo ci){LiveView.beginRender();}

    @Inject(method="render",at=@At(value="INVOKE",target="Lnet/minecraft/client/util/Window;swapBuffers()V",shift=At.Shift.AFTER))
    private void blick$readback(boolean tick,CallbackInfo ci){LiveView.finishReadback();}

    // Vanilla world layers can rebind the main draw target during a pass.
    @Inject(method="getFramebuffer",at=@At("HEAD"),cancellable=true)
    private void blick$target(CallbackInfoReturnable<Framebuffer> cir){
        var target=OrbitPass.target();
        if(target!=null)cir.setReturnValue(target);
    }
}
