package dev.blick;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Xaero supplies a camera-relative rotation and physical pixel scale for each frame. */
public record MiniProjection(int x,int y,int radius,double zoom,double sin,double cos,boolean round,Vec3d origin) {
    private static MiniProjection last;
    private static long time;
    private static Object module;
    private static boolean unavailable;

    public static void capture(double sin,double cos,double zoom,int halfW,boolean round) {
        MinecraftClient mc=MinecraftClient.getInstance();
        if(unavailable || mc.world==null || zoom<=0)return;
        try {
            if(module==null) module=Class.forName("xaero.hud.minimap.BuiltInHudModules").getField("MINIMAP").get(null);
            Object state=module.getClass().getMethod("getPushState").invoke(module);
            Class<?> type=state.getClass();
            int size=type.getField("w").getInt(state);
            int cx=type.getField("x").getInt(state)+size/2;
            int cy=type.getField("y").getInt(state)+size/2;
            double gui=mc.getWindow().getScaleFactor();
            if(size<=0 || !Double.isFinite(zoom))return;
            last=new MiniProjection(cx,cy,(int)(halfW/gui),zoom/gui,sin,cos,round,mc.gameRenderer.getCamera().getPos());
            time=Util.getMeasuringTimeMs();
        } catch(ReflectiveOperationException | LinkageError | SecurityException ex) {
            unavailable=true;
        }
    }
    public static boolean interacting(){var screen=MinecraftClient.getInstance().currentScreen;
        return screen instanceof CornerMap || screen instanceof InsetEditor;}
    static MiniProjection current(){return Util.getMeasuringTimeMs()-time<160?last:null;}
    boolean inside(double mx,double my){
        double dx=Math.abs(mx-x),dy=Math.abs(my-y);
        return round?dx*dx+dy*dy<radius*radius:Math.max(dx,dy)<radius;
    }
    double worldX(double mx,double my){return origin.x+((mx-x)*sin+(my-y)*cos)/zoom;}
    double worldZ(double mx,double my){return origin.z+((my-y)*sin-(mx-x)*cos)/zoom;}
    int bx(double mx,double my){return (int)Math.floor(worldX(mx,my));}
    int bz(double mx,double my){return (int)Math.floor(worldZ(mx,my));}
    int sx(BlockPos p){return x+(int)Math.round(((p.getX()+.5-origin.x)*sin-(p.getZ()+.5-origin.z)*cos)*zoom);}
    int sy(BlockPos p){return y+(int)Math.round(((p.getZ()+.5-origin.z)*sin+(p.getX()+.5-origin.x)*cos)*zoom);}
}
