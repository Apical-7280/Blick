package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.Perspective;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult.Type;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

final class LocalView {
    private static SimpleFramebuffer local;
    private static Perspective previous;
    private static float progress;
    private static long lastRender;

    static void perspective(MinecraftClient mc, boolean remote) {
        if (remote) {
            if (previous == null) {
                previous = mc.options.getPerspective();
            }

            if (!mc.options.getPerspective().isFirstPerson()) {
                mc.options.setPerspective(Perspective.FIRST_PERSON);
            }
        } else if (previous != null) {
            mc.options.setPerspective(previous);
            previous = null;
        }
    }

    static boolean active() {
        return progress > 0.0F;
    }

    static void compose(DrawContext ctx, MinecraftClient mc, boolean remote) {
        long now = Util.getMeasuringTimeMs();
        float dt = lastRender == 0L ? 0.05F : Math.min(0.5F, (float)(now - lastRender) / 190.0F);
        lastRender = now;
        if (!remote || progress != 0.0F || LiveView.fresh()) {
            progress = Feedback.reducedMotion ? (remote ? 1 : 0) : MathHelper.clamp(progress + (remote ? dt : -dt), 0.0F, 1.0F);
            if (progress == 0.0F) {
                if (local != null) {
                    local.delete();
                    local = null;
                    LiveView.clearFrame();
                }
            } else {
                Framebuffer main = mc.getFramebuffer();
                int width = main.viewportWidth;
                int height = main.viewportHeight;
                int read = GL11.glGetInteger(36010);
                int draw = GL11.glGetInteger(36006);
                float t = progress * progress * (3.0F - 2.0F * progress);
                int w = mc.getWindow().getScaledWidth();
                int h = mc.getWindow().getScaledHeight();
                InsetEditor.Box box = InsetEditor.bounds(w, h);
                int pw = Math.round(w + (box.w() - w) * t);
                int ph = Math.round(h + (box.h() - h) * t);
                int x = Math.round(box.x() * t);
                int y = Math.round(box.y() * t);

                try {
                    if (local == null || local.viewportWidth != width || local.viewportHeight != height) {
                        if (local != null) {
                            local.delete();
                        }

                        local = new SimpleFramebuffer(width, height, false, MinecraftClient.IS_SYSTEM_MAC);
                        RenderSystem.viewport(0, 0, width, height);
                    }

                    GL30.glBindFramebuffer(36008, main.fbo);
                    GL30.glBindFramebuffer(36009, local.fbo);
                    GL30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, 16384, 9728);
                    GL30.glBindFramebuffer(36009, main.fbo);
                    boolean writes = GL11.glGetBoolean(2930);
                    ctx.getMatrices().push();
                    ctx.getMatrices().translate(0.0F, 0.0F, -600.0F);
                    RenderSystem.depthMask(false);

                    try {
                        LiveView.drawFeed(ctx, mc, w, h);
                        ctx.draw();
                    } finally {
                        RenderSystem.depthMask(writes);
                        ctx.getMatrices().pop();
                    }

                    ctx.fill(x - 2, y - 2, x + pw + 2, y + ph + 2, TacticalUi.PANEL);
                    ctx.fill(x - 1, y - 1, x + pw + 1, y + ph + 1, TacticalUi.ACCENT);
                    ctx.draw();
                    GL30.glBindFramebuffer(36008, local.fbo);
                    GL30.glBlitFramebuffer(
                        0, 0, width, height, x * width / w, (h - y - ph) * height / h, (x + pw) * width / w, (h - y) * height / h, 16384, 9729
                    );
                } finally {
                    GL30.glBindFramebuffer(36008, read);
                    GL30.glBindFramebuffer(36009, draw);
                }

                int var31 = x + pw / 2;
                int cy = y + ph / 2;
                ctx.fill(var31 - 5, cy - 1, var31 + 6, cy + 2, -1879048192);
                ctx.fill(var31 - 1, cy - 5, var31 + 2, cy + 6, -1879048192);
                ctx.fill(var31 - 4, cy, var31 + 5, cy + 1, -1);
                ctx.fill(var31, cy - 4, var31 + 1, cy + 5, -1);
                if (progress >= 0.99F) {
                    int top = y + ph + 1;
                    ctx.fill(x - 2, top, x + pw + 2, top + 16, TacticalUi.PANEL);
                    TacticalUi.corners(ctx, x - 2, y - 2, pw + 4, ph + 4, 8, TacticalUi.ACCENT);
                    ctx.drawTextWithShadow(mc.textRenderer, "本体", x + 4, top + 4, TacticalUi.ACCENT);
                    String target = "未瞄准方块";
                    if (mc.crosshairTarget instanceof BlockHitResult hit && hit.getType() == Type.BLOCK) {
                        target = mc.world.getBlockState(hit.getBlockPos()).getBlock().getName().getString();
                        if (mc.interactionManager.isBreakingBlock()) {
                            target = "挖掘 · " + target;
                        }
                    }

                    target = mc.textRenderer.trimToWidth(target, pw - 34);
                    ctx.drawTextWithShadow(mc.textRenderer, target, x + pw - 4 - mc.textRenderer.getWidth(target), top + 4, -787713);
                }
            }
        }
    }

    static void reset() {
        perspective(MinecraftClient.getInstance(), false);
        if (local != null) {
            local.delete();
        }

        local = null;
        progress = 0.0F;
        lastRender = 0L;
    }
}
