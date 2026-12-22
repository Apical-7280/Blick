package dev.blick;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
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
    private static final Map<UUID, Integer> lastFrame = new HashMap<>();
    private static final Map<UUID, Integer> lastSignal = new HashMap<>();
    private static final Map<UUID, Integer> lastEmote = new HashMap<>();
    private static final int[] MAP_PITCHES = new int[]{-70, -35, -10, 0, 5, 10, 15, 22, 30, 40, 52, 65, 78, 90};

    @Override
    public void onInitialize() {
        ServerPlayNetworking.registerGlobalReceiver(Wire.WATCH, (server, player, handler, buf, reply) -> {
            UUID target = buf.readUuid();
            server.execute(() -> {
                if (player.getUuid().equals(target)) {
                    watching.remove(player.getUuid());
                } else {
                    ServerPlayerEntity other = server.getPlayerManager().getPlayer(target);
                    if (other == null || other.getWorld() != player.getWorld() || !ServerPlayNetworking.canSend(other, Wire.CAST)) {
                        stop(player);
                        return;
                    }

                    watching.put(player.getUuid(), target);
                }

                updateBroadcasters(server);
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(
            Wire.FRAME,
            (server, player, handler, buf, reply) -> {
                if (buf.readableBytes() == 25969) {
                    boolean hasHit = buf.readBoolean();
                    BlockPos hit = buf.readBlockPos();
                    Vec3d eye = new Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble());
                    float yaw = buf.readFloat();
                    float pitch = buf.readFloat();
                    float fov = buf.readFloat();
                    float aspect = buf.readFloat();
                    if (Double.isFinite(eye.lengthSquared())
                        && Float.isFinite(yaw)
                        && Float.isFinite(pitch)
                        && fov >= 30.0F
                        && fov <= 120.0F
                        && aspect >= 0.1
                        && aspect <= 12.0F) {
                        byte[] pixels = new byte[25920];
                        buf.readBytes(pixels);
                        server.execute(() -> {
                            if (broadcasters.contains(player.getUuid()) && ready(lastFrame, player, 2)) {
                                for (ServerPlayerEntity watcher : player.getServerWorld().getPlayers()) {
                                    if (player.getUuid().equals(watching.get(watcher.getUuid()))) {
                                        PacketByteBuf out = PacketByteBufs.create();
                                        out.writeUuid(player.getUuid());
                                        out.writeBoolean(hasHit);
                                        out.writeBlockPos(hit);
                                        out.writeDouble(eye.x);
                                        out.writeDouble(eye.y);
                                        out.writeDouble(eye.z);
                                        out.writeFloat(yaw);
                                        out.writeFloat(pitch);
                                        out.writeFloat(fov);
                                        out.writeFloat(aspect);
                                        out.writeBytes(pixels);
                                        ServerPlayNetworking.send(watcher, Wire.FRAME, out);
                                    }
                                }
                            }
                        });
                    }
                }
            }
        );
        ServerPlayNetworking.registerGlobalReceiver(Wire.SIGNAL, (server, player, handler, buf, reply) -> {
            int type = buf.readUnsignedByte();
            BlockPos pos = buf.readBlockPos();
            server.execute(() -> {
                if (type < Wire.NAMES.length && ready(lastSignal, player, 6)) {
                    ServerWorld world = player.getServerWorld();
                    if (world.isChunkLoaded(pos) && !world.getPlayers().stream().noneMatch(p -> sees(p, pos))) {
                        for (ServerPlayerEntity receiver : world.getPlayers()) {
                            if (ServerPlayNetworking.canSend(receiver, Wire.SIGNAL)) {
                                PacketByteBuf out = PacketByteBufs.create();
                                out.writeByte(type);
                                out.writeBlockPos(pos);
                                out.writeString(player.getGameProfile().getName());
                                ServerPlayNetworking.send(receiver, Wire.SIGNAL, out);
                            }
                        }
                    } else {
                        player.sendMessage(Text.literal("此处已离开共享视野"), true);
                    }
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.EMOTE, (server, player, handler, buf, reply) -> {
            if (buf.readableBytes() == 4096) {
                byte[] rgba = new byte[4096];
                buf.readBytes(rgba);
                server.execute(() -> {
                    if (ready(lastEmote, player, 15)) {
                        for (ServerPlayerEntity receiver : player.getServerWorld().getPlayers()) {
                            if (ServerPlayNetworking.canSend(receiver, Wire.EMOTE) && !(player.squaredDistanceTo(receiver) > 16384.0)) {
                                PacketByteBuf out = PacketByteBufs.create();
                                out.writeUuid(player.getUuid());
                                out.writeBytes(rgba);
                                ServerPlayNetworking.send(receiver, Wire.EMOTE, out);
                            }
                        }
                    }
                });
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.MAP, (server, player, handler, buf, reply) -> {
            boolean active = buf.readBoolean();
            server.execute(() -> {
                if (active) {
                    mapReaders.add(player.getUuid());
                } else {
                    mapReaders.remove(player.getUuid());
                }
            });
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            watching.entrySet().removeIf(e -> {
                ServerPlayerEntity watcher = server.getPlayerManager().getPlayer(e.getKey());
                ServerPlayerEntity target = server.getPlayerManager().getPlayer(e.getValue());
                if (watcher != null && target != null && watcher.getWorld() == target.getWorld() && watcher.isAlive() && target.isAlive()) {
                    return false;
                }

                if (watcher != null) {
                    ServerPlayNetworking.send(watcher, Wire.STOP, PacketByteBufs.empty());
                }

                return true;
            });
            updateBroadcasters(server);
            if (!mapReaders.isEmpty() && server.getTicks() % 20 == 0) {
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
            lastSignal.remove(id);
            lastFrame.remove(id);
            lastEmote.remove(id);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            watching.clear();
            broadcasters.clear();
            mapReaders.clear();
            lastFrame.clear();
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

    private static void sendMap(ServerWorld world) {
        List<ServerPlayerEntity> readers = world.getPlayers().stream().filter(p -> mapReaders.contains(p.getUuid())).toList();
        if (!readers.isEmpty()) {
            for (ServerPlayerEntity source : world.getPlayers()) {
                LinkedHashMap<BlockPos, Blick.Tile> tiles = new LinkedHashMap<>();
                Vec3d eye = source.getEyePos();

                for (int yaw = 0; yaw < 360; yaw += 6) {
                    for (int pitch : MAP_PITCHES) {
                        Vec3d end = eye.add(Vec3d.fromPolar(pitch, yaw).multiply(64.0));
                        BlockHitResult hit = world.raycast(new RaycastContext(eye, end, ShapeType.OUTLINE, FluidHandling.ANY, source));
                        if (hit.getType() == Type.BLOCK) {
                            BlockPos pos = hit.getBlockPos();
                            if (!tiles.containsKey(pos)) {
                                int color = world.getBlockState(pos).getMapColor(world, pos).color;
                                tiles.put(pos, new Blick.Tile(pos, color == 0 ? 8885404 : color));
                            }
                        }
                    }
                }

                for (ServerPlayerEntity reader : readers) {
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

    private record Tile(BlockPos pos, int color) {
    }
}
