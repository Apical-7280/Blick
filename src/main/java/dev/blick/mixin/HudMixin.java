package dev.blick.mixin;

import dev.blick.LiveView;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
abstract class HudMixin {
    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void blick$bodyAim(DrawContext ctx, CallbackInfo ci) {
        if (LiveView.insetActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void blick$remote(DrawContext ctx, float delta, CallbackInfo ci) {
        LiveView.background(ctx);
    }
}
