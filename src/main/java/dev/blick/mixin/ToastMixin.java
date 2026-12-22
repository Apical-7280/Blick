package dev.blick.mixin;

import dev.blick.LiveView;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.toast.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ToastManager.class)
abstract class ToastMixin {
    @Inject(method="draw", at=@At("HEAD"))
    private void blick$belowInset(DrawContext ctx, CallbackInfo ci) {
        if (!LiveView.insetActive()) return;
        ctx.getMatrices().push();
        var window=MinecraftClient.getInstance().getWindow();
        ctx.getMatrices().translate(0,LiveView.toastOffset(window.getScaledWidth(),window.getScaledHeight()),0);
    }
    @Inject(method="draw", at=@At("RETURN"))
    private void blick$restore(DrawContext ctx, CallbackInfo ci) {
        if (LiveView.insetActive()) ctx.getMatrices().pop();
    }
}
