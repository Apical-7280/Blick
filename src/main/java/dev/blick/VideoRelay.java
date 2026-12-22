package dev.blick;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Util;

/** A render-paced pull stream. The server thread can service packets between ticks.
 * Each source shares one capture budget across all viewers and both camera modes. */
final class VideoRelay {
    private record Demand(long token,OrbitPose pose,long time,int budget) {}
    private record Batch(UUID source,long started,Map<UUID,Long> viewers,boolean orbit,int budget) {}
    private record Seat(UUID source,long renewed) {}
    private static final class Source {
        final Map<UUID,Demand> pending=new LinkedHashMap<>();
        final Map<UUID,Demand> limits=new HashMap<>();
        final FrameClock total=new FrameClock(2),orbit=new FrameClock(2);
        int rate=20,orbitRate;
        long body;
    }
    private static final Map<UUID,Source> sources=new HashMap<>();
    private static final Map<Long,Batch> batches=new LinkedHashMap<>();
    private static final Map<UUID,Seat> seats=new HashMap<>();
    private static long serial;

    static void register(Map<UUID,UUID> subscriptions){
        ServerPlayNetworking.registerGlobalReceiver(Wire.RATES,(server,sender,h,buf,reply)->{
            if(buf.readableBytes()!=2)return;
            int rate=buf.readUnsignedByte(),orbit=buf.readUnsignedByte();
            if(FrameClock.valid(rate) && FrameClock.validOrbit(orbit))
                server.execute(()->offer(server,sender,subscriptions,rate,orbit));
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.ORBIT_OFFER,(server,sender,h,buf,reply)->{
            if(buf.readableBytes()!=1)return;
            int rate=buf.readUnsignedByte();
            if(rate==0 || rate==10 || rate==20)server.execute(()->offer(server,sender,subscriptions,20,rate));
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.DEMAND,(server,viewer,h,buf,reply)->{
            if(buf.readableBytes()!=8 && buf.readableBytes()!=10)return;
            long token=buf.readLong();
            int budget=buf.isReadable()?buf.readUnsignedShort():0;
            if(StreamBudget.valid(budget))server.execute(()->request(viewer,subscriptions,token,null,budget));
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.ORBIT_DEMAND,(server,viewer,h,buf,reply)->{
            if(buf.readableBytes()!=8+OrbitPose.BYTES && buf.readableBytes()!=10+OrbitPose.BYTES)return;
            long token=buf.readLong();
            int budget=buf.readableBytes()>OrbitPose.BYTES?buf.readUnsignedShort():0;
            var pose=OrbitPose.read(buf);
            if(pose!=null && StreamBudget.valid(budget))server.execute(()->request(viewer,subscriptions,token,pose,budget));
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
                    || batch.orbit && sources.get(batch.source).orbitRate==0)return;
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
            dispatch(server,subscriptions,sender,sources.get(batch.source));
        });
    }

    private static void offer(MinecraftServer server,ServerPlayerEntity sender,Map<UUID,UUID> subscriptions,
                              int rate,int orbit){
        UUID source=sender.getUuid();
        if(server.getPlayerManager().getPlayer(source)!=sender)return;
        Source state=sources.computeIfAbsent(source,k->new Source());
        if(state.rate==rate && state.orbitRate==orbit)return;
        state.rate=rate;state.orbitRate=orbit;
        subscriptions.forEach((id,target)->{
            if(target.equals(source))advise(server.getPlayerManager().getPlayer(id),source);
        });
    }
    static void advise(ServerPlayerEntity viewer,UUID source){
        if(viewer==null || !ServerPlayNetworking.canSend(viewer,Wire.RATES))return;
        var state=sources.computeIfAbsent(source,k->new Source());
        var out=PacketByteBufs.create();out.writeUuid(source);out.writeByte(state.rate);out.writeByte(state.orbitRate);
        ServerPlayNetworking.send(viewer,Wire.RATES,out);
    }

    private static void request(ServerPlayerEntity viewer,Map<UUID,UUID> subscriptions,long token,OrbitPose pose,int budget){
        UUID id=viewer.getUuid(),source=subscriptions.get(id);
        var server=viewer.getServer();
        if(source==null || server.getPlayerManager().getPlayer(id)!=viewer || !viewer.isAlive())return;
        var sender=server.getPlayerManager().getPlayer(source);
        if(sender==null || !sender.isAlive() || !PartyRelay.together(viewer,sender)
                || !ServerPlayNetworking.canSend(sender,Wire.CAPTURE))return;
        Source state=sources.computeIfAbsent(source,k->new Source());
        long now=Util.getMeasuringTimeMs();
        Demand demand=new Demand(token,pose,now,budget);
        // A shared FPP capture must fit the slowest active viewer, including
        // viewers whose next request arrives just after the first dispatch.
        if(pose==null && budget>0 && budget<Wire.MAX_JPEG)state.limits.put(id,demand);
        else state.limits.remove(id);
        if(pose==null){
            seats.remove(id);
            // Share an in-flight first-person capture when another viewer joins its time slot.
            Batch body=batches.get(state.body);
            if(body!=null && now-body.started<1000/state.rate && !body.viewers.containsKey(id)
                    && (budget==0)==(body.budget==0) && body.budget<=budget){
                body.viewers.put(id,token);state.pending.remove(id);return;
            }
        }else{
            int reason=reserve(sender,id,now,state.orbitRate);
            if(reason!=0){state.pending.remove(id);decline(server,id,source,token,reason);return;}
        }
        // Replacement updates the pose but preserves this viewer's place in line.
        state.pending.put(id,demand);
        dispatch(server,subscriptions,sender,state);
    }
    private static void decline(MinecraftServer server,UUID id,UUID source,long token,int reason){
        var viewer=server.getPlayerManager().getPlayer(id);
        if(viewer==null || !ServerPlayNetworking.canSend(viewer,Wire.ORBIT_DECLINE))return;
        var out=PacketByteBufs.create();
        out.writeUuid(source);out.writeLong(token);out.writeByte(reason);
        ServerPlayNetworking.send(viewer,Wire.ORBIT_DECLINE,out);
    }
    private static int reserve(ServerPlayerEntity source,UUID viewer,long now,int orbitRate){
        UUID id=source.getUuid();
        if(!ServerPlayNetworking.canSend(source,Wire.ORBIT_CAPTURE))return Wire.ORBIT_UNSUPPORTED;
        if(orbitRate==0)return Wire.ORBIT_DISABLED;
        if(!seats.containsKey(viewer) && seats.values().stream().filter(s->s.source.equals(id)).limit(2).count()>=2)
            return Wire.ORBIT_BUSY;
        seats.put(viewer,new Seat(id,now));
        return 0;
    }

    private static void dispatch(MinecraftServer server,Map<UUID,UUID> subscriptions,ServerPlayerEntity sender,Source state){
        if(state.pending.isEmpty())return;
        long stamp=System.nanoTime();
        if(!state.total.ready(state.rate,stamp))return;
        UUID source=sender.getUuid(),first=null;
        long now=Util.getMeasuringTimeMs();
        OrbitPose pose=null;
        int budget=Wire.MAX_JPEG;
        Map<UUID,Long> viewers=new HashMap<>();
        var queue=state.pending.entrySet().iterator();
        while(queue.hasNext()){
            var entry=queue.next();
            UUID id=entry.getKey();
            Demand d=entry.getValue();
            var viewer=server.getPlayerManager().getPlayer(id);
            if(now-d.time>Wire.MAX_AGE_MS || !source.equals(subscriptions.get(id))
                    || viewer==null || !viewer.isAlive() || !PartyRelay.together(viewer,sender)){
                queue.remove();continue;
            }
            if(d.pose!=null){
                if(state.orbitRate==0){
                    queue.remove();decline(server,id,source,d.token,Wire.ORBIT_DISABLED);continue;
                }
                if(!viewers.isEmpty() || !state.orbit.ready(state.orbitRate,stamp))continue;
                state.orbit.take(state.orbitRate,stamp);
                first=id;pose=d.pose;
            }else if(!viewers.isEmpty() && (budget==0)!=(d.budget==0)){
                // Legacy viewers require the original full-size texture.
                continue;
            }
            budget=Math.min(budget,d.budget);
            viewers.put(id,d.token);
            queue.remove();
            if(pose!=null)break;
        }
        if(viewers.isEmpty())return;
        if(pose==null && budget>0 && !state.limits.isEmpty()){
            for(var limit:state.limits.values())budget=Math.min(budget,limit.budget);
        }
        state.total.take(state.rate,stamp);
        long seq=++serial;
        batches.put(seq,new Batch(source,now,viewers,pose!=null,budget));
        var out=PacketByteBufs.create();out.writeLong(seq);
        if(pose!=null)out.writeUuid(first);
        else state.body=seq;
        if(budget>0 && ServerPlayNetworking.canSend(sender,Wire.RATES))out.writeShort(budget);
        if(pose!=null)pose.write(out);
        ServerPlayNetworking.send(sender,pose==null?Wire.CAPTURE:Wire.ORBIT_CAPTURE,out);
    }

    static void tick(MinecraftServer server,Map<UUID,UUID> subscriptions){
        long now=Util.getMeasuringTimeMs();
        PictureMarks.tick(now);
        batches.values().removeIf(b->now-b.started>Wire.MAX_AGE_MS);
        seats.entrySet().removeIf(e->now-e.getValue().renewed>Wire.MAX_AGE_MS
                || !e.getValue().source.equals(subscriptions.get(e.getKey())));
        sources.forEach((id,state)->{
            if(!state.limits.isEmpty())state.limits.values().removeIf(d->now-d.time>Wire.MAX_AGE_MS);
            if(state.pending.isEmpty())return;
            var sender=server.getPlayerManager().getPlayer(id);
            if(sender!=null && sender.isAlive())dispatch(server,subscriptions,sender,state);
        });
    }

    static void cancelViewer(UUID id){
        PictureMarks.cancel(id);
        sources.values().forEach(state->{state.pending.remove(id);state.limits.remove(id);});
        seats.remove(id);
        batches.values().removeIf(b->{b.viewers.remove(id);return b.viewers.isEmpty();});
    }
    static void forget(UUID id){
        cancelViewer(id);
        seats.values().removeIf(s->s.source.equals(id));
        batches.values().removeIf(b->b.source.equals(id));
        sources.remove(id);
    }
    static void clear(){PictureMarks.clear();sources.clear();batches.clear();seats.clear();}
}
