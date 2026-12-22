package dev.blick;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;

/** Pin the world coordinate on key-down. Mouse movement then selects only the signal. */
final class MapGesture {
    private WheelMotion motion;
    private long started;
    private int x,y,page;
    private boolean opened, held;
    private BlockPos target;
    private java.util.function.IntConsumer selection;
    private long rejectedUntil;
    private final boolean practice;
    MapGesture(){this(false);}
    MapGesture(boolean practice){this.practice=practice;}
    private boolean guardHover;
    private int releasedX,releasedY;
    // A flick can land on an adjacent portrait before the screen sees another mouseMove.
    // Keep the selected view until the player actually moves away from the release point.
    boolean allowHover(int mx,int my) {
        if(active())return false;
        if(guardHover && Math.hypot(mx-releasedX,my-releasedY)>=3)guardHover=false;
        return !guardHover;
    }
    boolean active() { return selection!=null; }
    BlockPos target() { return target; }

    void begin(PicturePointer picture,BlockPos pos,int mx,int my){
        if(picture!=null && picture.inside(mx,my)){
            if(!picture.begin(MinecraftClient.getInstance(),this,mx+.5,my+.5))begin(null,mx,my);
        }else begin(pos,mx,my);
    }

    void begin(BlockPos pos,int mx,int my) {
        if (held) return;
        held=true;
        opened=false;motion=new WheelMotion();
        if (pos==null) { rejectedUntil=Util.getMeasuringTimeMs()+1200; return; }
        rejectedUntil=0;
        target=pos;
        start(mx,my,type->BlickClient.send(MinecraftClient.getInstance(),pos,type));
    }
    void beginPicture(int mx,int my,java.util.function.IntConsumer send){
        if(held)return;
        held=true;opened=false;motion=new WheelMotion();rejectedUntil=0;
        start(mx,my,send);
    }
    private void start(int mx,int my,java.util.function.IntConsumer send){
        selection=send;
        x=mx; y=my; page=0;
        started=Util.getMeasuringTimeMs();
    }
    void cancel() { target=null;selection=null;held=false; }
    void page() { page=1-page; }
    void release(MinecraftClient client) {
        held=false;
        if (!active()) return;
        var w=client.getWindow();
        releasedX=(int)(client.mouse.getX()*w.getScaledWidth()/w.getWidth());
        releasedY=(int)(client.mouse.getY()*w.getScaledHeight()/w.getHeight());
        guardHover=true;
        int type=PingWheel.signal(WheelMotion.pointerSector(client,x,y,page==0?8:5,14),page);
        if(type<0 && !opened && Util.getMeasuringTimeMs()-started<160)type=8;
        if (type>=0) {
            if(!practice)BlickClient.kind=type;
            selection.accept(type);
        }
        cancel();
    }
    void render(DrawContext c,int width,int height,int mx,int my) {
        MinecraftClient mc=MinecraftClient.getInstance();
        var font=mc.textRenderer;
        boolean flick=Math.hypot(mx-x,my-y)>=14;
        if (active() && (opened || Util.getMeasuringTimeMs()-started>=160 || flick)) {
            // A stationary hold near an edge needs room in all eight directions.
            // Fast swipes always use the original key-down position.
            if (!opened && !flick && mc.isWindowFocused()) {
                int radius=PingWheel.radius(width,height);
                int cx=PingWheel.centerX(width,radius,x), cy=PingWheel.centerY(height,radius,y);
                if(cx!=x || cy!=y) {
                    var window=mc.getWindow();
                    org.lwjgl.glfw.GLFW.glfwSetCursorPos(window.getHandle(),
                            (cx+.5)*window.getWidth()/width,(cy+.5)*window.getHeight()/height);
                    x=mx=cx;
                    y=my=cy;
                }
            }
            opened=true;
            c.getMatrices().push();
            c.getMatrices().translate(0,0,100);
            c.fill(0,0,width,height,0x80101a24);
            PingWheel.draw(motion,c,font,width,height,x,y,mx,my,page,practice?"松键试听":"松键发送");
            c.getMatrices().pop();
        } else if (!active() && Util.getMeasuringTimeMs()<rejectedUntil) {
            c.drawCenteredTextWithShadow(font,"此处暂无共享视野",width/2,34,0xffffcc77);
        }
    }
}
