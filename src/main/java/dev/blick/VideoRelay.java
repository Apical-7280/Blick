package dev.blick;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Util;

final class VideoRelay {
    private static final Map<UUID, VideoRelay.Demand> demands = new HashMap<>();
    private static final Map<Long, VideoRelay.Batch> batches = new LinkedHashMap<>();
    private static long serial;

    static void register(Map<UUID, UUID> subscriptions) {
        ServerPlayNetworking.registerGlobalReceiver(Wire.DEMAND, (server, viewer, handler, buf, reply) -> {
            if (buf.readableBytes() == 8) {
                long token = buf.readLong();
                server.execute(() -> {
                    UUID source = subscriptions.get(viewer.getUuid());
                    if (source != null) {
                        demands.put(viewer.getUuid(), new VideoRelay.Demand(source, token));
                    }
                });
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.FRAME, (server, sender, handler, buf, reply) -> {
            if (buf.readableBytes() >= 8) {
                long seq = buf.readLong();
                VideoFrame frame = VideoFrame.read(buf);
                if (frame != null) {
                    server.execute(() -> {
                        VideoRelay.Batch batch = batches.get(seq);
                        if (batch != null && batch.source.equals(sender.getUuid())) {
                            batches.remove(seq);
                            if (Util.getMeasuringTimeMs() - batch.started <= 750L) {
                                batch.viewers.forEach((id, token) -> {
                                    ServerPlayerEntity viewer = server.getPlayerManager().getPlayer(id);
                                    if (viewer != null && viewer.getWorld() == sender.getWorld() && sender.getUuid().equals(subscriptions.get(id))) {
                                        PacketByteBuf out = PacketByteBufs.create();
                                        out.writeUuid(sender.getUuid());
                                        out.writeLong(token);
                                        frame.write(out);
                                        ServerPlayNetworking.send(viewer, Wire.FRAME, out);
                                    }
                                });
                            }
                        }
                    });
                }
            }
        });
    }

    static void tick(MinecraftServer server, Map<UUID, UUID> subscriptions) {
        long now = Util.getMeasuringTimeMs();
        batches.values().removeIf(b -> now - b.started > 750L);
        if (!demands.isEmpty()) {
            Map<UUID, Map<UUID, Long>> groups = new HashMap<>();
            demands.forEach((viewer, d) -> {
                if (d.source.equals(subscriptions.get(viewer))) {
                    groups.computeIfAbsent(d.source, key -> new HashMap<>()).put(viewer, d.token);
                }
            });
            demands.clear();
            groups.forEach((id, viewers) -> {
                ServerPlayerEntity source = server.getPlayerManager().getPlayer(id);
                if (source != null && ServerPlayNetworking.canSend(source, Wire.CAPTURE)) {
                    long seq = ++serial;
                    batches.put(seq, new VideoRelay.Batch(id, now, (Map<UUID, Long>)viewers));
                    PacketByteBuf out = PacketByteBufs.create();
                    out.writeLong(seq);
                    ServerPlayNetworking.send(source, Wire.CAPTURE, out);
                }
            });
        }
    }

    static void clear() {
        demands.clear();
        batches.clear();
    }

    private record Batch(UUID source, long started, Map<UUID, Long> viewers) {
    }

    private record Demand(UUID source, long token) {
    }
}
