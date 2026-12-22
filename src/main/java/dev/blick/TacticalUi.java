package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.UUID;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.render.VertexFormat.DrawMode;
import net.minecraft.util.Util;
import org.joml.Matrix4f;

final class TacticalUi {
    static final int PANEL = -15721434;
    static final int SURFACE = -15127754;
    static final int LINE = -13613742;
    static final int MINT = -8853054;
    static final int GOLD = -12430;
    static final int WHITE = -1050369;
    static final int MUTED = -6178618;
    private static final int[][] GLYPHS = new int[][]{
        {16, 56, 124, 238, 455, 56, 124, 238, 455},
        {16, 24, 28, 510, 511, 510, 28, 24, 16},
        {1, 7, 31, 126, 510, 60, 60, 24, 16},
        {257, 387, 198, 108, 56, 108, 455, 130, 257},
        {56, 56, 56, 511, 511, 511, 56, 56, 56},
        {16, 146, 68, 56, 341, 56, 68, 146, 16},
        {124, 254, 198, 14, 28, 56, 0, 48, 48},
        {0, 56, 198, 146, 313, 146, 198, 56, 0},
        {56, 124, 198, 198, 238, 124, 56, 16, 16},
        {16, 56, 108, 108, 214, 214, 387, 273, 511},
        {0, 198, 198, 198, 198, 198, 198, 198, 0},
        {24, 36, 24, 16, 16, 272, 144, 144, 96},
        {0, 1, 3, 6, 268, 408, 240, 96, 0}
    };

    private TacticalUi() {
    }

    static void face(DrawContext ctx, UUID id, int x, int y, int size) {
        ClientPlayNetworkHandler handler = MinecraftClient.getInstance().getNetworkHandler();
        if (handler != null) {
            PlayerListEntry entry = handler.getPlayerListEntry(id);
            if (entry != null) {
                PlayerSkinDrawer.draw(ctx, entry.getSkinTexture(), x, y, size);
            }
        }
    }

    static void corners(DrawContext ctx, int x, int y, int w, int h, int length, int color) {
        for (int side : new int[]{0, 1}) {
            int atX = x + side * (w - 1);
            int fromX = x + side * (w - length);
            ctx.fill(atX, y, atX + 1, y + length, color);
            ctx.fill(atX, y + h - length, atX + 1, y + h, color);
            ctx.fill(fromX, y, fromX + length, y + 1, color);
            ctx.fill(fromX, y + h - 1, fromX + length, y + h, color);
        }
    }

    static int key(DrawContext ctx, String key, int x, int y) {
        TextRenderer font = MinecraftClient.getInstance().textRenderer;
        int width = Math.max(13, font.getWidth(key) + 8);
        ctx.fill(x, y, x + width, y + 13, -13350571);
        ctx.fill(x, y + 12, x + width, y + 13, -11310217);
        ctx.drawCenteredTextWithShadow(font, key, x + width / 2, y + 2, -1050369);
        return x + width + 4;
    }

    static void arc(DrawContext ctx, int x, int y, double inner, double outer, double start, double end, int color) {
        Matrix4f mat = ctx.getMatrices().peek().getPositionMatrix();
        int steps = Math.max(3, (int)Math.ceil((end - start) * outer / 3.0));
        BufferBuilder buffer = Tessellator.getInstance().getBuffer();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        buffer.begin(DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);

        for (int i = 0; i <= steps; i++) {
            double angle = start + (end - start) * i / steps;
            double dx = Math.cos(angle);
            double dy = Math.sin(angle);
            buffer.vertex(mat, (float)(x + outer * dx), (float)(y + outer * dy), 0.0F).color(color).next();
            buffer.vertex(mat, (float)(x + inner * dx), (float)(y + inner * dy), 0.0F).color(color).next();
        }

        BufferRenderer.drawWithGlobalProgram(buffer.end());
        RenderSystem.disableBlend();
    }

    static void pulse(DrawContext ctx, BlickClient.Ping ping, int x, int y, int max) {
        if (!Feedback.reducedMotion) {
            long elapsed = ping.lifetime() - (ping.expires() - Util.getMeasuringTimeMs());
            if (elapsed >= 0L && elapsed < 1400L) {
                ctx.draw();

                for (int i = 0; i < 2; i++) {
                    double t = (elapsed - i * 320) / 1080.0;
                    if (!(t < 0.0) && !(t >= 1.0)) {
                        double radius = 5.0 + (max - 5) * (1.0 - (1.0 - t) * (1.0 - t));
                        int color = (int)(212.0 * (1.0 - t)) << 24 | Wire.COLORS[ping.type()];
                        arc(ctx, x, y, radius - (2.0 - t), radius, 0.0, Math.PI * 2, color);
                    }
                }
            }
        }
    }

    static void glyph(DrawContext ctx, int id, int cx, int cy, int size, int color) {
        int[] pixels = GLYPHS[id];
        int left = cx - 9 * size / 2;

        for (int row = 0; row < pixels.length; row++) {
            int y = cy - 9 * size / 2 + row * size;
            int start = -1;

            for (int col = 0; col <= 9; col++) {
                boolean filled = col < 9 && (pixels[row] & 256 >> col) != 0;
                if (filled && start < 0) {
                    start = col;
                }

                if (!filled && start >= 0) {
                    ctx.fill(left + start * size, y, left + col * size, y + size, color);
                    start = -1;
                }
            }
        }
    }
}
