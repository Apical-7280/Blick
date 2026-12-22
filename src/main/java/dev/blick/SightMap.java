package dev.blick;

import java.util.ArrayList;
import java.util.Comparator;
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
    private final MapGesture gesture = new MapGesture();
    private final boolean quick;
    private double centerX;
    private double centerZ;
    private double startX;
    private double startY;
    private int layer;
    private int focus = -1;
    private int scale;
    private int mouseX;
    private int mouseY;
    private int scroll;
    private boolean follow;
    private static final int ROW = 21;
    private static final int FIRST_ROW = 31;
    private boolean dragged;
    private UUID preview;
    private UUID emergency;
    private Object lastHover;
    private BlockPos cursor;

    SightMap() {
        this(false);
    }

    SightMap(boolean quick) {
        super(Text.literal("共享视野"));
        this.quick = quick;
        this.scale = quick ? 9 : 4;
    }

    @Override
    protected void init() {
        if (this.client.player != null && this.patches.isEmpty()) {
            this.center(this.client.player.getBlockPos());
        }

        if (this.quick && this.patches.isEmpty()) {
            this.emergency = AllyAlerts.emergency();
        }

        subscription(true);
    }

    private void center(BlockPos p) {
        this.centerX = p.getX();
        this.centerZ = p.getZ();
        this.layer = p.getY();
    }

    static void subscription(boolean on) {
        if (ClientPlayNetworking.canSend(Wire.MAP)) {
            PacketByteBuf b = PacketByteBufs.create();
            b.writeBoolean(on);
            ClientPlayNetworking.send(Wire.MAP, b);
        }
    }

    @Override
    public void removed() {
        this.gesture.cancel();
        if (this.quick && this.client.player != null) {
            LiveView.preview(this.client, null);
        }

        subscription(false);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    void prune() {
        this.patches.keySet().removeIf(id -> !Party.allowed(this.client, id));
        this.pick.clear();
        this.cursor = null;
        this.gesture.cancel();
        this.emergency = null;
        if (this.preview != null && !Party.allowed(this.client, this.preview)) {
            this.lastHover = null;
            this.preview = null;
            this.follow = false;
            this.center(this.client.player.getBlockPos());
        }
    }

    void update(UUID id, String name, BlockPos center, Map<BlockPos, Integer> cells) {
        this.patches.put(id, new SightMap.Patch(name, center, cells, Util.getMeasuringTimeMs()));
        if (id.equals(this.emergency) && id.equals(AllyAlerts.emergency()) && !this.gesture.active()) {
            this.lastHover = id;
            this.focus(id, center);
        }

        if (this.follow && id.equals(this.lastHover) && !this.gesture.active()) {
            this.center(center);
        }
    }

    private int rail() {
        return this.quick ? Math.min(174, this.width / 3) : 0;
    }

    private int sx(int x) {
        return (this.width + this.rail()) / 2 + (int)Math.round((x - this.centerX) * this.scale);
    }

    private int sy(int z) {
        return this.height / 2 + (int)Math.round((z - this.centerZ) * this.scale);
    }

    private void focus(UUID id, BlockPos pos) {
        this.emergency = null;
        this.center(pos);
        this.follow = this.lastHover instanceof UUID;
        if (this.quick) {
            this.preview = this.client.player.getUuid().equals(id) ? null : id;
            LiveView.preview(this.client, this.preview);
        }
    }

    private void rail(DrawContext c, int mx, int my) {
        int r = this.rail();
        int row = 31;
        int videoHeight = Math.min((r - 16) * 9 / 16, this.height / 3);
        int videoTop = this.height - videoHeight - 31;
        c.fill(0, 0, r, this.height, -15721434);
        c.fill(r - 1, 0, r, this.height, -13613742);
        c.fill(0, 25, r, 26, -13613742);
        TacticalUi.glyph(c, 7, 14, 13, 1, -8853054);
        c.drawTextWithShadow(this.textRenderer, "队伍动态", 25, 9, -1050369);
        String online = this.patches.size() + " 人";
        c.drawTextWithShadow(this.textRenderer, online, r - 9 - this.textRenderer.getWidth(online), 9, -6178618);
        int count = this.patches.size() + BlickClient.pings.size();
        int capacity = Math.max(1, (videoTop - row - 20) / 21);
        this.scroll = MathHelper.clamp(this.scroll, 0, Math.max(0, count - capacity));
        int i = 0;
        ArrayList<Object> items = new ArrayList<>(this.patches.keySet());

        for (int index = BlickClient.pings.size() - 1; index >= 0; index--) {
            items.add(BlickClient.pings.get(index));
        }

        for (Object item : items) {
            if (i++ >= this.scroll) {
                if (i > this.scroll + capacity) {
                    break;
                }

                boolean over = mx >= 4 && mx < r - 4 && my >= row && my < row + 21;
                BlockPos pos;
                UUID source;
                String label;
                int color;
                if (item instanceof UUID id) {
                    SightMap.Patch p = this.patches.get(id);
                    pos = p.center;
                    source = id;
                    label = p.name;
                    color = Party.critical(id) ? -35221 : -1050369;
                } else {
                    BlickClient.Ping ping = (BlickClient.Ping)item;
                    pos = ping.pos();
                    label = Wire.NAMES[ping.type()] + " · " + ping.sender();
                    color = 0xFF000000 | Wire.COLORS[ping.type()];
                    source = this.patches
                        .entrySet()
                        .stream()
                        .filter(e -> e.getValue().center.getSquaredDistance(pos) <= 4096.0)
                        .min(Comparator.comparingDouble(e -> e.getValue().center.getSquaredDistance(pos)))
                        .map(Entry::getKey)
                        .orElse(null);
                }

                if (over && !this.gesture.active() && !item.equals(this.lastHover)) {
                    this.lastHover = item;
                    this.focus(source, pos);
                }

                if (over || item.equals(this.lastHover)) {
                    c.fill(5, row, r - 5, row + 21 - 1, -14597831);
                    c.fill(5, row, 7, row + 21 - 1, -8853054);
                }

                if (item instanceof UUID id) {
                    TacticalUi.face(c, id, 11, row + 4, 12);
                } else {
                    TacticalUi.glyph(c, ((BlickClient.Ping)item).type(), 17, row + 10, 1, color);
                }

                String dist = this.client.player.getUuid().equals(item)
                    ? "自己"
                    : Math.round(Math.sqrt(this.client.player.getBlockPos().getSquaredDistance(pos))) + "m";
                int dw = this.textRenderer.getWidth(dist);
                c.drawTextWithShadow(this.textRenderer, this.textRenderer.trimToWidth(label, r - dw - 42), 28, row + 6, color);
                c.drawTextWithShadow(this.textRenderer, dist, r - 10 - dw, row + 6, -6178618);
                row += 21;
            }
        }

        if (count > capacity) {
            int track = capacity * 21;
            int top = 31 + this.scroll * track / count;
            c.fill(r - 3, top, r - 1, top + track * capacity / count, -8853054);
        }

        if (this.preview != null && !this.patches.containsKey(this.preview)) {
            this.preview = null;
            this.lastHover = null;
            LiveView.preview(this.client, null);
        }

        int top = videoTop - 18;
        c.fill(7, top, r - 7, videoTop + videoHeight + 1, -13613742);
        c.fill(8, top + 1, r - 8, videoTop, -15127754);
        boolean live = this.preview != null && LiveView.fresh();
        c.fill(13, top + 7, 17, top + 11, live ? -8853054 : -6178618);
        String subject = this.preview == null ? "实况预览" : this.patches.get(this.preview).name;
        c.drawTextWithShadow(this.textRenderer, this.textRenderer.trimToWidth(subject, r - 62), 22, top + 5, -1050369);
        if (live) {
            c.drawTextWithShadow(this.textRenderer, "实况", r - 31, top + 5, -8853054);
        }

        if (this.preview != null) {
            LiveView.drawPreview(c, 8, videoTop, r - 16, videoHeight);
            if (!live) {
                c.drawCenteredTextWithShadow(this.textRenderer, "连接中…", r / 2, videoTop + videoHeight / 2 - 4, -6178618);
            }

            if (mx >= 8 && mx < r - 8 && my >= videoTop && my < videoTop + videoHeight && live) {
                this.cursor = LiveView.remoteHit;
                TacticalUi.corners(c, 7, videoTop - 1, r - 14, videoHeight + 2, 7, -12430);
            }
        } else {
            c.fill(8, videoTop, r - 8, videoTop + videoHeight, -15985121);
            c.drawCenteredTextWithShadow(this.textRenderer, "悬停队友查看", r / 2, videoTop + videoHeight / 2 - 4, -6178618);
        }
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        this.mouseX = mx;
        this.mouseY = my;
        this.cursor = null;
        c.fillGradient(0, 0, this.width, this.height, -15259082, -15787225);
        this.pick.clear();
        this.patches.values().removeIf(p -> Util.getMeasuringTimeMs() - p.time > 3100L);
        if (this.quick) {
            this.rail(c, mx, my);
        }

        int left = this.rail();
        c.enableScissor(left, 30, this.width, this.height - 30);
        {
            int step = this.scale * 4;

            for (int x = left + Math.floorMod(this.sx(0) - left, step); x < this.width; x += step) {
                c.fill(x, 30, x + 1, this.height - 30, 542014604);
            }

            for (int y = 30 + Math.floorMod(this.sy(0) - 30, step); y < this.height - 30; y += step) {
                c.fill(left, y, this.width, y + 1, 542014604);
            }
        }

        for (SightMap.Patch patch : this.patches.values()) {
            for (Entry<BlockPos, Integer> e : patch.cells.entrySet()) {
                BlockPos p = e.getKey();
                if (Math.abs(p.getY() - this.layer) <= 3) {
                    int x = this.sx(p.getX());
                    int y = this.sy(p.getZ());
                    if (x >= left - this.scale && x < this.width && y >= 30 - this.scale && y < this.height - 30) {
                        long key = ChunkPos.toLong(p.getX(), p.getZ());
                        BlockPos existing = this.pick.get(key);
                        if (existing == null || Math.abs(existing.getY() - this.layer) > Math.abs(p.getY() - this.layer)) {
                            this.pick.put(key, p);
                            c.fill(x, y, x + this.scale, y + this.scale, 0xFF000000 | e.getValue());
                            if (this.scale >= 6) {
                                c.fill(x, y, x + this.scale, y + 1, 335544319);
                                c.fill(x, y + this.scale - 1, x + this.scale, y + this.scale, 570425344);
                            }
                        }
                    }
                }
            }
        }

        if (mx >= left) {
            this.cursor = this.at(mx, my);
        }

        if (this.gesture.active()) {
            this.cursor = this.gesture.target();
        }

        for (Entry<UUID, SightMap.Patch> entry : this.patches.entrySet()) {
            SightMap.Patch patch = entry.getValue();
            int x = this.sx(patch.center.getX()) + this.scale / 2;
            int y = this.sy(patch.center.getZ()) + this.scale / 2;
            int half = this.textRenderer.getWidth(patch.name) / 2 + 4;
            c.fill(x - half, y - 21, x + half, y - 8, -334685147);
            c.drawCenteredTextWithShadow(this.textRenderer, patch.name, x, y - 18, -1050369);
            c.fill(x - 5, y - 5, x + 6, y + 6, -15721434);
            c.drawBorder(x - 5, y - 5, 11, 11, -8853054);
            TacticalUi.face(c, entry.getKey(), x - 4, y - 4, 8);
        }

        for (BlickClient.Ping ping : BlickClient.pings) {
            BlockPos pos = ping.pos();
            if (Math.abs(pos.getY() - this.layer) <= 3) {
                int x = this.sx(pos.getX()) + this.scale / 2;
                int y = this.sy(pos.getZ()) + this.scale / 2;
                int color = 0xFF000000 | Wire.COLORS[ping.type()];
                TacticalUi.pulse(c, ping, x, y, 30);
                c.fill(x - 7, y - 7, x + 8, y + 8, -267379674);
                c.drawBorder(x - 7, y - 7, 15, 15, color);
                TacticalUi.glyph(c, ping.type(), x, y, 1, color);
            }
        }

        if (this.cursor != null) {
            int cursorX = this.sx(this.cursor.getX());
            int y = this.sy(this.cursor.getZ());
            c.drawBorder(cursorX - 1, y - 1, this.scale + 2, this.scale + 2, -12430);
            TacticalUi.corners(c, cursorX - 3, y - 3, this.scale + 6, this.scale + 6, 4, -12430);
        }

        c.disableScissor();
        c.fill(left, 0, this.width, 25, -15721434);
        c.fill(left, 25, this.width, 26, -13613742);
        c.drawTextWithShadow(this.textRenderer, this.quick ? "战术地图" : "共享视野", left + 10, 9, -1050369);
        String elevation = "Y " + (this.layer - 3) + " ~ " + (this.layer + 3);
        c.drawTextWithShadow(this.textRenderer, elevation, this.width - 10 - this.textRenderer.getWidth(elevation), 9, -6178618);
        if (this.gesture.active()) {
            this.gesture.render(c, this.width, this.height, mx, my);
        } else {
            int center = (this.width + left) / 2;
            String coords = this.cursor == null
                ? (this.patches.isEmpty() ? "正在接收视野…" : "视野外")
                : "X " + this.cursor.getX() + "   Y " + this.cursor.getY() + "   Z " + this.cursor.getZ();
            int half = this.textRenderer.getWidth(coords) / 2 + 7;
            c.fill(center - half, this.height - 47, center + half, this.height - 30, -519367137);
            c.drawCenteredTextWithShadow(this.textRenderer, coords, center, this.height - 42, this.cursor == null ? -6178618 : -12430);
            c.fill(0, this.height - 24, this.width, this.height, -15721434);
            c.fill(0, this.height - 24, this.width, this.height - 23, -13613742);
            int k = TacticalUi.key(c, BlickClient.signal.getBoundKeyLocalizedText().getString(), 8, this.height - 18);
            c.drawTextWithShadow(this.textRenderer, "按住发信号", k, this.height - 15, -1050369);
            k = TacticalUi.key(c, "Tab", k + 56, this.height - 18);
            c.drawTextWithShadow(this.textRenderer, "切换玩家", k, this.height - 15, -1050369);
            String help = this.quick ? "拖动平移   滚轮缩放   Shift + 滚轮调高度" : "拖动平移   滚轮调高度";
            if (this.textRenderer.getWidth(help) > this.width - k - 60) {
                help = this.quick ? "滚轮缩放" : "滚轮调高度";
            }

            c.drawTextWithShadow(this.textRenderer, help, this.width - 9 - this.textRenderer.getWidth(help), this.height - 15, -6178618);
            this.gesture.render(c, this.width, this.height, mx, my);
        }
    }

    private BlockPos at(double x, double y) {
        if (!(x < this.rail()) && !(y < 30.0) && !(y >= this.height - 30)) {
            int bx = Math.floorDiv((int)x - this.sx(0), this.scale);
            int bz = Math.floorDiv((int)y - this.sy(0), this.scale);
            return this.pick.get(ChunkPos.toLong(bx, bz));
        } else {
            return null;
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (BlickClient.signal.matchesMouse(button)) {
            this.gesture.begin(this.cursor, this.mouseX, this.mouseY);
            return true;
        } else {
            this.startX = x;
            this.startY = y;
            this.dragged = false;
            return true;
        }
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (button == 0 && !this.gesture.active() && !(this.startX < this.rail())) {
            if (this.dragged || Math.hypot(x - this.startX, y - this.startY) > 2.0) {
                this.emergency = null;
                this.dragged = true;
                this.follow = false;
                this.lastHover = null;
                this.centerX -= dx / this.scale;
                this.centerZ -= dy / this.scale;
            }

            return true;
        } else {
            return false;
        }
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (this.quick && BlickClient.quickMap.matchesMouse(button)) {
            this.close();
            return true;
        }

        if (BlickClient.signal.matchesMouse(button)) {
            this.gesture.release(this.client);
            return true;
        }

        if (!this.dragged && !this.gesture.active()) {
            BlockPos pos = this.at(x, y);
            if (pos != null && button == 1 && !this.quick) {
                this.client.setScreen(new PingWheel(pos, false));
            } else if (pos != null && button == 0) {
                BlickClient.send(this.client, pos, BlickClient.kind);
            }

            return true;
        } else {
            return true;
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double direction) {
        int step = direction > 0.0 ? 1 : -1;
        if (this.gesture.active()) {
            this.gesture.page();
        } else if (this.quick && x < this.rail()) {
            this.scroll -= step;
        } else if (this.quick && !hasShiftDown()) {
            this.follow = false;
            int old = this.scale;
            this.scale = MathHelper.clamp(this.scale + step, 1, 16);
            this.centerX += (x - (this.width + this.rail()) / 2) * (1.0 / old - 1.0 / this.scale);
            this.centerZ += (y - this.height / 2) * (1.0 / old - 1.0 / this.scale);
        } else {
            this.follow = false;
            this.layer = MathHelper.clamp(this.layer + 3 * step, this.client.world.getBottomY(), this.client.world.getTopY() - 1);
        }

        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (BlickClient.reply.matchesKey(key, scan)) {
            Party.reply(this.client, hasShiftDown());
            return true;
        } else if (key == 256 && this.gesture.active()) {
            this.gesture.cancel();
            return true;
        } else if (BlickClient.signal.matchesKey(key, scan)) {
            this.gesture.begin(this.cursor, this.mouseX, this.mouseY);
            return true;
        } else if (key == 258 && !this.patches.isEmpty() && !this.gesture.active()) {
            ArrayList<UUID> ids = new ArrayList<>(this.patches.keySet());
            this.focus = (this.focus + 1) % ids.size();
            UUID id = ids.get(this.focus);
            this.lastHover = id;
            this.focus(id, this.patches.get(id).center);
            return true;
        } else {
            return super.keyPressed(key, scan, mods);
        }
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        if (this.quick && BlickClient.quickMap.matchesKey(key, scan)) {
            this.close();
            return true;
        } else if (BlickClient.signal.matchesKey(key, scan)) {
            this.gesture.release(this.client);
            return true;
        } else {
            return super.keyReleased(key, scan, mods);
        }
    }

    private record Patch(String name, BlockPos center, Map<BlockPos, Integer> cells, long time) {
    }
}
