package dev.blick;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;

/** End-of-tick health samples combine simultaneous changes and ignore recovery. */
final class HealthRelay {
    private static final Map<UUID,Sample> previous=new HashMap<>();
    private static final class Sample {
        final ServerWorld world;
        float hp, pending;
        int next;
        Sample(ServerPlayerEntity player){
            world=player.getServerWorld();
            hp=player.getHealth();
        }
    }
    static void forget(UUID id){previous.remove(id);}
    static void clear(){previous.clear();}
    static void tick(MinecraftServer server){
        int tick=server.getTicks();
        for(var p:server.getPlayerManager().getPlayerList()){
            var id=p.getUuid();
            Sample s=previous.get(id);
            if(p.isSpectator()){forget(id);continue;}
            if(s==null || s.world!=p.getServerWorld() || s.hp<=0){
                if(p.getHealth()>0)previous.put(id,new Sample(p));
                continue;
            }
            float hp=p.getHealth(),max=p.getMaxHealth();
            float loss=s.hp-hp;
            boolean urgent=s.hp>max*.3f && hp<=max*.3f;
            s.hp=hp;
            if(loss>0)s.pending+=loss;
            if(hp>=max && loss<=0)s.pending=0;
            if(s.pending<=0 || (s.next>tick && !urgent && hp>0))continue;
            for(var other:s.world.getPlayers()){
                if(other==p || !ServerPlayNetworking.canSend(other,Wire.HURT))continue;
                if(!PartyRelay.together(p,other))continue;
                var out=PacketByteBufs.create();
                out.writeUuid(id);
                out.writeFloat(hp);out.writeFloat(max);out.writeFloat(s.pending);
                ServerPlayNetworking.send(other,Wire.HURT,out);
            }
            s.pending=0;s.next=tick+8;
        }
    }
}
