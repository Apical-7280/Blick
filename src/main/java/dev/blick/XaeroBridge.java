package dev.blick;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.Map.Entry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

final class XaeroBridge {
    private final Map<UUID, XaeroBridge.Visible> patches = new HashMap<>();
    private final MapGesture gesture = new MapGesture();
    private final Screen screen;
    private final Field x;
    private final Field y;
    private final Field z;
    private final Field dimension;
    private final Field cameraX;
    private final Field cameraZ;
    private final Field scale;
    private UUID preview;
    private UUID candidate;
    private boolean previewOnRight;
    private long since;
    private int mx;
    private int my;
    private BlockPos hovered;
    private static XaeroBridge current;

    private XaeroBridge(Screen screen) throws ReflectiveOperationException {
        this.screen = screen;
        this.x = this.field("mouseBlockPosX");
        this.y = this.field("mouseBlockPosY");
        this.z = this.field("mouseBlockPosZ");
        this.dimension = this.field("mouseBlockDim");
        this.cameraX = this.field("cameraX");
        this.cameraZ = this.field("cameraZ");
        this.scale = this.field("scale");
    }

    private Field field(String name) throws ReflectiveOperationException {
        Field f = this.screen.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    static void prune(MinecraftClient mc) {
        if (current != null) {
            current.patches.keySet().removeIf(id -> !Party.allowed(mc, id));
            current.gesture.cancel();
            current.hovered = null;
            current.clearPreview(mc);
        }
    }

    static void update(UUID source, String name, BlockPos center, Map<BlockPos, Integer> cells) {
        if (current != null) {
            current.patches.put(source, new XaeroBridge.Visible(name, center, cells, Util.getMeasuringTimeMs() + 2500L));
        }
    }

    static void register() {
        if (FabricLoader.getInstance().isModLoaded("xaeroworldmap")) {
            ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
                if (screen.getClass().getName().equals("xaero.map.gui.GuiMap") && mc.world != null) {
                    try {
                        if (current != null) {
                            current.clearPreview(mc);
                        }

                        current = new XaeroBridge(screen);
                        current.attach(mc);
                    } catch (ReflectiveOperationException | SecurityException failure) {
                        current = null;
                        BlickClient.hint(mc, "此版本地图无法读取坐标，请使用同屏战术地图");
                    }
                }
            });
        }
    }

    private void attach(MinecraftClient mc) {
        SightMap.subscription(true);
        ScreenEvents.remove(this.screen).register(s -> {
            if (current == this) {
                this.clearPreview(mc);
                current = null;
                SightMap.subscription(false);
            }
        });
        ScreenEvents.afterRender(this.screen)
            .register(
                (s, ctx, cursorX, cursorY, delta) -> {
                    if (current == this) {
                        this.mx = cursorX;
                        this.my = cursorY;
                        this.hovered = this.pick(mc);
                        ctx.getMatrices().push();
                        ctx.getMatrices().translate(0.0F, 0.0F, 990.0F);
                        UUID underMouse = this.drawShared(mc, ctx);
                        if (!this.gesture.active()) {
                            this.updatePreview(mc, underMouse);
                        }

                        this.drawPreview(mc, ctx);
                        if (this.hovered != null && !this.gesture.active()) {
                            ctx.drawCenteredTextWithShadow(
                                mc.textRenderer,
                                BlickClient.signal.getBoundKeyLocalizedText().getString() + " · " + this.hovered.toShortString(),
                                s.width / 2,
                                s.height - 36,
                                -6032177
                            );
                        }

                        this.gesture.render(ctx, s.width, s.height, this.mx, this.my);
                        ctx.getMatrices().pop();
                    }
                }
            );
        ScreenKeyboardEvents.allowKeyPress(this.screen).register((s, key, scan, mods) -> {
            if (key == 256 && this.gesture.active()) {
                this.gesture.cancel();
                return false;
            }

            if (!BlickClient.signal.matchesKey(key, scan)) {
                return true;
            }

            this.gesture.begin(this.hovered, this.mx, this.my);
            return false;
        });
        ScreenKeyboardEvents.allowKeyRelease(this.screen).register((s, key, scan, mods) -> {
            if (!BlickClient.signal.matchesKey(key, scan)) {
                return true;
            }

            this.gesture.release(mc);
            return false;
        });
        ScreenMouseEvents.allowMouseClick(this.screen).register((s, x, y, button) -> {
            if (!BlickClient.signal.matchesMouse(button)) {
                return true;
            }

            this.gesture.begin(this.hovered, this.mx, this.my);
            return false;
        });
        ScreenMouseEvents.allowMouseRelease(this.screen).register((s, x, y, button) -> {
            if (!BlickClient.signal.matchesMouse(button)) {
                return true;
            }

            this.gesture.release(mc);
            return false;
        });
        ScreenMouseEvents.allowMouseScroll(this.screen).register((s, x, y, h, v) -> {
            if (!this.gesture.active()) {
                return true;
            }

            this.gesture.page();
            return false;
        });
    }

    private void clearPreview(MinecraftClient mc) {
        if (this.preview != null && mc.player != null) {
            LiveView.preview(mc, null);
        }

        this.preview = this.candidate = null;
    }

    private void updatePreview(MinecraftClient mc, UUID next) {
        long now = Util.getMeasuringTimeMs();
        if (!Objects.equals(next, this.candidate)) {
            this.candidate = next;
            this.since = now;
        }

        if (!Objects.equals(this.preview, next) && now - this.since >= (next == null ? 250 : 120)) {
            this.previewOnRight = this.mx < this.screen.width / 2;
            this.preview = next;
            LiveView.preview(mc, next);
        }
    }

    private void drawPreview(MinecraftClient mc, DrawContext ctx) {
        XaeroBridge.Visible patch = this.patches.get(this.preview);
        if (patch != null && mc.player != null) {
            int w = Math.min(160, this.screen.width / 3);
            int h = w * 9 / 16;
            int x = this.previewOnRight ? this.screen.width - w - 32 : 32;
            int y = this.screen.height - h - 34;
            TextRenderer font = mc.textRenderer;
            ctx.getMatrices().push();
            ctx.getMatrices().translate(0.0F, 0.0F, 10.0F);
            ctx.fill(x - 2, y - 20, x + w + 2, y + h + 2, -15721434);
            TacticalUi.face(ctx, this.preview, x + 3, y - 16, 12);
            String distance = Math.round(mc.player.getPos().distanceTo(Vec3d.ofCenter(patch.center))) + "m";
            int end = x + w - 5 - font.getWidth(distance);
            ctx.drawTextWithShadow(font, font.trimToWidth(patch.name, end - x - 24), x + 19, y - 14, -1050369);
            ctx.drawTextWithShadow(font, distance, end, y - 14, -8853054);
            LiveView.drawPreview(ctx, x, y, w, h);
            TacticalUi.corners(ctx, x - 1, y - 1, w + 2, h + 2, 7, -8853054);
            if (!LiveView.fresh()) {
                ctx.drawCenteredTextWithShadow(font, "连接中…", x + w / 2, y + h / 2 - 4, -6178618);
            }

            ctx.getMatrices().pop();
        }
    }

    private UUID drawShared(MinecraftClient mc, DrawContext ctx) {
        UUID closest = null;
        double best = 196.0;

        try {
            if (mc.world == null || !mc.world.getRegistryKey().equals(this.dimension.get(this.screen))) {
                return null;
            }

            final double px = this.scale.getDouble(this.screen) / mc.getWindow().getScaleFactor();
            double cx = this.cameraX.getDouble(this.screen);
            double cz = this.cameraZ.getDouble(this.screen);
            if (!(px > 0.0)) {
                return null;
            }

            final double left = this.screen.width * 0.5 - cx * px;
            final double top = this.screen.height * 0.5 - cz * px;
            this.patches.values().removeIf(p -> p.expires < Util.getMeasuringTimeMs());

            for (Entry<UUID, XaeroBridge.Visible> entry : this.patches.entrySet()) {
                XaeroBridge.Visible patch = entry.getValue();
                if (mc.player != null && !entry.getKey().equals(mc.player.getUuid())) {
                    int sx = (int)Math.round(left + (patch.center.getX() + 0.5) * px);
                    int sy = (int)Math.round(top + (patch.center.getZ() + 0.5) * px);
                    if (!(sx < -64.0 * px) && !(sx > this.screen.width + 64.0 * px) && !(sy < -64.0 * px) && !(sy > this.screen.height + 64.0 * px)) {
                        if (px >= 1.0) {
                            for (Entry<BlockPos, Integer> tile : patch.cells.entrySet()) {
                                BlockPos pos = tile.getKey();
                                if (Math.abs(pos.getY() - patch.center.getY()) <= 3) {
                                    double tx = left + pos.getX() * px;
                                    double ty = top + pos.getZ() * px;
                                    if (!(tx < -px) && !(ty < -px) && !(tx > this.screen.width) && !(ty > this.screen.height)) {
                                        ctx.fill(
                                            (int)Math.round(tx),
                                            (int)Math.round(ty),
                                            (int)Math.round(tx + px),
                                            (int)Math.round(ty + px),
                                            -1073741824 | tile.getValue()
                                        );
                                    }
                                }
                            }
                        }

                        int dx = this.mx - sx;
                        int dy = this.my - sy;
                        double d = (double)dx * dx + (double)dy * dy;
                        if (d < best) {
                            closest = entry.getKey();
                            best = d;
                        }

                        int half = mc.textRenderer.getWidth(patch.name) / 2 + 4;
                        ctx.fill(sx - half, sy - 22, sx + half, sy - 8, -15721434);
                        ctx.drawCenteredTextWithShadow(mc.textRenderer, patch.name, sx, sy - 19, -8853054);
                        ctx.drawBorder(sx - 6, sy - 6, 12, 12, d < 196.0 ? -12430 : -8853054);
                        TacticalUi.face(ctx, entry.getKey(), sx - 5, sy - 5, 10);
                    }
                }
            }

            Atlas.render(
                ctx,
                new Atlas.Projection() {
                    @Override
                    public int x(BlockPos p) {
                        return (int)Math.round(left + (p.getX() + 0.5) * px);
                    }

                    @Override
                    public int y(BlockPos p) {
                        return (int)Math.round(top + (p.getZ() + 0.5) * px);
                    }

                    @Override
                    public boolean visible(BlockPos p) {
                        return this.x(p) > -100
                            && this.x(p) < XaeroBridge.this.screen.width + 100
                            && this.y(p) > -100
                            && this.y(p) < XaeroBridge.this.screen.height + 100;
                    }
                },
                List.of()
            );

            for (BlickClient.Ping ping : BlickClient.pings) {
                double tx = left + (ping.pos().getX() + 0.5) * px;
                double ty = top + (ping.pos().getZ() + 0.5) * px;
                if (tx >= 0.0 && ty >= 0.0 && tx < this.screen.width && ty < this.screen.height) {
                    TacticalUi.pulse(ctx, ping, (int)tx, (int)ty, 24);
                    if (ping.target() != null) {
                        TacticalUi.corners(ctx, (int)tx - 10, (int)ty - 10, 21, 21, 5, -12430);
                    } else {
                        TacticalUi.glyph(ctx, ping.type(), (int)tx, (int)ty, 1, 0xFF000000 | Wire.COLORS[ping.type()]);
                    }
                }
            }
        } catch (IllegalAccessException var28) {
        }

        return closest;
    }

    private BlockPos pick(MinecraftClient mc) {
        try {
            if (mc.world != null && mc.world.getRegistryKey().equals(this.dimension.get(this.screen))) {
                int bx = this.x.getInt(this.screen);
                int by = this.y.getInt(this.screen);
                int bz = this.z.getInt(this.screen);
                if (!mc.world.isOutOfHeightLimit(by)) {
                    return new BlockPos(bx, by, bz);
                }

                long now = Util.getMeasuringTimeMs();
                BlockPos result = null;

                for (XaeroBridge.Visible patch : this.patches.values()) {
                    if (patch.expires > now) {
                        for (BlockPos p : patch.cells.keySet()) {
                            if (p.getX() == bx && p.getZ() == bz) {
                                if (result != null && !result.equals(p)) {
                                    return null;
                                }

                                result = p;
                            }
                        }
                    }
                }

                return result;
            } else {
                return null;
            }
        } catch (IllegalAccessException e) {
            return null;
        }
    }

    private record Visible(String name, BlockPos center, Map<BlockPos, Integer> cells, long expires) {
    }
}
