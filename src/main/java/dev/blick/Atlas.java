package dev.blick;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;

final class Atlas {
    private static final Map<UUID, Deque<Atlas.Sample>> trails = new HashMap<>();
    private static final Map<UUID, Atlas.Route> routes = new LinkedHashMap<>();
    private static final Deque<Atlas.Fall> falls = new ArrayDeque<>();
    private static long nextSelf;
    static final int CORAL = -32135;
    static final int CYAN = -8003585;

    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(Wire.ROUTE, (mc, h, b, r) -> {
            if (b.readableBytes() >= 17) {
                UUID id = b.readUuid();
                int count = b.readUnsignedByte();
                if (count != 1 && count <= 24 && b.readableBytes() == count * 8) {
                    List<BlockPos> nodes = new ArrayList<>();

                    for (int i = 0; i < count; i++) {
                        nodes.add(b.readBlockPos());
                    }

                    mc.execute(() -> {
                        if (mc.getNetworkHandler() == h && Party.allowed(mc, id)) {
                            routes.remove(id);
                            if (!nodes.isEmpty()) {
                                routes.put(id, new Atlas.Route(List.copyOf(nodes), Util.getMeasuringTimeMs() + 45000L));
                                Feedback.ping(2);
                            }

                            String who = mc.player.getUuid().equals(id) ? "你" : BlickClient.name(mc, id);
                            BlickClient.hint(mc, who + (nodes.isEmpty() ? "已撤回路线" : "分享了路线  ·  " + length(nodes) + "m"));
                        }
                    });
                }
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.FALL, (mc, h, b, r) -> {
            if (b.readableBytes() == 24) {
                UUID id = b.readUuid();
                BlockPos end = b.readBlockPos();
                mc.execute(() -> {
                    if (mc.getNetworkHandler() == h && Party.allowed(mc, id)) {
                        sample(id, end);
                        List<Atlas.Sample> path = List.copyOf(trails.remove(id));
                        Atlas.Fall fall = new Atlas.Fall(id, path, path.get(path.size() - 1).at);
                        falls.addFirst(fall);

                        while (falls.size() > 6) {
                            falls.removeLast();
                        }

                        if (!mc.player.getUuid().equals(id)) {
                            BlickClient.hint(mc, BlickClient.name(mc, id) + " 倒下了  ·  战术地图按 C 回看");
                        }

                        BlickClient.pings.removeIf(p -> id.equals(p.target()));
                    }
                });
            }
        });
    }

    static void sample(UUID id, BlockPos pos) {
        long now = Util.getMeasuringTimeMs();
        Deque<Atlas.Sample> path = trails.computeIfAbsent(id, k -> new ArrayDeque<>());
        if (!path.isEmpty() && (path.getLast().pos.getSquaredDistance(pos) > 576.0 || now - path.getLast().at > 3000L)) {
            path.clear();
        }

        path.addLast(new Atlas.Sample(pos, now));

        while (path.size() > 40 || path.getFirst().at < now - 16000L) {
            path.removeFirst();
        }
    }

    static void tick(MinecraftClient mc) {
        long now = Util.getMeasuringTimeMs();
        if (now >= nextSelf && mc.player.isAlive()) {
            sample(mc.player.getUuid(), mc.player.getBlockPos());
            nextSelf = now + 500L;
        }

        routes.values().removeIf(r -> r.expires <= now);
        falls.removeIf(f -> now - f.at > 120000L);
    }

    static void prune(MinecraftClient mc) {
        trails.keySet().removeIf(id -> !Party.allowed(mc, id));
        routes.keySet().removeIf(id -> !Party.allowed(mc, id));
        falls.removeIf(f -> !Party.allowed(mc, f.owner));
    }

    static void reset() {
        trails.clear();
        routes.clear();
        falls.clear();
        nextSelf = 0L;
    }

    static boolean hasRoute(UUID id) {
        return routes.containsKey(id);
    }

    static boolean valid(Atlas.Fall f) {
        return falls.contains(f);
    }

    static Atlas.Fall next(Atlas.Fall f) {
        if (f == null) {
            return falls.peekFirst();
        }

        Iterator<Atlas.Fall> it = falls.iterator();

        while (it.hasNext()) {
            if (it.next() == f) {
                return it.hasNext() ? it.next() : falls.peekFirst();
            }
        }

        return falls.peekFirst();
    }

    static void track(UUID id) {
        if (ClientPlayNetworking.canSend(Wire.TRACK)) {
            PacketByteBuf out = PacketByteBufs.create();
            out.writeUuid(id);
            ClientPlayNetworking.send(Wire.TRACK, out);
        }
    }

    static void send(List<BlockPos> nodes) {
        if (ClientPlayNetworking.canSend(Wire.ROUTE)) {
            PacketByteBuf out = PacketByteBufs.create();
            out.writeByte(nodes.size());

            for (BlockPos node : nodes) {
                out.writeBlockPos(node);
            }

            ClientPlayNetworking.send(Wire.ROUTE, out);
        }
    }

    static int length(List<BlockPos> path) {
        double d = 0.0;

        for (int i = 1; i < path.size(); i++) {
            d += Math.sqrt(path.get(i - 1).getSquaredDistance(path.get(i)));
        }

        return (int)Math.round(d);
    }

    static void line(DrawContext c, int x, int y, int u, int v, int size, int color) {
        int length = (int)Math.round(Math.hypot(u - x, v - y));
        if (length >= 1 && length <= 4096) {
            MatrixStack m = c.getMatrices();
            m.push();
            m.translate(x + 0.5, y + 0.5, 0.0);
            m.multiply(RotationAxis.POSITIVE_Z.rotation((float)Math.atan2(v - y, u - x)));
            c.fill(0, -size / 2, length, size - size / 2, color);
            m.pop();
        }
    }

    static void render(DrawContext c, Atlas.Projection map, List<BlockPos> draft) {
        MinecraftClient mc = MinecraftClient.getInstance();
        UUID self = mc.player.getUuid();
        long now = Util.getMeasuringTimeMs();

        for (Entry<UUID, Deque<Atlas.Sample>> entry : trails.entrySet()) {
            int color = entry.getKey().equals(self) ? -8003585 : -8853054;
            Atlas.Sample prev = null;

            for (Atlas.Sample s : entry.getValue()) {
                if (map.visible(s.pos) && now - s.at <= 16000L) {
                    if (prev != null && !s.pos.equals(prev.pos)) {
                        int x = map.x(prev.pos);
                        int y = map.y(prev.pos);
                        int u = map.x(s.pos);
                        int v = map.y(s.pos);
                        line(c, x, y, u, v, 4, -1878320862);
                        int alpha = (int)(68.0 + 187.0 * (1.0 - (now - s.at) / 16000.0));
                        line(c, x, y, u, v, 2, alpha << 24 | color & 16777215);
                        c.fill(x - 1, y - 1, x + 2, y + 2, -1050369);
                    }

                    prev = s;
                } else {
                    prev = null;
                }
            }
        }

        for (Entry<UUID, Atlas.Route> e : routes.entrySet()) {
            boolean own = self.equals(e.getKey());
            if (!own || draft.isEmpty()) {
                Atlas.Route r = e.getValue();
                route(c, map, r.nodes, own ? -12430 : -8003585);
            }
        }

        if (!draft.isEmpty()) {
            route(c, map, draft, -8853054);
        }

        for (Atlas.Fall f : falls) {
            if (map.visible(f.end())) {
                cross(c, map.x(f.end()), map.y(f.end()));
            }
        }
    }

    static void cross(DrawContext c, int x, int y) {
        c.fill(x - 6, y - 6, x + 7, y + 7, -15721434);
        TacticalUi.corners(c, x - 6, y - 6, 13, 13, 4, -32135);

        for (int i = -3; i <= 3; i++) {
            c.fill(x + i - 1, y + i, x + i + 2, y + i + 1, -32135);
            c.fill(x + i - 1, y - i, x + i + 2, y - i + 1, -32135);
        }
    }

    private static void route(DrawContext c, Atlas.Projection map, List<BlockPos> nodes, int ink) {
        BlockPos prev = null;
        double drift = Feedback.reducedMotion ? 0.0 : Util.getMeasuringTimeMs() % 1200L / 1200.0;
        double offset = 0.0;

        for (BlockPos p : nodes) {
            if (!map.visible(p)) {
                prev = null;
            } else {
                int x = map.x(p);
                int y = map.y(p);
                if (prev != null) {
                    int u = map.x(prev);
                    int v = map.y(prev);
                    double d = Math.hypot(x - u, y - v);
                    line(c, u, v, x, y, 7, 1426724896);
                    line(c, u, v, x, y, 5, -15721434);
                    line(c, u, v, x, y, 3, ink);

                    for (double t = (drift * 20.0 + 20.0 - offset % 20.0) % 20.0; t < d && d < 4096.0; t += 20.0) {
                        int a = (int)Math.round(u + t * (x - u) / d);
                        int b = (int)Math.round(v + t * (y - v) / d);
                        c.fill(a - 1, b - 1, a + 2, b + 2, -1050369);
                    }

                    offset += d;
                } else {
                    c.fill(x - 4, y - 4, x + 5, y + 5, -15721434);
                    c.drawBorder(x - 3, y - 3, 7, 7, ink);
                }

                prev = p;
            }
        }

        if (prev != null) {
            int x = map.x(prev);
            int y = map.y(prev);
            c.fill(x - 2, y - 15, x + 2, y + 2, -15721434);
            c.fill(x - 1, y - 14, x + 1, y + 1, -1050369);

            for (int i = 0; i < 8; i++) {
                c.fill(x + 1 + i, y - 14 + i / 2, x + 2 + i, y - 6 - i / 2, ink);
            }
        }
    }

    static void legend(DrawContext c, Atlas.Projection map, int left, int width, int height) {
        MinecraftClient mc = MinecraftClient.getInstance();
        TextRenderer font = mc.textRenderer;
        int top = 33;
        long now = Util.getMeasuringTimeMs();

        for (Entry<UUID, Atlas.Route> e : routes.entrySet()) {
            Atlas.Route r = e.getValue();
            if (!r.nodes.stream().noneMatch(p -> map.visible(p) && map.x(p) >= left && map.x(p) < width && map.y(p) >= 30 && map.y(p) < height - 30)) {
                boolean own = mc.player.getUuid().equals(e.getKey());
                int ink = own ? -12430 : -8003585;
                String who = own ? "我的路线" : BlickClient.name(mc, e.getKey());
                String tag = font.trimToWidth(who, 64) + "   " + length(r.nodes) + "m  ·  " + Math.max(0L, (r.expires - now + 999L) / 1000L) + "s";
                int x = left + 9;
                int w = font.getWidth(tag) + 29;
                c.fill(x, top, x + w, top + 19, -317974237);
                c.fill(x, top + 18, x + (int)(w * MathHelper.clamp((float)(r.expires - now) / 45000.0F, 0.0F, 1.0F)), top + 19, ink);
                c.fill(x + 7, top + 5, x + 8, top + 14, -1050369);

                for (int i = 0; i < 6; i++) {
                    c.fill(x + 8 + i, top + 5 + i / 2, x + 9 + i, top + 11 - i / 2, ink);
                }

                c.drawTextWithShadow(font, tag, x + 20, top + 5, ink);
                top += 22;
                if (top >= 80) {
                    return;
                }
            }
        }
    }

    record Fall(UUID owner, List<Atlas.Sample> path, long at) {
        BlockPos end() {
            return this.path.get(this.path.size() - 1).pos;
        }

        long span() {
            return Math.max(1L, this.at - this.path.get(0).at);
        }
    }

    interface Projection {
        int x(BlockPos var1);

        int y(BlockPos var1);

        boolean visible(BlockPos var1);
    }

    record Route(List<BlockPos> nodes, long expires) {
    }

    record Sample(BlockPos pos, long at) {
    }
}
