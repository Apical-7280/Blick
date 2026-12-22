package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.*;
import net.minecraft.util.Util;
import net.minecraft.util.math.*;
import org.joml.Matrix4f;

/** Depth-tested, unlit world markers. No entities, textures or chunk requests. */
final class SignalBeacon {
    private static final double TAU=2*Math.PI;
    private final BufferBuilder buffer;
    private final Matrix4f matrix;
    private final int tint;
    private final float opacity;
    private SignalBeacon(BufferBuilder b,Matrix4f m,int color,float fade){
        buffer=b;matrix=m;tint=color;opacity=fade;
    }
    static void draw(WorldRenderContext context){
        var mc=MinecraftClient.getInstance();
        if(!Feedback.beams || mc.options.hudHidden || BlickClient.pings.isEmpty() || mc.player==null)return;
        Vec3d eye=context.camera().getPos();
        long now=Util.getMeasuringTimeMs();
        var stack=context.matrixStack();
        BufferBuilder batch=null;
        for(var ping:BlickClient.pings){
            var pos=ping.pos();
            if(ping.target()!=null && ping.target().equals(mc.player.getUuid()))continue;
            Vec3d focus=Vec3d.ofBottomCenter(pos).add(0,ping.target()==null?1.025:.04,0);
            if(ping.target()!=null){
                var player=context.world().getPlayerByUuid(ping.target());
                if(player!=null)focus=player.getLerpedPos(context.tickDelta()).add(0,.04,0);
            }
            Vec3d relative=focus.subtract(eye);
            double distance=relative.length();
            long left=ping.expires()-now;
            if(left<=0 || distance>96 || distance<1.4 || !context.world().isChunkLoaded(pos))continue;
            if(batch==null){
                batch=Tessellator.getInstance().getBuffer();
                batch.begin(VertexFormat.DrawMode.QUADS,VertexFormats.POSITION_COLOR);
            }
            long age=Math.max(0,ping.lifetime()-left);
            float fade=(float)MathHelper.clamp(Math.min((96-distance)/16,(distance-1.4)/1.4),0,1);
            if(!Feedback.reducedMotion)fade*=Math.min(1,left/350f)*Math.min(1,age/110f);
            stack.push();
            stack.translate(relative.x,relative.y,relative.z);
            float scale=(float)MathHelper.clamp(.64+distance*.045,.79,2.4);
            stack.scale(scale,scale,scale);
            var mark=new SignalBeacon(batch,stack.peek().getPositionMatrix(),Wire.COLORS[ping.type()],fade);
            mark.paint(age,ping.target()!=null);
            stack.pop();
        }
        if(batch==null)return;
        RenderSystem.enableBlend();RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();RenderSystem.depthMask(false);RenderSystem.disableCull();
        try {
            RenderSystem.setShader(GameRenderer::getPositionColorProgram);
            BufferRenderer.drawWithGlobalProgram(batch.end());
        } finally {
            RenderSystem.enableCull();RenderSystem.depthMask(true);RenderSystem.disableBlend();
        }
    }
    private void vertex(double x,double y,double z,int color,int alpha){
        buffer.vertex(matrix,(float)x,(float)y,(float)z)
                .color(color>>16&255,color>>8&255,color&255,Math.round(alpha*opacity)).next();
    }
    private void polar(double a,double radius,double y,int color,int alpha){
        vertex(Math.cos(a)*radius,y,Math.sin(a)*radius,color,alpha);
    }
    private void ring(double radius,double thickness,double y,double from,double span,int color,int alpha){
        int n=Math.max(2,(int)Math.ceil(span*10));
        for(int i=0;i<n;i++){
            double a=from+span*i/n,b=from+span*(i+1)/n;
            polar(a,radius,y,color,alpha);polar(b,radius,y,color,alpha);
            polar(b,radius+thickness,y,color,alpha);polar(a,radius+thickness,y,color,alpha);
        }
    }
    private void shaft(double r,double top,double low,double high,int color,int baseAlpha,int tipAlpha){
        for(int i=0;i<8;i++){
            double a=i*TAU/8,b=(i+1)*TAU/8;
            polar(a,r,low,color,baseAlpha);polar(b,r,low,color,baseAlpha);
            polar(b,top,high,color,tipAlpha);polar(a,top,high,color,tipAlpha);
        }
    }
    private void paint(long age,boolean tracked){
        boolean still=Feedback.reducedMotion;
        double time=still?0:age*.001;
        double enter=still?1:1-Math.pow(1-Math.min(1,age/280.0),3);
        int white=TacticalUi.mix(tint,0xffffffff,.82f);
        if(!still && age<1250){
            double t=age/1250.0;
            ring(.50+1.28*t,.07*(1-t)+.015,.01,0,TAU,tint,(int)(215*(1-t)));
        }
        ring(.27,.28,0,0,TAU,tint,45);
        ring(.41,.045,.01,0,TAU,white,218);
        for(int i=0;i<4;i++){
            double a=time*.94+i*TAU/4;
            ring(.62,.07,.015,a,1.02,tint,238);
            ring(.73,.13,.018,a+.45,.12,white,237);
        }
        double h=(tracked?2.7:1.95)*enter;
        shaft(.26,.14,0,h,tint,42,0);
        shaft(.13,.08,0,h,tint,81,5);
        shaft(.052,.022,0,h,tint,177,45);
        shaft(.018,.012,0,h,white,218,78);
        double mid=h+.29+.055*Math.sin(3.5*time);
        // Rotate the floating crystal independently from the ground arcs.
        for(int i=0;i<4;i++){
            double a=i*TAU/4+time*1.24,b=a+TAU/4;
            int side=i%2==0?white:tint;
            vertex(0,mid+.275,0,white,245);polar(a,.184,mid,side,213);
            vertex(0,mid-.31,0,tint,248);polar(b,.184,mid,side,213);
        }
        if(!still)for(int i=0;i<6;i++){
            double a=i*2.4+time*.72,t=(time*.6+i*.37)%1,y=h*t;
            int alpha=(int)(193*Math.sin(Math.PI*t));
            polar(a,.14,y,white,alpha);polar(a,.17,y+.034,white,alpha);
            polar(a,.14,y+.129,white,0);polar(a,.11,y+.034,white,alpha);
        }
    }
}
