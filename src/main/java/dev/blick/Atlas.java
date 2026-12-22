package dev.blick;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import static dev.blick.TacticalUi.*;

/** Session-only tracks. Every sample comes from the same scoped roster as the HUD. */
final class Atlas {
    record Sample(BlockPos pos,long at){}
    record Fall(UUID owner,List<Sample> path,long at){
        BlockPos end(){return path.get(path.size()-1).pos;}
        long span(){return Math.max(1,at-path.get(0).at);}
    }
    record Route(List<BlockPos> nodes,long expires){}
    private static final Map<UUID,Deque<Sample>> trails=new HashMap<>();
    private static final Map<UUID,Route> routes=new LinkedHashMap<>();
    private static final Deque<Fall> falls=new ArrayDeque<>();
    private static long nextSelf;
    static final int CORAL=0xffff8279;
    static final int CYAN=0xff85dfff;
    static void register(){
        ClientPlayNetworking.registerGlobalReceiver(Wire.ROUTE,(mc,h,b,r)->{
            if(b.readableBytes()<17)return;
            UUID id=b.readUuid();int count=b.readUnsignedByte();
            if(count==1 || count>Wire.MAX_NODES || b.readableBytes()!=count*8)return;
            List<BlockPos> nodes=new ArrayList<>();
            for(int i=0;i<count;i++)nodes.add(b.readBlockPos());
            mc.execute(()->{
                if(mc.getNetworkHandler()!=h || !Party.allowed(mc,id))return;
                routes.remove(id);
                if(!nodes.isEmpty()){
                    routes.put(id,new Route(List.copyOf(nodes),Util.getMeasuringTimeMs()+Wire.ROUTE_MS));
                    Feedback.ping(2);
                }
                String who=mc.player.getUuid().equals(id)?"你":BlickClient.name(mc,id);
                BlickClient.hint(mc,who+(nodes.isEmpty()?"已撤回路线":"分享了路线  ·  "+length(nodes)+"m"));
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.FALL,(mc,h,b,r)->{
            if(b.readableBytes()!=24)return;
            UUID id=b.readUuid();BlockPos end=b.readBlockPos();
            mc.execute(()->{
                if(mc.getNetworkHandler()!=h || !Party.allowed(mc,id))return;
                sample(id,end);
                var path=List.copyOf(trails.remove(id));
                var fall=new Fall(id,path,path.get(path.size()-1).at);
                falls.addFirst(fall);
                while(falls.size()>6)falls.removeLast();
                if(!mc.player.getUuid().equals(id))BlickClient.hint(mc,BlickClient.name(mc,id)+" 倒下了  ·  战术地图按 C 回看");
                BlickClient.pings.removeIf(p->id.equals(p.target()));
            });
        });
    }
    static void sample(UUID id,BlockPos pos){
        long now=Util.getMeasuringTimeMs();
        var path=trails.computeIfAbsent(id,k->new ArrayDeque<>());
        if(!path.isEmpty() && (path.getLast().pos.getSquaredDistance(pos)>24*24 || now-path.getLast().at>3000))path.clear();
        path.addLast(new Sample(pos,now));
        while(path.size()>40 || path.getFirst().at<now-16000)path.removeFirst();
    }
    static void tick(MinecraftClient mc){
        long now=Util.getMeasuringTimeMs();
        if(now>=nextSelf && mc.player.isAlive()){sample(mc.player.getUuid(),mc.player.getBlockPos());nextSelf=now+500;}
        routes.values().removeIf(r->r.expires<=now);
        falls.removeIf(f->now-f.at>120000);
    }
    static void prune(MinecraftClient mc){
        trails.keySet().removeIf(id->!Party.allowed(mc,id));
        routes.keySet().removeIf(id->!Party.allowed(mc,id));
        falls.removeIf(f->!Party.allowed(mc,f.owner));
    }
    static void reset(){trails.clear();routes.clear();falls.clear();nextSelf=0;}
    static boolean hasRoute(UUID id){return routes.containsKey(id);}
    static boolean valid(Fall f){return falls.contains(f);}
    static Fall next(Fall f){
        if(f==null)return falls.peekFirst();
        var it=falls.iterator();
        while(it.hasNext())if(it.next()==f)return it.hasNext()?it.next():falls.peekFirst();
        return falls.peekFirst();
    }
    static void track(UUID id){
        if(!ClientPlayNetworking.canSend(Wire.TRACK))return;
        var out=PacketByteBufs.create();out.writeUuid(id);ClientPlayNetworking.send(Wire.TRACK,out);
    }
    static void send(List<BlockPos> nodes){
        if(!ClientPlayNetworking.canSend(Wire.ROUTE))return;
        var out=PacketByteBufs.create();out.writeByte(nodes.size());
        for(var node:nodes)out.writeBlockPos(node);
        ClientPlayNetworking.send(Wire.ROUTE,out);
    }
    static int length(List<BlockPos> path){
        double d=0;
        for(int i=1;i<path.size();i++)d+=Math.sqrt(path.get(i-1).getSquaredDistance(path.get(i)));
        return (int)Math.round(d);
    }
    interface Projection {
        int x(BlockPos p);
        int y(BlockPos p);
        boolean visible(BlockPos p);
    }
    static void line(DrawContext c,int x,int y,int u,int v,int size,int color){
        int length=(int)Math.round(Math.hypot(u-x,v-y));
        if(length<1 || length>4096)return;
        var m=c.getMatrices();
        m.push();m.translate(x+.5,y+.5,0);
        m.multiply(RotationAxis.POSITIVE_Z.rotation((float)Math.atan2(v-y,u-x)));
        c.fill(0,-size/2,length,size-size/2,color);
        m.pop();
    }
    static void render(DrawContext c,Projection map,List<BlockPos> draft){
        var mc=MinecraftClient.getInstance();
        UUID self=mc.player.getUuid();
        long now=Util.getMeasuringTimeMs();
        for(var entry:trails.entrySet()){
            int color=entry.getKey().equals(self)?CYAN:0xff78efce;
            Sample prev=null;
            for(var s:entry.getValue()){
                if(!map.visible(s.pos) || now-s.at>16000){prev=null;continue;}
                if(prev!=null && !s.pos.equals(prev.pos)){
                    int x=map.x(prev.pos),y=map.y(prev.pos),u=map.x(s.pos),v=map.y(s.pos);
                    line(c,x,y,u,v,4,0x900b1922);
                    int alpha=(int)(68+187*(1-(now-s.at)/16000.0));
                    line(c,x,y,u,v,2,(alpha<<24)|(color&0xffffff));
                    c.fill(x-1,y-1,x+2,y+2,WHITE);
                }
                prev=s;
            }
        }
        for(var e:routes.entrySet()){
            boolean own=self.equals(e.getKey());
            if(own && !draft.isEmpty())continue;
            Route r=e.getValue();
            route(c,map,r.nodes,own?GOLD:CYAN);
        }
        if(!draft.isEmpty())route(c,map,draft,ACCENT);
        for(var f:falls)if(map.visible(f.end()))cross(c,map.x(f.end()),map.y(f.end()));
    }
    static void cross(DrawContext c,int x,int y){
        c.fill(x-6,y-6,x+7,y+7,PANEL);
        corners(c,x-6,y-6,13,13,4,CORAL);
        for(int i=-3;i<=3;i++){
            c.fill(x+i-1,y+i,x+i+2,y+i+1,CORAL);
            c.fill(x+i-1,y-i,x+i+2,y-i+1,CORAL);
        }
    }
    private static void route(DrawContext c,Projection map,List<BlockPos> nodes,int ink){
        BlockPos prev=null;
        double drift=Feedback.reducedMotion?0:(Util.getMeasuringTimeMs()%1200)/1200.0;
        double offset=0;
        for(var p:nodes){
            if(!map.visible(p)){prev=null;continue;}
            int x=map.x(p),y=map.y(p);
            if(prev!=null){
                int u=map.x(prev),v=map.y(prev);
                double d=Math.hypot(x-u,y-v);
                line(c,u,v,x,y,7,0x550a1820);line(c,u,v,x,y,5,PANEL);
                line(c,u,v,x,y,3,ink);
                for(double t=(drift*20+20-offset%20)%20;t<d && d<4096;t+=20){
                    int a=(int)Math.round(u+t*(x-u)/d),b=(int)Math.round(v+t*(y-v)/d);
                    c.fill(a-1,b-1,a+2,b+2,WHITE);
                }
                offset+=d;
            }else{
                c.fill(x-4,y-4,x+5,y+5,PANEL);c.drawBorder(x-3,y-3,7,7,ink);
            }
            prev=p;
        }
        if(prev==null)return;
        int x=map.x(prev),y=map.y(prev);
        c.fill(x-2,y-15,x+2,y+2,PANEL);c.fill(x-1,y-14,x+1,y+1,WHITE);
        for(int i=0;i<8;i++)c.fill(x+1+i,y-14+i/2,x+2+i,y-6-i/2,ink);
    }
    static void legend(DrawContext c,Projection map,int left,int width,int height){
        var mc=MinecraftClient.getInstance();
        var font=mc.textRenderer;
        int top=33;
        long now=Util.getMeasuringTimeMs();
        for(var e:routes.entrySet()){
            var r=e.getValue();
            if(r.nodes.stream().noneMatch(p->map.visible(p) && map.x(p)>=left && map.x(p)<width && map.y(p)>=30 && map.y(p)<height-30))continue;
            boolean own=mc.player.getUuid().equals(e.getKey());
            int ink=own?GOLD:CYAN;
            String who=own?"我的路线":BlickClient.name(mc,e.getKey());
            String tag=font.trimToWidth(who,64)+"   "+length(r.nodes)+"m  ·  "+Math.max(0,(r.expires-now+999)/1000)+"s";
            int x=left+9,w=font.getWidth(tag)+29;
            c.fill(x,top,x+w,top+19,0xed0c1923);
            c.fill(x,top+18,x+(int)(w*MathHelper.clamp((r.expires-now)/(float)Wire.ROUTE_MS,0,1)),top+19,ink);
            c.fill(x+7,top+5,x+8,top+14,WHITE);
            for(int i=0;i<6;i++)c.fill(x+8+i,top+5+i/2,x+9+i,top+11-i/2,ink);
            c.drawTextWithShadow(font,tag,x+20,top+5,ink);
            top+=22;if(top>=80)return;
        }
    }
}
