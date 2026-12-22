package dev.blick;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import static dev.blick.TacticalUi.*;

final class Party {
    record Member(UUID id,float health,float max,int distance,BlockPos pos){
        boolean critical(){return health<=max*.30f;}
    }
    private static Map<UUID,Member> members=Map.of();
    static String team="";
    private static int announced=-1;
    private static long lastUpdate;
    static void register(){
        ClientPlayNetworking.registerGlobalReceiver(Wire.PARTY,(mc,handler,b,reply)->{
            String label=b.readString(64);
            int count=b.readVarInt();
            if(count<0 || count>256)return;
            Map<UUID,Member> next=new LinkedHashMap<>();
            for(int i=0;i<count;i++){
                UUID id=b.readUuid();
                float hp=b.readFloat(),max=b.readFloat();
                int distance=b.readVarInt();BlockPos pos=b.readBlockPos();
                if(Float.isFinite(hp+max) && hp>=0 && max>0 && distance>=0)
                    next.put(id,new Member(id,Math.min(hp,max),max,distance,pos));
            }
            mc.execute(()->{
                if(mc.player==null || handler!=mc.getNetworkHandler())return;
                team=label;
                lastUpdate=Util.getMeasuringTimeMs();
                replace(mc,Feedback.sharing==Wire.PRIVATE || Feedback.sharing==Wire.TEAM_ONLY && team.isEmpty()?Map.of():next);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.REPLY,(mc,handler,b,reply)->{
            if(b.readableBytes()!=25)return;
            long seq=b.readLong();
            UUID id=b.readUuid();int kind=b.readUnsignedByte();
            mc.execute(()->{
                if(kind>1 || handler!=mc.getNetworkHandler() || !allowed(mc,id))return;
                for(var ping:BlickClient.pings)if(ping.seq()==seq){
                    ping.answers().put(id,kind);
                    if(ping.owner().equals(mc.player.getUuid()))Feedback.ping(15);
                    break;
                }
            });
        });
    }
    static void tick(MinecraftClient mc){
        if(announced!=Feedback.sharing && ClientPlayNetworking.canSend(Wire.SHARE)){
            var out=PacketByteBufs.create();
            out.writeByte(Feedback.sharing);
            ClientPlayNetworking.send(Wire.SHARE,out);
            announced=Feedback.sharing;
            if(announced==Wire.PRIVATE || announced==Wire.TEAM_ONLY && team.isEmpty())replace(mc,Map.of());
        }
        if(!members.isEmpty() && Util.getMeasuringTimeMs()-lastUpdate>4000)replace(mc,Map.of());
    }
    static void reset(){members=Map.of();team="";announced=-1;lastUpdate=0;}
    static boolean allowed(MinecraftClient mc,UUID id){
        return mc.player!=null && (mc.player.getUuid().equals(id) || members.containsKey(id));
    }
    static List<UUID> roster(){
        return members.values().stream().filter(m->m.health>0).map(Member::id).sorted().toList();
    }
    static BlockPos position(UUID id,BlockPos fallback){
        var m=members.get(id);
        return m==null?fallback:m.pos;
    }
    static float hp(UUID id){var m=members.get(id);return m==null?0:m.health/m.max;}
    static boolean critical(UUID id){var m=members.get(id);return m!=null && m.critical();}
    static int size(){return members.size();}
    private static void replace(MinecraftClient mc,Map<UUID,Member> next){
        boolean removed=!next.keySet().containsAll(members.keySet());
        members=next;
        for(var member:next.values())if(member.health>0)Atlas.sample(member.id,member.pos);
        if(!removed)return;
        Atlas.prune(mc);
        LiveView.prune(mc);
        AllyAlerts.prune(mc);
        Emotes.prune(mc);
        BlickClient.pings.removeIf(p->!allowed(mc,p.owner()) || p.target()!=null && !allowed(mc,p.target()));
        for(var ping:BlickClient.pings)ping.answers().keySet().removeIf(id->!allowed(mc,id));
        if(mc.currentScreen instanceof SightMap s)s.prune();
        if(mc.currentScreen instanceof CornerMap c)c.prune();
        XaeroBridge.prune(mc);
    }
    static BlickClient.Ping incoming(MinecraftClient mc){
        UUID self=mc.player.getUuid();
        for(int i=BlickClient.pings.size()-1;i>=0;i--){
            var ping=BlickClient.pings.get(i);
            if(ping.expires()>Util.getMeasuringTimeMs() && !ping.owner().equals(self) && !ping.answers().containsKey(self))return ping;
        }
        return null;
    }
    static void reply(MinecraftClient mc,boolean coming){
        var ping=incoming(mc);
        if(ping==null){BlickClient.hint(mc,"暂无待回应的队友信号");return;}
        if(!ClientPlayNetworking.canSend(Wire.REPLY))return;
        var out=PacketByteBufs.create();
        out.writeLong(ping.seq());out.writeByte(coming?1:0);
        ClientPlayNetworking.send(Wire.REPLY,out);
    }
    static String receipt(MinecraftClient mc,BlickClient.Ping ping){
        if(ping.answers().isEmpty())return "";
        var latest=ping.answers().entrySet().stream().reduce((a,b)->b).orElseThrow();
        String who=latest.getKey().equals(mc.player.getUuid())?"你":BlickClient.name(mc,latest.getKey());
        return "  ·  "+who+(latest.getValue()==1?"正赶来":"已收到")+(ping.answers().size()>1?"  共"+ping.answers().size()+"人回应":"");
    }
    static void draw(DrawContext c,MinecraftClient mc,int w,int h,List<BlickClient.HudBox> occupied){
        if(!Feedback.roster || mc.currentScreen!=null || members.isEmpty())return;
        var list=new ArrayList<>(members.values());
        list.sort(Comparator.comparingInt((Member m)->m.health==0?2:m.critical()?0:1).thenComparing(Member::id));
        int width=Math.min(115,w/3);
        for(int rows=Math.min(4,list.size());rows>=1;rows--){
            int height=19+rows*23;
            var spot=HudLayout.locate(HudLayout.Part.ROSTER,w,h,width,height,occupied);
            if(spot!=null){
                int x=spot.left(),y=spot.top();
                occupied.add(new BlickClient.HudBox(x-2,y-2,x+width+2,y+height+2));
                c.fill(x,y,x+width,y+height,alpha(PANEL,231));
                c.fill(x,y,x+width,y+17,SURFACE);
                c.fill(x,y,x+2,y+17,ACCENT);
                c.drawTextWithShadow(mc.textRenderer,"队友",x+7,y+4,WHITE);
                String count=rows<list.size()?rows+" / "+list.size():list.size()+" 人";
                c.drawTextWithShadow(mc.textRenderer,count,x+width-6-mc.textRenderer.getWidth(count),y+4,MUTED);
                for(int i=0;i<rows;i++){
                    var m=list.get(i);
                    int top=y+18+i*23;
                    boolean active=m.id.equals(LiveView.watching);
                    if(active)c.fill(x+1,top,x+width-1,top+22,SELECTED);
                    face(c,m.id,x+5,top+4,14);
                    String dist=m.health==0?"倒下":m.distance+"m";
                    int right=x+width-6,left=x+24;
                    int dx=right-mc.textRenderer.getWidth(dist);
                    int color=m.critical()?0xffff766b:ACCENT;
                    c.drawTextWithShadow(mc.textRenderer,mc.textRenderer.trimToWidth(BlickClient.name(mc,m.id),dx-left-4),left,top+3,WHITE);
                    c.drawTextWithShadow(mc.textRenderer,dist,dx,top+3,m.critical()?color:MUTED);
                    c.fill(left,top+15,right,top+18,LINE);
                    c.fill(left,top+15,left+Math.round((right-left)*m.health/m.max),top+18,color);
                }
                return;
            }
        }
    }
}
