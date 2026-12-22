package dev.blick;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import static dev.blick.TacticalUi.*;

final class EmotePicker extends Screen {
    private final Map<Integer,Identifier> previews=new HashMap<>();
    private final Map<Integer,String> errors=new HashMap<>();
    private final Map<Integer,Integer> counts=new HashMap<>();
    private int index=-1;
    private final List<String> favorites=new java.util.ArrayList<>();
    private boolean toggling;
    private final java.util.Deque<Path> queue=new java.util.ArrayDeque<>();
    private boolean converting;
    private int succeeded,failed;
    private String lastProblem="";
    boolean importing(){return converting;}
    private String message="";

    EmotePicker() { super(Text.literal("头顶表情")); }
    @Override public boolean shouldPause() { return false; }
    @Override protected void init() {
        if(index<0) {
            Emotes.reload();
            favorites.addAll(Emotes.favorites());
            index=Emotes.selected();
        }
        loadStrip();
    }
    private int slots(){return Math.min(5,Emotes.count());}
    private int first(){return Math.max(0,Math.min(index-2,Emotes.count()-slots()));}
    private int left(){return width/2-slots()*18;}
    private void loadStrip() {
        for(int i=first();i<first()+slots();i++) {
            if(previews.containsKey(i) || errors.containsKey(i))continue;
            Identifier id=new Identifier("blick","bubble_preview/"+i);
            try {
                counts.put(i,Emotes.upload(id,Emotes.pixels(i)));
                previews.put(i,id);
            } catch(IOException e) { errors.put(i,"图片无法读取，请检查 PNG"); }
        }
    }
    private void change(int step) {
        index=Math.floorMod(index+step,Emotes.count());
        message="";
        loadStrip();
    }
    private void apply() {
        if(converting || !previews.containsKey(index))return;
        try { Emotes.select(index,favorites);close(); }
        catch(IOException e) { message="无法保存，请检查配置目录"; }
    }
    private void favorite(int i){
        if(!previews.containsKey(i))return;
        String name=Emotes.name(i);
        if(!favorites.remove(name)){
            if(favorites.size()>=8){message="收藏已满，先移除一个表情";return;}
            favorites.add(name);
        }
        message="收藏优先放在轮盘首页   ·   Enter 保存";
    }
    @Override public void filesDragged(List<Path> paths) {
        if(paths.isEmpty())return;
        if(!converting){succeeded=failed=0;message=lastProblem="";}
        for(Path file:paths){
            if(queue.size()>=64){failed++;lastProblem="单批最多 64 个文件";continue;}
            queue.addLast(file);
        }
        if(!converting)nextFile();
    }
    private void store(Path file,GifEmote gif){
        try{
            index=Emotes.importImage(file,gif);
            succeeded++;
        }catch(IOException | RuntimeException e){
            failed++;lastProblem=e instanceof IOException?e.getMessage():"无法读取图片";
        }
    }
    private void nextFile(){
        releaseTextures();
        while(!queue.isEmpty()){
            Path path=queue.removeFirst();
            if(path.getFileName()!=null && path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".gif")){
                converting=true;message="正在转换 GIF…   Esc 取消";
                loadStrip();
                var mc=client;
                java.util.concurrent.CompletableFuture.supplyAsync(()->{
                    try{return GifEmote.convert(path);}
                    catch(IOException ex){throw new java.util.concurrent.CompletionException(ex);}
                }).whenComplete((gif,error)->mc.execute(()->{
                    if(mc.currentScreen!=this)return;
                    converting=false;
                    if(error==null)store(path,gif);
                    else{
                        failed++;
                        lastProblem=error.getCause() instanceof IOException e?e.getMessage():"无法读取 GIF";
                    }
                    nextFile();
                }));
                return;
            }
            store(path,null);
        }
        message=failed==0?"已导入 "+succeeded+" 个   ·   按 Enter 选用":
                "成功 "+succeeded+"   失败 "+failed+"   ·   "+lastProblem;
        loadStrip();
    }
    private void thumbnail(DrawContext c,int i,int x,int y,int size) {
        Identifier texture=previews.get(i);
        if(texture==null)c.drawCenteredTextWithShadow(textRenderer,"?",x,y-4,GOLD);
        else {
            com.mojang.blaze3d.systems.RenderSystem.enableBlend();
            int n=counts.get(i);
            c.drawTexture(texture,x-size/2,y-size/2,size,size,0,Emotes.frame(net.minecraft.util.Util.getMeasuringTimeMs(),n)*32,32,32,32,32*n);
            com.mojang.blaze3d.systems.RenderSystem.disableBlend();
        }
    }
    private int hit(double mx,double my) {
        int x=width/2,y=height/2;
        if(mx>=x-109 && mx<x-36 && my>=y-62 && my<y-42)return -6;
        if(my>=y+6 && my<y+40) {
            if(mx>=left() && mx<left()+36*slots())return first()+(int)(mx-left())/36;
            if(mx>=x-116 && mx<x-92)return -2;
            if(mx>=x+92 && mx<x+116)return -3;
        }
        if(my>=y+66 && my<y+89) {
            if(mx>=x-108 && mx<x-10)return -4;
            if(mx>=x && mx<x+108)return -5;
        }
        return -1;
    }
    @Override public void render(DrawContext c,int mx,int my,float delta) {
        renderBackground(c);
        int x=width/2,y=height/2,over=hit(mx,my);
        c.fill(x-120,y-100,x+120,y+100,PANEL);
        c.fill(x-120,y-100,x+120,y-75,SURFACE);
        c.fill(x-120,y-100,x-118,y-75,ACCENT);
        c.drawTextWithShadow(textRenderer,title,x-108,y-91,WHITE);
        String count=(index+1)+" / "+Emotes.count();
        c.drawTextWithShadow(textRenderer,count,x+108-textRenderer.getWidth(count),y-91,ACCENT);
        thumbnail(c,index,x,y-43,48);
        boolean starred=favorites.contains(Emotes.name(index));
        int starColor=starred?GOLD:ACCENT;
        c.fill(x-109,y-62,x-36,y-42,over==-6?LINE:starred?mix(PANEL,GOLD,.15f):SURFACE);
        TacticalUi.star(c,x-100,y-52,starColor);
        String action=starred?"F 取消收藏":"F 收藏";
        c.drawTextWithShadow(textRenderer,action,x-92,y-56,starColor);
        c.drawTextWithShadow(textRenderer,"轮盘  "+favorites.size()+" / 8",x-105,y-35,MUTED);
        int frames=counts.getOrDefault(index,1);
        if(frames>1){
            int active=Emotes.frame(net.minecraft.util.Util.getMeasuringTimeMs(),frames);
            c.drawTextWithShadow(textRenderer,"动态  "+frames+" 帧",x+40,y-54,ACCENT);
            for(int j=0;j<frames;j++)c.fill(x+40+j*8,y-38,x+46+j*8,y-35,j==active?ACCENT:LINE);
        }
        c.drawCenteredTextWithShadow(textRenderer,textRenderer.trimToWidth(Emotes.caption(index),216),x,y-11,WHITE);
        for(int i=first();i<first()+slots();i++) {
            int pos=left()+18+(i-first())*36;
            c.fill(pos-16,y+7,pos+16,y+39,i==index?SELECTED:over==i?LINE:SURFACE);
            if(i==index)c.drawBorder(pos-16,y+7,32,32,ACCENT);
            thumbnail(c,i,pos,y+23,24);
            if(favorites.contains(Emotes.name(i)))TacticalUi.star(c,pos+11,y+12,GOLD);
        }
        c.drawCenteredTextWithShadow(textRenderer,"<",x-104,y+19,over==-2?ACCENT:WHITE);
        c.drawCenteredTextWithShadow(textRenderer,">",x+104,y+19,over==-3?ACCENT:WHITE);
        String error=errors.getOrDefault(index,message);
        String tip=error.isEmpty()?"拖入 PNG 或 GIF   ·   滚轮或左右键切换":error;
        int ink=error.isEmpty()?MUTED:failed>0 || errors.containsKey(index)?GOLD:ACCENT;
        c.drawCenteredTextWithShadow(textRenderer,textRenderer.trimToWidth(tip,224),x,y+48,ink);
        c.fill(x-108,y+66,x-10,y+89,over==-4?LINE:SURFACE);
        c.fill(x,y+66,x+108,y+89,converting || errors.containsKey(index)?LINE:over==-5?WHITE:ACCENT);
        c.drawCenteredTextWithShadow(textRenderer,"Esc  取消",x-59,y+73,WHITE);
        String confirm=converting?"转换中…":"Enter  选用";
        c.drawText(textRenderer,confirm,x+54-textRenderer.getWidth(confirm)/2,y+73,PANEL,false);
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        int n=hit(x,y);
        if(converting && n!=-4)return true;
        if(button==1 && n>=0){favorite(n);return true;}
        if(button!=0)return false;
        switch(n) {
            case -2 -> change(-1);
            case -3 -> change(1);
            case -4 -> close();
            case -5 -> apply();
            case -6 -> favorite(index);
            default -> {if(n>=0)change(n-index);}
        }
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double delta) {
        if(!converting)change(delta>0?-1:1);return true;
    }
    @Override public boolean keyReleased(int key,int scan,int mods){
        if(key==GLFW.GLFW_KEY_F)toggling=false;
        return super.keyReleased(key,scan,mods);
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(converting && key!=GLFW.GLFW_KEY_ESCAPE)return true;
        switch(key) {
            case GLFW.GLFW_KEY_F -> {if(!toggling)favorite(index);toggling=true;}
            case GLFW.GLFW_KEY_LEFT -> change(-1);
            case GLFW.GLFW_KEY_RIGHT -> change(1);
            case GLFW.GLFW_KEY_ENTER,GLFW.GLFW_KEY_KP_ENTER -> apply();
            default -> {return super.keyPressed(key,scan,mods);}
        }
        return true;
    }
    private void releaseTextures() {
        for(var id:previews.values())client.getTextureManager().destroyTexture(id);
        counts.clear();previews.clear();
        errors.clear();
    }
    @Override public void removed() {releaseTextures();}
}
