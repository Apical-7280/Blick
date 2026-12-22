package dev.blick;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;

final class PartyRelay {
    private static final Map<UUID, Integer> modes = new HashMap<>();
    private static final Map<UUID, PartyRelay.Scope> scopes = new HashMap<>();
    private static final Map<Long, PartyRelay.Signal> signals = new HashMap<>();
    private static long serial;
    private static boolean dirty;

    static boolean together(ServerPlayerEntity a, ServerPlayerEntity b) {
        if (a == b) {
            return true;
        }

        if (a.getWorld() == b.getWorld() && !a.isSpectator() && !b.isSpectator()) {
            int ma = modes.getOrDefault(a.getUuid(), 2);
            int mb = modes.getOrDefault(b.getUuid(), 2);
            if (ma == 2 || mb == 2) {
                return false;
            } else {
                return a.getScoreboardTeam() == null && b.getScoreboardTeam() == null ? ma == 0 && mb == 0 : a.isTeammate(b);
            }
        } else {
            return false;
        }
    }

    static void register() {
        ServerPlayNetworking.registerGlobalReceiver(Wire.SHARE, (server, p, h, b, r) -> {
            if (b.readableBytes() == 1) {
                int value = b.readUnsignedByte();
                if (value <= 2) {
                    server.execute(() -> {
                        if (server.getPlayerManager().getPlayer(p.getUuid()) == p) {
                            modes.put(p.getUuid(), value);
                        }
                    });
                }
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.REPLY, (server, p, h, b, r) -> {
            if (b.readableBytes() == 9) {
                long seq = b.readLong();
                int kind = b.readUnsignedByte();
                if (kind <= 1) {
                    server.execute(() -> respond(server, p, seq, kind));
                }
            }
        });
    }

    static void signal(ServerPlayerEntity sender, int type, BlockPos pos) {
        long seq = ++serial;
        Set<UUID> audience = new HashSet<>();

        for (ServerPlayerEntity receiver : sender.getServerWorld().getPlayers()) {
            if (together(sender, receiver) && ServerPlayNetworking.canSend(receiver, Wire.SIGNAL)) {
                audience.add(receiver.getUuid());
                PacketByteBuf out = PacketByteBufs.create();
                out.writeLong(seq);
                out.writeUuid(sender.getUuid());
                out.writeByte(type);
                out.writeBlockPos(pos);
                out.writeString(sender.getGameProfile().getName());
                ServerPlayNetworking.send(receiver, Wire.SIGNAL, out);
            }
        }

        signals.put(seq, new PartyRelay.Signal(sender.getUuid(), Util.getMeasuringTimeMs() + 5500L, audience, new HashSet<>()));
    }

    private static void respond(MinecraftServer server, ServerPlayerEntity player, long seq, int kind) {
        PartyRelay.Signal s = signals.get(seq);
        UUID id = player.getUuid();
        if (s != null && s.expires > Util.getMeasuringTimeMs() && !s.author.equals(id) && s.audience.contains(id)) {
            ServerPlayerEntity author = server.getPlayerManager().getPlayer(s.author);
            if (author != null && together(player, author) && s.answered.add(id)) {
                for (UUID viewer : s.audience) {
                    ServerPlayerEntity p = server.getPlayerManager().getPlayer(viewer);
                    if (p != null && together(author, p) && together(player, p) && ServerPlayNetworking.canSend(p, Wire.REPLY)) {
                        PacketByteBuf out = PacketByteBufs.create();
                        out.writeLong(seq);
                        out.writeUuid(id);
                        out.writeByte(kind);
                        ServerPlayNetworking.send(p, Wire.REPLY, out);
                    }
                }
            }
        }
    }

    private static void invalidate(UUID id) {
        dirty = true;
        signals.values().removeIf(sx -> sx.author.equals(id));

        for (PartyRelay.Signal s : signals.values()) {
            s.audience.remove(id);
        }

        HealthRelay.forget(id);
    }

    static void tick(MinecraftServer server) {
        long now = Util.getMeasuringTimeMs();
        signals.values().removeIf(s -> s.expires <= now);

        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            UUID id = p.getUuid();
            PartyRelay.Scope next = new PartyRelay.Scope(p.getWorld().getRegistryKey(), p.getScoreboardTeam(), p.isSpectator(), modes.getOrDefault(id, -1));
            if (!next.equals(scopes.put(id, next))) {
                invalidate(id);
            }
        }

        if (dirty || server.getTicks() % 10 == 0) {
            dirty = false;

            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                if (ServerPlayNetworking.canSend(p, Wire.PARTY)) {
                    List<ServerPlayerEntity> group = p.getServerWorld().getPlayers().stream().filter(o -> o != p && together(p, o)).limit(256L).toList();
                    PacketByteBuf out = PacketByteBufs.create();
                    out.writeString(p.getScoreboardTeam() == null ? "" : p.getScoreboardTeam().getName());
                    out.writeVarInt(group.size());

                    for (ServerPlayerEntity ally : group) {
                        out.writeUuid(ally.getUuid());
                        out.writeFloat(ally.getHealth());
                        out.writeFloat(ally.getMaxHealth());
                        out.writeVarInt(Math.round(p.distanceTo(ally)));
                    }

                    ServerPlayNetworking.send(p, Wire.PARTY, out);
                }
            }
        }
    }

    static void forget(UUID id) {
        invalidate(id);
        scopes.remove(id);
        modes.remove(id);
    }

    static void clear() {
        scopes.clear();
        modes.clear();
        signals.clear();
        dirty = false;
    }

    private record Scope(Object dimension, Object team, boolean spectator, int mode) {
    }

    private record Signal(UUID author, long expires, Set<UUID> audience, Set<UUID> answered) {
    }
}
