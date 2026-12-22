package dev.blick.mixin;

import dev.blick.LiveView;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.toast.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ToastManager.class)
abstract class ToastMixin {
    @Inject(method = "draw", at = @At("HEAD"))
    private void blick$belowInset(DrawContext ctx, CallbackInfo ci) {
        if (LiveView.insetActive()) {
            ctx.getMatrices().push();
            int height = MinecraftClient.getInstance().getWindow().getScaledHeight();
            ctx.getMatrices().translate(0.0F, Math.round(height * 0.34F) + 31, 0.0F);
        }
    }

    @Inject(method = "draw", at = @At("RETURN"))
    private void blick$restore(DrawContext ctx, CallbackInfo ci) {
        if (LiveView.insetActive()) {
            ctx.getMatrices().pop();
        }
    }
}
