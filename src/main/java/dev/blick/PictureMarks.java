package dev.blick;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Server-side picking. Retain short-lived projection data, never pictures.
 * A viewer supplies a frame token and two normalized coordinates, not a world position. */
final class PictureMarks {
    private record View(UUID source,long token,long start,Vec3d eye,FrameAxes axes){}
    private record Lock(UUID source,int serial,long start,BlockPos pos){}
    private static final Map<UUID,ArrayDeque<View>> recent=new HashMap<>();
    private static final Map<UUID,Lock> locks=new HashMap<>();
    private static final Map<UUID,Integer> pickedAt=new HashMap<>();
    private static final long HOLD_MS=8000;

    static void register(Map<UUID,UUID> subscriptions){
        ServerPlayNetworking.registerGlobalReceiver(Wire.PICK,(server,player,h,b,r)->{
            if(b.readableBytes()!=20)return;
            int serial=b.readInt();long token=b.readLong();
            float x=b.readFloat(),y=b.readFloat();
            if(!(Math.abs(x)<=1 && Math.abs(y)<=1))return;
            server.execute(()->{
                UUID id=player.getUuid();
                if(server.getPlayerManager().getPlayer(id)!=player || !player.isAlive())return;
                int tick=server.getTicks();
                if(pickedAt.getOrDefault(id,-1)==tick)return;
                pickedAt.put(id,tick);
                locks.remove(id);
                var frames=recent.get(id);
                if(frames==null)return;
                long now=Util.getMeasuringTimeMs();
                for(var frame:frames){
                    if(frame.token!=token || now-frame.start>Wire.MAX_AGE_MS
                            || !frame.source.equals(subscriptions.get(id)))continue;
                    var source=server.getPlayerManager().getPlayer(frame.source);
                    if(source==null || !source.isAlive() || !PartyRelay.together(player,source))return;
                    var pos=pick(source,frame,x,y);
                    if(pos!=null)locks.put(id,new Lock(frame.source,serial,now,pos));
                    return;
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.PICK_SEND,(server,player,h,b,r)->{
            if(b.readableBytes()!=5)return;
            int serial=b.readInt();int type=b.readUnsignedByte();
            if(type>=Wire.NAMES.length)return;
            server.execute(()->{
                UUID id=player.getUuid();
                if(server.getPlayerManager().getPlayer(id)!=player || !player.isAlive())return;
                Lock lock=locks.remove(id);
                if(lock==null || lock.serial!=serial || Util.getMeasuringTimeMs()-lock.start>HOLD_MS
                        || !lock.source.equals(subscriptions.get(id))){
                    player.sendMessage(Text.literal("画面已更新或未指向方块，请重新选点"),true);return;
                }
                var source=server.getPlayerManager().getPlayer(lock.source);
                if(source==null || !source.isAlive() || !PartyRelay.together(player,source))return;
                Blick.signal(player,lock.pos,type);
            });
        });
    }
    private static BlockPos pick(ServerPlayerEntity source,View frame,float x,float y){
        Vec3d start=frame.eye.add(frame.axes.offset());
        if(start.squaredDistanceTo(source.getEyePos())>14*14)return null;
        var world=source.getServerWorld();
        Vec3d direction=frame.axes.ray(x,y);
        if(direction.lengthSquared()<.99)return null;
        return new SightView(world,BlockPos.ofFloored(start))
                .trace(source,start,start.add(direction.multiply(Wire.SIGHT)));
    }
    static void remember(UUID viewer,UUID source,long token,long started,VideoFrame image,FrameAxes axes){
        var queue=recent.computeIfAbsent(viewer,id->new ArrayDeque<>());
        if(axes==null)axes=FrameAxes.perspective(image.yaw(),image.pitch(),image.fov(),image.aspect());
        if(!axes.valid())return;
        queue.addFirst(new View(source,token,started,image.eye(),axes));
        // Retain all eligible 120 fps poses for the complete 750 ms pick window.
        if(queue.size()>96)queue.removeLast();
    }
    static void tick(long now){
        recent.values().removeIf(queue->{
            while(!queue.isEmpty() && now-queue.getLast().start>Wire.MAX_AGE_MS)queue.removeLast();
            return queue.isEmpty();
        });
        locks.values().removeIf(lock->now-lock.start>HOLD_MS);
    }
    static void cancel(UUID viewer){recent.remove(viewer);locks.remove(viewer);pickedAt.remove(viewer);}
    static void clear(){recent.clear();locks.clear();pickedAt.clear();}
}
