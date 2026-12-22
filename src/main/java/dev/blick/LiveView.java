package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.*;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.Camera;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.*;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

public final class LiveView {
    static UUID selected, watching;
    private static UUID subscription;
    private static UUID preview;
    static boolean casting;
    public static boolean isBroadcasting() { return casting; }
    static BlockPos remoteHit;
    static Vec3d remoteEye;
    static float remoteYaw, remotePitch;
    static float remoteFov = 70, remoteAspect = 1.6f;
    static long received;
    static double panX, panZ;
    private static final ArrayDeque<Long> requests = new ArrayDeque<>();
    private record Display(long at,long latency){}
    private static final ArrayDeque<Display> displayed=new ArrayDeque<>();
    static String stats(){
        long now=Util.getMeasuringTimeMs(),sum=0;
        while(!displayed.isEmpty() && now-displayed.getFirst().at>=1000)displayed.removeFirst();
        if(displayed.isEmpty())return "";
        for(var frame:displayed)sum+=frame.latency;
        return displayed.size()+" fps  "+sum/displayed.size()+" ms";
    }
    private static long captureRequest, generation;
    private static boolean orbitFeed;
    private static OrbitPose capturePose;
    private static FrameAxes bodyAxes;
    static FrameAxes localAxes,remoteAxes;
    private static UUID captureViewer;
    private static long captureAt,orbitStarted;
    private static boolean encoding;
    private static final ByteBuffer pixels = BufferUtils.createByteBuffer(Wire.WIDTH * Wire.HEIGHT * 3);
    private static final BufferedImage image = new BufferedImage(Wire.WIDTH,Wire.HEIGHT,BufferedImage.TYPE_3BYTE_BGR);
    private static SimpleFramebuffer small;
    private static final Executor encoder = worker("Blick JPEG encoder");
    private static final Executor decoder = worker("Blick JPEG decoder");

    private static Executor worker(String name) {
        return new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(1), task -> {
            Thread thread = new Thread(task,name);
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.DiscardOldestPolicy());
    }

    static void register() {
        net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents.START.register(context->{
            if(context.camera()==MinecraftClient.getInstance().gameRenderer.getCamera()){
                boolean capturing=captureRequest!=0 && capturePose==null;
                localAxes=capturing || !BlickClient.pings.isEmpty()
                        ?FrameAxes.from(context.projectionMatrix(),context.matrixStack().peek().getPositionMatrix()):null;
                if(capturing)bodyAxes=localAxes;
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.CAST,(mc,h,b,r)->{
            boolean on=b.readBoolean();
            mc.execute(()->{if(mc.getNetworkHandler()==h){casting=on;captureRequest=0;capturePose=null;captureViewer=null;}});
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.CAPTURE,(mc,h,b,r)->{
            long request=b.readLong();
            mc.execute(()->{if(casting && mc.getNetworkHandler()==h)queueCapture(request,null,null);});
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.ORBIT_CAPTURE,(mc,h,b,r)->{
            if(b.readableBytes()!=24+OrbitPose.BYTES)return;
            long request=b.readLong();
            UUID viewer=b.readUuid();
            var pose=OrbitPose.read(b);
            if(pose!=null)mc.execute(()->{
                if(casting && mc.getNetworkHandler()==h)queueCapture(request,viewer,pose);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.ORBIT_DECLINE,(mc,h,b,r)->{
            if(b.readableBytes()!=25)return;
            UUID source=b.readUuid();
            long token=b.readLong();
            int reason=b.readUnsignedByte();
            mc.execute(()->{
                if(mc.getNetworkHandler()==h && orbitFeed && source.equals(subscription) && requests.contains(token))
                    RemoteOrbit.decline(mc,reason);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.STOP,(mc,h,b,r)->mc.execute(()->{
            if (mc.player != null && mc.getNetworkHandler()==h) {
                if(preview!=null)preview(mc,null);
                else {BlickClient.stopPin(watching);watch(mc,null);}
            }
            BlickClient.hint(mc,"观察已结束");
        }));
        for(boolean projected:new boolean[]{false,true})ClientPlayNetworking.registerGlobalReceiver(
                projected?Wire.VIEW_FRAME:Wire.FRAME,(mc,h,b,r)->{
            if(b.readableBytes()<24+(projected?FrameAxes.BYTES:0))return;
            UUID source=b.readUuid();
            long token=b.readLong();
            FrameAxes axes=projected?FrameAxes.read(b):null;
            VideoFrame frame=VideoFrame.read(b);
            if(frame!=null)mc.execute(()->{if(mc.getNetworkHandler()==h)receive(mc,source,token,frame,axes);});
        });
    }

    static void tick(MinecraftClient mc) {
        OrbitPass.offer();
        syncSubscription(mc);
        if (subscription==null) return;
        long now=Util.getMeasuringTimeMs();
        if(orbitFeed && now-Math.max(received,orbitStarted)>2500){
            RemoteOrbit.decline(mc,Wire.ORBIT_UNSUPPORTED);return;
        }
        while (!requests.isEmpty() && now-requests.getFirst() > Wire.MAX_AGE_MS) requests.removeFirst();
        if (requests.size()>=7 || (!requests.isEmpty() && now<=requests.getLast())) return;
        requests.addLast(now);
        var out=PacketByteBufs.create();
        out.writeLong(now);
        if(orbitFeed)RemoteOrbit.pose().write(out);
        ClientPlayNetworking.send(orbitFeed?Wire.ORBIT_DEMAND:Wire.DEMAND,out);
    }
    private static NativeImageBackedTexture texture;
    private static final Identifier A=new Identifier("blick","live/frame");
    private static final Identifier B=new Identifier("blick","live/alternate");
    private static Identifier feed=A, outgoing;
    private static float outgoingAspect,outgoingZoom;
    private static long switchAt,firstFrameAt;

    private static void releaseOutgoing(){
        if(outgoing!=null)MinecraftClient.getInstance().getTextureManager().destroyTexture(outgoing);
        outgoing=null;
    }
    private static void beginSwitch(){
        releaseOutgoing();
        outgoing=feed;
        outgoingAspect=remoteAspect;outgoingZoom=displayZoom;
        switchAt=Util.getMeasuringTimeMs();
        firstFrameAt=0;
        feed=feed==A?B:A;
        texture=null;
        remoteEye=null;remoteHit=null;received=0;
    }
    static boolean transitioning(){return outgoing!=null;}
    public static boolean reducedMotion(){return Feedback.reducedMotion;}
    public static float motionRate(){return Feedback.motionRate();}

    static void prune(MinecraftClient mc){
        if(selected!=null && !Party.allowed(mc,selected))selected=null;
        boolean lost=watching!=null && !Party.allowed(mc,watching);
        if(lost){watching=null;Lens.reset();}
        if(preview!=null && !Party.allowed(mc,preview)){preview=null;lost=true;}
        if(lost){clearFrame();syncSubscription(mc);}
        releaseOutgoing();
    }
    static void watch(MinecraftClient mc, UUID target) {
        if(target!=null && !Party.allowed(mc,target))return;
        if (java.util.Objects.equals(target,watching)) return;
        if(target==null || watching==null)Lens.reset();
        else {
            Lens.orbit=false;
            RemoteOrbit.reset();
            if(target.equals(mc.player.getUuid()))Lens.swapped=false;
        }
        watching = target;
        panX = panZ = 0;
        syncSubscription(mc);
    }

    static void syncSubscription(MinecraftClient mc) {
        UUID target = preview!=null ? preview : remote(mc) ? watching : null;
        if (target != null && !ClientPlayNetworking.canSend(Wire.DEMAND)) {
            BlickClient.hint(mc,"远程观察需要服务器安装 Blick 0.9");
            watching = preview = target = null;
            Lens.reset();
        }
        LocalView.perspective(mc, remote(mc));
        if(target==null || preview!=null)RemoteOrbit.reset();
        boolean nextOrbit=target!=null && RemoteOrbit.active();
        boolean changed=!java.util.Objects.equals(subscription,target);
        if(changed || nextOrbit!=orbitFeed){
            requests.clear();
            displayed.clear();
            generation++;
            if(target!=null && subscription!=null && preview==null && LocalView.active()
                    && fresh() && !Feedback.reducedMotion)beginSwitch();
            else if (target!=null || !LocalView.active()) clearFrame();
            else releaseOutgoing();
            orbitFeed=nextOrbit;
            if(nextOrbit)orbitStarted=Util.getMeasuringTimeMs();
            if(!changed)return;
            subscription = target;
            if (!ClientPlayNetworking.canSend(Wire.WATCH)) return;
            var buf = PacketByteBufs.create();
            buf.writeUuid(target == null ? mc.player.getUuid() : target);
            ClientPlayNetworking.send(Wire.WATCH, buf);
        }
    }

    static void preview(MinecraftClient mc, UUID target) {
        if(target!=null && !Party.allowed(mc,target))return;
        if (java.util.Objects.equals(preview,target)) return;
        preview=target;
        syncSubscription(mc);
    }

    static PicturePointer drawPreview(DrawContext ctx,int x,int y,int width,int height,int mx,int my,boolean choosing){
        ctx.fill(x,y,x+width,y+height,0xff0c171e);
        if(preview==null || !fresh())return null;
        var image=PicturePointer.fit(x,y,width,height,remoteAspect,1);
        ctx.drawTexture(feed,image.left(),image.top(),image.w(),image.h(),0,0,Wire.WIDTH,Wire.HEIGHT,Wire.WIDTH,Wire.HEIGHT);
        if(!choosing && image.inside(mx,my))image.render(ctx,mx,my);
        else ctx.drawCenteredTextWithShadow(MinecraftClient.getInstance().textRenderer,"◇",x+width/2,y+height/2-4,0xffffc861);
        return image;
    }

    public static net.minecraft.entity.player.PlayerEntity near(MinecraftClient mc) {
        if (watching == null || Lens.swapped || BlickClient.pinned(watching) || casting || mc.world == null || mc.player == null) return null;
        var target = mc.world.getPlayerByUuid(watching);
        return target != null && target.squaredDistanceTo(mc.player) < 48 * 48 ? target : null;
    }

    public static void cameraFrame(){Lens.update();}
    public static float viewYaw(net.minecraft.entity.player.PlayerEntity target,float delta){
        return Lens.orbit?Lens.yaw:target.getYaw(delta);
    }
    public static float viewPitch(net.minecraft.entity.player.PlayerEntity target,float delta){
        return Lens.orbit?Lens.pitch:MathHelper.clamp(target.getPitch(delta)+12,-89,89);
    }
    public static Vec3d cameraDestination(MinecraftClient mc, float delta) {
        var target = near(mc);
        if (target == null) return null;
        Vec3d eye = target.getCameraPosVec(delta);
        Vec3d forward=Vec3d.fromPolar(Lens.orbit?Lens.pitch:26.565f,viewYaw(target,delta));
        Vec3d offset=eye.subtract(forward.multiply(Math.sqrt(16.2)/Lens.zoom(false))).add(panX,0,panZ);
        return clip(mc,target,eye,offset);
    }
    public static Vec3d clipOrbit(MinecraftClient mc,net.minecraft.entity.player.PlayerEntity target,Vec3d position,float delta){
        if(!Lens.orbit || target==null)return position;
        return clip(mc,target,target.getCameraPosVec(delta),position);
    }
    private static Vec3d clip(MinecraftClient mc,net.minecraft.entity.player.PlayerEntity target,Vec3d eye,Vec3d offset){
        var hit = mc.world.raycast(new net.minecraft.world.RaycastContext(eye, offset,
                net.minecraft.world.RaycastContext.ShapeType.COLLIDER,
                net.minecraft.world.RaycastContext.FluidHandling.NONE, target));
        if(hit.getType()==net.minecraft.util.hit.HitResult.Type.MISS)return offset;
        return hit.getPos().lerp(eye,.08);
    }

    private static void queueCapture(long seq,UUID viewer,OrbitPose pose){
        bodyAxes=null;
        captureRequest=seq;capturePose=pose;captureViewer=viewer;captureAt=Util.getMeasuringTimeMs();
    }
    private static boolean canCapture(MinecraftClient mc){
        return casting && captureRequest!=0 && !encoding && mc.world!=null && mc.player!=null
                && mc.currentScreen==null && mc.getOverlay()==null && Feedback.sharing!=Wire.PRIVATE
                && Util.getMeasuringTimeMs()-captureAt<Wire.MAX_AGE_MS;
    }
    public static void captureOrbit(float delta,long time){
        if(capturePose==null || captureRequest==0)return;
        var mc=MinecraftClient.getInstance();
        if(!canCapture(mc))return;
        long seq=captureRequest;
        captureRequest=0;
        OrbitPass.render(mc,seq,captureViewer,capturePose,delta,time);
    }
    // Only the 3-D game framebuffer is sampled. HUD, chat, menus and desktop are outside this pass.
    public static void capture() {
        if(capturePose!=null || captureRequest==0)return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if(!canCapture(mc))return;
        long seq=captureRequest;
        captureRequest=0;
        encode(mc,seq,mc.getFramebuffer(),mc.gameRenderer.getCamera(),mc.options.getFov().getValue(),bodyAxes);
    }
    static void encode(MinecraftClient mc,long seq,net.minecraft.client.gl.Framebuffer main,Camera camera,float fov,FrameAxes axes){
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            if (small == null) small = new SimpleFramebuffer(Wire.WIDTH, Wire.HEIGHT, false, MinecraftClient.IS_SYSTEM_MAC);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.fbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, small.fbo);
            GL30.glBlitFramebuffer(0,0,main.viewportWidth,main.viewportHeight,0,Wire.HEIGHT,Wire.WIDTH,0,
                    GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, small.fbo);
            pixels.clear();
            GL11.glReadPixels(0,0,Wire.WIDTH,Wire.HEIGHT,org.lwjgl.opengl.GL12.GL_BGR,GL11.GL_UNSIGNED_BYTE,pixels);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            com.mojang.blaze3d.systems.RenderSystem.viewport(0, 0, main.viewportWidth, main.viewportHeight);
        }
        // The gold reticle and the mouse must agree even during view bob and FOV changes.
        BlockPos hit = BlickClient.aim(mc,camera,axes);
        Vec3d eye=camera.getPos();
        float yaw=camera.getYaw(), pitch=camera.getPitch();
        float aspect=(float)main.viewportWidth/main.viewportHeight;
        float actualFov=axes==null?fov:(float)Math.toDegrees(2*Math.atan(axes.up().length()));
        var connection=mc.getNetworkHandler();
        encoding=true;
        encoder.execute(()->{
            byte[] jpeg=null;
            try {
                pixels.get(((DataBufferByte)image.getRaster().getDataBuffer()).getData());
                jpeg=Jpeg.encode(image);
            } catch(IOException | RuntimeException ignored) {
                // A dropped independent frame is replaced by the next request.
            } finally {
                byte[] bytes=jpeg;
                mc.execute(()->{
                    encoding=false;
                    if (bytes==null || !casting || mc.getNetworkHandler()!=connection) return;
                    var buf=PacketByteBufs.create();
                    buf.writeLong(seq);
                    boolean projected=axes!=null && ClientPlayNetworking.canSend(Wire.VIEW_FRAME);
                    if(projected)axes.write(buf);
                    new VideoFrame(hit,eye,yaw,pitch,actualFov,aspect,bytes).write(buf);
                    ClientPlayNetworking.send(projected?Wire.VIEW_FRAME:Wire.FRAME,buf);
                });
            }
        });
    }

    private static void receive(MinecraftClient mc,UUID source,long token,VideoFrame frame,FrameAxes axes) {
        if (!source.equals(subscription) || !requests.contains(token)) return;
        while(!requests.isEmpty() && requests.getFirst()<=token) requests.removeFirst();
        if (Util.getMeasuringTimeMs()-token>Wire.MAX_AGE_MS) return;
        long session=generation;
        decoder.execute(()->{
            try {
                int[] rgb=Jpeg.decode(frame.jpeg());
                if(rgb!=null) mc.execute(()->{
                    if(session==generation && token>received && Util.getMeasuringTimeMs()-token<=Wire.MAX_AGE_MS)
                        upload(frame,token,rgb,axes);
                });
            } catch(IOException | RuntimeException ignored) {
                // Corrupt or unsupported pictures must not replace the last usable frame.
            }
        });
    }

    private static void upload(VideoFrame frame,long token,int[] rgb,FrameAxes axes) {
        if (texture==null) {
            firstFrameAt=Util.getMeasuringTimeMs();
            texture=new NativeImageBackedTexture(Wire.WIDTH,Wire.HEIGHT,false);
            MinecraftClient.getInstance().getTextureManager().registerTexture(feed,texture);
        }
        var dest=texture.getImage();
        for(int y=0;y<Wire.HEIGHT;y++) for(int x=0;x<Wire.WIDTH;x++)
            dest.setColor(x,y,rgb[y*Wire.WIDTH+x]);
        texture.upload();
        long at=Util.getMeasuringTimeMs();
        displayed.addLast(new Display(at,at-token));
        while(displayed.size()>40)displayed.removeFirst();
        remoteAxes=axes;
        remoteHit=frame.hit(); remoteEye=frame.eye(); remoteYaw=frame.yaw(); remotePitch=frame.pitch();
        remoteFov=frame.fov(); remoteAspect=frame.aspect(); received=token;
    }

    static boolean fresh() { return texture!=null && Util.getMeasuringTimeMs()-received <= Wire.MAX_AGE_MS; }

    public static boolean remote(MinecraftClient mc) {
        return watching != null && mc.player!=null && !watching.equals(mc.player.getUuid()) && near(mc) == null;
    }
    public static void background(DrawContext ctx) {
        var mc = MinecraftClient.getInstance();
        LocalView.compose(ctx,mc,remote(mc));
    }
    public static int toastOffset(int w,int h) {
        var box=InsetEditor.bounds(w,h);
        return box.x()+box.w()>w-163 && box.y()<100 ? box.y()+box.h()+22 : 0;
    }
    public static boolean hideBodyCrosshair(){return LocalView.moving() || LocalView.active() && !Lens.swapped;}
    public static boolean insetActive() { return LocalView.active(); }

    static void releaseIfIdle(){if(subscription==null)clearFrame();}
    // Crop about the optical center so the reticle and the server-validated hit stay aligned.
    private static void picture(DrawContext ctx,Identifier source,int w,int h,float aspect,float zoom){
        var a=PicturePointer.fit(0,0,w,h,aspect,zoom);
        ctx.drawTexture(source,a.left(),a.top(),a.w(),a.h(),(Wire.WIDTH-a.sw())/2f,(Wire.HEIGHT-a.sh())/2f,
                a.sw(),a.sh(),Wire.WIDTH,Wire.HEIGHT);
    }
    private static float displayZoom=1;
    static void drawFeed(DrawContext ctx,MinecraftClient mc,int w,int h) {
        long now=Util.getMeasuringTimeMs();
        if(outgoing!=null && now-switchAt>=650)releaseOutgoing();
        if (!fresh()) {
            ctx.fill(0,0,w,h,0xff182529);
            if(outgoing!=null)drawOutgoing(ctx,w,h,1-.55f*(now-switchAt)/650f);
            ctx.drawCenteredTextWithShadow(mc.textRenderer,w<230?"连接中…":"等待对方游戏画面…",w/2,h/2-5,0xffbbdbd6);
        } else {
            float t=outgoing==null || Feedback.reducedMotion?1:MathHelper.clamp((now-firstFrameAt)*Feedback.motionRate()/230f,0,1);
            ctx.fill(0,0,w,h,0xff101618);
            displayZoom=Lens.zoom(true)*(1+.075f*(1-t)*(1-t));
            picture(ctx,feed,w,h,remoteAspect,displayZoom);
            if(outgoing!=null) {
                if(t<1){
                    drawOutgoing(ctx,w,h,1-t*t*(3-2*t));
                    return;
                }
                releaseOutgoing();
            }
            if(mc.currentScreen instanceof InsetEditor || Lens.swapped)return;
            int cx=w/2,cy=h/2;
            for(int i=-5;i<=5;i++) {
                int y=5-Math.abs(i);
                ctx.fill(cx+i,cy+y,cx+i+1,cy+y+1,0xffffc861);
                ctx.fill(cx+i,cy-y,cx+i+1,cy-y+1,0xffffc861);
            }
        }
    }
    private static void drawOutgoing(DrawContext ctx,int w,int h,float opacity) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1,1,1,opacity);
        try {
            picture(ctx,outgoing,w,h,outgoingAspect,outgoingZoom*(1+.045f*(1-opacity)));
        } finally {
            RenderSystem.setShaderColor(1,1,1,1);
            RenderSystem.disableBlend();
        }
    }
    static void clearFrame() {
        displayed.clear();
        releaseOutgoing();
        remoteHit = null; remoteEye = null; remoteAxes=null; received = 0;
        if (texture != null) {
            MinecraftClient.getInstance().getTextureManager().destroyTexture(feed); texture = null;
        }
    }
    static void reset() {
        OrbitPass.reset();orbitFeed=false;capturePose=null;captureViewer=null;
        generation++; requests.clear(); captureRequest=0; Lens.reset(); LocalView.reset();
        clearFrame(); selected = watching = subscription = preview = null; casting = false; panX = panZ = 0;
        if (small != null) { small.delete(); small = null; }
    }
}
