package dev.blick;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Util;

/** One capture request per broadcaster per tick, shared by all interested viewers. */
final class VideoRelay {
    private record Demand(UUID source, long token) {}
    private record Batch(UUID source, long started, Map<UUID,Long> viewers) {}
    private static final Map<UUID,Demand> demands = new HashMap<>();
    private static final Map<Long,Batch> batches = new LinkedHashMap<>();
    private static long serial;

    static void register(Map<UUID, UUID> subscriptions) {
        ServerPlayNetworking.registerGlobalReceiver(Wire.DEMAND, (server, viewer, handler, buf, reply) -> {
            if (buf.readableBytes()!=8) return;
            long token = buf.readLong();
            server.execute(() -> {
                UUID source = subscriptions.get(viewer.getUuid());
                if (source != null) demands.put(viewer.getUuid(), new Demand(source,token));
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.FRAME, (server, sender, handler, buf, reply) -> {
            if (buf.readableBytes()<8) return;
            long seq = buf.readLong();
            VideoFrame frame = VideoFrame.read(buf);
            if (frame != null) server.execute(() -> {
                Batch batch = batches.get(seq);
                if (batch==null || !batch.source.equals(sender.getUuid())) return;
                batches.remove(seq);
                if (Util.getMeasuringTimeMs()-batch.started > Wire.MAX_AGE_MS) return;
                batch.viewers.forEach((id, token) -> {
                    ServerPlayerEntity viewer = server.getPlayerManager().getPlayer(id);
                    if (viewer==null || !PartyRelay.together(viewer,sender)
                            || !sender.getUuid().equals(subscriptions.get(id))) return;
                    var out = PacketByteBufs.create();
                    out.writeUuid(sender.getUuid()); out.writeLong(token); frame.write(out);
                    ServerPlayNetworking.send(viewer, Wire.FRAME, out);
                });
            });
        });
    }

    static void tick(MinecraftServer server, Map<UUID,UUID> subscriptions) {
        long now = Util.getMeasuringTimeMs();
        batches.values().removeIf(b -> now-b.started > Wire.MAX_AGE_MS);
        if (demands.isEmpty()) return;
        Map<UUID,Map<UUID,Long>> groups = new HashMap<>();
        demands.forEach((viewer,d) -> {
            if (d.source.equals(subscriptions.get(viewer)))
                groups.computeIfAbsent(d.source, key -> new HashMap<>()).put(viewer,d.token);
        });
        demands.clear();
        groups.forEach((id, viewers) -> {
            var source = server.getPlayerManager().getPlayer(id);
            if (source==null || !ServerPlayNetworking.canSend(source,Wire.CAPTURE)) return;
            long seq = ++serial;
            batches.put(seq, new Batch(id,now,viewers));
            var out = PacketByteBufs.create(); out.writeLong(seq);
            ServerPlayNetworking.send(source, Wire.CAPTURE, out);
        });
    }

    static void clear() { demands.clear(); batches.clear(); }
}
