package dev.blick;

import java.lang.reflect.Field;
import java.util.*;
import net.fabricmc.fabric.api.client.screen.v1.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;
import static dev.blick.TacticalUi.*;

/** Optional World Map bridge. Keep Xaero classes out of the mod's required class path. */
final class XaeroBridge {
    private record Visible(String name,BlockPos center,Map<BlockPos,Integer> cells,long expires) {}
    private final Map<UUID,Visible> patches=new HashMap<>();
    private final MapGesture gesture=new MapGesture();
    private PicturePointer picture;
    private final Screen screen;
    private final Field x,y,z,dimension,cameraX,cameraZ,scale;
    private UUID preview, candidate;
    private boolean previewOnRight;
    private long since;
    private int mx,my;
    private BlockPos hovered;
    private static XaeroBridge current;

    private XaeroBridge(Screen screen) throws ReflectiveOperationException {
        this.screen=screen;
        x=field("mouseBlockPosX"); y=field("mouseBlockPosY"); z=field("mouseBlockPosZ");
        dimension=field("mouseBlockDim");
        cameraX=field("cameraX"); cameraZ=field("cameraZ"); scale=field("scale");
    }
    private Field field(String name) throws ReflectiveOperationException {
        var f=screen.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
    static void prune(MinecraftClient mc){
        if(current==null)return;
        current.patches.keySet().removeIf(id->!Party.allowed(mc,id));
        current.gesture.cancel();current.hovered=null;
        current.clearPreview(mc);
    }
    static void update(UUID source,String name,BlockPos center,Map<BlockPos,Integer> cells) {
        if(current!=null) current.patches.put(source,new Visible(name,center,cells,Util.getMeasuringTimeMs()+2500));
    }
    static void register() {
        if(!FabricLoader.getInstance().isModLoaded("xaeroworldmap"))return;
        ScreenEvents.AFTER_INIT.register((mc,screen,w,h)->{
            if(!screen.getClass().getName().equals("xaero.map.gui.GuiMap") || mc.world==null)return;
            try {
                if(current!=null) current.clearPreview(mc);
                current=new XaeroBridge(screen);
                current.attach(mc);
            } catch(ReflectiveOperationException | SecurityException failure) {
                current=null;
                BlickClient.hint(mc,"此版本地图无法读取坐标，请使用同屏战术地图");
            }
        });
    }
    private void attach(MinecraftClient mc) {
        SightMap.subscription(true);
        ScreenEvents.remove(screen).register(s->{
            if (current==this) { clearPreview(mc); current=null; SightMap.subscription(false); }
        });
        ScreenEvents.afterRender(screen).register((s,ctx,cursorX,cursorY,delta)->{
            if(current!=this)return;
            mx=cursorX; my=cursorY;
            hovered=pick(mc);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(0,0,990);
            UUID underMouse=drawShared(mc,ctx);
            boolean overPicture=picture!=null && picture.inside(mx,my);
            boolean hoverAllowed=gesture.allowHover(mx,my);
            if(!gesture.active())updatePreview(mc,overPicture?preview:hoverAllowed?underMouse:null);
            if(overPicture)hovered=null;
            drawPreview(mc,ctx);
            if(hovered!=null && !gesture.active())
                ctx.drawCenteredTextWithShadow(mc.textRenderer,BlickClient.signal.getBoundKeyLocalizedText().getString()
                    +" · "+hovered.toShortString(),s.width/2,s.height-36,ACCENT);
            gesture.render(ctx,s.width,s.height,mx,my);
            ctx.getMatrices().pop();
        });
        ScreenKeyboardEvents.allowKeyPress(screen).register((s,key,scan,mods)->{
            if(key==GLFW.GLFW_KEY_ESCAPE && gesture.active()) { gesture.cancel(); return false; }
            if(!BlickClient.signal.matchesKey(key,scan))return true;
            gesture.begin(picture,hovered,mx,my);return false;
        });
        ScreenKeyboardEvents.allowKeyRelease(screen).register((s,key,scan,mods)->{
            if(!BlickClient.signal.matchesKey(key,scan))return true;
            gesture.release(mc);return false;
        });
        ScreenMouseEvents.allowMouseClick(screen).register((s,x,y,button)->{
            if(!BlickClient.signal.matchesMouse(button))return true;
            gesture.begin(picture,hovered,mx,my);return false;
        });
        ScreenMouseEvents.allowMouseRelease(screen).register((s,x,y,button)->{
            if(!BlickClient.signal.matchesMouse(button))return true;
            gesture.release(mc);return false;
        });
        ScreenMouseEvents.allowMouseScroll(screen).register((s,x,y,h,v)->{
            if(!gesture.active())return true;
            gesture.page();return false;
        });
    }
    private void clearPreview(MinecraftClient mc) {
        if(preview!=null && mc.player!=null) LiveView.preview(mc,null);
        preview=candidate=null;picture=null;
    }
    private void updatePreview(MinecraftClient mc,UUID next) {
        long now=Util.getMeasuringTimeMs();
        if(!Objects.equals(next,candidate)) {
            candidate=next;
            since=now;
        }
        // Delay subscription while panning across markers. Ignore brief gaps between map samples.
        if(!Objects.equals(preview,next) && now-since>=(next==null?650:120)) {
            previewOnRight=mx<screen.width/2;
            preview=next;
            LiveView.preview(mc,next);
        }
    }
    private void drawPreview(MinecraftClient mc,net.minecraft.client.gui.DrawContext ctx) {
        picture=null;
        Visible patch=patches.get(preview);
        if(patch==null || mc.player==null)return;
        int w=Math.min(160,screen.width/3), h=w*9/16;
        int x=previewOnRight?screen.width-w-32:32, y=screen.height-h-34;
        var font=mc.textRenderer;
        ctx.getMatrices().push();
        ctx.getMatrices().translate(0,0,10);
        ctx.fill(x-2,y-20,x+w+2,y+h+2,PANEL);
        face(ctx,preview,x+3,y-16,12);
        String distance=Math.round(mc.player.getPos().distanceTo(net.minecraft.util.math.Vec3d.ofCenter(patch.center)))+"m";
        int end=x+w-5-font.getWidth(distance);
        ctx.drawTextWithShadow(font,font.trimToWidth(patch.name,end-x-24),x+19,y-14,WHITE);
        ctx.drawTextWithShadow(font,distance,end,y-14,ACCENT);
        picture=LiveView.drawPreview(ctx,x,y,w,h,mx,my,gesture.active());
        corners(ctx,x-1,y-1,w+2,h+2,7,ACCENT);
        if(!LiveView.fresh())ctx.drawCenteredTextWithShadow(font,"连接中…",x+w/2,y+h/2-4,MUTED);
        ctx.getMatrices().pop();
    }
    private UUID drawShared(MinecraftClient mc, net.minecraft.client.gui.DrawContext ctx) {
        UUID closest=null;
        double best=14*14;
        try {
            if(mc.world==null || !mc.world.getRegistryKey().equals(dimension.get(screen)))return null;
            double px=scale.getDouble(screen)/mc.getWindow().getScaleFactor();
            double cx=cameraX.getDouble(screen),cz=cameraZ.getDouble(screen);
            if (!(px>0))return null;
            double left=screen.width*.5-cx*px, top=screen.height*.5-cz*px;
            patches.values().removeIf(p->p.expires<Util.getMeasuringTimeMs());
            for(var entry:patches.entrySet()) {
                Visible patch=entry.getValue();
                if(mc.player==null || entry.getKey().equals(mc.player.getUuid()))continue;
                int sx=(int)Math.round(left+(patch.center.getX()+.5)*px);
                int sy=(int)Math.round(top+(patch.center.getZ()+.5)*px);
                if(sx < -64*px || sx>screen.width+64*px || sy < -64*px || sy>screen.height+64*px)continue;
                if(px>=1)for(var tile:patch.cells.entrySet()) {
                    var pos=tile.getKey();
                    if(Math.abs(pos.getY()-patch.center.getY())>3)continue;
                    double tx=left+pos.getX()*px,ty=top+pos.getZ()*px;
                    if(tx < -px || ty < -px || tx>screen.width || ty>screen.height)continue;
                    ctx.fill((int)Math.round(tx),(int)Math.round(ty),(int)Math.round(tx+px),(int)Math.round(ty+px),
                            0xc0000000|tile.getValue());
                }
                int dx=mx-sx,dy=my-sy;
                double d=(double)dx*dx+(double)dy*dy;
                if(d<best) { closest=entry.getKey();best=d; }
                int half=mc.textRenderer.getWidth(patch.name)/2+4;
                ctx.fill(sx-half,sy-22,sx+half,sy-8,PANEL);
                ctx.drawCenteredTextWithShadow(mc.textRenderer,patch.name,sx,sy-19,ACCENT);
                ctx.drawBorder(sx-6,sy-6,12,12,d<196?GOLD:ACCENT);
                face(ctx,entry.getKey(),sx-5,sy-5,10);
            }
            Atlas.render(ctx,new Atlas.Projection(){
                public int x(BlockPos p){return (int)Math.round(left+(p.getX()+.5)*px);}
                public int y(BlockPos p){return (int)Math.round(top+(p.getZ()+.5)*px);}
                public boolean visible(BlockPos p){
                    return x(p)>-100 && x(p)<screen.width+100 && y(p)>-100 && y(p)<screen.height+100;
                }
            },java.util.List.of());
            for(var ping:BlickClient.pings) {
                double tx=left+(ping.pos().getX()+.5)*px,ty=top+(ping.pos().getZ()+.5)*px;
                if(tx>=0 && ty>=0 && tx<screen.width && ty<screen.height){
                    pulse(ctx,ping,(int)tx,(int)ty,24);
                    if(ping.target()!=null)corners(ctx,(int)tx-10,(int)ty-10,21,21,5,GOLD);
                    else glyph(ctx,ping.type(),(int)tx,(int)ty,1,0xff000000|Wire.COLORS[ping.type()]);
                }
            }
        } catch(IllegalAccessException ignored) { /* The standalone map remains available. */ }
        return closest;
    }
    private BlockPos pick(MinecraftClient mc) {
        try {
            if(mc.world==null || !mc.world.getRegistryKey().equals(dimension.get(screen)))return null;
            int bx=x.getInt(screen), by=y.getInt(screen), bz=z.getInt(screen);
            if(!mc.world.isOutOfHeightLimit(by))return new BlockPos(bx,by,bz);
            // An unexplored Xaero column can still have a shared, unambiguous surface.
            long now=Util.getMeasuringTimeMs();
            BlockPos result=null;
            for(var patch:patches.values()) if(patch.expires>now) for(BlockPos p:patch.cells.keySet()) {
                if(p.getX()!=bx || p.getZ()!=bz)continue;
                if(result!=null && !result.equals(p))return null;
                result=p;
            }
            return result;
        } catch(IllegalAccessException e){return null;}
    }
}
