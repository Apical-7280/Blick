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
        if(net.minecraft.client.MinecraftClient.getInstance().currentScreen instanceof InsetEditor editor && editor.moving)return r;
        var mini=MiniProjection.current();
        int pad=mini==null?0:mini.radius()+9;
        int left=mini==null?0:mini.x()-pad,top=mini==null?0:mini.y()-pad;
        int right=mini==null?0:mini.x()+pad,bottom=mini==null?0:mini.y()+pad+14;
        boolean clearMini=mini==null || r.x>=right || r.x+r.w<=left || r.y>=bottom || r.y+r.h+18<=top;
        boolean clearAim=r.x>=w/2+10 || r.x+r.w<=w/2-10 || r.y>=h/2+10 || r.y+r.h+18<=h/2-10;
        if(clearMini && clearAim)return r;
        // Keep the stored anchor intact when the minimap moves or the GUI scale changes.
        // Prefer a clear center even when there isn't room to avoid both obstacles.
        Box best=r;
        long cost=Long.MAX_VALUE;
        int[] xs={r.x,8,w-r.w-8,right,left-r.w,w/2+10,w/2-r.w-10};
        int[] ys={r.y,8,h-r.h-42,bottom,top-18-r.h,h/2+10,h/2-r.h-28};
        for(int x:xs)for(int y:ys){
            if(x<8 || x+r.w>w-8 || y<8 || y+r.h>h-42)continue;
            long score=(long)(x-r.x)*(x-r.x)+(long)(y-r.y)*(y-r.y);
            if(mini!=null && x<right && x+r.w>left && y<bottom && y+r.h+18>top)score+=1L<<40;
            int gap=Math.max(Math.max(x-w/2,w/2-x-r.w),Math.max(y-h/2,h/2-y-r.h-18));
            if(gap<10)score+=(long)(10-gap)<<41;
            if(score<cost){cost=score;best=new Box(x,y,r.w,r.h);}
        }
        return best;
    }
    private final Layout before=layout;
    private boolean moving,turning,commit,orbitKeyHeld;
    private final OrbitPose priorOrbit=RemoteOrbit.goal();
    private final MapGesture gesture=new MapGesture();
    private boolean pointing(double x,double y){
        if(LocalView.picture==null || !LocalView.picture.inside(x,y) || toolbar().action(x,y)>=0
                || Party.at(client,x,y)!=null || moving || turning)return false;
        if(!Lens.swapped && bounds(width,height).contains(x,y))return false;
        var mini=MiniProjection.current();
        return mini==null || !mini.inside(x,y);
    }
    private void mark(double x,double y){
        if(gesture.active())return;
        if(!pointing(x,y) || !LocalView.picture.begin(client,gesture,x,y))
            BlickClient.hint(client,"请将鼠标移到队友的实况画面上");
    }
    private double offX,offY;
    InsetEditor(){super(Text.literal("调整小窗"));}
    record Toolbar(int x,int y,int width,String tip){
        int action(double mx,double my){
            if(my<y || my>=y+20 || mx<x || mx>=x+width)return -1;
            return mx<x+60?0:mx<x+122?1:mx<x+184?2:3;
        }
    }
    Toolbar toolbar(){
        var box=bounds(width,height);
        int top=height-46,left=5,right=width-5;
        if(box.y+box.h+20>top){
            if(box.x+box.w/2<width/2)left=box.x+box.w+6;
            else right=box.x-6;
            if(right-left<184){left=5;right=width-5;top=7;}
        }
        String mark=BlickClient.signal.getBoundKeyLocalizedText().getString()+" 标记";
        String tip=mark+(RemoteOrbit.active()?"   拖动环绕   右键回实况":"   窗外拖动环绕")+"   E 地图";
        if(textRenderer.getWidth(tip)+200>right-left)tip=mark+"   E 地图";
        if(textRenderer.getWidth(tip)+200>right-left)tip=mark;
        if(textRenderer.getWidth(tip)+200>right-left)tip="";
        int size=tip.isEmpty()?184:200+textRenderer.getWidth(tip);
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
        var bar=toolbar();
        c.fill(bar.x,bar.y,bar.x+bar.width,bar.y+20,PANEL);
        for(int i=0;i<3;i++){
            int x=bar.x+62*i;
            boolean hot=bar.action(mx,my)==i;
            boolean pinned=BlickClient.pinned(LiveView.watching);
            int color=i==1 && RemoteOrbit.active() || i==2 && pinned?GOLD:ACCENT;
            String label=i==0?"交换画面":i==1?(RemoteOrbit.active()?"返回实况":"开启环绕"):(pinned?"取消固定":"固定小窗");
            c.fill(x,bar.y,x+60,bar.y+20,hot?color:SELECTED);
            if(!hot)corners(c,x,bar.y,60,20,4,color);
            c.drawText(textRenderer,label,x+30-textRenderer.getWidth(label)/2,bar.y+6,hot?PANEL:color,false);
        }
        c.drawTextWithShadow(textRenderer,bar.tip,bar.x+192,bar.y+6,WHITE);
        String note=RemoteOrbit.notice();
        if(!note.isEmpty()){
            int half=textRenderer.getWidth(note)/2+7,cy=height/2+32;
            c.fill(width/2-half,cy-4,width/2+half,cy+13,PANEL);
            c.drawCenteredTextWithShadow(textRenderer,note,width/2,cy,GOLD);
        }
        if(!gesture.active() && pointing(mx,my))LocalView.picture.render(c,mx,my);
        gesture.render(c,width,height,mx,my);
    }
    private void toggleOrbit(){
        if(RemoteOrbit.active())RemoteOrbit.set(client,null);
        else RemoteOrbit.begin(client);
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(BlickClient.signal.matchesMouse(button)){mark(x,y);return true;}
        if(gesture.active())return true;
        var r=bounds(width,height);
        int action=toolbar().action(x,y);
        if(button==0 && action>=0){
            if(action==0){Lens.swap(client);if(!LiveView.remote(client))close();}
            if(action==1)toggleOrbit();
            if(action==2)BlickClient.portrait(client,LiveView.watching,true);
            return true;
        }
        if(Party.click(client,x,y,button))return true;
        if(button==1){
            if(!r.contains(x,y) && RemoteOrbit.active())RemoteOrbit.set(client,null);
            else layout=DEFAULT;
            moving=turning=false;return true;
        }
        if(button!=0)return false;
        if(!r.contains(x,y)){turning=true;return true;}
        moving=true; offX=x-r.x;offY=y-r.y;return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if(gesture.active())return true;
        if(button!=0)return false;
        if(turning){
            if(RemoteOrbit.begin(client))RemoteOrbit.turn(dx,dy);
            return true;
        }
        if(!moving)return false;
        move(x-offX,y-offY,layout.size);return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button) {
        if(BlickClient.signal.matchesMouse(button)){gesture.release(client);return true;}
        if(BlickClient.endObservation(client,-1,0,button)){close();return true;}
        if(BlickClient.interact.matchesMouse(button)){save();return true;}
        moving=turning=false;return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double amount){
        if(gesture.active()){gesture.page();return true;}
        if(Party.scroll(client,x,y,amount))return true;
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
        if(BlickClient.signal.matchesKey(key,scan)){
            var window=client.getWindow();
            mark(client.mouse.getX()*width/window.getWidth(),client.mouse.getY()*height/window.getHeight());
            return true;
        }
        if(gesture.active()){
            if(key==GLFW.GLFW_KEY_ESCAPE)gesture.cancel();
            return true;
        }
        if(key==GLFW.GLFW_KEY_ESCAPE){
            RemoteOrbit.set(client,priorOrbit);
            close();return true;
        }
        if(key==GLFW.GLFW_KEY_C){
            if(!orbitKeyHeld)toggleOrbit();
            orbitKeyHeld=true;return true;
        }
        if(key==GLFW.GLFW_KEY_E){
            save();LiveView.watch(client,null);client.setScreen(new CornerMap());return true;
        }
        if(BlickClient.swap.matchesKey(key,scan)){
            Lens.swap(client);if(!LiveView.remote(client))close();return true;
        }
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(key==GLFW.GLFW_KEY_C)orbitKeyHeld=false;
        if(BlickClient.signal.matchesKey(key,scan)){gesture.release(client);return true;}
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
        gesture.cancel();
        if(!commit)layout=before;
        BlickClient.resumeObservation(client);
    }
}
