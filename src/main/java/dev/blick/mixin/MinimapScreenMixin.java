package dev.blick.mixin;

import dev.blick.MiniProjection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets="xaero.hud.minimap.module.MinimapSession",remap=false)
abstract class MinimapScreenMixin {
    // A transparent pointer layer over the HUD should keep the map it controls visible.
    @Inject(method="getHideMinimapUnderScreen()Z",at=@At("HEAD"),cancellable=true,require=0,remap=false)
    private void blick$keepHud(CallbackInfoReturnable<Boolean> cir) {
        if(MiniProjection.interacting())cir.setReturnValue(false);
    }
}
