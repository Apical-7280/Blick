package dev.blick;

import java.util.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.fabricmc.fabric.api.client.rendering.v1.*;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.*;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.Camera;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

public final class BlickClient implements ClientModInitializer {
    private static KeyBinding observe, cycle, map, nextEmote;
    static KeyBinding emote, interact, assist, reply, settings;
    static KeyBinding swap;
    private static KeyBinding closer,farther;
    private static UUID assisting;
    static KeyBinding signal,quickMap;
    static int kind=8;
    private static int held,emoteHeld;
    private static BlockPos pressedAt;
    private static boolean wasWatching;
    private static net.minecraft.client.world.ClientWorld lastWorld;
    record Ping(long seq,UUID owner,int type,BlockPos origin,String sender,long expires,Map<UUID,Integer> answers,UUID target) {
        BlockPos pos(){
            if(target==null)return origin;
            var self=MinecraftClient.getInstance().player;
            return self!=null && target.equals(self.getUuid())?self.getBlockPos():Party.position(target,origin);
        }
        int lifetime(){return target==null?5500:Wire.TRACK_MS;}
        String label(MinecraftClient mc){return target==null?Wire.NAMES[type]:"跟踪 "+name(mc,target);}
    }
    static final List<Ping> pings=new ArrayList<>();

    @Override public void onInitializeClient() {
        boolean xaero=net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("xaeroworldmap");
        observe=key("observe",GLFW.GLFW_KEY_V);
        assist=key("assist",GLFW.GLFW_KEY_R);
        cycle=key("cycle",xaero?GLFW.GLFW_KEY_LEFT_BRACKET:GLFW.GLFW_KEY_RIGHT_BRACKET);
        map=key("map",xaero?GLFW.GLFW_KEY_J:GLFW.GLFW_KEY_M);
        signal=key("signal",GLFW.GLFW_KEY_G);
        quickMap=key("quick_map",GLFW.GLFW_KEY_H);
        interact=key("interact",GLFW.GLFW_KEY_LEFT_ALT);
        boolean mini=net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("xaerominimap");
        emote=key("emote",mini?GLFW.GLFW_KEY_K:GLFW.GLFW_KEY_B); nextEmote=key("choose_emote",GLFW.GLFW_KEY_N);
        reply=key("reply",GLFW.GLFW_KEY_I);
        settings=key("settings",GLFW.GLFW_KEY_O);
        swap=key("swap",GLFW.GLFW_KEY_BACKSLASH);
        closer=key("zoom_in",GLFW.GLFW_KEY_EQUAL);
        farther=key("zoom_out",GLFW.GLFW_KEY_MINUS);
        Party.register();Atlas.register();
        Emotes.reload();
        Feedback.init();
        AllyAlerts.init();
        LiveView.register();
        XaeroBridge.register();
        ClientPlayNetworking.registerGlobalReceiver(Wire.TILES,(mc,h,b,r)->{
            UUID id=b.readUuid(); String name=b.readString(32); BlockPos pos=b.readBlockPos();
            int count=b.readVarInt(); if(count<0 || count>1600) return;
            Map<BlockPos,Integer> cells=new HashMap<>();
            for(int i=0;i<count;i++) cells.put(b.readBlockPos(),b.readInt());
            mc.execute(()->{
                if(mc.getNetworkHandler()!=h || !Party.allowed(mc,id))return;
                if(mc.currentScreen instanceof SightMap sm) sm.update(id,name,pos,cells);
                else if(mc.currentScreen instanceof CornerMap cm) cm.update(id,name,pos,cells);
                else XaeroBridge.update(id,name,pos,cells);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.SIGNAL,(mc,h,b,r)->{
            long seq=b.readLong();UUID owner=b.readUuid();
            int type=b.readUnsignedByte(); BlockPos pos=b.readBlockPos(); String name=b.readString(32);
            UUID target=b.readBoolean()?b.readUuid():null;
            mc.execute(()->{
                if(mc.getNetworkHandler()!=h || !Party.allowed(mc,owner) || type>=Wire.NAMES.length) return;
                if(target!=null && !Party.allowed(mc,target))return;
                pings.removeIf(p->p.owner.equals(owner) && p.type==type && Objects.equals(p.target,target) && (target!=null || p.origin.equals(pos)));
                if(pings.size()>=32) pings.remove(0);
                pings.add(new Ping(seq,owner,type,pos,name,Util.getMeasuringTimeMs()+(target==null?5500:Wire.TRACK_MS),new LinkedHashMap<>(),target));
                Feedback.ping(type);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.EMOTE,(mc,h,b,r)->{
            if(!Wire.validEmote(b.readableBytes()-16))return;
            UUID id=b.readUuid(); byte[] data=new byte[b.readableBytes()]; b.readBytes(data);
            mc.execute(()->{if(mc.world!=null && mc.getNetworkHandler()==h && Party.allowed(mc,id)) Emotes.receive(id,data);});
        });
        ClientTickEvents.END_CLIENT_TICK.register(BlickClient::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((h,mc)->reset());
        HudRenderCallback.EVENT.register(BlickClient::hud);
        WorldRenderEvents.AFTER_ENTITIES.register(Emotes::render);
        WorldRenderEvents.LAST.register(SignalBeacon::draw);
    }
    private static void reset() {
        Party.reset(); Atlas.reset(); LiveView.reset(); assisting=null; AllyAlerts.clear(); Emotes.clear(); pings.clear(); held=emoteHeld=0; wasWatching=false; lastWorld=null;
    }
    private static KeyBinding key(String name,int code) {
        return KeyBindingHelper.registerKeyBinding(new KeyBinding("key.blick."+name,InputUtil.Type.KEYSYM,code,"category.blick"));
    }
    static void hint(MinecraftClient mc,String s) { if(mc.player!=null) mc.player.sendMessage(Text.literal(s),true); }
    static String name(MinecraftClient mc,UUID id) {
        var entry=mc.getNetworkHandler().getPlayerListEntry(id);
        return entry==null?"玩家":entry.getProfile().getName();
    }
    private static void tick(MinecraftClient mc) {
        if(mc.player==null || mc.world==null || mc.getNetworkHandler()==null) return;
        if(lastWorld!=null && lastWorld!=mc.world) {
            if(LiveView.watching!=null) LiveView.watch(mc,null);
            reset();
        }
        lastWorld=mc.world;
        if (LiveView.watching!=null && mc.getNetworkHandler().getPlayerListEntry(LiveView.watching)==null)
            LiveView.watch(mc,null);
        Party.tick(mc);Atlas.tick(mc);
        LiveView.tick(mc);
        AllyAlerts.tick(mc);
        Emotes.tick(); pings.removeIf(p->p.expires<Util.getMeasuringTimeMs());
        if(mc.currentScreen!=null) {
            if(mc.currentScreen instanceof InsetEditor && !LiveView.remote(mc)
                    || mc.currentScreen instanceof OrbitEditor && LiveView.near(mc)==null){mc.setScreen(null);return;}
            if (LiveView.watching!=null && !(mc.currentScreen instanceof InsetEditor || mc.currentScreen instanceof OrbitEditor) && !keyDown(mc,assisting==null?observe:assist)) {
                LiveView.watch(mc,null); assisting=null; wasWatching=false;
            }
            held=emoteHeld=0; return;
        }
        if(settings.wasPressed()){held=emoteHeld=0;mc.setScreen(new BlickSettings());return;}
        if(reply.wasPressed())Party.reply(mc,net.minecraft.client.gui.screen.Screen.hasShiftDown());
        while(cycle.wasPressed()) {
            var list=Party.roster();
            LiveView.selected=list.isEmpty()?mc.player.getUuid():list.get((list.indexOf(LiveView.selected)+1)%list.size());
            hint(mc,"观察目标 · "+name(mc,LiveView.selected));
            if(assisting==null && LiveView.watching!=null) LiveView.watch(mc,LiveView.selected);
        }
        // Latch the alert that was visible on key-down. New damage never steals the camera.
        if(assist.wasPressed() && assist.isPressed()) {
            assisting=AllyAlerts.focus();
            if(assisting!=null)LiveView.watch(mc,assisting);
            else hint(mc,"当前没有可观察的受伤队友");
        }
        if(assisting!=null && (!assist.isPressed() || !assisting.equals(LiveView.watching) || AllyAlerts.down(assisting))){
            assisting=null;
            wasWatching=false;
        }
        boolean down=observe.isPressed() || assisting!=null;
        if(assisting==null && down && !wasWatching) {
            if(LiveView.selected==null || mc.getNetworkHandler().getPlayerListEntry(LiveView.selected)==null)
                LiveView.selected=Party.roster().stream().findFirst().orElse(mc.player.getUuid());
            LiveView.watch(mc,LiveView.selected);
        }
        if(!down && LiveView.watching!=null) LiveView.watch(mc,null);
        wasWatching=down;
        boolean flip=swap.wasPressed(),plus=closer.wasPressed(),minus=farther.wasPressed();
        if(LiveView.watching!=null){
            if(flip)Lens.swap(mc);
            int steps=(plus || closer.isPressed()?1:0)-(minus || farther.isPressed()?1:0);
            if(steps!=0)Lens.adjust(LiveView.remote(mc),steps);
        }
        if(down && LiveView.near(mc)!=null) {
            long window=mc.getWindow().getHandle();
            LiveView.panX=MathHelper.clamp(LiveView.panX+.25*(axis(window,GLFW.GLFW_KEY_RIGHT)-axis(window,GLFW.GLFW_KEY_LEFT)),-8,8);
            LiveView.panZ=MathHelper.clamp(LiveView.panZ+.25*(axis(window,GLFW.GLFW_KEY_DOWN)-axis(window,GLFW.GLFW_KEY_UP)),-8,8);
        }
        if(!ClientPlayNetworking.canSend(Wire.SIGNAL)) return;
        if(interact.wasPressed() && interact.isPressed()) {
            if(LiveView.remote(mc)) mc.setScreen(new InsetEditor());
            else if(LiveView.near(mc)!=null)mc.setScreen(new OrbitEditor());
            else {LiveView.watch(mc,null);mc.setScreen(new CornerMap());}
            return;
        }
        if(quickMap.wasPressed() && quickMap.isPressed()) {
            LiveView.watch(mc,null);
            mc.setScreen(new SightMap(true)); return;
        }
        if(map.wasPressed()) { mc.setScreen(new SightMap()); return; }
        if(nextEmote.wasPressed()) { mc.setScreen(new EmotePicker()); return; }
        boolean tapped=emote.wasPressed();
        if(emote.isPressed()){
            if(++emoteHeld>=4){mc.setScreen(new EmoteWheel());emoteHeld=0;return;}
        } else {
            if(tapped || emoteHeld>0)Emotes.send();
            emoteHeld=0;
        }
        boolean clicked = signal.wasPressed();
        if(signal.isPressed()) {
            if(++held==1) pressedAt=target(mc);
            if(held==4) { mc.setScreen(new PingWheel(pressedAt,true)); held=0; }
        } else {
            if(held>0 || clicked) send(mc,held>0?pressedAt:target(mc),8);
            held=0;
        }
    }
    private static int axis(long window,int key) {return InputUtil.isKeyPressed(window,key)?1:0;}
    static void resumeObservation(MinecraftClient mc) {
        if(LiveView.watching!=null){
            observe.setPressed(keyDown(mc,observe));
            if(assisting!=null)assist.setPressed(keyDown(mc,assist));
        }
    }
    static boolean endObservation(MinecraftClient mc,int key,int scan,int button){
        var binding=assisting==null?observe:assist;
        if(!(button<0?binding.matchesKey(key,scan):binding.matchesMouse(button)))return false;
        assisting=null;LiveView.watch(mc,null);wasWatching=false;return true;
    }
    private static boolean keyDown(MinecraftClient mc,KeyBinding binding) {
        var key=KeyBindingHelper.getBoundKeyOf(binding);
        long window=mc.getWindow().getHandle();
        return switch(key.getCategory()) {
            case MOUSE -> GLFW.glfwGetMouseButton(window,key.getCode())==GLFW.GLFW_PRESS;
            case KEYSYM -> key.getCode()>=0 && InputUtil.isKeyPressed(window,key.getCode());
            default -> binding.isPressed();
        };
    }
    static BlockPos aim(MinecraftClient mc,Camera camera) {
        Vec3d eye=camera.getPos();
        var hit=mc.world.raycast(new RaycastContext(eye,eye.add(Vec3d.fromPolar(camera.getPitch(),camera.getYaw()).multiply(Wire.SIGHT)),
                RaycastContext.ShapeType.OUTLINE,RaycastContext.FluidHandling.ANY,mc.player));
        return hit.getType()==HitResult.Type.BLOCK?hit.getBlockPos():null;
    }
    static BlockPos target(MinecraftClient mc) {
        if(!Lens.swapped && LiveView.remote(mc)) return LiveView.fresh() && !LiveView.transitioning() ? LiveView.remoteHit : null;
        return aim(mc,mc.gameRenderer.getCamera());
    }
    static void send(MinecraftClient mc,BlockPos pos,int type) {
        if(pos==null) { hint(mc,"请瞄准可见方块"); return; }
        var out=PacketByteBufs.create(); out.writeByte(type); out.writeBlockPos(pos);
        ClientPlayNetworking.send(Wire.SIGNAL,out);
    }
    record HudBox(int left,int top,int right,int bottom) {
        boolean overlaps(int l,int t,int r,int b) {return l<right && r>left && t<bottom && b>top;}
    }

    // Keep the newest signal closest to the projected point. Older signals fan out vertically.
    private static int place(List<HudBox> occupied,int x,int y,int half,boolean altitude,int h) {
        int left=x-half-17,right=x+half+2,below=altitude?22:13;
        int base=MathHelper.clamp(y,7,h-below-2);
        for(int i=0;i<=12;i++){
            int offset=(i+1)/2 * (i%2==0?1:-1);
            int row=base+offset*19;
            if(row<7 || row+below>h-2)continue;
            boolean clear=true;
            for(var box:occupied)if(box.overlaps(left,row-5,right,row+below)){clear=false;break;}
            if(clear) {
                occupied.add(new HudBox(left,row-5,right,row+below));
                return row;
            }
        }
        return -1;
    }
    private static void hud(DrawContext ctx,float delta) {
        var mc=MinecraftClient.getInstance(); if(mc.player==null || mc.options.hudHidden || mc.currentScreen instanceof HudLayout) return;
        int w=mc.getWindow().getScaledWidth(), h=mc.getWindow().getScaledHeight();
        Camera cam=mc.gameRenderer.getCamera();
        boolean remote=!Lens.swapped && LiveView.remote(mc) && LiveView.fresh();
        Vec3d eye=remote?LiveView.remoteEye:cam.getPos();
        float yaw=remote?LiveView.remoteYaw:cam.getYaw(), pitch=remote?LiveView.remotePitch:cam.getPitch();
        Vec3d f=Vec3d.fromPolar(pitch,yaw), right=Vec3d.fromPolar(0,yaw+90), up=right.crossProduct(f);
        var occupied=new ArrayList<HudBox>();
        var mini=MiniProjection.current();
        if(mini!=null){
            int r=mini.radius()+6;
            occupied.add(new HudBox(mini.x()-r,mini.y()-r,mini.x()+r,mini.y()+r+14));
        }
        occupied.add(new HudBox(w/2-11,h/2-11,w/2+11,h/2+11));
        occupied.add(new HudBox(w/2-96,h-(mc.interactionManager.hasStatusBars()?51:25),w/2+96,h));
        var inset=InsetEditor.bounds(w,h);
        if(LiveView.insetActive()) occupied.add(new HudBox(inset.x()-3,inset.y()-3,inset.x()+inset.w()+3,inset.y()+inset.h()+19));
        HudBox badge=null,sharing=null;
        if(LiveView.watching!=null){
            int bw=mc.textRenderer.getWidth(name(mc,LiveView.watching))+92;
            badge=HudLayout.locate(HudLayout.Part.WATCH,w,h,bw,20,occupied);
            if(badge!=null)occupied.add(badge);
        }
        if(LiveView.casting){
            sharing=HudLayout.locate(HudLayout.Part.CAST,w,h,100,20,occupied);
            if(sharing==null)sharing=new HudBox(7,h-27,107,h-7);
            occupied.add(sharing);
        }
        AllyAlerts.draw(ctx,mc,w,h,occupied);
        Party.draw(ctx,mc,w,h,occupied);
        // Leave space above the hotbar for chat, action-bar warnings and subtitles.
        occupied.add(new HudBox(0,h-76,w,h));
        var pending=Party.incoming(mc);
        for(int i=pings.size()-1;i>=0 && (Lens.swapped || !LiveView.transitioning());i--) {
            Ping p=pings.get(i);
            Vec3d d=Vec3d.ofCenter(p.pos()).subtract(eye);
            double depth=d.dotProduct(f), x=d.dotProduct(right), y=-d.dotProduct(up);
            double viewHeight=remote?Math.min(h,w/LiveView.remoteAspect):h;
            double fov=remote?LiveView.remoteFov:mc.options.getFov().getValue();
            double focal=viewHeight*.5*(remote?Lens.zoom(true):1)/Math.tan(Math.toRadians(fov*.5));
            double dx=x*focal/Math.max(.01,depth), dy=y*focal/Math.max(.01,depth);
            double limitX=Math.max(12,w*.5-45), limitY=Math.max(12,h*.5-31);
            boolean edge=depth<=0 || Math.abs(dx)>limitX || Math.abs(dy)>limitY;
            if(edge) {
                if(depth<=0 && Math.abs(x)+Math.abs(y)<.05*d.length()) {dx=0;dy=1;}
                double k=Math.max(Math.abs(dx)/limitX,Math.abs(dy)/limitY);
                if(k>0){dx/=k;dy/=k;}
            }
            int sx=(int)(w*.5+dx), sy=(int)(h*.5+dy);
            String arrow=edge?(Math.abs(dx/limitX)>Math.abs(dy/limitY)?(dx>0?"→ ":"← "):(dy>0?"↓ ":"↑ ")):"◆ ";
            int height=p.pos().getY()-MathHelper.floor(eye.y);
            String label=(edge?arrow:"")+p.label(mc)+" "+Math.round(d.length())+"m";
            label+=Party.receipt(mc,p);
            if(p==pending)label+="  ["+reply.getBoundKeyLocalizedText().getString()+"] 回应";
            label=mc.textRenderer.trimToWidth(label,w-46);
            int half=mc.textRenderer.getWidth(label)/2+3;
            sx=MathHelper.clamp(sx,half+19,w-half-5);
            if(LiveView.insetActive() && inset.contains(MathHelper.clamp(inset.x()+inset.w()/2,sx-half-15,sx+half),sy)){
                int bottom=inset.y()+inset.h()+25;
                sy=bottom<h-25?bottom:inset.y()-25;
            }
            int pulseX=(int)(w*.5+dx),pulseY=(int)(h*.5+dy);
            if((!LiveView.insetActive() || !inset.contains(pulseX,pulseY)) && (mini==null || !mini.inside(pulseX,pulseY)))
                TacticalUi.pulse(ctx,p,pulseX,pulseY,edge?18:30);
            sy=place(occupied,sx,Math.min(sy,h-91),half,Math.abs(height)>3,h);
            if(sy<0)continue;
            int color=0xff000000|Wire.COLORS[p.type];
            ctx.fill(sx-half-15,sy-4,sx+half,sy+12,TacticalUi.alpha(TacticalUi.PANEL,238));
            TacticalUi.glyph(ctx,p.type,sx-half-7,sy+4,1,color);
            int length=Math.round((2*half+15)*MathHelper.clamp((p.expires-Util.getMeasuringTimeMs())/(float)p.lifetime(),0,1));
            ctx.fill(sx-half-15,sy+11,sx-half-15+length,sy+12,color);
            ctx.drawCenteredTextWithShadow(mc.textRenderer,label,sx,sy,0xff000000|Wire.COLORS[p.type]);
            if(Math.abs(height)>3) ctx.drawCenteredTextWithShadow(mc.textRenderer,(height>0?"↑":"↓")+Math.abs(height),sx,sy+11,0xffeeeeee);
        }
        if(badge!=null) {
            String player=name(mc,LiveView.watching);
            String status=remote?Math.round(mc.player.getPos().distanceTo(eye))+"m":"跟随";
            if(LiveView.remote(mc) && !remote)status="连接中";
            if(Lens.swapped)status=LiveView.fresh()?"小窗":"连接中";
            else if(LiveView.near(mc)!=null && Lens.orbit)status="环绕";
            if(Lens.visible())status=Lens.value(LiveView.remote(mc));
            if(LiveView.transitioning())status="切换中";
            int split=31+mc.textRenderer.getWidth(player);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(badge.left()-7,badge.top()-7,0);
            ctx.fill(7,7,split+mc.textRenderer.getWidth(status)+17,27,TacticalUi.alpha(TacticalUi.PANEL,239));
            ctx.fill(7,7,9,27,TacticalUi.ACCENT);
            TacticalUi.face(ctx,LiveView.watching,13,11,12);
            ctx.drawTextWithShadow(mc.textRenderer,player,30,13,TacticalUi.WHITE);
            ctx.fill(split+3,12,split+4,22,TacticalUi.LINE);
            ctx.drawTextWithShadow(mc.textRenderer,status,split+10,13,TacticalUi.ACCENT);
            ctx.getMatrices().pop();
        }
        if(sharing!=null){
            int x=sharing.left(),y=sharing.top();
            ctx.fill(x,y,x+93,y+20,TacticalUi.alpha(TacticalUi.PANEL,231));
            ctx.fill(x+6,y+8,x+10,y+12,TacticalUi.ACCENT);
            ctx.drawTextWithShadow(mc.textRenderer,"正在分享游戏视角",x+15,y+6,TacticalUi.ACCENT);
        }
    }
}
