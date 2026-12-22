package dev.blick;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import static dev.blick.TacticalUi.*;
import static org.lwjgl.glfw.GLFW.*;
import dev.blick.BlickClient.HudBox;

final class HudLayout extends Screen {
    enum Part {
        WATCH("观察对象",0), HURT("遇险提醒",Atlas.CORAL), ROSTER("队友状态",Atlas.CYAN), CAST("正在分享游戏视角",0);
        final String title;
        final int ink;
        Part(String title,int ink){this.title=title;this.ink=ink;}
    }
    private record Anchor(double x,double y){}
    private static final Path FILE=FabricLoader.getInstance().getConfigDir().resolve("blick/hud.properties");
    private static final EnumMap<Part,Anchor> saved=new EnumMap<>(Part.class);
    static {
        if(Files.isRegularFile(FILE)){
            var p=new Properties();
            try(var in=Files.newInputStream(FILE)){
                p.load(in);
                for(var part:Part.values()){
                    String value=p.getProperty(part.name());
                    if(value==null)continue;
                    String[] pair=value.split(",");
                    if(pair.length!=2)continue;
                    double x=Double.parseDouble(pair[0]),y=Double.parseDouble(pair[1]);
                    if(x>=0 && x<=1 && y>=0 && y<=1)saved.put(part,new Anchor(x,y));
                }
            }catch(IOException | IllegalArgumentException ignored){}
        }
    }
    static HudBox locate(Part part,int w,int h,int bw,int bh,List<HudBox> occupied){
        return locate(saved.get(part),part,w,h,bw,bh,occupied);
    }
    // Test the nearest free slot against the edges of other cards, including Xaero and the inset.
    private static HudBox locate(Anchor anchor,Part part,int w,int h,int bw,int bh,List<HudBox> occupied){
        int xmax=w-bw-7,ymax=h-bh-7;
        int tx=part==Part.HURT?(w-bw)/2:7,ty=part==Part.CAST?ymax:7;
        if(anchor!=null){tx=7+(int)Math.round(anchor.x*(xmax-7));ty=7+(int)Math.round(anchor.y*(ymax-7));}
        var xs=new ArrayList<Integer>(List.of(tx,7,xmax));
        var ys=new ArrayList<Integer>(List.of(ty,7,ymax));
        for(var b:occupied){
            xs.add(b.left()-bw-5);xs.add(b.right()+5);
            ys.add(b.top()-bh-5);ys.add(b.bottom()+5);
        }
        int best=Integer.MAX_VALUE;
        HudBox choice=null;
        for(int x:xs)for(int y:ys){
            if(x<7 || x>xmax || y<7 || y>ymax)continue;
            int d=(x-tx)*(x-tx)+(y-ty)*(y-ty);
            if(part==Part.ROSTER && anchor==null){
                if(x!=7 && x!=xmax)d+=w*w;
                if(x<w/2 && y+bh>h-76)d+=w*w;
            }
            if(d>=best)continue;
            boolean free=true;
            for(var b:occupied)if(b.overlaps(x-2,y-2,x+bw+2,y+bh+2)){free=false;break;}
            if(!free)continue;
            choice=new HudBox(x,y,x+bw,y+bh);best=d;
            if(d==0)return choice;
        }
        return choice;
    }
    private final BlickSettings parent;
    private final EnumMap<Part,Anchor> staged=new EnumMap<>(saved);
    private final EnumMap<Part,HudBox> boxes=new EnumMap<>(Part.class);
    private Part moving;
    private double dx,dy;
    private int gx=-1,gy=-1;
    HudLayout(BlickSettings parent){super(Text.literal("调整布局"));this.parent=parent;}
    @Override public boolean shouldPause(){return false;}
    @Override public void close(){client.setScreen(parent);}
    private void apply(){
        Properties p=new Properties();
        staged.forEach((k,v)->p.setProperty(k.name(),v.x+","+v.y));
        try{
            Files.createDirectories(FILE.getParent());
            try(var out=Files.newOutputStream(FILE)){p.store(out,"Blick HUD");}
        }catch(IOException e){BlickClient.hint(client,"布局仅在本次游戏中生效");}
        saved.clear();saved.putAll(staged);close();
    }
    private void reset(){moving=null;staged.clear();}
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(key==GLFW_KEY_ENTER || key==GLFW_KEY_KP_ENTER){apply();return true;}
        if(key==GLFW_KEY_R){reset();return true;}
        return super.keyPressed(key,scan,mods);
    }
    private Part hit(double x,double y){
        for(var e:boxes.entrySet()){
            var b=e.getValue();
            if(x>=b.left() && y>=b.top() && x<b.right() && y<b.bottom())return e.getKey();
        }
        return null;
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        Part p=hit(x,y);
        if(button==1 && p!=null){staged.remove(p);return true;}
        if(button!=0)return false;
        if(y>=height-27 && y<height-5 && Math.abs(x-width/2)<=95){
            if(x<width/2-32)reset();
            else if(x<width/2+32)close();
            else apply();
            return true;
        }
        if(p==null)return false;
        moving=p;dx=x-boxes.get(p).left();dy=y-boxes.get(p).top();return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double deltaX,double deltaY){
        if(button!=0 || moving==null || !boxes.containsKey(moving))return false;
        var b=boxes.get(moving);
        int bw=b.right()-b.left(),bh=b.bottom()-b.top();
        double u=x-dx,v=y-dy;
        gx=gy=-1;
        if(!hasShiftDown()){
            for(int edge:new int[]{7,(width-bw)/2,width-bw-7})if(Math.abs(u-edge)<6){gx=edge;u=edge;}
            for(int edge:new int[]{7,(height-bh)/2,height-bh-7})if(Math.abs(v-edge)<6){gy=edge;v=edge;}
        }
        staged.put(moving,new Anchor(MathHelper.clamp((u-7)/(width-bw-14),0,1),MathHelper.clamp((v-7)/(height-bh-14),0,1)));
        return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button){moving=null;gx=gy=-1;return true;}
    @Override public void render(DrawContext c,int mx,int my,float delta){
        c.fillGradient(0,0,width,height,alpha(SURFACE,180),alpha(PANEL,220));
        for(int i=width/2%16;i<width;i+=16)c.fill(i,0,i+1,height,alpha(ACCENT,22));
        for(int i=height/2%16;i<height;i+=16)c.fill(0,i,width,i+1,alpha(ACCENT,22));
        if(moving!=null && gx>=0)c.fill(gx,0,gx+1,height,0x99ffd478);
        if(moving!=null && gy>=0)c.fill(0,gy,width,gy+1,0x99ffd478);
        int mid=width/2,cy=height/2;
        var occupied=new ArrayList<HudBox>();
        occupied.add(new HudBox(mid-12,cy-12,mid+12,cy+12));
        occupied.add(new HudBox(mid-96,height-50,mid+96,height));
        var mini=MiniProjection.current();
        if(mini!=null){
            int r=mini.radius()+6;
            occupied.add(new HudBox(mini.x()-r,mini.y()-r,mini.x()+r,mini.y()+r+14));
        }
        boxes.clear();
        for(var part:Part.values()){
            int w=switch(part){case ROSTER -> Math.min(115,width/3);case HURT -> Math.min(184,width/2-4);default -> 100;};
            int h=switch(part){case ROSTER -> 65;case HURT -> 30;default -> 20;};
            var b=locate(staged.get(part),part,width,height,w,h,occupied);
            if(b==null)b=locate(staged.get(part),part,width,height,w,h,List.of());
            boxes.put(part,b);occupied.add(b);
            int x=b.left(),y=b.top(),ink=part.ink==0?ACCENT:part.ink;
            boolean active=moving==part || moving==null && hit(mx,my)==part;
            c.fill(x+2,y+3,x+w+2,y+h+3,0x70070e14);
            c.fill(x,y,x+w,y+h,active?SELECTED:PANEL);
            c.fill(x,y,x+2,y+h,ink);
            if(active)corners(c,x-2,y-2,w+4,h+4,6,GOLD);
            c.drawTextWithShadow(textRenderer,part.title,x+8,y+6,ink);
            for(int i=0;i<3;i++)c.fill(x+w-10,y+6+i*3,x+w-5,y+7+i*3,MUTED);
            if(part==Part.HURT){
                c.fill(x+8,y+20,x+w-8,y+24,LINE);
                c.fill(x+8,y+20,x+w/4,y+24,ink);
            }
            if(part==Part.ROSTER)for(int i=0;i<2;i++){
                int top=y+22+i*22;
                face(c,client.player.getUuid(),x+8,top,14);
                c.fill(x+28,top+1,x+65,top+4,MUTED);
                c.fill(x+28,top+9,x+w-8,top+12,LINE);
                c.fill(x+28,top+9,x+w-14-i*28,top+12,ACCENT);
            }
        }
        corners(c,mid-8,cy-8,17,17,4,ACCENT);
        String tip="拖动面板   右键复位   Shift 关闭吸附";
        int half=textRenderer.getWidth(tip)/2+8;
        int ty=height-49;
        c.fill(mid-half,ty,mid+half,ty+17,0xde0c1b24);
        c.drawCenteredTextWithShadow(textRenderer,tip,mid,ty+4,WHITE);
        String[] labels={"重置 R","取消 Esc","保存 Enter"};
        for(int i=0;i<3;i++){
            int cx=mid+(i-1)*64;
            boolean hover=Math.abs(mx-cx)<31 && my>=height-27 && my<height-5;
            c.fill(cx-30,height-27,cx+30,height-5,hover?LINE:SURFACE);
            c.drawCenteredTextWithShadow(textRenderer,labels[i],cx,height-20,i==2?ACCENT:WHITE);
        }
    }
}
