package dev.blick;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Util;

/** At most one capture per source and tick. Normal viewers share a frame;
 * independent orbits take turns in arrival order, each with a private pose. */
final class VideoRelay {
    private record Demand(UUID source,long token,OrbitPose pose,long time) {}
    private record Batch(UUID source,long started,Map<UUID,Long> viewers,boolean orbit) {}
    private record Seat(UUID source,long renewed) {}
    private static final Map<UUID,Demand> demands=new LinkedHashMap<>();
    private static final Map<Long,Batch> batches=new LinkedHashMap<>();
    private static final Map<UUID,Seat> seats=new HashMap<>();
    private static final Map<UUID,Integer> rates=new HashMap<>(),lastOrbit=new HashMap<>();
    private static long serial;

    static void register(Map<UUID,UUID> subscriptions){
        ServerPlayNetworking.registerGlobalReceiver(Wire.ORBIT_OFFER,(server,sender,h,buf,reply)->{
            if(buf.readableBytes()!=1)return;
            int rate=buf.readUnsignedByte();
            if(rate!=0 && rate!=10 && rate!=20)return;
            server.execute(()->{
                if(server.getPlayerManager().getPlayer(sender.getUuid())==sender)rates.put(sender.getUuid(),rate);
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.DEMAND,(server,viewer,h,buf,reply)->{
            if(buf.readableBytes()!=8)return;
            long token=buf.readLong();
            server.execute(()->request(viewer,subscriptions,token,null));
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.ORBIT_DEMAND,(server,viewer,h,buf,reply)->{
            if(buf.readableBytes()!=8+OrbitPose.BYTES)return;
            long token=buf.readLong();
            var pose=OrbitPose.read(buf);
            if(pose!=null)server.execute(()->request(viewer,subscriptions,token,pose));
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.ORBIT_DECLINE,(server,sender,h,buf,reply)->{
            if(buf.readableBytes()!=9)return;
            long seq=buf.readLong();
            int reason=buf.readUnsignedByte();
            if(reason<Wire.ORBIT_DISABLED || reason>Wire.ORBIT_BUSY)return;
            server.execute(()->{
                Batch b=batches.get(seq);
                if(b==null || !b.orbit || !b.source.equals(sender.getUuid()))return;
                batches.remove(seq);
                b.viewers.forEach((id,token)->{
                    if(b.source.equals(subscriptions.get(id)))decline(server,id,b.source,token,reason);
                });
            });
        });
        PictureMarks.register(subscriptions);
        ServerPlayNetworking.registerGlobalReceiver(Wire.FRAME,
                (server,sender,h,buf,reply)->accept(server,sender,buf,subscriptions,false));
        ServerPlayNetworking.registerGlobalReceiver(Wire.VIEW_FRAME,
                (server,sender,h,buf,reply)->accept(server,sender,buf,subscriptions,true));
    }

    private static void accept(MinecraftServer server,ServerPlayerEntity sender,net.minecraft.network.PacketByteBuf buf,
                               Map<UUID,UUID> subscriptions,boolean projected){
        if(buf.readableBytes()<8+(projected?FrameAxes.BYTES:0))return;
        long seq=buf.readLong();
        FrameAxes axes=projected?FrameAxes.read(buf):null;
        if(projected && axes==null)return;
        VideoFrame frame=VideoFrame.read(buf);
        if(frame!=null)server.execute(()->{
            Batch batch=batches.get(seq);
            if(batch==null || !batch.source.equals(sender.getUuid()))return;
            batches.remove(seq);
            if(Util.getMeasuringTimeMs()-batch.started>Wire.MAX_AGE_MS
                    || server.getPlayerManager().getPlayer(batch.source)!=sender || !sender.isAlive()
                    || batch.orbit && rates.getOrDefault(batch.source,0)==0)return;
            batch.viewers.forEach((id,token)->{
                ServerPlayerEntity viewer=server.getPlayerManager().getPlayer(id);
                if(viewer==null || !viewer.isAlive() || !PartyRelay.together(viewer,sender)
                        || !batch.source.equals(subscriptions.get(id)))return;
                var out=PacketByteBufs.create();
                PictureMarks.remember(id,batch.source,token,batch.started,frame,axes);
                boolean sendAxes=axes!=null && ServerPlayNetworking.canSend(viewer,Wire.VIEW_FRAME);
                out.writeUuid(batch.source);out.writeLong(token);
                if(sendAxes)axes.write(out);
                frame.write(out);
                ServerPlayNetworking.send(viewer,sendAxes?Wire.VIEW_FRAME:Wire.FRAME,out);
            });
        });
    }

    private static void request(ServerPlayerEntity viewer,Map<UUID,UUID> subscriptions,long token,OrbitPose pose){
        UUID id=viewer.getUuid(),source=subscriptions.get(id);
        if(source==null || viewer.getServer().getPlayerManager().getPlayer(id)!=viewer)return;
        // Updating a pending request preserves its place in the queue.
        demands.put(id,new Demand(source,token,pose,Util.getMeasuringTimeMs()));
        if(pose==null)seats.remove(id);
    }
    private static void decline(MinecraftServer server,UUID id,UUID source,long token,int reason){
        var viewer=server.getPlayerManager().getPlayer(id);
        if(viewer==null || !ServerPlayNetworking.canSend(viewer,Wire.ORBIT_DECLINE))return;
        var out=PacketByteBufs.create();
        out.writeUuid(source);out.writeLong(token);out.writeByte(reason);
        ServerPlayNetworking.send(viewer,Wire.ORBIT_DECLINE,out);
    }
    private static int reserve(ServerPlayerEntity source,UUID viewer,long now){
        UUID id=source.getUuid();
        if(!ServerPlayNetworking.canSend(source,Wire.ORBIT_CAPTURE))return Wire.ORBIT_UNSUPPORTED;
        if(rates.getOrDefault(id,0)==0)return Wire.ORBIT_DISABLED;
        if(!seats.containsKey(viewer) && seats.values().stream().filter(s->s.source.equals(id)).limit(2).count()>=2)
            return Wire.ORBIT_BUSY;
        seats.put(viewer,new Seat(id,now));
        return 0;
    }

    static void tick(MinecraftServer server,Map<UUID,UUID> subscriptions){
        long now=Util.getMeasuringTimeMs();
        PictureMarks.tick(now);
        batches.values().removeIf(b->now-b.started>Wire.MAX_AGE_MS);
        seats.entrySet().removeIf(e->now-e.getValue().renewed>Wire.MAX_AGE_MS
                || !e.getValue().source.equals(subscriptions.get(e.getKey())));
        if(demands.isEmpty())return;
        var groups=new HashMap<UUID,List<UUID>>();
        demands.entrySet().removeIf(e->{
            UUID viewer=e.getKey();
            Demand d=e.getValue();
            if(!d.source.equals(subscriptions.get(viewer)) || now-d.time>Wire.MAX_AGE_MS)return true;
            var player=server.getPlayerManager().getPlayer(d.source);
            if(player==null || !ServerPlayNetworking.canSend(player,Wire.CAPTURE))return true;
            if(d.pose!=null){
                int reason=reserve(player,viewer,now);
                if(reason!=0){decline(server,viewer,d.source,d.token,reason);return true;}
                if(rates.get(d.source)==10 && lastOrbit.getOrDefault(d.source,-2)==server.getTicks()-1)return false;
            }
            groups.computeIfAbsent(d.source,k->new ArrayList<>()).add(viewer);
            return false;
        });
        groups.forEach((id,queue)->{
            var sender=server.getPlayerManager().getPlayer(id);
            UUID first=queue.get(0);
            OrbitPose pose=demands.get(first).pose;
            Map<UUID,Long> viewers=new HashMap<>();
            if(pose!=null){
                viewers.put(first,demands.remove(first).token);
                lastOrbit.put(id,server.getTicks());
            }else{
                for(UUID viewer:queue)if(demands.get(viewer).pose==null)
                    viewers.put(viewer,demands.remove(viewer).token);
            }
            long seq=++serial;
            batches.put(seq,new Batch(id,now,viewers,pose!=null));
            var out=PacketByteBufs.create();out.writeLong(seq);
            if(pose!=null){out.writeUuid(first);pose.write(out);}
            ServerPlayNetworking.send(sender,pose==null?Wire.CAPTURE:Wire.ORBIT_CAPTURE,out);
        });
    }

    static void cancelViewer(UUID id){
        PictureMarks.cancel(id);
        demands.remove(id);seats.remove(id);
        batches.values().removeIf(b->{b.viewers.remove(id);return b.viewers.isEmpty();});
    }
    static void forget(UUID id){
        cancelViewer(id);
        seats.values().removeIf(s->s.source.equals(id));
        batches.values().removeIf(b->b.source.equals(id));
        demands.values().removeIf(d->d.source.equals(id));
        rates.remove(id);lastOrbit.remove(id);
    }
    static void clear(){PictureMarks.clear();demands.clear();batches.clear();seats.clear();rates.clear();lastOrbit.clear();}
}
