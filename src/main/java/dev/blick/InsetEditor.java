package dev.blick;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;
import static dev.blick.TacticalUi.*;

final class InsetEditor extends Screen {
    private static final Path FILE=FabricLoader.getInstance().getConfigDir().resolve("blick/inset.txt");
    record Box(int x,int y,int w,int h) {
        boolean contains(double mx,double my) {return mx>=x-3 && my>=y-3 && mx<x+w+3 && my<y+h+18;}
    }
    private record Layout(double x,double y,int size) {
        Box box(int width,int height) {
            int w=Math.max(82,width*size/100),h=w*height/width;
            return new Box(8+(int)Math.round(x*(width-w-16)),8+(int)Math.round(y*(height-h-50)),w,h);
        }
    }
    private static final Layout DEFAULT=new Layout(1,0,34);
    private static Layout layout=load();
    private static Layout load() {
        try {
            String[] s=Files.readString(FILE).trim().split(" ");
            double x=Double.parseDouble(s[0]),y=Double.parseDouble(s[1]);
            int size=Integer.parseInt(s[2]);
            if(x>=0 && x<=1 && y>=0 && y<=1 && size>=22 && size<=48)return new Layout(x,y,size);
        } catch(IOException | RuntimeException ignored) {}
        return DEFAULT;
    }
    static Box bounds(int w,int h){
        Box r=layout.box(w,h);
        var mini=MiniProjection.current();
        if(mini==null || (net.minecraft.client.MinecraftClient.getInstance().currentScreen instanceof InsetEditor editor && editor.moving))return r;
        int pad=mini.radius()+9;
        int left=mini.x()-pad,top=mini.y()-pad,right=mini.x()+pad,bottom=mini.y()+pad+14;
        if(r.x>=right || r.x+r.w<=left || r.y>=bottom || r.y+r.h+18<=top)return r;
        Box best=r;
        int distance=Integer.MAX_VALUE;
        for(Box choice:new Box[]{new Box(r.x,bottom,r.w,r.h),new Box(r.x,top-18-r.h,r.w,r.h),
                new Box(right,r.y,r.w,r.h),new Box(left-r.w,r.y,r.w,r.h)}){
            if(choice.x<8 || choice.y<8 || choice.x+choice.w>w-8 || choice.y+choice.h>h-42)continue;
            int delta=Math.abs(choice.x-r.x)+Math.abs(choice.y-r.y);
            if(delta<distance){distance=delta;best=choice;}
        }
        return best;
    }
    private final Layout before=layout;
    private boolean moving,commit;
    private double offX,offY;
    InsetEditor(){super(Text.literal("调整小窗"));}
    private record Toolbar(int x,int y,int width,String tip){
        boolean onButton(double mx,double my){return mx>=x && mx<x+86 && my>=y && my<y+20;}
    }
    private Toolbar toolbar(Box box){
        int top=height-46,left=5,right=width-5;
        if(box.y+box.h+20>top){
            if(box.x+box.w/2<width/2)left=box.x+box.w+6;
            else right=box.x-6;
        }
        String tip="拖动定位   窗内滚轮缩放   窗外滚轮推拉   松键保存";
        if(textRenderer.getWidth(tip)+102>right-left)tip="窗内缩放   窗外推拉";
        if(textRenderer.getWidth(tip)+102>right-left)tip="";
        int size=tip.isEmpty()?86:102+textRenderer.getWidth(tip);
        return new Toolbar(MathHelper.clamp((width-size)/2,left,Math.max(left,right-size)),top,size,tip);
    }
    @Override public boolean shouldPause(){return false;}
    private void move(double x,double y,int size) {
        var next=new Layout(0,0,size).box(width,height);
        layout=new Layout(MathHelper.clamp((x-8)/(width-next.w-16),0,1),
                MathHelper.clamp((y-8)/(height-next.h-50),0,1),size);
    }
    @Override public void render(DrawContext c,int mx,int my,float delta){
        var r=bounds(width,height);
        corners(c,r.x-3,r.y-3,r.w+6,r.h+22,10,moving?GOLD:ACCENT);
        String pct=layout.size+"%";
        c.fill(r.x+3,r.y+3,r.x+34,r.y+18,0xea101c26);
        c.drawTextWithShadow(textRenderer,pct,r.x+7,r.y+6,ACCENT);
        var bar=toolbar(r);
        c.fill(bar.x,bar.y,bar.x+bar.width,bar.y+20,PANEL);
        c.fill(bar.x,bar.y,bar.x+86,bar.y+20,bar.onButton(mx,my)?ACCENT:SELECTED);
        corners(c,bar.x,bar.y,86,20,4,ACCENT);
        c.drawText(textRenderer,Lens.swapped?"队友切到主画面":"本体切到主画面",bar.x+8,bar.y+6,bar.onButton(mx,my)?PANEL:ACCENT,false);
        c.drawTextWithShadow(textRenderer,bar.tip,bar.x+94,bar.y+6,WHITE);
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        var r=bounds(width,height);
        if(button==0 && toolbar(r).onButton(x,y)){
            Lens.swap(client);if(!LiveView.remote(client))close();return true;
        }
        if(button==1){layout=DEFAULT;moving=false;return true;}
        if(button!=0 || !r.contains(x,y))return false;
        moving=true; offX=x-r.x;offY=y-r.y;return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if(!moving || button!=0)return false;
        move(x-offX,y-offY,layout.size);return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button) {
        if(BlickClient.endObservation(client,-1,0,button)){close();return true;}
        if(BlickClient.interact.matchesMouse(button)){save();return true;}
        moving=false;return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double amount){
        var old=bounds(width,height);
        if(!old.contains(x,y) && !moving){Lens.adjust(true,amount);return true;}
        int size=MathHelper.clamp(layout.size+(amount>0?2:-2),22,48);
        var next=new Layout(0,0,size).box(width,height);
        double fx=old.contains(x,y)?(x-old.x)/old.w:.5,fy=old.contains(x,y)?(y-old.y)/old.h:.5;
        move(old.x+fx*(old.w-next.w),old.y+fy*(old.h-next.h),size);
        if(moving){var r=bounds(width,height);offX=x-r.x;offY=y-r.y;}
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(BlickClient.swap.matchesKey(key,scan)){
            Lens.swap(client);if(!LiveView.remote(client))close();return true;
        }
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(BlickClient.endObservation(client,key,scan,-1)){close();return true;}
        if(BlickClient.interact.matchesKey(key,scan)){save();return true;}
        return super.keyReleased(key,scan,mods);
    }
    private void save() {
        commit=true;
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE,layout.x+" "+layout.y+" "+layout.size);
        } catch(IOException e){ BlickClient.hint(client,"小窗布局仅在本次游戏中生效"); }
        close();
    }
    @Override public void removed(){
        if(!commit)layout=before;
        BlickClient.resumeObservation(client);
    }
}
