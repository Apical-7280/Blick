package dev.blick;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;

final class HealthRelay {
    private static final Map<UUID, HealthRelay.Sample> previous = new HashMap<>();

    static void forget(UUID id) {
        previous.remove(id);
    }

    static void clear() {
        previous.clear();
    }

    static void tick(MinecraftServer server) {
        int tick = server.getTicks();

        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            UUID id = p.getUuid();
            HealthRelay.Sample s = previous.get(id);
            if (p.isSpectator()) {
                forget(id);
            } else if (s != null && s.world == p.getServerWorld() && !(s.hp <= 0.0F)) {
                float hp = p.getHealth();
                float max = p.getMaxHealth();
                float loss = s.hp - hp;
                boolean urgent = s.hp > max * 0.3F && hp <= max * 0.3F;
                s.hp = hp;
                if (loss > 0.0F) {
                    s.pending += loss;
                }

                if (hp >= max && loss <= 0.0F) {
                    s.pending = 0.0F;
                }

                if (!(s.pending <= 0.0F) && (s.next <= tick || urgent || !(hp > 0.0F))) {
                    for (ServerPlayerEntity other : s.world.getPlayers()) {
                        if (other != p
                            && ServerPlayNetworking.canSend(other, Wire.HURT)
                            && (p.getScoreboardTeam() == null && other.getScoreboardTeam() == null || p.isTeammate(other))) {
                            PacketByteBuf out = PacketByteBufs.create();
                            out.writeUuid(id);
                            out.writeFloat(hp);
                            out.writeFloat(max);
                            out.writeFloat(s.pending);
                            ServerPlayNetworking.send(other, Wire.HURT, out);
                        }
                    }

                    s.pending = 0.0F;
                    s.next = tick + 8;
                }
            } else if (p.getHealth() > 0.0F) {
                previous.put(id, new HealthRelay.Sample(p));
            }
        }
    }

    private static final class Sample {
        final ServerWorld world;
        float hp;
        float pending;
        int next;

        Sample(ServerPlayerEntity player) {
            this.world = player.getServerWorld();
            this.hp = player.getHealth();
        }
    }
}
