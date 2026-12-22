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
    private static final Map<UUID,BlickClient.HudBox> rowsOnScreen=new LinkedHashMap<>();
    private static net.minecraft.client.gui.screen.Screen owner;
    private static List<UUID> order=List.of();
    private static int offset;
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
                    if(ping.owner().equals(mc.player.getUuid()))Feedback.reply();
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
    static void reset(){members=Map.of();team="";announced=-1;lastUpdate=0;owner=null;order=List.of();rowsOnScreen.clear();}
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
    static BlickClient.HudBox row(UUID id){return rowsOnScreen.get(id);}
    static UUID at(MinecraftClient mc,double x,double y){
        if(owner==null || owner!=mc.currentScreen || mc.options.hudHidden)return null;
        for(var entry:rowsOnScreen.entrySet()){
            var b=entry.getValue();
            if(x>=b.left() && x<b.right() && y>=b.top() && y<b.bottom())return entry.getKey();
        }
        return null;
    }
    static boolean click(MinecraftClient mc,double x,double y,int button){
        if(button!=0 && button!=1)return false;
        var id=at(mc,x,y);
        if(id==null)return false;
        BlickClient.portrait(mc,id,button==1);
        return true;
    }
    static boolean scroll(MinecraftClient mc,double x,double y,double delta){
        if(at(mc,x,y)==null)return false;
        offset+=delta<0?1:-1;
        return true;
    }
    static void pin(DrawContext c,int x,int y){
        c.fill(x-1,y-1,x+6,y+8,PANEL);
        c.fill(x,y,x+5,y+1,GOLD);
        c.fill(x+1,y+1,x+4,y+3,GOLD);
        c.fill(x,y+3,x+5,y+4,GOLD);
        c.fill(x+2,y+4,x+3,y+7,GOLD);
    }
    static void draw(DrawContext c,MinecraftClient mc,int w,int h,List<BlickClient.HudBox> occupied){
        rowsOnScreen.clear();
        boolean edit=mc.currentScreen instanceof InsetEditor || mc.currentScreen instanceof OrbitEditor;
        if(!edit){owner=null;offset=0;order=List.of();}
        if(!Feedback.roster || mc.currentScreen!=null && !edit || members.isEmpty())return;
        var list=new ArrayList<>(members.values());
        list.sort(Comparator.comparingInt((Member m)->m.health==0?2:m.critical()?0:1).thenComparing(Member::id));
        if(edit){
            if(owner!=mc.currentScreen){owner=mc.currentScreen;offset=0;order=list.stream().map(Member::id).toList();}
            // Do not move a row out from under the pointer when a teammate takes damage.
            list.sort(Comparator.comparingInt(m->{int i=order.indexOf(m.id);return i<0?Integer.MAX_VALUE:i;}));
        }
        int mx=(int)(mc.mouse.getX()*w/mc.getWindow().getWidth()),my=(int)(mc.mouse.getY()*h/mc.getWindow().getHeight());
        int width=Math.min(115,w/3);
        for(int rows=Math.min(4,list.size());rows>=1;rows--){
            int height=19+rows*23;
            var spot=HudLayout.locate(HudLayout.Part.ROSTER,w,h,width,height,occupied);
            if(spot!=null){
                int x=spot.left(),y=spot.top();
                offset=Math.max(0,Math.min(offset,list.size()-rows));
                occupied.add(new BlickClient.HudBox(x-2,y-2,x+width+2,y+height+2));
                c.fill(x,y,x+width,y+height,alpha(PANEL,231));
                c.fill(x,y,x+width,y+17,SURFACE);
                c.fill(x,y,x+2,y+17,ACCENT);
                String count=rows<list.size()?(offset+1)+"–"+(offset+rows)+"/"+list.size():list.size()+" 人";
                String header=edit?"左键选人  右键固定":"队友";
                if(mc.textRenderer.getWidth(header)>width-12)header="左选  右固定";
                c.drawTextWithShadow(mc.textRenderer,header,x+7,y+4,WHITE);
                if(mc.textRenderer.getWidth(header+count)<width-16)
                    c.drawTextWithShadow(mc.textRenderer,count,x+width-6-mc.textRenderer.getWidth(count),y+4,MUTED);
                for(int i=0;i<rows;i++){
                    var m=list.get(i+offset);
                    int top=y+18+i*23;
                    boolean active=m.id.equals(LiveView.watching);
                    if(edit)rowsOnScreen.put(m.id,new BlickClient.HudBox(x,top,x+width,top+23));
                    boolean hot=edit && mx>=x && mx<x+width && my>=top && my<top+23;
                    if(active || hot)c.fill(x+1,top,x+width-1,top+22,hot?LINE:SELECTED);
                    if(hot)corners(c,x+1,top,width-2,22,4,BlickClient.pinned(m.id)?GOLD:ACCENT);
                    face(c,m.id,x+5,top+4,14);
                    if(BlickClient.pinned(m.id))pin(c,x+15,top+12);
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
