package dev.blick.mixin;

import dev.blick.OrbitPass;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MinecraftClient.class)
abstract class FramebufferMixin {
    // Vanilla world layers can rebind the main draw target during a pass.
    @Inject(method="getFramebuffer",at=@At("HEAD"),cancellable=true)
    private void blick$target(CallbackInfoReturnable<Framebuffer> cir){
        var target=OrbitPass.target();
        if(target!=null)cir.setReturnValue(target);
    }
}
