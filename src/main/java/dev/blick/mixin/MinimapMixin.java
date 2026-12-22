package dev.blick.mixin;

import dev.blick.MiniProjection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets="xaero.hud.minimap.element.render.over.MinimapElementOverMapRendererHandler",remap=false)
abstract class MinimapMixin {
    @Inject(method="prepareRender(DDDIIIIZF)V",at=@At("HEAD"),require=0,remap=false)
    private void blick$capture(double sin,double cos,double zoom,int w,int h,int halfW,int halfH,
                               boolean round,float scale,CallbackInfo ci) {
        MiniProjection.capture(sin,cos,zoom,halfW,round);
    }
}
