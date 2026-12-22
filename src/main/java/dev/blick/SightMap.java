package dev.blick;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;

final class SightMap extends Screen {
    private final Map<UUID, SightMap.Patch> patches = new LinkedHashMap<>();
    private final Map<Long, BlockPos> pick = new HashMap<>();
    private double centerX;
    private double centerZ;
    private int layer;
    private int focus = -1;
    private static final int SCALE = 4;
    private double startX;
    private double startY;
    private boolean dragged;

    SightMap() {
        super(Text.literal("共享视野"));
    }

    @Override
    protected void init() {
        if (this.client.player != null) {
            this.center(this.client.player.getBlockPos());
        }

        this.subscription(true);
    }

    private void center(BlockPos p) {
        this.centerX = p.getX();
        this.centerZ = p.getZ();
        this.layer = p.getY();
    }

    private void subscription(boolean on) {
        if (ClientPlayNetworking.canSend(Wire.MAP)) {
            PacketByteBuf b = PacketByteBufs.create();
            b.writeBoolean(on);
            ClientPlayNetworking.send(Wire.MAP, b);
        }
    }

    @Override
    public void removed() {
        this.subscription(false);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    void update(UUID id, String name, BlockPos center, Map<BlockPos, Integer> cells) {
        this.patches.put(id, new SightMap.Patch(name, center, cells, Util.getMeasuringTimeMs()));
    }

    private int sx(int x) {
        return this.width / 2 + (int)Math.round((x - this.centerX) * 4.0);
    }

    private int sy(int z) {
        return this.height / 2 + (int)Math.round((z - this.centerZ) * 4.0);
    }

    private static long column(int x, int z) {
        return ChunkPos.toLong(x, z);
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        c.fill(0, 0, this.width, this.height, -233562072);
        this.pick.clear();
        this.patches.values().removeIf(px -> Util.getMeasuringTimeMs() - px.time > 3100L);
        c.enableScissor(0, 30, this.width, this.height - 30);

        for (SightMap.Patch patch : this.patches.values()) {
            for (Entry<BlockPos, Integer> e : patch.cells.entrySet()) {
                BlockPos p = e.getKey();
                if (Math.abs(p.getY() - this.layer) <= 3) {
                    int x = this.sx(p.getX());
                    int y = this.sy(p.getZ());
                    if (x >= -4 && x < this.width && y >= 26 && y < this.height - 30) {
                        long key = column(p.getX(), p.getZ());
                        BlockPos existing = this.pick.get(key);
                        if (existing == null || Math.abs(existing.getY() - this.layer) > Math.abs(p.getY() - this.layer)) {
                            this.pick.put(key, p);
                            c.fill(x, y, x + 4, y + 4, 0xFF000000 | e.getValue());
                        }
                    }
                }
            }
        }

        for (SightMap.Patch patch : this.patches.values()) {
            int x = this.sx(patch.center.getX());
            int y = this.sy(patch.center.getZ());
            c.fill(x - 2, y - 2, x + 3, y + 3, -8130098);
            c.drawCenteredTextWithShadow(this.textRenderer, patch.name, x, y - 12, -2818059);
        }

        for (BlickClient.Ping ping : BlickClient.pings) {
            BlockPos p = ping.pos();
            if (Math.abs(p.getY() - this.layer) <= 3) {
                c.drawCenteredTextWithShadow(this.textRenderer, "◆", this.sx(p.getX()), this.sy(p.getZ()), 0xFF000000 | Wire.COLORS[ping.type()]);
            }
        }

        c.disableScissor();
        c.drawTextWithShadow(this.textRenderer, "共享视野   Y " + (this.layer - 3) + " … " + (this.layer + 3), 10, 10, -3871263);
        BlockPos p = this.at(mx, my);
        String selected = p == null ? (this.patches.isEmpty() ? "正在接收视野…" : "未采样") : p.toShortString();
        c.drawTextWithShadow(this.textRenderer, selected, 10, this.height - 24, -4336432);
        c.drawCenteredTextWithShadow(this.textRenderer, "左键标记 · 右键信号 · 拖动平移 · 滚轮高度 · Tab 定位玩家", this.width / 2, this.height - 12, -1116943);
    }

    private BlockPos at(double x, double y) {
        if (!(y < 30.0) && !(y >= this.height - 30)) {
            int bx = Math.floorDiv((int)x - this.sx(0), 4);
            int bz = Math.floorDiv((int)y - this.sy(0), 4);
            return this.pick.get(column(bx, bz));
        } else {
            return null;
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        this.startX = x;
        this.startY = y;
        this.dragged = false;
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (button != 0) {
            return false;
        }

        if (this.dragged || Math.hypot(x - this.startX, y - this.startY) > 2.0) {
            this.dragged = true;
            this.centerX -= dx / 4.0;
            this.centerZ -= dy / 4.0;
        }

        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (this.dragged) {
            return true;
        }

        BlockPos pos = this.at(x, y);
        if (pos != null && button == 1) {
            this.client.setScreen(new PingWheel(pos, false));
        } else if (pos != null && button == 0) {
            BlickClient.send(this.client, pos, BlickClient.kind);
        }

        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double direction) {
        this.layer = MathHelper.clamp(this.layer + (direction > 0.0 ? 3 : -3), this.client.world.getBottomY(), this.client.world.getTopY() - 1);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == 258 && !this.patches.isEmpty()) {
            ArrayList<SightMap.Patch> list = new ArrayList<>(this.patches.values());
            this.focus = (this.focus + 1) % list.size();
            this.center(list.get(this.focus).center);
            return true;
        } else {
            return super.keyPressed(key, scan, mods);
        }
    }

    private record Patch(String name, BlockPos center, Map<BlockPos, Integer> cells, long time) {
    }
}
