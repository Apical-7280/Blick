package dev.blick;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.MathHelper;
import static dev.blick.TacticalUi.*;

/** The rendered video bounds, excluding pillar/letter boxes and accounting for the actual crop. */
record PicturePointer(int left,int top,int w,int h,int sw,int sh) {
    private static int serial;
    static PicturePointer fit(int x,int y,int width,int height,float aspect,float zoom){
        int fw=Math.min(width,Math.round(height*aspect)),fh=Math.min(height,Math.round(width/aspect));
        int sw=2*Math.round(Wire.WIDTH/(2*zoom)),sh=2*Math.round(Wire.HEIGHT/(2*zoom));
        return new PicturePointer(x+(width-fw)/2,y+(height-fh)/2,fw,fh,sw,sh);
    }
    boolean inside(double x,double y){return x>=left && y>=top && x<left+w && y<top+h;}
    float nx(double x){return (float)(2*(x-left)/w-1)*sw/Wire.WIDTH;}
    float ny(double y){return (float)(1-2*(y-top)/h)*sh/Wire.HEIGHT;}
    void render(DrawContext c,int mx,int my){
        if(!inside(mx,my) || !ready())return;
        var mc=MinecraftClient.getInstance();
        int x=MathHelper.clamp(mx,left+8,left+w-9),y=MathHelper.clamp(my,top+8,top+h-9);
        corners(c,x-7,y-7,15,15,4,GOLD);
        if(mc.currentScreen instanceof InsetEditor)return;
        String text=BlickClient.signal.getBoundKeyLocalizedText().getString()+"  标记";
        int half=mc.textRenderer.getWidth(text)/2+5;
        x=MathHelper.clamp(x,left+half,left+w-half);
        y=y>top+26?y-24:y+11;
        c.fill(x-half,y,x+half,y+14,alpha(PANEL,218));
        c.drawCenteredTextWithShadow(mc.textRenderer,text,x,y+3,GOLD);
    }
    static boolean ready(){
        return LiveView.fresh() && !LiveView.transitioning() && !LocalView.moving()
                && ClientPlayNetworking.canSend(Wire.PICK) && ClientPlayNetworking.canSend(Wire.PICK_SEND);
    }
    boolean begin(MinecraftClient mc,MapGesture gesture,double x,double y){
        if(gesture.active())return true;
        if(!inside(x,y) || !ready())return false;
        int number=++serial;
        var start=PacketByteBufs.create();
        start.writeInt(number);start.writeLong(LiveView.received);
        start.writeFloat(nx(x));start.writeFloat(ny(y));
        ClientPlayNetworking.send(Wire.PICK,start);
        var connection=mc.getNetworkHandler();
        gesture.beginPicture((int)x,(int)y,type->{
            if(mc.getNetworkHandler()!=connection || !ClientPlayNetworking.canSend(Wire.PICK_SEND))return;
            var out=PacketByteBufs.create();out.writeInt(number);out.writeByte(type);
            ClientPlayNetworking.send(Wire.PICK_SEND,out);
        });
        return true;
    }
}
