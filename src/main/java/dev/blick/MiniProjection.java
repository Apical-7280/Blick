package dev.blick;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

public record MiniProjection(int x, int y, int radius, double zoom, double sin, double cos, boolean round, Vec3d origin) {
    private static MiniProjection last;
    private static long time;
    private static Object module;
    private static boolean unavailable;

    public static void capture(double sin, double cos, double zoom, int halfW, boolean round) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!unavailable && mc.world != null && !(zoom <= 0.0)) {
            try {
                if (module == null) {
                    module = Class.forName("xaero.hud.minimap.BuiltInHudModules").getField("MINIMAP").get(null);
                }

                Object state = module.getClass().getMethod("getPushState").invoke(module);
                Class<?> type = state.getClass();
                int size = type.getField("w").getInt(state);
                int cx = type.getField("x").getInt(state) + size / 2;
                int cy = type.getField("y").getInt(state) + size / 2;
                double gui = mc.getWindow().getScaleFactor();
                if (size <= 0 || !Double.isFinite(zoom)) {
                    return;
                }

                last = new MiniProjection(cx, cy, (int)(halfW / gui), zoom / gui, sin, cos, round, mc.gameRenderer.getCamera().getPos());
                time = Util.getMeasuringTimeMs();
            } catch (ReflectiveOperationException | LinkageError | SecurityException ex) {
                unavailable = true;
            }
        }
    }

    public static boolean interacting() {
        return MinecraftClient.getInstance().currentScreen instanceof CornerMap;
    }

    static MiniProjection current() {
        return Util.getMeasuringTimeMs() - time < 160L ? last : null;
    }

    boolean inside(double mx, double my) {
        double dx = Math.abs(mx - this.x);
        double dy = Math.abs(my - this.y);
        return this.round ? dx * dx + dy * dy < this.radius * this.radius : Math.max(dx, dy) < this.radius;
    }

    int bx(double mx, double my) {
        return (int)Math.floor(this.origin.x + ((mx - this.x) * this.sin + (my - this.y) * this.cos) / this.zoom);
    }

    int bz(double mx, double my) {
        return (int)Math.floor(this.origin.z + ((my - this.y) * this.sin - (mx - this.x) * this.cos) / this.zoom);
    }

    int sx(BlockPos p) {
        return this.x + (int)Math.round(((p.getX() + 0.5 - this.origin.x) * this.sin - (p.getZ() + 0.5 - this.origin.z) * this.cos) * this.zoom);
    }

    int sy(BlockPos p) {
        return this.y + (int)Math.round(((p.getZ() + 0.5 - this.origin.z) * this.sin + (p.getX() + 0.5 - this.origin.x) * this.cos) * this.zoom);
    }
}
