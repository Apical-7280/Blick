package dev.blick;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.Map.Entry;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.util.Window;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

final class CornerMap extends Screen {
    private final Map<UUID, CornerMap.Patch> patches = new LinkedHashMap<>();
    private final MapGesture gesture = new MapGesture();
    private UUID subject;
    private UUID emergency;
    private int mx;
    private int my;
    private int zoom = 4;
    private int scroll;
    private BlockPos cursor;
    private MiniProjection map;
    private boolean nativeMap;
    private boolean detail;
    private boolean mouseMoved;

    CornerMap() {
        super(Text.literal("小地图"));
    }

    @Override
    protected void init() {
        if (this.patches.isEmpty()) {
            this.emergency = AllyAlerts.emergency();
        }

        SightMap.subscription(true);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void removed() {
        this.gesture.cancel();
        if (this.client.player != null) {
            LiveView.preview(this.client, null);
        }

        SightMap.subscription(false);
    }

    void prune() {
        this.patches.keySet().removeIf(id -> !Party.allowed(this.client, id));
        this.cursor = null;
        this.gesture.cancel();
        this.emergency = null;
        if (this.subject != null && !Party.allowed(this.client, this.subject)) {
            this.focus(this.client.player.getUuid());
        }
    }

    void update(UUID id, String name, BlockPos center, Map<BlockPos, Integer> cells) {
        this.patches.put(id, new CornerMap.Patch(name, center, cells, Util.getMeasuringTimeMs()));
        if (id.equals(this.emergency) && id.equals(AllyAlerts.emergency()) && !this.gesture.active()) {
            this.focus(id);
        }
    }

    private void focus(UUID id) {
        this.emergency = null;
        UUID next = this.client.player.getUuid().equals(id) ? null : id;
        if (!Objects.equals(this.subject, next)) {
            this.subject = next;
            this.detail = false;
            LiveView.preview(this.client, this.subject);
        }
    }

    private MiniProjection projection() {
        MiniProjection local = MiniProjection.current();
        this.nativeMap = local != null && this.subject == null && !this.detail;
        if (this.nativeMap) {
            return local;
        }

        int radius = Math.min(64, Math.min((this.height - 75) / 2, (this.width - 160) / 2));
        int x = local == null ? this.width - radius - 10 : MathHelper.clamp(local.x(), radius + 9, this.width - radius - 9);
        int y = local == null ? radius + 10 : MathHelper.clamp(local.y(), radius + 9, this.height - radius - 35);
        BlockPos center = this.subject == null ? this.client.player.getBlockPos() : this.patches.get(this.subject).center;
        return new MiniProjection(x, y, radius, this.zoom, 1.0, 0.0, false, Vec3d.ofCenter(center));
    }

    private void drawRoster(DrawContext c, MiniProjection local) {
        int w = Math.min(132, this.width / 3 + 6);
        int x = local.x() < this.width / 2 ? Math.min(this.width - w - 5, local.x() + local.radius() + 12) : Math.max(5, local.x() - local.radius() - w - 12);
        int cap = Math.min(5, (this.height - 118) / 20);
        int rows = Math.min(cap, this.patches.size());
        int y = MathHelper.clamp(local.y() - local.radius(), 7, this.height - rows * 20 - 112);
        int bottom = y + 21 + rows * 20;
        c.fill(x, y, x + w, bottom, -15721434);
        c.fill(x, y, x + w, y + 19, -15127754);
        c.fill(x, y, x + 2, y + 19, -8853054);
        c.drawTextWithShadow(this.textRenderer, "定位队友", x + 7, y + 5, -1050369);
        c.drawTextWithShadow(this.textRenderer, "E", x + w - 14, y + 5, -6178618);
        this.scroll = MathHelper.clamp(this.scroll, 0, this.patches.size() - rows);
        int i = 0;

        for (Entry<UUID, CornerMap.Patch> entry : this.patches.entrySet()) {
            int idx = i++ - this.scroll;
            if (idx >= 0 && idx < rows) {
                int top = y + 20 + idx * 20;
                UUID id = entry.getKey();
                boolean self = id.equals(this.client.player.getUuid());
                if (this.mouseMoved && !this.gesture.active() && this.mx >= x && this.mx < x + w && this.my >= top && this.my < top + 20) {
                    this.focus(id);
                }

                if (self ? this.subject == null : id.equals(this.subject)) {
                    c.fill(x + 2, top, x + w - 2, top + 19, -14597831);
                }

                CornerMap.Patch patch = entry.getValue();
                TacticalUi.face(c, id, x + 6, top + 3, 12);
                String dist = self ? "自己" : Math.round(this.client.player.getPos().distanceTo(Vec3d.ofCenter(patch.center))) + "m";
                int right = x + w - 6 - this.textRenderer.getWidth(dist);
                c.drawTextWithShadow(
                    this.textRenderer, this.textRenderer.trimToWidth(patch.name, right - x - 26), x + 22, top + 5, Party.critical(id) ? -35221 : -1050369
                );
                c.drawTextWithShadow(this.textRenderer, dist, right, top + 5, -6178618);
            }
        }

        if (this.subject != null) {
            int h = w * 9 / 16;
            LiveView.drawPreview(c, x, bottom + 2, w, h);
            TacticalUi.corners(c, x, bottom + 2, w, h, 6, -8853054);
            if (!LiveView.fresh()) {
                c.drawCenteredTextWithShadow(this.textRenderer, "连接中…", x + w / 2, bottom + h / 2, -6178618);
            } else if (this.mx >= x && this.mx < x + w && this.my >= bottom + 2 && this.my < bottom + 2 + h) {
                this.cursor = LiveView.remoteHit;
            }
        }
    }

    @Override
    public void render(DrawContext c, int mouseX, int mouseY, float delta) {
        if (this.client.player != null) {
            this.mouseMoved = mouseX != this.mx || mouseY != this.my;
            this.mx = mouseX;
            this.my = mouseY;
            this.cursor = null;
            this.patches.values().removeIf(p -> Util.getMeasuringTimeMs() - p.time > 3000L);
            if (this.subject != null && !this.patches.containsKey(this.subject)) {
                this.focus(this.client.player.getUuid());
            }

            this.map = this.projection();
            this.drawRoster(c, this.map);
            this.map = this.projection();
            int r = this.map.radius();
            int cx = this.map.x();
            int cy = this.map.y();
            int x = cx - r;
            int y = cy - r;
            if (!this.nativeMap) {
                c.fill(x - 5, y - 5, x + 2 * r + 5, y + 2 * r + 5, -15721434);
                c.fill(x, y, x + 2 * r, y + 2 * r, -15258055);

                for (int i = -r; i < r; i++) {
                    if (i % (this.zoom * 4) == 0) {
                        c.fill(cx + i, y, cx + i + 1, y + 2 * r, 609123468);
                        c.fill(x, cy + i, x + 2 * r, cy + i + 1, 609123468);
                    }
                }
            }

            Window window = this.client.getWindow();
            double px = this.nativeMap ? this.client.mouse.getX() * this.width / window.getWidth() : this.mx + 0.5;
            double py = this.nativeMap ? this.client.mouse.getY() * this.height / window.getHeight() : this.my + 0.5;
            boolean inside = this.map.inside(px, py);
            int bx = this.map.bx(px, py);
            int bz = this.map.bz(px, py);
            final int floor = this.subject == null ? this.client.player.getBlockY() - 1 : this.patches.get(this.subject).center.getY() - 1;
            c.enableScissor(x, y, x + 2 * r, y + 2 * r);

            for (CornerMap.Patch patch : this.patches.values()) {
                for (Entry<BlockPos, Integer> e : patch.cells.entrySet()) {
                    BlockPos p = e.getKey();
                    if (Math.abs(p.getY() - floor) <= 3) {
                        if (inside
                            && p.getX() == bx
                            && p.getZ() == bz
                            && (this.cursor == null || Math.abs(p.getY() - floor) < Math.abs(this.cursor.getY() - floor))) {
                            this.cursor = p;
                        }

                        if (!this.nativeMap) {
                            int u = this.map.sx(p) - this.zoom / 2;
                            int v = this.map.sy(p) - this.zoom / 2;
                            if (u + this.zoom > x && v + this.zoom > y && u < x + 2 * r && v < y + 2 * r) {
                                c.fill(u, v, u + this.zoom, v + this.zoom, 0xFF000000 | e.getValue());
                            }
                        }
                    }
                }
            }

            Atlas.render(c, new Atlas.Projection() {
                @Override
                public int x(BlockPos p) {
                    return CornerMap.this.map.sx(p);
                }

                @Override
                public int y(BlockPos p) {
                    return CornerMap.this.map.sy(p);
                }

                @Override
                public boolean visible(BlockPos p) {
                    return Math.abs(p.getY() - floor) <= 3 && CornerMap.this.map.inside(this.x(p), this.y(p));
                }
            }, List.of());
            if (!this.nativeMap) {
                TacticalUi.face(c, this.subject == null ? this.client.player.getUuid() : this.subject, cx - 5, cy - 5, 10);
                c.drawBorder(cx - 6, cy - 6, 12, 12, -8853054);
                c.drawCenteredTextWithShadow(this.textRenderer, "N", cx, y + 3, -1050369);
            }

            for (BlickClient.Ping ping : BlickClient.pings) {
                int u = this.map.sx(ping.pos());
                int v = this.map.sy(ping.pos());
                if (this.map.inside(u, v)) {
                    TacticalUi.pulse(c, ping, u, v, 16);
                    TacticalUi.glyph(c, ping.type(), u, v, 1, 0xFF000000 | Wire.COLORS[ping.type()]);
                }
            }

            if (this.gesture.active()) {
                this.cursor = this.gesture.target();
            }

            if (inside && this.cursor != null) {
                TacticalUi.corners(c, this.map.sx(this.cursor) - 6, this.map.sy(this.cursor) - 6, 13, 13, 4, -12430);
            }

            c.disableScissor();
            if (!this.nativeMap || !this.map.round()) {
                TacticalUi.corners(c, x - 2, y - 2, r * 2 + 4, r * 2 + 4, 9, -8853054);
            }

            if (!this.gesture.active()) {
                String key = BlickClient.signal.getBoundKeyLocalizedText().getString();
                String text = this.cursor != null
                    ? key + "  ·  " + this.cursor.toShortString()
                    : (this.patches.isEmpty() ? "正在接收视野…" : (inside ? "此处暂无共享视野" : "悬停队友   滚轮缩放   " + key + " 发信号"));
                int half = this.textRenderer.getWidth(text) / 2 + 8;
                int at = MathHelper.clamp(cx, half + 4, this.width - half - 4);
                int line = y + r * 2 + 25 < this.height ? y + r * 2 + 6 : y - 20;
                c.fill(at - half, line, at + half, line + 17, -15721434);
                c.drawCenteredTextWithShadow(this.textRenderer, text, at, line + 4, this.cursor == null ? -1050369 : -12430);
            }

            this.gesture.render(c, this.width, this.height, this.mx, this.my);
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (this.gesture.active()) {
            this.gesture.page();
        } else if (this.map != null && this.map.inside(x, y)) {
            this.zoom = MathHelper.clamp(this.zoom + (amount > 0.0 ? 1 : -1), 2, 10);
            this.detail = true;
        } else {
            this.scroll += amount > 0.0 ? -1 : 1;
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
            this.gesture.begin(this.cursor, this.mx, this.my);
            return true;
        } else if (key == 69 && !this.patches.isEmpty() && !this.gesture.active()) {
            ArrayList<UUID> ids = new ArrayList<>(this.patches.keySet());
            int next = (ids.indexOf(this.subject == null ? this.client.player.getUuid() : this.subject) + 1) % ids.size();
            this.focus(ids.get(next));
            this.scroll = Math.max(0, next - 3);
            return true;
        } else {
            return super.keyPressed(key, scan, mods);
        }
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        if (BlickClient.interact.matchesKey(key, scan)) {
            this.close();
            return true;
        } else if (BlickClient.signal.matchesKey(key, scan)) {
            this.gesture.release(this.client);
            return true;
        } else {
            return super.keyReleased(key, scan, mods);
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (BlickClient.signal.matchesMouse(button)) {
            this.gesture.begin(this.cursor, this.mx, this.my);
            return true;
        }

        if (this.gesture.active()) {
            return true;
        }

        if (button == 1) {
            this.focus(this.client.player.getUuid());
            this.detail = false;
        }

        if (button == 0 && this.cursor != null) {
            BlickClient.send(this.client, this.cursor, 8);
        }

        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (BlickClient.interact.matchesMouse(button)) {
            this.close();
        } else if (BlickClient.signal.matchesMouse(button)) {
            this.gesture.release(this.client);
        }

        return true;
    }

    private record Patch(String name, BlockPos center, Map<BlockPos, Integer> cells, long time) {
    }
}
