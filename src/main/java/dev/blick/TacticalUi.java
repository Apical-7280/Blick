package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.UUID;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.render.*;

final class TacticalUi {
    enum Theme {
        TIDE("潮汐",0xff0d1c27,0xff192f3c,0xff345160,0xff78efce,0xffacc7d5),
        NEBULA("星云",0xff171629,0xff2b2644,0xff50466b,0xffcfafff,0xffc7bedf),
        AMBER("余晖",0xff21191e,0xff382931,0xff634753,0xffffb686,0xffdbc4bc);
        final String name;
        final int panel,surface,line,accent,muted;
        Theme(String name,int panel,int surface,int line,int accent,int muted){
            this.name=name;this.panel=panel;this.surface=surface;this.line=line;this.accent=accent;this.muted=muted;
        }
    }
    static int PANEL,SURFACE,LINE,ACCENT,MUTED,SELECTED;
    static final int GOLD=0xffffcf72,WHITE=0xfff3faff;
    static {use(Theme.TIDE);}
    static void use(Theme theme){
        PANEL=theme.panel;SURFACE=theme.surface;LINE=theme.line;ACCENT=theme.accent;MUTED=theme.muted;
        SELECTED=mix(SURFACE,ACCENT,.18f);
    }
    static int terrain(int rgb) {
        // Reserve vivid cyan and gold for pings. A gentler blue keeps routes legible over water.
        if(rgb==net.minecraft.block.MapColor.WATER_BLUE.color)return mix(0xff2f7393,SURFACE,.15f);
        return mix(0xff000000|rgb,SURFACE,.08f);
    }
    static int alpha(int color,int a){return (a<<24)|(color&0xffffff);}
    static int mix(int a,int b,float t){
        int r=0xff000000;
        for(int i=0;i<=16;i+=8){
            int av=(a>>i)&255,bv=(b>>i)&255;
            r|=Math.round(av+(bv-av)*t)<<i;
        }
        return r;
    }
    private TacticalUi() {}

    static void face(DrawContext ctx, UUID id, int x, int y, int size) {
        var handler = MinecraftClient.getInstance().getNetworkHandler();
        if (handler == null) return;
        var entry = handler.getPlayerListEntry(id);
        if(entry==null)return;
        boolean critical=Party.critical(id);
        boolean focus=id.equals(LiveView.watching);
        if(critical || focus){
            long now=net.minecraft.util.Util.getMeasuringTimeMs();
            float t=Feedback.reducedMotion?1f:(float)(.5+.5*Math.cos(now*(critical?.0065:.0035)));
            int ink=critical?Atlas.CORAL:ACCENT;
            ctx.fill(x-2,y-2,x+size+2,y+size+2,alpha(ink,35+(int)(68*t)));
            corners(ctx,x-1,y-1,size+2,size+2,3+(int)(t*2),mix(ink,WHITE,t*.4f));
        }
        PlayerSkinDrawer.draw(ctx,entry.getSkinTexture(),x,y,size);
        if(!Feedback.reducedMotion && focus && size>=12){
            int sweep=(int)(net.minecraft.util.Util.getMeasuringTimeMs()%2200)*size/720;
            if(sweep<size)ctx.fill(x,y+sweep,x+size,y+sweep+1,0x66ffffff);
        }
    }

    static void corners(DrawContext ctx,int x,int y,int w,int h,int length,int color) {
        for (int side : new int[]{0,1}) {
            int atX = x + side*(w-1);
            int fromX = x + side*(w-length);
            ctx.fill(atX,y,atX+1,y+length,color);
            ctx.fill(atX,y+h-length,atX+1,y+h,color);
            ctx.fill(fromX,y,fromX+length,y+1,color);
            ctx.fill(fromX,y+h-1,fromX+length,y+h,color);
        }
    }

    static int key(DrawContext ctx, String key, int x, int y) {
        var font = MinecraftClient.getInstance().textRenderer;
        int width = Math.max(13,font.getWidth(key)+8);
        ctx.fill(x,y,x+width,y+13,LINE);
        ctx.fill(x,y+12,x+width,y+13,mix(LINE,MUTED,.35f));
        ctx.drawCenteredTextWithShadow(font,key,x+width/2,y+2,WHITE);
        return x+width+4;
    }

    static void arc(DrawContext ctx,int x,int y,double inner,double outer,double start,double end,int color) {
        var mat = ctx.getMatrices().peek().getPositionMatrix();
        int steps = Math.max(3,(int)Math.ceil((end-start)*outer/3));
        var buffer = Tessellator.getInstance().getBuffer();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        buffer.begin(VertexFormat.DrawMode.TRIANGLE_STRIP,VertexFormats.POSITION_COLOR);
        for (int i=0;i<=steps;i++) {
            double angle = start+(end-start)*i/steps;
            double dx = Math.cos(angle), dy = Math.sin(angle);
            buffer.vertex(mat,(float)(x+outer*dx),(float)(y+outer*dy),0).color(color).next();
            buffer.vertex(mat,(float)(x+inner*dx),(float)(y+inner*dy),0).color(color).next();
        }
        BufferRenderer.drawWithGlobalProgram(buffer.end());
        RenderSystem.disableBlend();
    }

    static void pulse(DrawContext ctx,BlickClient.Ping ping,int x,int y,int max) {
        if(Feedback.reducedMotion)return;
        long elapsed=ping.lifetime()-(ping.expires()-net.minecraft.util.Util.getMeasuringTimeMs());
        if(elapsed<0 || elapsed>=1400)return;
        ctx.draw();
        for(int i=0;i<2;i++){
            double t=(elapsed-i*320)/1080.0;
            if(t<0 || t>=1)continue;
            double radius=5+(max-5)*(1-(1-t)*(1-t));
            int color=((int)(212*(1-t))<<24)|Wire.COLORS[ping.type()];
            arc(ctx,x,y,radius-(2-t),radius,0,2*Math.PI,color);
        }
    }

    // Original 9-pixel glyphs shared by the wheel, map markers and HUD.
    private static final int[][] GLYPHS = {
        {0x010,0x038,0x07c,0x0ee,0x1c7,0x038,0x07c,0x0ee,0x1c7},
        {0x010,0x018,0x01c,0x1fe,0x1ff,0x1fe,0x01c,0x018,0x010},
        {0x001,0x007,0x01f,0x07e,0x1fe,0x03c,0x03c,0x018,0x010},
        {0x101,0x183,0x0c6,0x06c,0x038,0x06c,0x1c7,0x082,0x101},
        {0x038,0x038,0x038,0x1ff,0x1ff,0x1ff,0x038,0x038,0x038},
        {0x010,0x092,0x044,0x038,0x155,0x038,0x044,0x092,0x010},
        {0x07c,0x0fe,0x0c6,0x00e,0x01c,0x038,0x000,0x030,0x030},
        {0,0x038,0x0c6,0x092,0x139,0x092,0x0c6,0x038,0},
        {0x038,0x07c,0x0c6,0x0c6,0x0ee,0x07c,0x038,0x010,0x010},
        {0x010,0x038,0x06c,0x06c,0x0d6,0x0d6,0x183,0x111,0x1ff},
        {0,0x0c6,0x0c6,0x0c6,0x0c6,0x0c6,0x0c6,0x0c6,0},
        {0x018,0x024,0x018,0x010,0x010,0x110,0x090,0x090,0x060},
        {0,0x001,0x003,0x006,0x10c,0x198,0x0f0,0x060,0}
    };

    static void star(DrawContext c,int x,int y,int color){
        c.fill(x-4,y-4,x+5,y+5,alpha(PANEL,203));
        c.fill(x-3,y-1,x+4,y,color);
        c.fill(x,y-3,x+1,y+2,color);
        c.fill(x-1,y-2,x+2,y+3,color);
        c.fill(x-2,y,x+3,y+2,color);
        c.fill(x-2,y+2,x-1,y+4,color);
        c.fill(x+2,y+2,x+3,y+4,color);
    }
    static void glyph(DrawContext ctx,int id,int cx,int cy,int size,int color) {
        int[] pixels = GLYPHS[id];
        int left = cx - 9*size/2;
        for (int row=0;row<pixels.length;row++) {
            int y = cy - 9*size/2 + row*size;
            int start = -1;
            for (int col=0;col<=9;col++) {
                boolean filled = col<9 && (pixels[row] & (256>>col))!=0;
                if (filled && start<0) start=col;
                if (!filled && start>=0) {
                    ctx.fill(left+start*size,y,left+col*size,y+size,color);
                    start=-1;
                }
            }
        }
    }
}
