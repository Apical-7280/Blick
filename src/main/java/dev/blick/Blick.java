package dev.blick;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.*;
import java.util.*;

public final class Blick implements ModInitializer {
    // All state is used on the server thread. A watcher subscribes to one broadcaster.
    private static final Map<UUID, UUID> watching = new HashMap<>();
    private static final Set<UUID> mapReaders = new HashSet<>(), broadcasters = new HashSet<>();
    private static final Map<UUID, Integer> lastSignal = new HashMap<>(), lastEmote = new HashMap<>();
    private static int nextMapTick;

    @Override public void onInitialize() {
        PartyRelay.register();
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.register((entity,source)->{
            if(!(entity instanceof ServerPlayerEntity p))return;
            for(var viewer:p.getServerWorld().getPlayers()){
                if(!PartyRelay.together(viewer,p) || !ServerPlayNetworking.canSend(viewer,Wire.FALL))continue;
                var out=PacketByteBufs.create();
                out.writeUuid(p.getUuid());out.writeBlockPos(p.getBlockPos());
                ServerPlayNetworking.send(viewer,Wire.FALL,out);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.TRACK,(server,p,h,buf,r)->{
            if(buf.readableBytes()!=16)return;
            UUID id=buf.readUuid();
            server.execute(()->{
                var target=server.getPlayerManager().getPlayer(id);
                if(target==null || !target.isAlive() || !PartyRelay.together(p,target) || !ready(lastSignal,p,6))return;
                PartyRelay.signal(p,8,target.getBlockPos(),id);
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.ROUTE,(server,p,h,buf,r)->{
            if(buf.readableBytes()<1)return;
            int count=buf.readUnsignedByte();
            if(count>Wire.MAX_NODES || count==1 || buf.readableBytes()!=count*8)return;
            List<BlockPos> points=new ArrayList<>();
            for(int i=0;i<count;i++)points.add(buf.readBlockPos());
            server.execute(()->{
                if(server.getPlayerManager().getPlayer(p.getUuid())!=p || !ready(lastSignal,p,6))return;
                var world=p.getServerWorld();
                var allies=world.getPlayers().stream().filter(q->PartyRelay.together(p,q)).toList();
                BlockPos prev=null;
                for(var node:points){
                    if(prev!=null && prev.getSquaredDistance(node)>144 || !world.isChunkLoaded(node)
                            || allies.stream().noneMatch(q->sees(q,node))){
                        p.sendMessage(Text.literal("路线过长或离开了共享视野"),true);return;
                    }
                    prev=node;
                }
                for(var ally:allies){
                    if(!ServerPlayNetworking.canSend(ally,Wire.ROUTE))continue;
                    var out=PacketByteBufs.create();
                    out.writeUuid(p.getUuid());out.writeByte(count);
                    for(var node:points)out.writeBlockPos(node);
                    ServerPlayNetworking.send(ally,Wire.ROUTE,out);
                }
            });
        });
        VideoRelay.register(watching);
        ServerPlayNetworking.registerGlobalReceiver(Wire.WATCH, (server, player, handler, buf, reply) -> {
            if(buf.readableBytes()!=16)return;
            UUID target = buf.readUuid();
            server.execute(() -> {
                if(server.getPlayerManager().getPlayer(player.getUuid())!=player)return;
                VideoRelay.cancelViewer(player.getUuid());
                if (player.getUuid().equals(target)) watching.remove(player.getUuid());
                else {
                    var other = server.getPlayerManager().getPlayer(target);
                    if (other == null || !PartyRelay.together(player,other) || !other.isAlive() || !player.isAlive() || !ServerPlayNetworking.canSend(other, Wire.CAST)) {
                        stop(player);
                        return;
                    }
                    watching.put(player.getUuid(), target);
                    VideoRelay.advise(player,target);
                }
                updateBroadcasters(server);
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.SIGNAL, (server, player, handler, buf, reply) -> {
            if(buf.readableBytes()!=9)return;
            int type=buf.readUnsignedByte();
            BlockPos pos=buf.readBlockPos();
            server.execute(()->signal(player,pos,type));
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.EMOTE, (server, player, handler, buf, reply) -> {
            if (!Wire.validEmote(buf.readableBytes())) return;
            byte[] rgba = new byte[buf.readableBytes()];
            buf.readBytes(rgba);
            server.execute(() -> {
                if (!ready(lastEmote, player, 15)) return;
                for (var receiver : player.getServerWorld().getPlayers()) {
                    if (!PartyRelay.together(player,receiver) || !ServerPlayNetworking.canSend(receiver, Wire.EMOTE) || player.squaredDistanceTo(receiver) > 128 * 128) continue;
                    var out = PacketByteBufs.create();
                    out.writeUuid(player.getUuid()); out.writeBytes(rgba);
                    ServerPlayNetworking.send(receiver, Wire.EMOTE, out);
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.MAP, (server, player, handler, buf, reply) -> {
            boolean active = buf.readBoolean();
            server.execute(() -> {
                if (active && mapReaders.add(player.getUuid())) {
                    nextMapTick = Math.min(nextMapTick,server.getTicks()+2);
                } else if (!active) mapReaders.remove(player.getUuid());
            });
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            PartyRelay.tick(server);
            watching.entrySet().removeIf(e -> {
                var watcher = server.getPlayerManager().getPlayer(e.getKey());
                var target = server.getPlayerManager().getPlayer(e.getValue());
                if (watcher != null && target != null && PartyRelay.together(watcher,target)
                        && watcher.isAlive() && target.isAlive()) return false;
                VideoRelay.cancelViewer(e.getKey());
                if (watcher != null) ServerPlayNetworking.send(watcher, Wire.STOP, PacketByteBufs.empty());
                return true;
            });
            updateBroadcasters(server);
            VideoRelay.tick(server, watching);
            HealthRelay.tick(server);
            if (!mapReaders.isEmpty() && server.getTicks() >= nextMapTick) {
                nextMapTick=server.getTicks()+20;
                for (var world : server.getWorlds()) sendMap(world);
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> server.execute(()->{
            UUID id = handler.player.getUuid();
            var current=server.getPlayerManager().getPlayer(id);
            if(current!=null && current.networkHandler!=handler)return;
            watching.remove(id); broadcasters.remove(id); mapReaders.remove(id);
            VideoRelay.forget(id);
            PartyRelay.forget(id);
            lastSignal.remove(id); lastEmote.remove(id);
        }));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            watching.clear(); broadcasters.clear(); mapReaders.clear(); nextMapTick=0;
            PartyRelay.clear(); HealthRelay.clear(); VideoRelay.clear(); lastSignal.clear(); lastEmote.clear();
        });
    }

    static void signal(ServerPlayerEntity player,BlockPos pos,int type){
        if(player.getServer().getPlayerManager().getPlayer(player.getUuid())!=player
                || type<0 || type>=Wire.NAMES.length || !ready(lastSignal,player,6))return;
        var world=player.getServerWorld();
        if(!world.isChunkLoaded(pos) || world.getPlayers().stream().noneMatch(p->PartyRelay.together(player,p) && sees(p,pos))){
            player.sendMessage(Text.literal("此处已离开共享视野"),true);
            return;
        }
        PartyRelay.signal(player,type,pos,null);
    }

    private static void stop(ServerPlayerEntity player) {
        watching.remove(player.getUuid());
        ServerPlayNetworking.send(player, Wire.STOP, PacketByteBufs.empty());
    }

    private static void updateBroadcasters(MinecraftServer server) {
        Set<UUID> needed = new HashSet<>(watching.values());
        if (needed.equals(broadcasters)) return;
        Set<UUID> changed = new HashSet<>(broadcasters);
        changed.addAll(needed);
        for (UUID id : changed) {
            if (needed.contains(id) == broadcasters.contains(id)) continue;
            var player = server.getPlayerManager().getPlayer(id);
            if (player == null) continue;
            var out = PacketByteBufs.create();
            out.writeBoolean(needed.contains(id));
            ServerPlayNetworking.send(player, Wire.CAST, out);
        }
        broadcasters.clear(); broadcasters.addAll(needed);
    }

    private static boolean ready(Map<UUID, Integer> last, ServerPlayerEntity p, int delay) {
        int now = p.getServer().getTicks();
        Integer previous = last.get(p.getUuid());
        if (previous != null && now - previous < delay) return false;
        last.put(p.getUuid(), now);
        return true;
    }

    static boolean sees(ServerPlayerEntity p, BlockPos pos) {
        Vec3d center = Vec3d.ofCenter(pos);
        if (p.getEyePos().squaredDistanceTo(center) > Wire.SIGHT * Wire.SIGHT) return false;
        var sight=new SightView(p.getServerWorld(),p.getBlockPos());
        if (!sight.available(pos) || sight.getBlockState(pos).isAir()) return false;
        for (Direction side : Direction.values()) {
            Vec3d face = side==Direction.UP?sight.surface(pos)
                    :center.add(side.getOffsetX() * .49, side.getOffsetY() * .49, side.getOffsetZ() * .49);
            if(pos.equals(sight.trace(p,p.getEyePos(),face)))return true;
        }
        return false;
    }

    private record Tile(BlockPos pos, int color) {}
    private static void sample(SightView sight,ServerPlayerEntity source,Vec3d eye,Vec3d end,Map<BlockPos,Tile> tiles) {
        BlockPos pos=sight.trace(source,eye,end);
        if(pos==null || tiles.containsKey(pos))return;
        int color=sight.getBlockState(pos).getMapColor(sight,pos).color;
        tiles.put(pos,new Tile(pos,color==0 ? 0x87949c : color));
    }

    private static void sendMap(ServerWorld world) {
        var readers = world.getPlayers().stream().filter(p -> mapReaders.contains(p.getUuid())).toList();
        if (readers.isEmpty()) return;
        for (var source : world.getPlayers()) {
            if(readers.stream().noneMatch(r->PartyRelay.together(r,source)))continue;
            var tiles = new LinkedHashMap<BlockPos, Tile>();
            var sight=new SightView(world,source.getBlockPos());
            Vec3d eye = source.getEyePos();
            // Radial samples include overheads, floors and walls at their true Y.
            for (int yaw = 0; yaw < 360; yaw += 6) {
                for (int pitch : MAP_PITCHES) {
                    Vec3d end = eye.add(Vec3d.fromPolar(pitch, yaw).multiply(Wire.SIGHT));
                    sample(sight,source,eye,end,tiles);
                }
            }
            // Fill gaps on walkable surfaces without revealing the floor behind a wall.
            BlockPos feet=source.getBlockPos();
            for(int dx=-12;dx<=12;dx++) for(int dz=-12;dz<=12;dz++) {
                BlockPos floor=feet.add(dx,-1,dz);
                if(!tiles.containsKey(floor) && sight.available(floor))
                    sample(sight,source,eye,sight.surface(floor),tiles);
            }
            for (var reader : readers) {
                if(!PartyRelay.together(source,reader))continue;
                var out = PacketByteBufs.create();
                out.writeUuid(source.getUuid()); out.writeString(source.getGameProfile().getName());
                out.writeBlockPos(source.getBlockPos()); out.writeVarInt(tiles.size());
                for (Tile tile : tiles.values()) { out.writeBlockPos(tile.pos); out.writeInt(tile.color); }
                ServerPlayNetworking.send(reader, Wire.TILES, out);
            }
        }
    }
    private static final int[] MAP_PITCHES = {-70,-35,-10,0,5,10,15,22,30,40,52,65,78,90};
}
