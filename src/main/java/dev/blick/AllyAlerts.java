package dev.blick;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import static dev.blick.TacticalUi.*;

final class AllyAlerts {
    private record Alert(UUID id,float hp,float max,float lost,float trail,long start,long updated){
        boolean critical(){return hp<=max*.30f;}
        long life(){return critical()?4200:2900;}
        float fraction(){return hp/max;}
    }
    private static final Map<UUID,Alert> active=new HashMap<>();

    static void init(){
        ClientPlayNetworking.registerGlobalReceiver(Wire.HURT,(mc,handler,buf,reply)->{
            if(buf.readableBytes()!=28)return;
            UUID id=buf.readUuid();
            float hp=buf.readFloat(),max=buf.readFloat(),loss=buf.readFloat();
            if(!Float.isFinite(hp+max+loss) || max<=0 || hp<0 || loss<=0)return;
            mc.execute(()->{
                if(!Feedback.alerts || !Party.allowed(mc,id) || handler!=mc.getNetworkHandler()
                        || id.equals(mc.player.getUuid()) || handler.getPlayerListEntry(id)==null)return;
                long now=Util.getMeasuringTimeMs();
                Alert old=active.get(id);
                boolean merge=old!=null && old.hp>0 && now-old.updated<1500;
                var next=new Alert(id,Math.min(hp,max),max,loss+(merge?old.lost:0),
                        Math.min(1,(hp+loss)/max),merge?old.start:now,now);
                active.put(id,next);
                if(!merge || (!old.critical() && next.critical()))Feedback.hurt(next.critical());
            });
        });
    }
    static void prune(MinecraftClient mc){active.keySet().removeIf(id->!Party.allowed(mc,id));}
    static void clear(){active.clear();}
    static void tick(MinecraftClient mc){
        long now=Util.getMeasuringTimeMs();
        active.values().removeIf(a->now-a.updated>=a.life() || mc.getNetworkHandler().getPlayerListEntry(a.id)==null);
    }
    private static Alert priority(){
        return active.values().stream().min(Comparator.comparingInt((Alert v)->v.hp==0?2:v.critical()?0:1)
                .thenComparingLong(v->-v.updated)).orElse(null);
    }
    static UUID focus(){
        Alert a=priority();
        return a==null || a.hp<=0?null:a.id;
    }
    static UUID emergency(){
        Alert a=priority();
        return Feedback.locate && Feedback.alerts && a!=null && a.critical() && a.hp>0?a.id:null;
    }
    static boolean down(UUID id){
        Alert a=active.get(id);
        return a!=null && a.hp<=0;
    }
    static void draw(DrawContext c,MinecraftClient mc,int width,int height,List<BlickClient.HudBox> occupied){
        if(active.isEmpty() || mc.currentScreen!=null)return;
        Alert a=priority();
        long now=Util.getMeasuringTimeMs();
        boolean canWatch=a.hp>0 && !a.id.equals(LiveView.watching);
        String key=mc.textRenderer.trimToWidth(BlickClient.assist.getBoundKeyLocalizedText().getString(),28);
        if(a.critical() && Feedback.locate && width>=400)key+=" / "+mc.textRenderer.trimToWidth(BlickClient.quickMap.getBoundKeyLocalizedText().getString(),24);
        int keyWidth=canWatch?mc.textRenderer.getWidth(key)+15:0;
        int w=Math.min(148+keyWidth,width/2-4);
        var spot=HudLayout.locate(HudLayout.Part.HURT,width,height,w,31,occupied);
        if(spot==null)return;
        int x=spot.left(),y=spot.top();
        occupied.add(new BlickClient.HudBox(x-2,y-2,x+w+2,y+32));
        float t=Feedback.reducedMotion?1:MathHelper.clamp(Math.min((now-a.start)/155f,(a.updated+a.life()-now)/205f),0,1);
        float ease=1-(1-t)*(1-t);
        int accent=a.critical()?0xffff716a:GOLD;
        int left=x+27,right=x+w-7-keyWidth;
        c.getMatrices().push();
        c.getMatrices().translate(0,-Math.round(6*(1-ease)),0);
        c.fill(x,y,x+w,y+30,alpha(PANEL,244));
        c.fill(x,y,x+2,y+30,accent);
        face(c,a.id,x+6,y+7,16);
        if(canWatch)TacticalUi.key(c,key,right+6,y+8);
        String health=(int)Math.ceil(a.hp)+"/"+(int)Math.ceil(a.max);
        String label=a.hp<=0?"倒下":a.critical()?"危急":"受伤";
        String suffix=label+"  "+health;
        int end=right-mc.textRenderer.getWidth(suffix);
        c.drawTextWithShadow(mc.textRenderer,mc.textRenderer.trimToWidth(BlickClient.name(mc,a.id),end-left-4),left,y+5,WHITE);
        c.drawTextWithShadow(mc.textRenderer,suffix,end,y+5,accent);
        String damage="-"+(int)Math.ceil(a.lost);
        int span=right-left-mc.textRenderer.getWidth(damage)-4;
        float trail=Feedback.reducedMotion?0:MathHelper.clamp(1-(now-a.updated-120)/590f,0,1);
        c.fill(left,y+18,left+span,y+24,LINE);
        c.fill(left,y+18,left+Math.round(span*MathHelper.lerp(trail,a.fraction(),a.trail)),y+24,0xffffe1ba);
        c.fill(left,y+18,left+Math.round(span*a.fraction()),y+24,accent);
        for(int i=1;i<10;i++)c.fill(left+span*i/10,y+18,left+span*i/10+1,y+24,PANEL);
        c.drawTextWithShadow(mc.textRenderer,damage,right-mc.textRenderer.getWidth(damage),y+16,WHITE);
        c.fill(x+2,y+29,x+2+Math.round((w-2)*MathHelper.clamp(1-(now-a.updated)/(float)a.life(),0,1)),y+30,accent);
        c.getMatrices().pop();
    }
}
