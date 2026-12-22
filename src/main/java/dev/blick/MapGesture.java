package dev.blick;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;

/** Pin the world coordinate on key-down. Mouse movement then selects only the signal. */
final class MapGesture {
    private WheelMotion motion;
    private long started;
    private int x,y,page,hover;
    private boolean opened, held;
    private BlockPos target;
    private long rejectedUntil;
    boolean active() { return target!=null; }
    BlockPos target() { return target; }

    void begin(BlockPos pos,int mx,int my) {
        if (held) return;
        held=true;
        opened=false;motion=new WheelMotion();
        if (pos==null) { rejectedUntil=Util.getMeasuringTimeMs()+1200; return; }
        rejectedUntil=0;
        target=pos;
        x=mx; y=my; page=0; hover=-1;
        started=Util.getMeasuringTimeMs();
    }
    void cancel() { target=null; }
    void page() { page=1-page; hover=-1; }
    void release(MinecraftClient client) {
        held=false;
        if (!active()) return;
        int type=!opened && Util.getMeasuringTimeMs()-started<160 ? 8 : hover;
        if (type>=0) {
            BlickClient.kind=type;
            BlickClient.send(client,target,type);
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
            hover=PingWheel.draw(motion,c,font,width,height,x,y,mx,my,page,true);
            c.getMatrices().pop();
        } else if (!active() && Util.getMeasuringTimeMs()<rejectedUntil) {
            c.drawCenteredTextWithShadow(font,"此处暂无共享视野",width/2,34,0xffffcc77);
        }
    }
}
