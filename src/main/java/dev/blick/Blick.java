package dev.blick;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult.Type;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.RaycastContext.FluidHandling;
import net.minecraft.world.RaycastContext.ShapeType;

public final class Blick implements ModInitializer {
    private static final Map<UUID, UUID> watching = new HashMap<>();
    private static final Set<UUID> mapReaders = new HashSet<>();
    private static final Set<UUID> broadcasters = new HashSet<>();
    private static final Map<UUID, Integer> lastSignal = new HashMap<>();
    private static final Map<UUID, Integer> lastEmote = new HashMap<>();
    private static int nextMapTick;
    private static final int[] MAP_PITCHES = new int[]{-70, -35, -10, 0, 5, 10, 15, 22, 30, 40, 52, 65, 78, 90};

    @Override
    public void onInitialize() {
        PartyRelay.register();
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayerEntity p) {
                for (ServerPlayerEntity viewer : p.getServerWorld().getPlayers()) {
                    if (PartyRelay.together(viewer, p) && ServerPlayNetworking.canSend(viewer, Wire.FALL)) {
                        PacketByteBuf out = PacketByteBufs.create();
                        out.writeUuid(p.getUuid());
                        out.writeBlockPos(p.getBlockPos());
                        ServerPlayNetworking.send(viewer, Wire.FALL, out);
                    }
                }
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.TRACK, (server, p, h, buf, r) -> {
            if (buf.readableBytes() == 16) {
                UUID id = buf.readUuid();
                server.execute(() -> {
                    ServerPlayerEntity target = server.getPlayerManager().getPlayer(id);
                    if (target != null && target.isAlive() && PartyRelay.together(p, target) && ready(lastSignal, p, 6)) {
                        PartyRelay.signal(p, 8, target.getBlockPos(), id);
                    }
                });
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(
            Wire.ROUTE,
            (server, p, h, buf, r) -> {
                if (buf.readableBytes() >= 1) {
                    int count = buf.readUnsignedByte();
                    if (count <= 24 && count != 1 && buf.readableBytes() == count * 8) {
                        List<BlockPos> points = new ArrayList<>();

                        for (int i = 0; i < count; i++) {
                            points.add(buf.readBlockPos());
                        }

                        server.execute(
                            () -> {
                                if (server.getPlayerManager().getPlayer(p.getUuid()) == p && ready(lastSignal, p, 6)) {
                                    ServerWorld world = p.getServerWorld();
                                    List<ServerPlayerEntity> allies = world.getPlayers().stream().filter(q -> PartyRelay.together(p, q)).toList();
                                    BlockPos prev = null;

                                    for (BlockPos node : points) {
                                        if (prev != null && prev.getSquaredDistance(node) > 144.0
                                            || !world.isChunkLoaded(node)
                                            || allies.stream().noneMatch(q -> sees(q, node))) {
                                            p.sendMessage(Text.literal("路线过长或离开了共享视野"), true);
                                            return;
                                        }

                                        prev = node;
                                    }

                                    for (ServerPlayerEntity ally : allies) {
                                        if (ServerPlayNetworking.canSend(ally, Wire.ROUTE)) {
                                            PacketByteBuf out = PacketByteBufs.create();
                                            out.writeUuid(p.getUuid());
                                            out.writeByte(count);

                                            for (BlockPos node : points) {
                                                out.writeBlockPos(node);
                                            }

                                            ServerPlayNetworking.send(ally, Wire.ROUTE, out);
                                        }
                                    }
                                }
                            }
                        );
                    }
                }
            }
        );
        VideoRelay.register(watching);
        ServerPlayNetworking.registerGlobalReceiver(
            Wire.WATCH,
            (server, player, handler, buf, reply) -> {
                UUID target = buf.readUuid();
                server.execute(
                    () -> {
                        if (player.getUuid().equals(target)) {
                            watching.remove(player.getUuid());
                        } else {
                            ServerPlayerEntity other = server.getPlayerManager().getPlayer(target);
                            if (other == null
                                || !PartyRelay.together(player, other)
                                || !other.isAlive()
                                || !player.isAlive()
                                || !ServerPlayNetworking.canSend(other, Wire.CAST)) {
                                stop(player);
                                return;
                            }

                            watching.put(player.getUuid(), target);
                        }

                        updateBroadcasters(server);
                    }
                );
            }
        );
        ServerPlayNetworking.registerGlobalReceiver(Wire.SIGNAL, (server, player, handler, buf, reply) -> {
            int type = buf.readUnsignedByte();
            BlockPos pos = buf.readBlockPos();
            server.execute(() -> {
                if (type < Wire.NAMES.length && ready(lastSignal, player, 6)) {
                    ServerWorld world = player.getServerWorld();
                    if (world.isChunkLoaded(pos) && !world.getPlayers().stream().noneMatch(p -> PartyRelay.together(player, p) && sees(p, pos))) {
                        PartyRelay.signal(player, type, pos, null);
                    } else {
                        player.sendMessage(Text.literal("此处已离开共享视野"), true);
                    }
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(
            Wire.EMOTE,
            (server, player, handler, buf, reply) -> {
                if (buf.readableBytes() == 4096) {
                    byte[] rgba = new byte[4096];
                    buf.readBytes(rgba);
                    server.execute(
                        () -> {
                            if (ready(lastEmote, player, 15)) {
                                for (ServerPlayerEntity receiver : player.getServerWorld().getPlayers()) {
                                    if (PartyRelay.together(player, receiver)
                                        && ServerPlayNetworking.canSend(receiver, Wire.EMOTE)
                                        && !(player.squaredDistanceTo(receiver) > 16384.0)) {
                                        PacketByteBuf out = PacketByteBufs.create();
                                        out.writeUuid(player.getUuid());
                                        out.writeBytes(rgba);
                                        ServerPlayNetworking.send(receiver, Wire.EMOTE, out);
                                    }
                                }
                            }
                        }
                    );
                }
            }
        );
        ServerPlayNetworking.registerGlobalReceiver(Wire.MAP, (server, player, handler, buf, reply) -> {
            boolean active = buf.readBoolean();
            server.execute(() -> {
                if (active && mapReaders.add(player.getUuid())) {
                    nextMapTick = Math.min(nextMapTick, server.getTicks() + 2);
                } else if (!active) {
                    mapReaders.remove(player.getUuid());
                }
            });
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            PartyRelay.tick(server);
            watching.entrySet().removeIf(e -> {
                ServerPlayerEntity watcher = server.getPlayerManager().getPlayer(e.getKey());
                ServerPlayerEntity target = server.getPlayerManager().getPlayer(e.getValue());
                if (watcher != null && target != null && PartyRelay.together(watcher, target) && watcher.isAlive() && target.isAlive()) {
                    return false;
                }

                if (watcher != null) {
                    ServerPlayNetworking.send(watcher, Wire.STOP, PacketByteBufs.empty());
                }

                return true;
            });
            updateBroadcasters(server);
            VideoRelay.tick(server, watching);
            HealthRelay.tick(server);
            if (!mapReaders.isEmpty() && server.getTicks() >= nextMapTick) {
                nextMapTick = server.getTicks() + 20;

                for (ServerWorld world : server.getWorlds()) {
                    sendMap(world);
                }
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            UUID id = handler.player.getUuid();
            watching.remove(id);
            broadcasters.remove(id);
            mapReaders.remove(id);
            PartyRelay.forget(id);
            lastSignal.remove(id);
            lastEmote.remove(id);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            watching.clear();
            broadcasters.clear();
            mapReaders.clear();
            nextMapTick = 0;
            PartyRelay.clear();
            HealthRelay.clear();
            VideoRelay.clear();
            lastSignal.clear();
            lastEmote.clear();
        });
    }

    private static void stop(ServerPlayerEntity player) {
        watching.remove(player.getUuid());
        ServerPlayNetworking.send(player, Wire.STOP, PacketByteBufs.empty());
    }

    private static void updateBroadcasters(MinecraftServer server) {
        Set<UUID> needed = new HashSet<>(watching.values());
        if (!needed.equals(broadcasters)) {
            Set<UUID> changed = new HashSet<>(broadcasters);
            changed.addAll(needed);

            for (UUID id : changed) {
                if (needed.contains(id) != broadcasters.contains(id)) {
                    ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
                    if (player != null) {
                        PacketByteBuf out = PacketByteBufs.create();
                        out.writeBoolean(needed.contains(id));
                        ServerPlayNetworking.send(player, Wire.CAST, out);
                    }
                }
            }

            broadcasters.clear();
            broadcasters.addAll(needed);
        }
    }

    private static boolean ready(Map<UUID, Integer> last, ServerPlayerEntity p, int delay) {
        int now = p.getServer().getTicks();
        Integer previous = last.get(p.getUuid());
        if (previous != null && now - previous < delay) {
            return false;
        }

        last.put(p.getUuid(), now);
        return true;
    }

    static boolean sees(ServerPlayerEntity p, BlockPos pos) {
        Vec3d center = Vec3d.ofCenter(pos);
        if (p.getEyePos().squaredDistanceTo(center) > 4096.0) {
            return false;
        }

        if (p.getWorld().getBlockState(pos).isAir()) {
            return false;
        }

        for (Direction side : Direction.values()) {
            Vec3d face = center.add(side.getOffsetX() * 0.49, side.getOffsetY() * 0.49, side.getOffsetZ() * 0.49);
            BlockHitResult hit = p.getWorld().raycast(new RaycastContext(p.getEyePos(), face, ShapeType.OUTLINE, FluidHandling.ANY, p));
            if (hit.getType() == Type.BLOCK && hit.getBlockPos().equals(pos)) {
                return true;
            }
        }

        return false;
    }

    private static void sample(ServerPlayerEntity source, Vec3d eye, Vec3d end, Map<BlockPos, Blick.Tile> tiles) {
        ServerWorld world = source.getServerWorld();
        BlockHitResult hit = world.raycast(new RaycastContext(eye, end, ShapeType.OUTLINE, FluidHandling.ANY, source));
        if (hit.getType() == Type.BLOCK) {
            BlockPos pos = hit.getBlockPos();
            if (!tiles.containsKey(pos)) {
                int color = world.getBlockState(pos).getMapColor(world, pos).color;
                tiles.put(pos, new Blick.Tile(pos, color == 0 ? 8885404 : color));
            }
        }
    }

    private static void sendMap(ServerWorld world) {
        List<ServerPlayerEntity> readers = world.getPlayers().stream().filter(p -> mapReaders.contains(p.getUuid())).toList();
        if (!readers.isEmpty()) {
            for (ServerPlayerEntity source : world.getPlayers()) {
                if (!readers.stream().noneMatch(r -> PartyRelay.together(r, source))) {
                    LinkedHashMap<BlockPos, Blick.Tile> tiles = new LinkedHashMap<>();
                    Vec3d eye = source.getEyePos();

                    for (int yaw = 0; yaw < 360; yaw += 6) {
                        for (int pitch : MAP_PITCHES) {
                            Vec3d end = eye.add(Vec3d.fromPolar(pitch, yaw).multiply(64.0));
                            sample(source, eye, end, tiles);
                        }
                    }

                    BlockPos feet = source.getBlockPos();

                    for (int dx = -12; dx <= 12; dx++) {
                        for (int dz = -12; dz <= 12; dz++) {
                            BlockPos floor = feet.add(dx, -1, dz);
                            if (!tiles.containsKey(floor)) {
                                sample(source, eye, Vec3d.ofCenter(floor).add(0.0, 0.49, 0.0), tiles);
                            }
                        }
                    }

                    for (ServerPlayerEntity reader : readers) {
                        if (PartyRelay.together(source, reader)) {
                            PacketByteBuf out = PacketByteBufs.create();
                            out.writeUuid(source.getUuid());
                            out.writeString(source.getGameProfile().getName());
                            out.writeBlockPos(source.getBlockPos());
                            out.writeVarInt(tiles.size());

                            for (Blick.Tile tile : tiles.values()) {
                                out.writeBlockPos(tile.pos);
                                out.writeInt(tile.color);
                            }

                            ServerPlayNetworking.send(reader, Wire.TILES, out);
                        }
                    }
                }
            }
        }
    }

    private record Tile(BlockPos pos, int color) {
    }
}
