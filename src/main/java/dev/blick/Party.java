package dev.blick;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;

final class Party {
    private static Map<UUID, Party.Member> members = Map.of();
    static String team = "";
    private static int announced = -1;
    private static long lastUpdate;

    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(Wire.PARTY, (mc, handler, b, reply) -> {
            String label = b.readString(64);
            int count = b.readVarInt();
            if (count >= 0 && count <= 256) {
                Map<UUID, Party.Member> next = new LinkedHashMap<>();

                for (int i = 0; i < count; i++) {
                    UUID id = b.readUuid();
                    float hp = b.readFloat();
                    float max = b.readFloat();
                    int distance = b.readVarInt();
                    BlockPos pos = b.readBlockPos();
                    if (Float.isFinite(hp + max) && hp >= 0.0F && max > 0.0F && distance >= 0) {
                        next.put(id, new Party.Member(id, Math.min(hp, max), max, distance, pos));
                    }
                }

                mc.execute(() -> {
                    if (mc.player != null && handler == mc.getNetworkHandler()) {
                        team = label;
                        lastUpdate = Util.getMeasuringTimeMs();
                        replace(mc, Feedback.sharing != 2 && (Feedback.sharing != 1 || !team.isEmpty()) ? next : Map.of());
                    }
                });
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.REPLY, (mc, handler, b, reply) -> {
            if (b.readableBytes() == 25) {
                long seq = b.readLong();
                UUID id = b.readUuid();
                int kind = b.readUnsignedByte();
                mc.execute(() -> {
                    if (kind <= 1 && handler == mc.getNetworkHandler() && allowed(mc, id)) {
                        for (BlickClient.Ping ping : BlickClient.pings) {
                            if (ping.seq() == seq) {
                                ping.answers().put(id, kind);
                                if (ping.owner().equals(mc.player.getUuid())) {
                                    Feedback.ping(15);
                                }
                                break;
                            }
                        }
                    }
                });
            }
        });
    }

    static void tick(MinecraftClient mc) {
        if (announced != Feedback.sharing && ClientPlayNetworking.canSend(Wire.SHARE)) {
            PacketByteBuf out = PacketByteBufs.create();
            out.writeByte(Feedback.sharing);
            ClientPlayNetworking.send(Wire.SHARE, out);
            announced = Feedback.sharing;
            if (announced == 2 || announced == 1 && team.isEmpty()) {
                replace(mc, Map.of());
            }
        }

        if (!members.isEmpty() && Util.getMeasuringTimeMs() - lastUpdate > 4000L) {
            replace(mc, Map.of());
        }
    }

    static void reset() {
        members = Map.of();
        team = "";
        announced = -1;
        lastUpdate = 0L;
    }

    static boolean allowed(MinecraftClient mc, UUID id) {
        return mc.player != null && (mc.player.getUuid().equals(id) || members.containsKey(id));
    }

    static List<UUID> roster() {
        return members.values().stream().filter(m -> m.health > 0.0F).map(Party.Member::id).sorted().toList();
    }

    static BlockPos position(UUID id, BlockPos fallback) {
        Party.Member m = members.get(id);
        return m == null ? fallback : m.pos;
    }

    static float hp(UUID id) {
        Party.Member m = members.get(id);
        return m == null ? 0.0F : m.health / m.max;
    }

    static boolean critical(UUID id) {
        Party.Member m = members.get(id);
        return m != null && m.critical();
    }

    static int size() {
        return members.size();
    }

    private static void replace(MinecraftClient mc, Map<UUID, Party.Member> next) {
        boolean removed = !next.keySet().containsAll(members.keySet());
        members = next;

        for (Party.Member member : next.values()) {
            if (member.health > 0.0F) {
                Atlas.sample(member.id, member.pos);
            }
        }

        if (removed) {
            Atlas.prune(mc);
            LiveView.prune(mc);
            AllyAlerts.prune(mc);
            Emotes.prune(mc);
            BlickClient.pings.removeIf(p -> !allowed(mc, p.owner()) || p.target() != null && !allowed(mc, p.target()));

            for (BlickClient.Ping ping : BlickClient.pings) {
                ping.answers().keySet().removeIf(id -> !allowed(mc, id));
            }

            if (mc.currentScreen instanceof SightMap s) {
                s.prune();
            }

            if (mc.currentScreen instanceof CornerMap c) {
                c.prune();
            }

            XaeroBridge.prune(mc);
        }
    }

    static BlickClient.Ping incoming(MinecraftClient mc) {
        UUID self = mc.player.getUuid();

        for (int i = BlickClient.pings.size() - 1; i >= 0; i--) {
            BlickClient.Ping ping = BlickClient.pings.get(i);
            if (ping.expires() > Util.getMeasuringTimeMs() && !ping.owner().equals(self) && !ping.answers().containsKey(self)) {
                return ping;
            }
        }

        return null;
    }

    static void reply(MinecraftClient mc, boolean coming) {
        BlickClient.Ping ping = incoming(mc);
        if (ping == null) {
            BlickClient.hint(mc, "暂无待回应的队友信号");
        } else if (ClientPlayNetworking.canSend(Wire.REPLY)) {
            PacketByteBuf out = PacketByteBufs.create();
            out.writeLong(ping.seq());
            out.writeByte(coming ? 1 : 0);
            ClientPlayNetworking.send(Wire.REPLY, out);
        }
    }

    static String receipt(MinecraftClient mc, BlickClient.Ping ping) {
        if (ping.answers().isEmpty()) {
            return "";
        }

        Entry<UUID, Integer> latest = ping.answers().entrySet().stream().reduce((a, b) -> b).orElseThrow();
        String who = latest.getKey().equals(mc.player.getUuid()) ? "你" : BlickClient.name(mc, latest.getKey());
        return "  ·  " + who + (latest.getValue() == 1 ? "正赶来" : "已收到") + (ping.answers().size() > 1 ? "  共" + ping.answers().size() + "人回应" : "");
    }

    static void draw(DrawContext c, MinecraftClient mc, int w, int h, List<BlickClient.HudBox> occupied) {
        if (Feedback.roster && mc.currentScreen == null && !members.isEmpty()) {
            ArrayList<Party.Member> list = new ArrayList<>(members.values());
            list.sort(Comparator.<Party.Member>comparingInt(mx -> mx.health == 0.0F ? 2 : (mx.critical() ? 0 : 1)).thenComparing(Party.Member::id));
            int width = Math.min(115, w / 3);

            for (int rows = Math.min(4, list.size()); rows >= 1; rows--) {
                int height = 19 + rows * 23;
                BlickClient.HudBox spot = HudLayout.locate(HudLayout.Part.ROSTER, w, h, width, height, occupied);
                if (spot != null) {
                    int x = spot.left();
                    int y = spot.top();
                    occupied.add(new BlickClient.HudBox(x - 2, y - 2, x + width + 2, y + height + 2));
                    c.fill(x, y, x + width, y + height, -451929050);
                    c.fill(x, y, x + width, y + 17, -232507066);
                    c.fill(x, y, x + 2, y + 17, -8853054);
                    c.drawTextWithShadow(mc.textRenderer, "队友", x + 7, y + 4, -1050369);
                    String count = rows < list.size() ? rows + " / " + list.size() : list.size() + " 人";
                    c.drawTextWithShadow(mc.textRenderer, count, x + width - 6 - mc.textRenderer.getWidth(count), y + 4, -6178618);

                    for (int i = 0; i < rows; i++) {
                        Party.Member m = list.get(i);
                        int top = y + 18 + i * 23;
                        boolean active = m.id.equals(LiveView.watching);
                        if (active) {
                            c.fill(x + 1, top, x + width - 1, top + 22, -14663107);
                        }

                        TacticalUi.face(c, m.id, x + 5, top + 4, 14);
                        String dist = m.health == 0.0F ? "倒下" : m.distance + "m";
                        int right = x + width - 6;
                        int left = x + 24;
                        int dx = right - mc.textRenderer.getWidth(dist);
                        int color = m.critical() ? -35221 : -8853054;
                        c.drawTextWithShadow(mc.textRenderer, mc.textRenderer.trimToWidth(BlickClient.name(mc, m.id), dx - left - 4), left, top + 3, -1050369);
                        c.drawTextWithShadow(mc.textRenderer, dist, dx, top + 3, m.critical() ? color : -6178618);
                        c.fill(left, top + 15, right, top + 18, -13613742);
                        c.fill(left, top + 15, left + Math.round((right - left) * m.health / m.max), top + 18, color);
                    }

                    return;
                }
            }
        }
    }

    record Member(UUID id, float health, float max, int distance, BlockPos pos) {
        boolean critical() {
            return this.health <= this.max * 0.3F;
        }
    }
}
