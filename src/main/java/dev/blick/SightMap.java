package dev.blick;

import java.util.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.math.*;
import org.lwjgl.glfw.GLFW;
import static dev.blick.TacticalUi.*;

final class SightMap extends Screen {
    private record Patch(String name,BlockPos center,Map<BlockPos,Integer> cells,long time) {}
    private final Map<UUID,Patch> patches=new LinkedHashMap<>();
    private final Map<Long,BlockPos> pick=new HashMap<>();
    private final MapGesture gesture=new MapGesture();
    private PicturePointer picture;
    private final boolean quick;
    private double centerX,centerZ,startX,startY;
    private int layer,focus=-1,scale,mouseX,mouseY,scroll;
    private boolean follow;
    private static final int ROW=21;
    private static final int FIRST_ROW=31;
    private boolean dragged;
    private UUID preview,emergency;
    private Object lastHover;
    private BlockPos cursor;
    private final List<BlockPos> draft=new ArrayList<>();
    private boolean pen,painting,consumed;
    private TraceReplay replay;
    private String notice="";
    private long noticeUntil;
    private final Atlas.Projection projection=new Atlas.Projection(){
        public int x(BlockPos p){return sx(p.getX())+scale/2;}
        public int y(BlockPos p){return sy(p.getZ())+scale/2;}
        public boolean visible(BlockPos p){
            return Math.abs(p.getY()-layer)<=3 && x(p)>rail()-160 && x(p)<width+160 && y(p)>-130 && y(p)<height+130;
        }
    };
    private void note(String message){notice=message;noticeUntil=Util.getMeasuringTimeMs()+1900;}
    private void replay(){
        var f=Atlas.next(replay==null?null:replay.fall);
        if(f==null){note("近两分钟没有倒下记录");return;}
        cancelStroke();gesture.cancel();pen=false;
        if(quick){LiveView.preview(client,null);preview=null;lastHover=null;follow=false;}
        replay=new TraceReplay(f);
    }
    private void cancelStroke(){draft.clear();painting=false;}
    private void extend(double x,double y){
        BlockPos p=at(x,y);
        if(p==null)return;
        if(!draft.isEmpty()){
            var prev=draft.get(draft.size()-1);
            double d=prev.getSquaredDistance(p);
            if(d==0)return;
            if(d>144){note("请沿可见区域连续绘制");return;}
            if(draft.size()>1){
                var a=draft.get(draft.size()-2);
                if(p.equals(a)){draft.remove(draft.size()-1);return;}
                var v=prev.subtract(a);var step=p.subtract(prev);
                if(v.crossProduct(step).equals(BlockPos.ORIGIN) && a.getSquaredDistance(p)<=100){
                    draft.set(draft.size()-1,p);return;
                }
            }
        }
        if(draft.size()<Wire.MAX_NODES)draft.add(p);else note("已达到路线节点上限");
    }
    private UUID rowAt(double y){
        int i=scroll+(int)((y-FIRST_ROW)/ROW);
        if(!quick || y<FIRST_ROW || y>=height-Math.min((rail()-16)*9/16,height/3)-51 || i>=patches.size())return null;
        return new ArrayList<>(patches.keySet()).get(i);
    }
    private int toolbar(){return rail()+(width-rail()-98)/2;}
    private void tools(DrawContext c,int mx,int my){
        int x=toolbar();
        for(int i=0;i<2;i++,x+=51){
            boolean hover=mx>=x && mx<x+47 && my>=4 && my<=21;
            int ink=i==0?(pen?ACCENT:WHITE):(Atlas.next(null)!=null?Atlas.CORAL:MUTED);
            c.fill(x,4,x+47,22,hover || i==0 && pen?SELECTED:SURFACE);
            if(i==0 && pen)c.fill(x,21,x+47,22,ACCENT);
            c.drawCenteredTextWithShadow(textRenderer,i==0?"F 路线":"C 回放",x+23,9,ink);
        }
    }

    SightMap(){this(false);}
    SightMap(boolean quick){super(Text.literal("共享视野"));this.quick=quick;scale=quick?9:4;}
    @Override protected void init(){
        if(client.player!=null && patches.isEmpty()) center(client.player.getBlockPos());
        if(quick && patches.isEmpty())emergency=AllyAlerts.emergency();
        subscription(true);
    }
    private void center(BlockPos p){centerX=p.getX();centerZ=p.getZ();layer=p.getY();}
    static void subscription(boolean on) {
        if(!ClientPlayNetworking.canSend(Wire.MAP))return;
        var b=PacketByteBufs.create();b.writeBoolean(on);ClientPlayNetworking.send(Wire.MAP,b);
    }
    @Override public void removed(){
        gesture.cancel();
        if(quick && client.player!=null)LiveView.preview(client,null);
        subscription(false);
    }
    @Override public boolean shouldPause(){return false;}
    void prune(){
        patches.keySet().removeIf(id->!Party.allowed(client,id));
        if(replay!=null && !Atlas.valid(replay.fall))replay=null;
        cancelStroke();pick.clear();cursor=null;gesture.cancel();emergency=null;
        if(preview!=null && !Party.allowed(client,preview)){
            lastHover=null;preview=null;follow=false;center(client.player.getBlockPos());
        }
    }
    void update(UUID id,String name,BlockPos center,Map<BlockPos,Integer> cells){
        patches.put(id,new Patch(name,center,cells,Util.getMeasuringTimeMs()));
        if(replay==null && id.equals(emergency) && id.equals(AllyAlerts.emergency()) && !gesture.active()){
            lastHover=id;focus(id,center);
        }
        if (follow && id.equals(lastHover) && !gesture.active()) center(center);
    }
    private int rail(){return quick?Math.min(174,width/3):0;}
    private int sx(int x){return (width+rail())/2+(int)Math.round((x-centerX)*scale);}
    private int sy(int z){return height/2+(int)Math.round((z-centerZ)*scale);}
    private void focus(UUID id, BlockPos pos) {
        emergency=null;center(pos);
        follow = lastHover instanceof UUID;
        if (quick) {
            preview=client.player.getUuid().equals(id)?null:id;
            LiveView.preview(client,preview);
        }
    }
    private void rail(DrawContext c,int mx,int my) {
        int r=rail(), row=FIRST_ROW;
        boolean hoverAllowed=gesture.allowHover(mx,my);
        int videoHeight=Math.min((r-16)*9/16,height/3), videoTop=height-videoHeight-31;
        c.fill(0,0,r,height,PANEL);
        c.fill(r-1,0,r,height,LINE);
        c.fill(0,25,r,26,LINE);
        glyph(c,7,14,13,1,ACCENT);
        c.drawTextWithShadow(textRenderer,"队伍动态",25,9,WHITE);
        String online=patches.size()+" 人";
        c.drawTextWithShadow(textRenderer,online,r-9-textRenderer.getWidth(online),9,MUTED);
        int count=patches.size()+BlickClient.pings.size();
        int capacity=Math.max(1,(videoTop-row-20)/ROW);
        scroll=MathHelper.clamp(scroll,0,Math.max(0,count-capacity));
        int i=0;
        var items=new ArrayList<Object>(patches.keySet());
        for(int index=BlickClient.pings.size()-1;index>=0;index--)items.add(BlickClient.pings.get(index));
        for(Object item:items){
            if(i++<scroll)continue;
            if(i>scroll+capacity)break;
            boolean over=mx>=4 && mx<r-4 && my>=row && my<row+ROW;
            BlockPos pos;
            UUID source;
            String label;
            int color;
            if(item instanceof UUID id){
                Patch p=patches.get(id);
                pos=p.center; source=id; label=p.name; color=Party.critical(id)?0xffff766b:WHITE;
            }else{
                var ping=(BlickClient.Ping)item;
                pos=ping.pos(); label=ping.label(client)+" · "+ping.sender();color=0xff000000|Wire.COLORS[ping.type()];
                source=ping.target()!=null?ping.target():patches.entrySet().stream().filter(e->e.getValue().center.getSquaredDistance(pos)<=Wire.SIGHT*Wire.SIGHT)
                        .min(Comparator.comparingDouble(e->e.getValue().center.getSquaredDistance(pos)))
                        .map(Map.Entry::getKey).orElse(null);
            }
            if(over && !painting && hoverAllowed && !item.equals(lastHover)) {
                lastHover=item;
                focus(source,pos);
            }
            if(over || item.equals(lastHover)){
                c.fill(5,row,r-5,row+ROW-1,SELECTED);
                c.fill(5,row,7,row+ROW-1,ACCENT);
            }
            if (item instanceof UUID id) {
                face(c,id,11,row+4,12);
                if(source!=null && !client.player.getUuid().equals(source)){
                    int bar=r-39;
                    c.fill(28,row+17,28+bar,row+18,LINE);
                    c.fill(28,row+17,28+Math.round(bar*Party.hp(id)),row+18,Party.critical(id)?Atlas.CORAL:ACCENT);
                }
            }
            else glyph(c,((BlickClient.Ping)item).type(),17,row+10,1,color);
            String dist=client.player.getUuid().equals(item)?"自己":
                    Math.round(Math.sqrt(client.player.getBlockPos().getSquaredDistance(pos)))+"m";
            int dw=textRenderer.getWidth(dist);
            c.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(label,r-dw-42),28,row+6,color);
            c.drawTextWithShadow(textRenderer,dist,r-10-dw,row+6,MUTED);
            row+=ROW;
        }
        if(count>capacity) {
            int track=capacity*ROW;
            int top=FIRST_ROW+scroll*track/count;
            c.fill(r-3,top,r-1,top+track*capacity/count,ACCENT);
        }
        if(preview!=null && !patches.containsKey(preview)){
            preview=null;
            lastHover=null;
            LiveView.preview(client,null);
        }
        int top=videoTop-18;
        c.fill(7,top,r-7,videoTop+videoHeight+1,LINE);
        c.fill(8,top+1,r-8,videoTop,SURFACE);
        boolean live=preview!=null && LiveView.fresh();
        c.fill(13,top+7,17,top+11,live?ACCENT:MUTED);
        String subject=preview==null?"实况预览":patches.get(preview).name;
        c.drawTextWithShadow(textRenderer,textRenderer.trimToWidth(subject,r-62),22,top+5,WHITE);
        if(live)c.drawTextWithShadow(textRenderer,"实况",r-31,top+5,ACCENT);
        if(preview!=null){
            picture=LiveView.drawPreview(c,8,videoTop,r-16,videoHeight,mx,my,gesture.active());
            if(!live)c.drawCenteredTextWithShadow(textRenderer,"连接中…",r/2,videoTop+videoHeight/2-4,MUTED);
            if(mx>=8 && mx<r-8 && my>=videoTop && my<videoTop+videoHeight && live) {
                corners(c,7,videoTop-1,r-14,videoHeight+2,7,GOLD);
            }
        } else {
            c.fill(8,videoTop,r-8,videoTop+videoHeight,PANEL);
            c.drawCenteredTextWithShadow(textRenderer,"悬停队友查看",r/2,videoTop+videoHeight/2-4,MUTED);
        }
    }

    @Override public void render(DrawContext c,int mx,int my,float delta){
        picture=null;
        if(replay!=null && !Atlas.valid(replay.fall))replay=null;
        if(replay!=null){replay.draw(c,width,height);return;}
        mouseX=mx; mouseY=my; cursor=null;
        c.fillGradient(0,0,width,height,SURFACE,PANEL);
        pick.clear();
        patches.values().removeIf(p->Util.getMeasuringTimeMs()-p.time>3100);
        if(quick)rail(c,mx,my);
        int left=rail();
        c.enableScissor(left,30,width,height-30);
        {
            int step=scale*4;
            for(int x=left+Math.floorMod(sx(0)-left,step);x<width;x+=step)
                c.fill(x,30,x+1,height-30,alpha(MUTED,31));
            for(int y=30+Math.floorMod(sy(0)-30,step);y<height-30;y+=step)
                c.fill(left,y,width,y+1,0x204e7c8c);
        }
        for(var patch:patches.values()) for(var e:patch.cells.entrySet()) {
            BlockPos p=e.getKey(); if(Math.abs(p.getY()-layer)>3)continue;
            int x=sx(p.getX()),y=sy(p.getZ());
            if(x<left-scale||x>=width||y<30-scale||y>=height-30)continue;
            long key=ChunkPos.toLong(p.getX(),p.getZ());
            var existing=pick.get(key);
            if(existing!=null && Math.abs(existing.getY()-layer)<=Math.abs(p.getY()-layer))continue;
            pick.put(key,p);
            c.fill(x,y,x+scale,y+scale,terrain(e.getValue()));
            if (scale>=6) {
                c.fill(x,y,x+scale,y+1,0x13ffffff);
                c.fill(x,y+scale-1,x+scale,y+scale,0x22000000);
            }
        }
        if(mx>=left)cursor=at(mx,my);
        if(gesture.active())cursor=gesture.target();
        Atlas.render(c,projection,draft);
        for(var entry:patches.entrySet()) {
            Patch patch=entry.getValue();
            int x=sx(patch.center.getX())+scale/2,y=sy(patch.center.getZ())+scale/2;
            if(x<left-80 || x>width+80 || y<0 || y>height)continue;
            if(Party.critical(entry.getKey()))corners(c,x-8,y-8,17,17,5,Atlas.CORAL);
            int half=textRenderer.getWidth(patch.name)/2+4;
            c.fill(x-half,y-21,x+half,y-8,0xec0d1c25);
            c.drawCenteredTextWithShadow(textRenderer,patch.name,x,y-18,WHITE);
            c.fill(x-5,y-5,x+6,y+6,PANEL);
            c.drawBorder(x-5,y-5,11,11,ACCENT);
            face(c,entry.getKey(),x-4,y-4,8);
        }
        for(var ping:BlickClient.pings) {
            var pos=ping.pos();
            if(Math.abs(pos.getY()-layer)>3)continue;
            int x=sx(pos.getX())+scale/2,y=sy(pos.getZ())+scale/2;
            int color=0xff000000|Wire.COLORS[ping.type()];
            if(x<left-32 || x>width+32 || y<0 || y>height)continue;
            if(ping.target()!=null){
                pulse(c,ping,x,y,30);
                corners(c,x-10,y-10,21,21,6,GOLD);
                continue;
            }
            pulse(c,ping,x,y,30);
            c.fill(x-7,y-7,x+8,y+8,0xf0101c26);
            c.drawBorder(x-7,y-7,15,15,color);
            glyph(c,ping.type(),x,y,1,color);
        }
        if(cursor!=null) {
            int x=sx(cursor.getX()),y=sy(cursor.getZ());
            c.drawBorder(x-1,y-1,scale+2,scale+2,GOLD);
            corners(c,x-3,y-3,scale+6,scale+6,4,GOLD);
        }
        if(!painting)Atlas.legend(c,projection,left,width,height);
        c.disableScissor();
        c.fill(left,0,width,25,PANEL);
        c.fill(left,25,width,26,LINE);
        c.drawTextWithShadow(textRenderer,width-left<250?"战术":quick?"战术地图":"共享视野",left+10,9,WHITE);
        tools(c,mx,my);
        String elevation="Y "+(layer-3)+" ~ "+(layer+3);
        if(textRenderer.getWidth(elevation)>(width-left-98)/2-10)elevation="Y "+layer;
        c.drawTextWithShadow(textRenderer,elevation,width-10-textRenderer.getWidth(elevation),9,MUTED);
        if(gesture.active()){
            gesture.render(c,width,height,mx,my);
            return;
        }
        int center=(width+left)/2;
        String coords=cursor==null?(patches.isEmpty()?"正在接收视野…":"视野外"):
                "X "+cursor.getX()+"   Y "+cursor.getY()+"   Z "+cursor.getZ();
        if(mx<left && rowAt(my)!=null)coords="右键跟踪  ·  15 秒";
        if(picture!=null && picture.inside(mx,my))coords="指向实况中的方块发信号";
        if(painting)coords="绘制中   "+Atlas.length(draft)+"m   ·   松开发送";
        if(Util.getMeasuringTimeMs()<noticeUntil)coords=notice;
        coords=textRenderer.trimToWidth(coords,width-left-20);
        int half=textRenderer.getWidth(coords)/2+7;
        c.fill(center-half,height-47,center+half,height-30,0xe10b161f);
        c.drawCenteredTextWithShadow(textRenderer,coords,center,height-42,cursor==null?MUTED:GOLD);
        c.fill(0,height-24,width,height,PANEL);
        c.fill(0,height-24,width,height-23,LINE);
        if(pen || painting){
            c.drawCenteredTextWithShadow(textRenderer,"左键拖绘    右键取消    退格撤回    F 退出",width/2,height-15,ACCENT);
            return;
        }
        int k=key(c,BlickClient.signal.getBoundKeyLocalizedText().getString(),8,height-18);
        c.drawTextWithShadow(textRenderer,"按住发信号",k,height-15,WHITE);
        k=key(c,"Tab",k+56,height-18);
        c.drawTextWithShadow(textRenderer,"切换玩家",k,height-15,WHITE);
        String help=quick?"右键队友跟踪   滚轮缩放   Shift + 滚轮调高度":"拖动平移   滚轮调高度";
        if(textRenderer.getWidth(help)>width-k-60)help=quick?"滚轮缩放":"滚轮调高度";
        c.drawTextWithShadow(textRenderer,help,width-9-textRenderer.getWidth(help),height-15,MUTED);
        gesture.render(c,width,height,mx,my);
    }
    private BlockPos at(double x,double y) {
        if(x<rail()||y<30||y>=height-30)return null;
        int bx=Math.floorDiv((int)x-sx(0),scale), bz=Math.floorDiv((int)y-sy(0),scale);
        return pick.get(ChunkPos.toLong(bx,bz));
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        consumed=false;
        if(replay!=null){if(button==0)replay.click(x,y,width,height);return true;}
        if(gesture.active())return true;
        if(painting && button==1){cancelStroke();consumed=true;return true;}
        if(y>=4 && y<=22 && button==0 && x>=toolbar() && x<toolbar()+98){
            consumed=true;
            if(x<toolbar()+49)pen=!pen;else replay();
            return true;
        }
        if(x<rail() && button==1){
            var id=rowAt(y);
            if(id!=null){Atlas.track(id);note("跟踪  ·  "+BlickClient.name(client,id));}
            consumed=true;return true;
        }
        if(button==0 && (pen || hasShiftDown()) && x>=rail()){
            emergency=null;follow=false;painting=true;draft.clear();extend(x,y);return true;
        }
        if(BlickClient.signal.matchesMouse(button)){gesture.begin(picture,cursor,mouseX,mouseY);return true;}
        startX=x;startY=y;dragged=false;return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if(replay!=null){replay.drag(x,width);return true;}
        if(consumed)return true;
        if(painting){extend(x,y);return true;}
        if(button!=0 || gesture.active() || startX<rail())return false;
        if(dragged || Math.hypot(x-startX,y-startY)>2){
            emergency=null;dragged=true;follow=false;lastHover=null;centerX-=dx/scale;centerZ-=dy/scale;
        }
        return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(quick && BlickClient.quickMap.matchesMouse(button)){close();return true;}
        if(replay!=null){replay.release();return true;}
        if(consumed){consumed=false;return true;}
        if(painting && button==0){
            extend(x,y);
            if(draft.size()>1)Atlas.send(draft);else note("请在可见方块上拖动");
            cancelStroke();return true;
        }
        if(BlickClient.signal.matchesMouse(button)){gesture.release(client);return true;}
        if(dragged || gesture.active())return true;
        BlockPos pos=at(x,y);
        if(pos!=null && button==1 && !quick)client.setScreen(new PingWheel(pos,false));
        else if(pos!=null && button==0)BlickClient.send(client,pos,BlickClient.kind);
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double direction){
        if(replay!=null || painting)return true;
        int step=direction>0?1:-1;
        if(gesture.active())gesture.page();
        else if(quick && x<rail())scroll-=step;
        else if(quick && !hasShiftDown()){
            follow=false;
            int old=scale;
            scale=MathHelper.clamp(scale+step,1,16);
            centerX+=(x-(width+rail())/2)*(1.0/old-1.0/scale);
            centerZ+=(y-height/2)*(1.0/old-1.0/scale);
        } else {
            follow=false;
            layer=MathHelper.clamp(layer+3*step,client.world.getBottomY(),client.world.getTopY()-1);
        }
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(replay!=null){
            if(key==GLFW.GLFW_KEY_ESCAPE)replay=null;
            else if(key==GLFW.GLFW_KEY_C)replay();
            else if(key==GLFW.GLFW_KEY_SPACE)replay.toggle();
            return true;
        }
        if(!gesture.active()){
            if(key==GLFW.GLFW_KEY_F){cancelStroke();pen=!pen;return true;}
            if(key==GLFW.GLFW_KEY_C){replay();return true;}
            if(key==GLFW.GLFW_KEY_BACKSPACE){
                cancelStroke();
                if(Atlas.hasRoute(client.player.getUuid()))Atlas.send(List.of());
                return true;
            }
            if(key==GLFW.GLFW_KEY_ESCAPE && (painting || pen)){cancelStroke();pen=false;return true;}
            if(painting)return true;
        }
        if(BlickClient.reply.matchesKey(key,scan)){Party.reply(client,hasShiftDown());return true;}
        if(key==GLFW.GLFW_KEY_ESCAPE && gesture.active()){gesture.cancel();return true;}
        if(BlickClient.signal.matchesKey(key,scan)){gesture.begin(picture,cursor,mouseX,mouseY);return true;}
        if(key==GLFW.GLFW_KEY_TAB && !patches.isEmpty() && !gesture.active()){
            var ids=new ArrayList<>(patches.keySet());focus=(focus+1)%ids.size();
            UUID id=ids.get(focus);lastHover=id;focus(id,patches.get(id).center);return true;
        }
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(quick && BlickClient.quickMap.matchesKey(key,scan)){close();return true;}
        if(BlickClient.signal.matchesKey(key,scan)){gesture.release(client);return true;}
        return super.keyReleased(key,scan,mods);
    }
}
