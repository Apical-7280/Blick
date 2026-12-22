package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.option.Perspective;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** The body scene stays on the GPU. Copying before HUD composition also prevents video feedback. */
final class LocalView {
    private static SimpleFramebuffer local;
    private static Perspective previous;
    private static float progress;
    private static long lastRender,smallSince;
    private static boolean miniature;

    static void perspective(MinecraftClient mc, boolean remote) {
        if (remote) {
            if (previous == null) previous = mc.options.getPerspective();
            if (!mc.options.getPerspective().isFirstPerson()) mc.options.setPerspective(Perspective.FIRST_PERSON);
        } else if (previous!=null) {
            mc.options.setPerspective(previous);
            previous = null;
        }
    }

    static boolean active() { return progress>0 || miniature; }

    static void compose(DrawContext ctx, MinecraftClient mc, boolean remote) {
        long now=Util.getMeasuringTimeMs();
        float dt=lastRender==0 ? .05f : Math.min(.5f,(now-lastRender)/190f);
        lastRender=now;
        if(remote && Lens.swapped){
            if(!miniature)smallSince=now;
            miniature=true;progress=0;
            drawSmallFeed(ctx,mc,now);
            return;
        }
        if(miniature){
            miniature=false;
            if(!remote)LiveView.releaseIfIdle();
        }
        // Keep the body full-size while the first remote frame is in flight.
        if(remote && progress==0 && !LiveView.fresh())return;
        progress=Feedback.reducedMotion?(remote?1:0):MathHelper.clamp(progress+(remote?dt:-dt),0,1);
        if (progress==0) {
            if (local!=null) { local.delete(); local=null; LiveView.releaseIfIdle(); }
            return;
        }
        Framebuffer main=mc.getFramebuffer();
        int width=main.viewportWidth, height=main.viewportHeight;
        int read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        float t=progress*progress*(3-2*progress);
        int w=mc.getWindow().getScaledWidth(), h=mc.getWindow().getScaledHeight();
        var box=InsetEditor.bounds(w,h);
        int pw=Math.round(w+(box.w()-w)*t), ph=Math.round(h+(box.h()-h)*t);
        int x=Math.round(box.x()*t), y=Math.round(box.y()*t);
        try {
            if (local==null || local.viewportWidth!=width || local.viewportHeight!=height) {
                if (local!=null) local.delete();
                local=new SimpleFramebuffer(width,height,false,MinecraftClient.IS_SYSTEM_MAC);
                RenderSystem.viewport(0,0,width,height);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,main.fbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,local.fbo);
            GL30.glBlitFramebuffer(0,0,width,height,0,0,width,height,GL11.GL_COLOR_BUFFER_BIT,GL11.GL_NEAREST);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,main.fbo);
            // The video is the background of the HUD. Leave its depth buffer clear
            // for the hotbar, Xaero terrain and other independently rendered layers.
            boolean writes=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
            ctx.getMatrices().push();
            ctx.getMatrices().translate(0,0,-600);
            RenderSystem.depthMask(false);
            try {
                LiveView.drawFeed(ctx,mc,w,h);
                ctx.draw();
            } finally {
                RenderSystem.depthMask(writes);
                ctx.getMatrices().pop();
            }
            ctx.fill(x-2,y-2,x+pw+2,y+ph+2,TacticalUi.PANEL);
            ctx.fill(x-1,y-1,x+pw+1,y+ph+1,TacticalUi.ACCENT);
            ctx.draw();
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,local.fbo);
            GL30.glBlitFramebuffer(0,0,width,height,x*width/w,(h-y-ph)*height/h,
                    (x+pw)*width/w,(h-y)*height/h,GL11.GL_COLOR_BUFFER_BIT,GL11.GL_LINEAR);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);
        }
        int cx=x+pw/2, cy=y+ph/2;
        ctx.fill(cx-5,cy-1,cx+6,cy+2,0x90000000);
        ctx.fill(cx-1,cy-5,cx+2,cy+6,0x90000000);
        ctx.fill(cx-4,cy,cx+5,cy+1,0xffffffff);
        ctx.fill(cx,cy-4,cx+1,cy+5,0xffffffff);
        if (progress>=.99f) {
            int top=y+ph+1;
            ctx.fill(x-2,top,x+pw+2,top+16,TacticalUi.PANEL);
            TacticalUi.corners(ctx,x-2,y-2,pw+4,ph+4,8,TacticalUi.ACCENT);
            ctx.drawTextWithShadow(mc.textRenderer,"本体",x+4,top+4,TacticalUi.ACCENT);
            String target="未瞄准方块";
            if (mc.crosshairTarget instanceof net.minecraft.util.hit.BlockHitResult hit
                    && hit.getType()==net.minecraft.util.hit.HitResult.Type.BLOCK) {
                target=mc.world.getBlockState(hit.getBlockPos()).getBlock().getName().getString();
                if(mc.interactionManager.isBreakingBlock())target="挖掘 · "+target;
            }
            target=mc.textRenderer.trimToWidth(target,pw-34);
            ctx.drawTextWithShadow(mc.textRenderer,target,x+pw-4-mc.textRenderer.getWidth(target),top+4,TacticalUi.WHITE);
        }
    }

    private static void drawSmallFeed(DrawContext ctx,MinecraftClient mc,long now){
        var box=InsetEditor.bounds(mc.getWindow().getScaledWidth(),mc.getWindow().getScaledHeight());
        float t=Feedback.reducedMotion?1:MathHelper.clamp((now-smallSince)/210f,0,1);
        float size=1-.16f*(1-t)*(1-t);
        int w=Math.round(box.w()*size),h=Math.round(box.h()*size);
        int x=box.x()+(box.w()-w)/2,y=box.y()+(box.h()-h)/2;
        var mat=ctx.getMatrices();
        mat.push();mat.translate(x,y,-600);
        boolean writes=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        RenderSystem.depthMask(false);
        try{
            ctx.fill(-2,-2,w+2,h+16,TacticalUi.PANEL);
            LiveView.drawFeed(ctx,mc,w,h);
            TacticalUi.corners(ctx,-2,-2,w+4,h+4,7,TacticalUi.ACCENT);
            String name=BlickClient.name(mc,LiveView.watching);
            String zoom=Lens.value(true);
            int right=w-4-mc.textRenderer.getWidth(zoom);
            ctx.drawTextWithShadow(mc.textRenderer,mc.textRenderer.trimToWidth(name,right-8),4,h+4,TacticalUi.WHITE);
            ctx.drawTextWithShadow(mc.textRenderer,zoom,right,h+4,TacticalUi.ACCENT);
            ctx.draw();
        }finally{RenderSystem.depthMask(writes);mat.pop();}
    }

    static void reset() {
        perspective(MinecraftClient.getInstance(),false);
        if (local!=null) local.delete();
        local=null; progress=0; miniature=false; lastRender=0;
    }
}
