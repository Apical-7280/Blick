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
    private final Map<Long,BlockPos> visible=new HashMap<>();
    private final Map<UUID,BlickClient.HudBox> portraits=new LinkedHashMap<>();
    private final MapGesture gesture=new MapGesture();
    private PicturePointer picture;
    private UUID subject,emergency;
    private int mx,my,zoom=4,scroll;
    private BlockPos cursor;
    private MiniProjection map;
    private boolean nativeMap,detail,mouseMoved,pressed,panning;
    private double downX,downY,grabX,grabZ;
    private BlockPos pressedAt;
    private Vec3d center;
    private Integer level;
    private long eventId=Long.MIN_VALUE;
    private BlickClient.HudBox rosterArea,mapArea,eventButton;

    void reserve(List<BlickClient.HudBox> out){
        if(rosterArea!=null)out.add(rosterArea);
        if(mapArea!=null)out.add(mapArea);
    }
    private void recenter(){
        detail=pressed=panning=false;
        center=null;level=null;pressedAt=null;eventId=Long.MIN_VALUE;
    }
    private BlockPos anchor(){
        var patch=patches.get(subject);
        return patch==null?client.player.getBlockPos():patch.center;
    }
    private int floor(){return level!=null?level:anchor().getY()-1;}
    private void selectEvent(){
        var pings=BlickClient.pings;
        if(pings.isEmpty())return;
        int i=pings.size()-1;
        for(int j=0;j<pings.size();j++)if(pings.get(j).seq()==eventId){
            i=Math.floorMod(j-1,pings.size());break;
        }
        var ping=pings.get(i);
        BlockPos p=ping.pos();
        UUID closest=patches.entrySet().stream()
                .filter(e->e.getValue().center.getSquaredDistance(p)<=(Wire.SIGHT+2)*(Wire.SIGHT+2))
                .min(Comparator.comparingDouble(e->e.getValue().center.getSquaredDistance(p)))
                .map(Map.Entry::getKey).orElse(client.player.getUuid());
        focus(closest);
        detail=true;center=Vec3d.ofCenter(p);level=p.getY();eventId=ping.seq();
        cursor=null;
    }
    // Map navigation is local. Reproject the picked world point into the new north-up view.
    private void anchorAt(double wx,double wz,double x,double y){
        detail=true;eventId=Long.MIN_VALUE;
        var local=projection();
        center=new Vec3d(wx-(x-local.x())/zoom,floor()+.5,wz-(y-local.y())/zoom);
    }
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
        cursor=null;gesture.cancel();emergency=null;recenter();
        if(subject!=null && !Party.allowed(client,subject))focus(client.player.getUuid());
    }
    void update(UUID id,String name,BlockPos center,Map<BlockPos,Integer> cells){
        patches.put(id,new Patch(name,center,cells,Util.getMeasuringTimeMs()));
        if(id.equals(emergency) && id.equals(AllyAlerts.emergency()) && !gesture.active())focus(id);
    }
    private void focus(UUID id){
        emergency=null;
        recenter();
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
        return new MiniProjection(x,y,radius,zoom,1,0,false,center==null?Vec3d.ofCenter(anchor()):center);
    }
    private void drawRoster(DrawContext c,MiniProjection local){
        picture=null;
        portraits.clear();
        int w=Math.min(132,width/3+6);
        int x=local.x()<width/2?Math.min(width-w-5,local.x()+local.radius()+12):
                Math.max(5,local.x()-local.radius()-w-12);
        int cap=Math.min(5,(height-131)/20);
        int rows=Math.min(cap,patches.size());
        int y=MathHelper.clamp(local.y()-local.radius(),7,height-rows*20-124);
        int bottom=y+21+rows*20;
        c.fill(x,y,x+w,bottom,PANEL);
        c.fill(x,y,x+w,y+19,SURFACE);
        c.fill(x,y,x+2,y+19,ACCENT);
        String help=textRenderer.getWidth("左键选人  右键固定")<=w-25?"左键选人  右键固定":"左选  右固定";
        c.drawTextWithShadow(textRenderer,help,x+7,y+5,WHITE);
        c.drawTextWithShadow(textRenderer,"E",x+w-14,y+5,MUTED);
        scroll=MathHelper.clamp(scroll,0,patches.size()-rows);
        int i=0;
        for(var entry:patches.entrySet()){
            int idx=i++-scroll;
            if(idx<0 || idx>=rows)continue;
            int top=y+20+idx*20;
            UUID id=entry.getKey();
            boolean self=id.equals(client.player.getUuid());
            portraits.put(id,new BlickClient.HudBox(x,top,x+w,top+20));
            boolean over=mx>=x && mx<x+w && my>=top && my<top+20;
            if(mouseMoved && !pressed && !gesture.active() && over && !Objects.equals(subject,self?null:id))focus(id);
            if(self?subject==null:id.equals(subject))c.fill(x+2,top,x+w-2,top+19,SELECTED);
            if(over)corners(c,x+2,top,w-4,19,4,ACCENT);
            var patch=entry.getValue();
            face(c,id,x+6,top+3,12);
            if(BlickClient.pinned(id))Party.pin(c,x+14,top+11);
            else if(id.equals(LiveView.selected))c.fill(x+1,top+3,x+3,top+16,ACCENT);
            String dist=self?"自己":Math.round(client.player.getPos().distanceTo(Vec3d.ofCenter(patch.center)))+"m";
            int right=x+w-6-textRenderer.getWidth(dist);
            c.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(patch.name,right-x-26),x+22,top+5,Party.critical(id)?0xffff766b:WHITE);
            c.drawTextWithShadow(textRenderer,dist,right,top+5,MUTED);
        }
        if(subject!=null) {
            int h=w*9/16;
            picture=LiveView.drawPreview(c,x,bottom+2,w,h,mx,my,gesture.active());
            corners(c,x,bottom+2,w,h,6,ACCENT);
            if(!LiveView.fresh())c.drawCenteredTextWithShadow(textRenderer,"连接中…",x+w/2,bottom+h/2,MUTED);
            bottom+=h+2;
        }
        eventButton=null;
        if(!BlickClient.pings.isEmpty()){
            var ping=BlickClient.pings.get(BlickClient.pings.size()-1);
            for(var candidate:BlickClient.pings)if(candidate.seq()==eventId)ping=candidate;
            int top=bottom+3;
            eventButton=new BlickClient.HudBox(x,top,x+w,top+18);
            int color=0xff000000|Wire.COLORS[ping.type()];
            boolean over=eventButton.overlaps(mx,my,mx+1,my+1);
            c.fill(x,top,x+w,top+18,over?SELECTED:PANEL);
            glyph(c,ping.type(),x+10,top+8,1,color);
            String command=ping.seq()==eventId && BlickClient.pings.size()>1?"F 切换":"F 定位";
            int right=x+w-textRenderer.getWidth(command)-6;
            c.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(ping.label(client),right-x-23),x+19,top+5,color);
            c.drawTextWithShadow(textRenderer,command,right,top+5,over?WHITE:MUTED);
            float t=MathHelper.clamp((ping.expires()-Util.getMeasuringTimeMs())/(float)ping.lifetime(),0,1);
            c.fill(x,top+17,x+Math.round(w*t),top+18,color);
            bottom=top+18;
        }
        rosterArea=new BlickClient.HudBox(x-2,y-2,x+w+2,bottom+2);
    }
    @Override public void render(DrawContext c,int mouseX,int mouseY,float delta){
        if(client.player==null)return;
        mouseMoved=gesture.allowHover(mouseX,mouseY) && (mouseX!=mx || mouseY!=my);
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
        int floor=floor();
        visible.clear();
        c.enableScissor(x,y,x+2*r,y+2*r);
        for(var patch:patches.values())for(var e:patch.cells.entrySet()){
            var p=e.getKey();
            if(Math.abs(p.getY()-floor)>3)continue;
            if(nativeMap && (!inside || p.getX()!=bx || p.getZ()!=bz))continue;
            int u=cx+(int)Math.round((p.getX()-map.origin().x)*zoom);
            int v=cy+(int)Math.round((p.getZ()-map.origin().z)*zoom);
            if(!nativeMap && (u+zoom<=x || v+zoom<=y || u>=x+2*r || v>=y+2*r))continue;
            long key=ChunkPos.toLong(p.getX(),p.getZ());
            var previous=visible.get(key);
            if(previous!=null && Math.abs(previous.getY()-floor)<=Math.abs(p.getY()-floor))continue;
            visible.put(key,p);
            if(!nativeMap)c.fill(u,v,u+zoom,v+zoom,terrain(e.getValue()));
        }
        if(inside)cursor=visible.get(ChunkPos.toLong(bx,bz));
        Atlas.render(c,new Atlas.Projection(){
            public int x(BlockPos p){return map.sx(p);}
            public int y(BlockPos p){return map.sy(p);}
            public boolean visible(BlockPos p){
                return Math.abs(p.getY()-floor)<=3 && map.inside(x(p),y(p));
            }
        },List.of());
        if(!nativeMap){
            for(var entry:patches.entrySet()){
                var p=entry.getValue().center;
                int ax=map.sx(p),ay=map.sy(p);
                if(!map.inside(ax,ay) || Math.abs(p.getY()-floor)>5)continue;
                boolean focus=entry.getKey().equals(subject==null?client.player.getUuid():subject);
                int d=focus?5:4;
                face(c,entry.getKey(),ax-d,ay-d,2*d);
                c.drawBorder(ax-d-1,ay-d-1,2*d+2,2*d+2,focus?ACCENT:MUTED);
            }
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
        int line=y+r*2+25<height?y+r*2+6:y-20;
        mapArea=new BlickClient.HudBox(x-5,Math.min(y-5,line),x+2*r+5,Math.max(y+2*r+5,line+18));
        if(!gesture.active()){
            String key=BlickClient.signal.getBoundKeyLocalizedText().getString();
            String text=panning?"拖动平移   ·   Q 归位":cursor!=null?key+"  ·  "+cursor.toShortString():
                    patches.isEmpty()?"正在接收视野…":center!=null || level!=null?"Y "+floor+"   ·   Q 归位":
                    inside?"此处暂无共享视野":"拖动平移   滚轮缩放   "+key+" 标记";
            int left=4,right=width-4;
            if(rosterArea!=null && rosterArea.top()<line+17 && rosterArea.bottom()>line){
                if(rosterArea.left()>cx)right=rosterArea.left()-2;
                else left=rosterArea.right()+2;
            }
            int space=right-left-16;
            if(textRenderer.getWidth(text)>space){
                text=cursor!=null?cursor.getX()+" "+cursor.getY()+" "+cursor.getZ():
                        center!=null || level!=null?"Q 归位":inside?"暂无视野":"拖动 · "+key+" 标记";
                text=textRenderer.trimToWidth(text,Math.max(0,space));
            }
            int half=(textRenderer.getWidth(text)+1)/2+8;
            int at=MathHelper.clamp(cx,half+left,right-half);
            c.fill(at-half,line,at+half,line+17,PANEL);
            c.drawCenteredTextWithShadow(textRenderer,text,at,line+4,cursor==null?WHITE:GOLD);
        }
        gesture.render(c,width,height,mx,my);
    }
    @Override public boolean mouseScrolled(double x,double y,double amount){
        if(gesture.active())gesture.page();
        else if(map!=null && map.inside(x,y)){
            if(pressed)return true;
            int step=amount>0?1:-1;
            if(hasShiftDown()){
                level=MathHelper.clamp(floor()+3*step,client.world.getBottomY(),client.world.getTopY()-1);
                detail=true;
            }else{
                double wx=map.worldX(x,y),wz=map.worldZ(x,y);
                zoom=MathHelper.clamp(zoom+step,2,10);
                anchorAt(wx,wz,x,y);
            }
            map=projection();cursor=null;
        } else scroll+=amount>0?-1:1;
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(BlickClient.reply.matchesKey(key,scan)){Party.reply(client,hasShiftDown());return true;}
        if(key==GLFW.GLFW_KEY_ESCAPE && gesture.active()){gesture.cancel();return true;}
        if(BlickClient.signal.matchesKey(key,scan)){
            if(!pressed)gesture.begin(picture,cursor,mx,my);
            return true;
        }
        if(gesture.active() || pressed)return true;
        if(key==GLFW.GLFW_KEY_Q){recenter();cursor=null;return true;}
        if(key==GLFW.GLFW_KEY_F){
            if(!cycling){cycling=true;selectEvent();}
            return true;
        }
        if(key==GLFW.GLFW_KEY_E && !patches.isEmpty() && !gesture.active()){
            var ids=new ArrayList<>(patches.keySet());
            int next=(ids.indexOf(subject==null?client.player.getUuid():subject)+1)%ids.size();
            focus(ids.get(next));scroll=Math.max(0,next-3);return true;
        }
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(key==GLFW.GLFW_KEY_F)cycling=false;
        if(BlickClient.interact.matchesKey(key,scan)){close();return true;}
        if(BlickClient.signal.matchesKey(key,scan)){gesture.release(client);return true;}
        return super.keyReleased(key,scan,mods);
    }
    private boolean cycling;
    BlickClient.HudBox portrait(UUID id){return portraits.get(id);}
    @Override public boolean mouseClicked(double x,double y,int button){
        if(BlickClient.signal.matchesMouse(button)){gesture.begin(picture,cursor,mx,my);return true;}
        if(gesture.active())return true;
        if(button==0 && eventButton!=null && eventButton.overlaps((int)x,(int)y,(int)x+1,(int)y+1)){
            selectEvent();return true;
        }
        if(button==0 || button==1)for(var e:portraits.entrySet()){
            var b=e.getValue();
            if(x<b.left() || x>=b.right() || y<b.top() || y>=b.bottom())continue;
            var id=e.getKey();
            if(!patches.containsKey(id))return true;
            focus(id);
            if(!id.equals(client.player.getUuid()))BlickClient.portrait(client,id,button==1);
            return true;
        }
        if(button==1){focus(client.player.getUuid());detail=false;}
        if(button==0 && map!=null && map.inside(x,y)){
            pressed=true;panning=false;
            downX=x;downY=y;grabX=map.worldX(x,y);grabZ=map.worldZ(x,y);
            pressedAt=cursor;
        }
        return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button!=0 || !pressed || gesture.active())return true;
        if(panning || Math.hypot(x-downX,y-downY)>=2.5){
            panning=true;pressedAt=null;
            anchorAt(grabX,grabZ,x,y);map=projection();
        }
        return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(BlickClient.interact.matchesMouse(button))close();
        else if(BlickClient.signal.matchesMouse(button))gesture.release(client);
        else if(button==0 && pressed){
            if(!panning && pressedAt!=null && Math.hypot(x-downX,y-downY)<2.5 && map.inside(x,y))
                BlickClient.send(client,pressedAt,8);
            pressed=panning=false;pressedAt=null;
        }
        return true;
    }
}
