package dev.blick;

import java.util.*;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.*;
import org.lwjgl.glfw.GLFW;
import static dev.blick.TacticalUi.*;

/** A transparent input layer over the real minimap, with north-up shared tiles for distant players. */
final class CornerMap extends Screen {
    private record Patch(String name,BlockPos center,Map<BlockPos,Integer> cells,long time) {}
    private final Map<UUID,Patch> patches=new LinkedHashMap<>();
    private final MapGesture gesture=new MapGesture();
    private UUID subject,emergency;
    private int mx,my,zoom=4,scroll;
    private BlockPos cursor;
    private MiniProjection map;
    private boolean nativeMap,detail,mouseMoved;
    CornerMap(){super(Text.literal("小地图"));}
    @Override protected void init(){if(patches.isEmpty())emergency=AllyAlerts.emergency();SightMap.subscription(true);}
    @Override public boolean shouldPause(){return false;}
    @Override public void removed(){
        gesture.cancel();
        if(client.player!=null)LiveView.preview(client,null);
        SightMap.subscription(false);
    }
    void prune(){
        patches.keySet().removeIf(id->!Party.allowed(client,id));
        cursor=null;gesture.cancel();emergency=null;
        if(subject!=null && !Party.allowed(client,subject))focus(client.player.getUuid());
    }
    void update(UUID id,String name,BlockPos center,Map<BlockPos,Integer> cells){
        patches.put(id,new Patch(name,center,cells,Util.getMeasuringTimeMs()));
        if(id.equals(emergency) && id.equals(AllyAlerts.emergency()) && !gesture.active())focus(id);
    }
    private void focus(UUID id){
        emergency=null;
        UUID next=client.player.getUuid().equals(id)?null:id;
        if(Objects.equals(subject,next))return;
        subject=next;detail=false;
        LiveView.preview(client,subject);
    }
    private MiniProjection projection(){
        MiniProjection local=MiniProjection.current();
        nativeMap=local!=null && subject==null && !detail;
        if(nativeMap)return local;
        int radius=Math.min(64,Math.min((height-75)/2,(width-160)/2));
        int x=local==null?width-radius-10:MathHelper.clamp(local.x(),radius+9,width-radius-9);
        int y=local==null?radius+10:MathHelper.clamp(local.y(),radius+9,height-radius-35);
        BlockPos center=subject==null?client.player.getBlockPos():patches.get(subject).center;
        return new MiniProjection(x,y,radius,zoom,1,0,false,Vec3d.ofCenter(center));
    }
    private void drawRoster(DrawContext c,MiniProjection local){
        int w=Math.min(132,width/3+6);
        int x=local.x()<width/2?Math.min(width-w-5,local.x()+local.radius()+12):
                Math.max(5,local.x()-local.radius()-w-12);
        int cap=Math.min(5,(height-118)/20);
        int rows=Math.min(cap,patches.size());
        int y=MathHelper.clamp(local.y()-local.radius(),7,height-rows*20-112);
        int bottom=y+21+rows*20;
        c.fill(x,y,x+w,bottom,PANEL);
        c.fill(x,y,x+w,y+19,SURFACE);
        c.fill(x,y,x+2,y+19,ACCENT);
        c.drawTextWithShadow(textRenderer,"定位队友",x+7,y+5,WHITE);
        c.drawTextWithShadow(textRenderer,"E",x+w-14,y+5,MUTED);
        scroll=MathHelper.clamp(scroll,0,patches.size()-rows);
        int i=0;
        for(var entry:patches.entrySet()){
            int idx=i++-scroll;
            if(idx<0 || idx>=rows)continue;
            int top=y+20+idx*20;
            UUID id=entry.getKey();
            boolean self=id.equals(client.player.getUuid());
            if(mouseMoved && !gesture.active() && mx>=x && mx<x+w && my>=top && my<top+20)focus(id);
            if(self?subject==null:id.equals(subject))c.fill(x+2,top,x+w-2,top+19,SELECTED);
            var patch=entry.getValue();
            face(c,id,x+6,top+3,12);
            String dist=self?"自己":Math.round(client.player.getPos().distanceTo(Vec3d.ofCenter(patch.center)))+"m";
            int right=x+w-6-textRenderer.getWidth(dist);
            c.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(patch.name,right-x-26),x+22,top+5,Party.critical(id)?0xffff766b:WHITE);
            c.drawTextWithShadow(textRenderer,dist,right,top+5,MUTED);
        }
        if(subject!=null) {
            int h=w*9/16;
            LiveView.drawPreview(c,x,bottom+2,w,h);
            corners(c,x,bottom+2,w,h,6,ACCENT);
            if(!LiveView.fresh())c.drawCenteredTextWithShadow(textRenderer,"连接中…",x+w/2,bottom+h/2,MUTED);
            else if(mx>=x && mx<x+w && my>=bottom+2 && my<bottom+2+h)cursor=LiveView.remoteHit;
        }
    }
    @Override public void render(DrawContext c,int mouseX,int mouseY,float delta){
        if(client.player==null)return;
        mouseMoved=mouseX!=mx || mouseY!=my;
        mx=mouseX;my=mouseY;cursor=null;
        patches.values().removeIf(p->Util.getMeasuringTimeMs()-p.time>3000);
        if(subject!=null && !patches.containsKey(subject))focus(client.player.getUuid());
        map=projection();
        drawRoster(c,map);
        map=projection();
        int r=map.radius(),cx=map.x(),cy=map.y(),x=cx-r,y=cy-r;
        if(!nativeMap){
            c.fill(x-5,y-5,x+2*r+5,y+2*r+5,PANEL);
            c.fill(x,y,x+2*r,y+2*r,SURFACE);
            for(int i=-r;i<r;i++)if(i%(zoom*4)==0){
                c.fill(cx+i,y,cx+i+1,y+2*r,0x244e7c8c);
                c.fill(x,cy+i,x+2*r,cy+i+1,0x244e7c8c);
            }
        }
        // One logical GUI pixel may span multiple blocks at the native zoom.
        var window=client.getWindow();
        double px=nativeMap?client.mouse.getX()*width/window.getWidth():mx+.5;
        double py=nativeMap?client.mouse.getY()*height/window.getHeight():my+.5;
        boolean inside=map.inside(px,py);
        int bx=map.bx(px,py), bz=map.bz(px,py);
        int floor=subject==null?client.player.getBlockY()-1:patches.get(subject).center.getY()-1;
        c.enableScissor(x,y,x+2*r,y+2*r);
        for(var patch:patches.values())for(var e:patch.cells.entrySet()){
            var p=e.getKey();
            if(Math.abs(p.getY()-floor)>3)continue;
            if(inside && p.getX()==bx && p.getZ()==bz &&
                    (cursor==null || Math.abs(p.getY()-floor)<Math.abs(cursor.getY()-floor)))cursor=p;
            if(nativeMap)continue;
            int u=map.sx(p)-zoom/2,v=map.sy(p)-zoom/2;
            if(u+zoom>x && v+zoom>y && u<x+2*r && v<y+2*r)c.fill(u,v,u+zoom,v+zoom,0xff000000|e.getValue());
        }
        Atlas.render(c,new Atlas.Projection(){
            public int x(BlockPos p){return map.sx(p);}
            public int y(BlockPos p){return map.sy(p);}
            public boolean visible(BlockPos p){
                return Math.abs(p.getY()-floor)<=3 && map.inside(x(p),y(p));
            }
        },List.of());
        if(!nativeMap){
            face(c,subject==null?client.player.getUuid():subject,cx-5,cy-5,10);
            c.drawBorder(cx-6,cy-6,12,12,ACCENT);
            c.drawCenteredTextWithShadow(textRenderer,"N",cx,y+3,WHITE);
        }
        for(var ping:BlickClient.pings){
            int u=map.sx(ping.pos()),v=map.sy(ping.pos());
            if(!map.inside(u,v))continue;
            pulse(c,ping,u,v,16);
            glyph(c,ping.type(),u,v,1,0xff000000|Wire.COLORS[ping.type()]);
        }
        if(gesture.active())cursor=gesture.target();
        if(inside && cursor!=null)corners(c,map.sx(cursor)-6,map.sy(cursor)-6,13,13,4,GOLD);
        c.disableScissor();
        if(!nativeMap || !map.round())corners(c,x-2,y-2,r*2+4,r*2+4,9,ACCENT);
        if(!gesture.active()){
            String key=BlickClient.signal.getBoundKeyLocalizedText().getString();
            String text=cursor!=null?key+"  ·  "+cursor.toShortString():
                    patches.isEmpty()?"正在接收视野…":inside?"此处暂无共享视野":"悬停队友   滚轮缩放   "+key+" 发信号";
            int half=textRenderer.getWidth(text)/2+8;
            int at=MathHelper.clamp(cx,half+4,width-half-4);
            int line=y+r*2+25<height?y+r*2+6:y-20;
            c.fill(at-half,line,at+half,line+17,PANEL);
            c.drawCenteredTextWithShadow(textRenderer,text,at,line+4,cursor==null?WHITE:GOLD);
        }
        gesture.render(c,width,height,mx,my);
    }
    @Override public boolean mouseScrolled(double x,double y,double amount){
        if(gesture.active())gesture.page();
        else if(map!=null && map.inside(x,y)){
            zoom=MathHelper.clamp(zoom+(amount>0?1:-1),2,10);detail=true;
        } else scroll+=amount>0?-1:1;
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(BlickClient.reply.matchesKey(key,scan)){Party.reply(client,hasShiftDown());return true;}
        if(key==GLFW.GLFW_KEY_ESCAPE && gesture.active()){gesture.cancel();return true;}
        if(BlickClient.signal.matchesKey(key,scan)){gesture.begin(cursor,mx,my);return true;}
        if(key==GLFW.GLFW_KEY_E && !patches.isEmpty() && !gesture.active()){
            var ids=new ArrayList<>(patches.keySet());
            int next=(ids.indexOf(subject==null?client.player.getUuid():subject)+1)%ids.size();
            focus(ids.get(next));scroll=Math.max(0,next-3);return true;
        }
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(BlickClient.interact.matchesKey(key,scan)){close();return true;}
        if(BlickClient.signal.matchesKey(key,scan)){gesture.release(client);return true;}
        return super.keyReleased(key,scan,mods);
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(BlickClient.signal.matchesMouse(button)){gesture.begin(cursor,mx,my);return true;}
        if(gesture.active())return true;
        if(button==1){focus(client.player.getUuid());detail=false;}
        if(button==0 && cursor!=null)BlickClient.send(client,cursor,8);
        return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(BlickClient.interact.matchesMouse(button))close();
        else if(BlickClient.signal.matchesMouse(button))gesture.release(client);
        return true;
    }
}
