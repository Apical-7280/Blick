package dev.blick;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;

/** Authoritative group membership, live status and short-lived signal receipts. */
final class PartyRelay {
    private static final Map<UUID,Integer> modes=new HashMap<>();
    private record Scope(Object dimension,Object team,boolean spectator,int mode){}
    private static final Map<UUID,Scope> scopes=new HashMap<>();
    private record Signal(UUID author,UUID target,long expires,Set<UUID> audience,Set<UUID> answered){}
    private static final Map<Long,Signal> signals=new HashMap<>();
    private static long serial;
    private static boolean dirty;

    static boolean together(ServerPlayerEntity a,ServerPlayerEntity b){
        if(a==b)return true;
        if(a.getWorld()!=b.getWorld() || a.isSpectator() || b.isSpectator())return false;
        int ma=modes.getOrDefault(a.getUuid(),Wire.PRIVATE);
        int mb=modes.getOrDefault(b.getUuid(),Wire.PRIVATE);
        if(ma==Wire.PRIVATE || mb==Wire.PRIVATE)return false;
        if(a.getScoreboardTeam()!=null || b.getScoreboardTeam()!=null)return a.isTeammate(b);
        return ma==Wire.COOP && mb==Wire.COOP;
    }
    static void register(){
        ServerPlayNetworking.registerGlobalReceiver(Wire.SHARE,(server,p,h,b,r)->{
            if(b.readableBytes()!=1)return;
            int value=b.readUnsignedByte();
            if(value>Wire.PRIVATE)return;
            server.execute(()->{
                if(server.getPlayerManager().getPlayer(p.getUuid())==p)modes.put(p.getUuid(),value);
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(Wire.REPLY,(server,p,h,b,r)->{
            if(b.readableBytes()!=9)return;
            long seq=b.readLong();int kind=b.readUnsignedByte();
            if(kind>1)return;
            server.execute(()->respond(server,p,seq,kind));
        });
    }
    static void signal(ServerPlayerEntity sender,int type,BlockPos pos,UUID target){
        long seq=++serial;
        Set<UUID> audience=new HashSet<>();
        for(var receiver:sender.getServerWorld().getPlayers()){
            if(!together(sender,receiver) || !ServerPlayNetworking.canSend(receiver,Wire.SIGNAL))continue;
            audience.add(receiver.getUuid());
            var out=PacketByteBufs.create();
            out.writeLong(seq);out.writeUuid(sender.getUuid());
            out.writeByte(type);out.writeBlockPos(pos);out.writeString(sender.getGameProfile().getName());
            out.writeBoolean(target!=null);
            if(target!=null)out.writeUuid(target);
            ServerPlayNetworking.send(receiver,Wire.SIGNAL,out);
        }
        signals.put(seq,new Signal(sender.getUuid(),target,Util.getMeasuringTimeMs()+(target!=null?Wire.TRACK_MS:5500),audience,new HashSet<>()));
    }
    private static void respond(MinecraftServer server,ServerPlayerEntity player,long seq,int kind){
        Signal s=signals.get(seq);
        UUID id=player.getUuid();
        if(s==null || s.expires<=Util.getMeasuringTimeMs() || s.author.equals(id) || !s.audience.contains(id))return;
        var author=server.getPlayerManager().getPlayer(s.author);
        if(author==null || !together(player,author) || !s.answered.add(id))return;
        for(UUID viewer:s.audience){
            var p=server.getPlayerManager().getPlayer(viewer);
            if(p==null || !together(author,p) || !together(player,p) || !ServerPlayNetworking.canSend(p,Wire.REPLY))continue;
            var out=PacketByteBufs.create();
            out.writeLong(seq);out.writeUuid(id);out.writeByte(kind);
            ServerPlayNetworking.send(p,Wire.REPLY,out);
        }
    }
    private static void invalidate(UUID id){
        dirty=true;
        signals.values().removeIf(s->s.author.equals(id) || id.equals(s.target));
        for(var s:signals.values())s.audience.remove(id);
        HealthRelay.forget(id);
    }
    static void tick(MinecraftServer server){
        long now=Util.getMeasuringTimeMs();
        signals.values().removeIf(s->s.expires<=now);
        for(var p:server.getPlayerManager().getPlayerList()){
            var id=p.getUuid();
            Scope next=new Scope(p.getWorld().getRegistryKey(),p.getScoreboardTeam(),p.isSpectator(),modes.getOrDefault(id,-1));
            if(!next.equals(scopes.put(id,next)))invalidate(id);
        }
        if(!dirty && server.getTicks()%10!=0)return;
        dirty=false;
        for(var p:server.getPlayerManager().getPlayerList()){
            if(!ServerPlayNetworking.canSend(p,Wire.PARTY))continue;
            // Dead players remain connected while the death screen is open, even after their entity is removed.
            var group=server.getPlayerManager().getPlayerList().stream().filter(o->o!=p && together(p,o)).limit(256).toList();
            var out=PacketByteBufs.create();
            out.writeString(p.getScoreboardTeam()==null?"":p.getScoreboardTeam().getName());
            out.writeVarInt(group.size());
            for(var ally:group){
                out.writeUuid(ally.getUuid());
                out.writeFloat(ally.getHealth());out.writeFloat(ally.getMaxHealth());
                out.writeVarInt(Math.round(p.distanceTo(ally)));
                out.writeBlockPos(ally.getBlockPos());
            }
            ServerPlayNetworking.send(p,Wire.PARTY,out);
        }
    }
    static void forget(UUID id){invalidate(id);scopes.remove(id);modes.remove(id);}
    static void clear(){scopes.clear();modes.clear();signals.clear();dirty=false;}
}
