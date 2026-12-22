package dev.blick;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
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
    private final List<BlockPos> draft = new ArrayList<>();
    private boolean pen;
    private boolean painting;
    private boolean consumed;
    private TraceReplay replay;
    private String notice = "";
    private long noticeUntil;
    private final Atlas.Projection projection = new Atlas.Projection() {
        @Override
        public int x(BlockPos p) {
            return SightMap.this.sx(p.getX()) + SightMap.this.scale / 2;
        }

        @Override
        public int y(BlockPos p) {
            return SightMap.this.sy(p.getZ()) + SightMap.this.scale / 2;
        }

        @Override
        public boolean visible(BlockPos p) {
            return Math.abs(p.getY() - SightMap.this.layer) <= 3
                && this.x(p) > SightMap.this.rail() - 160
                && this.x(p) < SightMap.this.width + 160
                && this.y(p) > -130
                && this.y(p) < SightMap.this.height + 130;
        }
    };

    private void note(String message) {
        this.notice = message;
        this.noticeUntil = Util.getMeasuringTimeMs() + 1900L;
    }

    private void replay() {
        Atlas.Fall f = Atlas.next(this.replay == null ? null : this.replay.fall);
        if (f == null) {
            this.note("近两分钟没有倒下记录");
        } else {
            this.cancelStroke();
            this.gesture.cancel();
            this.pen = false;
            if (this.quick) {
                LiveView.preview(this.client, null);
                this.preview = null;
                this.lastHover = null;
                this.follow = false;
            }

            this.replay = new TraceReplay(f);
        }
    }

    private void cancelStroke() {
        this.draft.clear();
        this.painting = false;
    }

    private void extend(double x, double y) {
        BlockPos p = this.at(x, y);
        if (p != null) {
            if (!this.draft.isEmpty()) {
                BlockPos prev = this.draft.get(this.draft.size() - 1);
                double d = prev.getSquaredDistance(p);
                if (d == 0.0) {
                    return;
                }

                if (d > 144.0) {
                    this.note("请沿可见区域连续绘制");
                    return;
                }

                if (this.draft.size() > 1) {
                    BlockPos a = this.draft.get(this.draft.size() - 2);
                    if (p.equals(a)) {
                        this.draft.remove(this.draft.size() - 1);
                        return;
                    }

                    BlockPos v = prev.subtract(a);
                    BlockPos step = p.subtract(prev);
                    if (v.crossProduct(step).equals(BlockPos.ORIGIN) && a.getSquaredDistance(p) <= 100.0) {
                        this.draft.set(this.draft.size() - 1, p);
                        return;
                    }
                }
            }

            if (this.draft.size() < 24) {
                this.draft.add(p);
            } else {
                this.note("已达到路线节点上限");
            }
        }
    }

    private UUID rowAt(double y) {
        int i = this.scroll + (int)((y - 31.0) / 21.0);
        return this.quick && !(y < 31.0) && !(y >= this.height - Math.min((this.rail() - 16) * 9 / 16, this.height / 3) - 51) && i < this.patches.size()
            ? new ArrayList<>(this.patches.keySet()).get(i)
            : null;
    }

    private int toolbar() {
        return this.rail() + (this.width - this.rail() - 98) / 2;
    }

    private void tools(DrawContext c, int mx, int my) {
        int x = this.toolbar();

        for (int i = 0; i < 2; x += 51) {
            boolean hover = mx >= x && mx < x + 47 && my >= 4 && my <= 21;
            int ink = i == 0 ? (this.pen ? -8853054 : -1050369) : (Atlas.next(null) != null ? -32135 : -6178618);
            c.fill(x, 4, x + 47, 22, !hover && (i != 0 || !this.pen) ? -15127754 : -13610397);
            if (i == 0 && this.pen) {
                c.fill(x, 21, x + 47, 22, -8853054);
            }

            c.drawCenteredTextWithShadow(this.textRenderer, i == 0 ? "F 路线" : "C 回放", x + 23, 9, ink);
            i++;
        }
    }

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
        if (this.replay != null && !Atlas.valid(this.replay.fall)) {
            this.replay = null;
        }

        this.cancelStroke();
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
        if (this.replay == null && id.equals(this.emergency) && id.equals(AllyAlerts.emergency()) && !this.gesture.active()) {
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
                    label = ping.label(this.client) + " · " + ping.sender();
                    color = 0xFF000000 | Wire.COLORS[ping.type()];
                    source = ping.target() != null
                        ? ping.target()
                        : this.patches
                            .entrySet()
                            .stream()
                            .filter(e -> e.getValue().center.getSquaredDistance(pos) <= 4096.0)
                            .min(Comparator.comparingDouble(e -> e.getValue().center.getSquaredDistance(pos)))
                            .map(Entry::getKey)
                            .orElse(null);
                }

                if (over && !this.painting && !this.gesture.active() && !item.equals(this.lastHover)) {
                    this.lastHover = item;
                    this.focus(source, pos);
                }

                if (over || item.equals(this.lastHover)) {
                    c.fill(5, row, r - 5, row + 21 - 1, -14597831);
                    c.fill(5, row, 7, row + 21 - 1, -8853054);
                }

                if (item instanceof UUID id) {
                    TacticalUi.face(c, id, 11, row + 4, 12);
                    if (source != null && !this.client.player.getUuid().equals(source)) {
                        int bar = r - 39;
                        c.fill(28, row + 17, 28 + bar, row + 18, -13613742);
                        c.fill(28, row + 17, 28 + Math.round(bar * Party.hp(id)), row + 18, Party.critical(id) ? -32135 : -8853054);
                    }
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
        if (this.replay != null && !Atlas.valid(this.replay.fall)) {
            this.replay = null;
        }

        if (this.replay != null) {
            this.replay.draw(c, this.width, this.height);
        } else {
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

            Atlas.render(c, this.projection, this.draft);

            for (Entry<UUID, SightMap.Patch> entry : this.patches.entrySet()) {
                SightMap.Patch patch = entry.getValue();
                int x = this.sx(patch.center.getX()) + this.scale / 2;
                int y = this.sy(patch.center.getZ()) + this.scale / 2;
                if (x >= left - 80 && x <= this.width + 80 && y >= 0 && y <= this.height) {
                    if (Party.critical(entry.getKey())) {
                        TacticalUi.corners(c, x - 8, y - 8, 17, 17, 5, -32135);
                    }

                    int half = this.textRenderer.getWidth(patch.name) / 2 + 4;
                    c.fill(x - half, y - 21, x + half, y - 8, -334685147);
                    c.drawCenteredTextWithShadow(this.textRenderer, patch.name, x, y - 18, -1050369);
                    c.fill(x - 5, y - 5, x + 6, y + 6, -15721434);
                    c.drawBorder(x - 5, y - 5, 11, 11, -8853054);
                    TacticalUi.face(c, entry.getKey(), x - 4, y - 4, 8);
                }
            }

            for (BlickClient.Ping ping : BlickClient.pings) {
                BlockPos pos = ping.pos();
                if (Math.abs(pos.getY() - this.layer) <= 3) {
                    int x = this.sx(pos.getX()) + this.scale / 2;
                    int y = this.sy(pos.getZ()) + this.scale / 2;
                    int color = 0xFF000000 | Wire.COLORS[ping.type()];
                    if (x >= left - 32 && x <= this.width + 32 && y >= 0 && y <= this.height) {
                        if (ping.target() != null) {
                            TacticalUi.pulse(c, ping, x, y, 30);
                            TacticalUi.corners(c, x - 10, y - 10, 21, 21, 6, -12430);
                        } else {
                            TacticalUi.pulse(c, ping, x, y, 30);
                            c.fill(x - 7, y - 7, x + 8, y + 8, -267379674);
                            c.drawBorder(x - 7, y - 7, 15, 15, color);
                            TacticalUi.glyph(c, ping.type(), x, y, 1, color);
                        }
                    }
                }
            }

            if (this.cursor != null) {
                int cursorX = this.sx(this.cursor.getX());
                int y = this.sy(this.cursor.getZ());
                c.drawBorder(cursorX - 1, y - 1, this.scale + 2, this.scale + 2, -12430);
                TacticalUi.corners(c, cursorX - 3, y - 3, this.scale + 6, this.scale + 6, 4, -12430);
            }

            if (!this.painting) {
                Atlas.legend(c, this.projection, left, this.width, this.height);
            }

            c.disableScissor();
            c.fill(left, 0, this.width, 25, -15721434);
            c.fill(left, 25, this.width, 26, -13613742);
            c.drawTextWithShadow(this.textRenderer, this.width - left < 250 ? "战术" : (this.quick ? "战术地图" : "共享视野"), left + 10, 9, -1050369);
            this.tools(c, mx, my);
            String elevation = "Y " + (this.layer - 3) + " ~ " + (this.layer + 3);
            if (this.textRenderer.getWidth(elevation) > (this.width - left - 98) / 2 - 10) {
                elevation = "Y " + this.layer;
            }

            c.drawTextWithShadow(this.textRenderer, elevation, this.width - 10 - this.textRenderer.getWidth(elevation), 9, -6178618);
            if (this.gesture.active()) {
                this.gesture.render(c, this.width, this.height, mx, my);
            } else {
                int center = (this.width + left) / 2;
                String coords = this.cursor == null
                    ? (this.patches.isEmpty() ? "正在接收视野…" : "视野外")
                    : "X " + this.cursor.getX() + "   Y " + this.cursor.getY() + "   Z " + this.cursor.getZ();
                if (mx < left && this.rowAt(my) != null) {
                    coords = "右键跟踪  ·  15 秒";
                }

                if (this.painting) {
                    coords = "绘制中   " + Atlas.length(this.draft) + "m   ·   松开发送";
                }

                if (Util.getMeasuringTimeMs() < this.noticeUntil) {
                    coords = this.notice;
                }

                coords = this.textRenderer.trimToWidth(coords, this.width - left - 20);
                int half = this.textRenderer.getWidth(coords) / 2 + 7;
                c.fill(center - half, this.height - 47, center + half, this.height - 30, -519367137);
                c.drawCenteredTextWithShadow(this.textRenderer, coords, center, this.height - 42, this.cursor == null ? -6178618 : -12430);
                c.fill(0, this.height - 24, this.width, this.height, -15721434);
                c.fill(0, this.height - 24, this.width, this.height - 23, -13613742);
                if (!this.pen && !this.painting) {
                    int k = TacticalUi.key(c, BlickClient.signal.getBoundKeyLocalizedText().getString(), 8, this.height - 18);
                    c.drawTextWithShadow(this.textRenderer, "按住发信号", k, this.height - 15, -1050369);
                    k = TacticalUi.key(c, "Tab", k + 56, this.height - 18);
                    c.drawTextWithShadow(this.textRenderer, "切换玩家", k, this.height - 15, -1050369);
                    String help = this.quick ? "右键队友跟踪   滚轮缩放   Shift + 滚轮调高度" : "拖动平移   滚轮调高度";
                    if (this.textRenderer.getWidth(help) > this.width - k - 60) {
                        help = this.quick ? "滚轮缩放" : "滚轮调高度";
                    }

                    c.drawTextWithShadow(this.textRenderer, help, this.width - 9 - this.textRenderer.getWidth(help), this.height - 15, -6178618);
                    this.gesture.render(c, this.width, this.height, mx, my);
                } else {
                    c.drawCenteredTextWithShadow(this.textRenderer, "左键拖绘    右键取消    退格撤回    F 退出", this.width / 2, this.height - 15, -8853054);
                }
            }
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
        this.consumed = false;
        if (this.replay != null) {
            if (button == 0) {
                this.replay.click(x, y, this.width, this.height);
            }

            return true;
        } else {
            if (this.gesture.active()) {
                return true;
            }

            if (this.painting && button == 1) {
                this.cancelStroke();
                this.consumed = true;
                return true;
            }

            if (y >= 4.0 && y <= 22.0 && button == 0 && x >= this.toolbar() && x < this.toolbar() + 98) {
                this.consumed = true;
                if (x < this.toolbar() + 49) {
                    this.pen = !this.pen;
                } else {
                    this.replay();
                }

                return true;
            } else if (x < this.rail() && button == 1) {
                UUID id = this.rowAt(y);
                if (id != null) {
                    Atlas.track(id);
                    this.note("跟踪  ·  " + BlickClient.name(this.client, id));
                }

                this.consumed = true;
                return true;
            } else if (button == 0 && (this.pen || hasShiftDown()) && x >= this.rail()) {
                this.emergency = null;
                this.follow = false;
                this.painting = true;
                this.draft.clear();
                this.extend(x, y);
                return true;
            } else if (BlickClient.signal.matchesMouse(button)) {
                this.gesture.begin(this.cursor, this.mouseX, this.mouseY);
                return true;
            } else {
                this.startX = x;
                this.startY = y;
                this.dragged = false;
                return true;
            }
        }
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (this.replay != null) {
            this.replay.drag(x, this.width);
            return true;
        }

        if (this.consumed) {
            return true;
        }

        if (this.painting) {
            this.extend(x, y);
            return true;
        }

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

        if (this.replay != null) {
            this.replay.release();
            return true;
        }

        if (this.consumed) {
            this.consumed = false;
            return true;
        }

        if (this.painting && button == 0) {
            this.extend(x, y);
            if (this.draft.size() > 1) {
                Atlas.send(this.draft);
            } else {
                this.note("请在可见方块上拖动");
            }

            this.cancelStroke();
            return true;
        } else {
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
    }

    @Override
    public boolean mouseScrolled(double x, double y, double direction) {
        if (this.replay == null && !this.painting) {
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
        } else {
            return true;
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (this.replay != null) {
            if (key == 256) {
                this.replay = null;
            } else if (key == 67) {
                this.replay();
            } else if (key == 32) {
                this.replay.toggle();
            }

            return true;
        } else {
            if (!this.gesture.active()) {
                if (key == 70) {
                    this.cancelStroke();
                    this.pen = !this.pen;
                    return true;
                }

                if (key == 67) {
                    this.replay();
                    return true;
                }

                if (key == 259) {
                    this.cancelStroke();
                    if (Atlas.hasRoute(this.client.player.getUuid())) {
                        Atlas.send(List.of());
                    }

                    return true;
                }

                if (key == 256 && (this.painting || this.pen)) {
                    this.cancelStroke();
                    this.pen = false;
                    return true;
                }

                if (this.painting) {
                    return true;
                }
            }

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
