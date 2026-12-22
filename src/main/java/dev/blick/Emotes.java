package dev.blick;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.*;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.Vec3d;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

final class Emotes {
    static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("blick/emotes");
    private static final String[] BUILTIN = {"笑脸", "爱心", "惊讶", "眨眼", "难过", "得意"};
    private static List<Path> files = List.of();
    private static int selected;
    private static List<String> favorites=List.of();
    private static final Path PRIORITY=DIR.resolveSibling("favorites.txt");
    private record Bubble(Identifier texture,int frames,long expires) {}
    private static final Map<UUID,Bubble> bubbles = new HashMap<>();
    static void reload() {
        try {
            Files.createDirectories(DIR);
            try (Stream<Path> entries = Files.list(DIR)) {
                files = entries.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png"))
                        .sorted().limit(64).toList();
            }
        } catch (IOException e) { files = List.of(); }
        selected = 0;
        Path saved=DIR.resolveSibling("selected.txt");
        try {
            if(Files.isRegularFile(saved) && Files.size(saved)<=2048) {
                String choice=Files.readString(saved);
                for(int i=0;i<count();i++) if(name(i).equals(choice)) { selected=i; break; }
            }
        } catch(IOException ignored) { /* Fall back to the built-in smile. */ }
        favorites=List.of();
        try {
            if(Files.isRegularFile(PRIORITY) && Files.size(PRIORITY)<=16384){
                var valid=new HashSet<String>();
                for(int i=0;i<count();i++)valid.add(name(i));
                favorites=Files.readAllLines(PRIORITY).stream().filter(valid::contains).distinct().limit(8).toList();
            }
        }catch(IOException ignored){}
    }
    static int count() { return BUILTIN.length+files.size(); }
    static int selected() { return selected; }
    static String name(int i) { return i<BUILTIN.length ? BUILTIN[i] : files.get(i-BUILTIN.length).getFileName().toString(); }
    static String caption(int i){
        String s=name(i);
        return i<BUILTIN.length?s:s.substring(0,s.length()-(animated(s)?9:4));
    }
    static List<String> favorites(){return favorites;}
    static int[] wheelOrder(){
        var slots=new LinkedHashSet<Integer>();
        for(String item:favorites)for(int i=0;i<count();i++)if(item.equals(name(i)))slots.add(i);
        for(int i=0;i<count();i++)slots.add(i);
        return slots.stream().mapToInt(Integer::intValue).toArray();
    }
    static void select(int index,List<String> priority) throws IOException {
        if(!favorites.equals(priority))Files.write(PRIORITY,priority);
        Files.writeString(DIR.resolveSibling("selected.txt"),name(index));
        favorites=List.copyOf(priority);
        selected=index;
    }
    static int importImage(Path src,GifEmote gif) throws IOException {
        String filename = src.getFileName().toString();
        if(gif!=null){
            filename=filename.substring(0,filename.length()-4)+(gif.frames()>1?".anim.png":".png");
        }else{
            if(!filename.toLowerCase(Locale.ROOT).endsWith(".png"))throw new IOException("请选择 PNG 或 GIF");
            read(src);
        }
        Path dest = DIR.resolve(filename);
        if(files.size()>=64 && !files.contains(src))throw new IOException("表情库已满（64 张）");
        String ext=animated(filename)?".anim.png":".png";
        String stem = filename.substring(0,filename.length()-ext.length());
        int suffix = 2;
        while (Files.exists(dest) && !Files.isSameFile(src,dest))
            dest = DIR.resolve(stem + "-" + suffix++ + ext);
        if(gif!=null)Files.write(dest,gif.png(),StandardOpenOption.CREATE_NEW);
        else if(!Files.exists(dest))Files.copy(src,dest);
        reload();
        int i=files.indexOf(dest);
        if(i<0) throw new IOException("无法载入导入的表情");
        return BUILTIN.length+i;
    }
    static byte[] pixels(int index) throws IOException {
        return index < BUILTIN.length ? builtin(index) : read(files.get(index-BUILTIN.length));
    }
    static void send() { send(selected); }
    static void send(int index) {
        if (!ClientPlayNetworking.canSend(Wire.EMOTE)) return;
        byte[] data;
        try { data = pixels(index); }
        catch (IOException e) {
            MinecraftClient.getInstance().player.sendMessage(Text.literal("无法读取 PNG · " + e.getMessage()), true); return;
        }
        var out = PacketByteBufs.create();
        out.writeBytes(data);
        ClientPlayNetworking.send(Wire.EMOTE, out);
    }
    private static boolean animated(String name){return name.toLowerCase(Locale.ROOT).endsWith(".anim.png");}
    static int frame(long ms,int count){return Feedback.reducedMotion?0:(int)((ms/150)%count);}
    private static byte[] builtin(int index) {
        byte[] strip=new byte[Wire.EMOTE_BYTES*6];
        for(int i=0;i<6;i++)System.arraycopy(builtin(index,i),0,strip,i*Wire.EMOTE_BYTES,Wire.EMOTE_BYTES);
        return strip;
    }
    private static byte[] builtin(int index,int frame) {
        byte[] out = new byte[Wire.EMOTE_BYTES];
        for (int y=0;y<32;y++) for (int x=0;x<32;x++) {
            double dx=(x-15.5)/14, dy=(15.5-y)/14;
            int rgb = 0;
            if (index != 1 && dx*dx + dy*dy < 1) {
                boolean eye = (Math.abs(x-10)<2 || Math.abs(x-21)<2) && y>9 && y<15;
                boolean smile = Math.abs(dx)<.58 && Math.abs(dy + .48 - .7*dx*dx)<.09;
                if(index==0 && frame==4)eye=(Math.abs(x-10)<3 || Math.abs(x-21)<3) && y==12;
                if(index==0 && frame<3 && !eye)smile=Math.abs(dx)<.5 && dy<-.23 && dy>-.57+.9*dx*dx;
                if(index==2)smile=dx*dx+Math.pow(dy+.42,2)<.04+.016*Math.min(frame,6-frame);
                if(index==3 && frame<3 && x>16)eye=Math.abs(x-21)<=3 && y==12+Math.abs(x-21)/2;
                if(index==4)smile=Math.abs(dx)<.49 && Math.abs(dy+.29+.76*dx*dx)<.09;
                if(index==5)eye=y>=9 && (y<12 || (y<16 && Math.abs(x-16)>1 && Math.abs(x-16)<11));
                rgb = eye || smile ? 0xff492d31 : index==4?0xffa5cafa:0xffffd363;
                if(index==4 && Math.abs(x-9)<2 && y>14+frame*2 && y<21+frame*2)rgb=0xff388bee;
                if(index==5 && eye && Math.abs(x+y-15-frame*4)<2)rgb=0xfffbeeb5;
                if(index==3 && y>=16 && y<=18 && (Math.abs(x-7)<3 || Math.abs(x-24)<3))rgb=0xffff9470;
            }
            if(index==1){
                double scale=.8+.056*Math.min(frame,6-frame);
                dx/=scale;dy/=scale;
                if(Math.pow(dx*dx+dy*dy-.73,3)-dx*dx*dy*dy*dy<0)
                    rgb=dx<-.27 && dy>.38 && dx+dy<.2?0xffffb7c7:0xfffa527a;
            }
            set(out,4*(y*32+x),rgb);
        }
        return out;
    }
    private static void set(byte[] out,int i,int argb) {
        out[i]=(byte)(argb>>16); out[i+1]=(byte)(argb>>8); out[i+2]=(byte)argb; out[i+3]=(byte)(argb>>>24);
    }
    static byte[] read(Path path) throws IOException {
        if (Files.size(path)>2_000_000) throw new IOException("文件超过 2 MB");
        BufferedImage src;
        try (var input=ImageIO.createImageInputStream(path.toFile())) {
            if(input==null) throw new IOException("文件无法打开");
            var readers=ImageIO.getImageReaders(input);
            if(!readers.hasNext()) throw new IOException("无效图片");
            var reader=readers.next();
            try {
                reader.setInput(input);
                if(!reader.getFormatName().equalsIgnoreCase("png") || reader.getWidth(0)>1024 || reader.getHeight(0)>1024)
                    throw new IOException("请选择 1024×1024 以内的 PNG");
                src=reader.read(0);
            } finally { reader.dispose(); }
        }
        int frames=1;
        if(animated(path.getFileName().toString())){
            frames=src.getWidth()/src.getHeight();
            if(frames<2 || frames>Wire.MAX_EMOTE_FRAMES || frames*src.getHeight()!=src.getWidth())
                throw new IOException("动画需要横排 2 到 6 帧正方形图片");
        }
        byte[] out=new byte[Wire.EMOTE_BYTES*frames];
        int side=src.getWidth()/frames;
        double scale=32.0/Math.max(side,src.getHeight());
        int w=Math.max(1,(int)Math.round(side*scale)),h=Math.max(1,(int)Math.round(src.getHeight()*scale));
        for(int i=0;i<frames;i++)for(int y=0;y<h;y++)for(int x=0;x<w;x++)
            set(out,i*Wire.EMOTE_BYTES+4*((y+(32-h)/2)*32+x+(32-w)/2),src.getRGB(i*side+x*side/w,y*src.getHeight()/h));
        return out;
    }
    static void receive(UUID id,byte[] data) {
        Identifier key=new Identifier("blick","bubble/"+id);
        var textures=MinecraftClient.getInstance().getTextureManager();
        if(bubbles.containsKey(id)) textures.destroyTexture(key);
        upload(key,data,true);
        bubbles.put(id,new Bubble(key,data.length/Wire.EMOTE_BYTES,Util.getMeasuringTimeMs()+3200));
    }
    static int upload(Identifier key,byte[] data) {
        return upload(key,data,false);
    }
    private static int upload(Identifier key,byte[] data,boolean world) {
        int frames=data.length/Wire.EMOTE_BYTES;
        var tex=new NativeImageBackedTexture(32,32*frames+(world?2:0),false);
        // Keep the short sparkle burst in the same draw call as the head emote.
        if(world)for(int x=0;x<32;x++){
            tex.getImage().setColor(x,32*frames,0);
            tex.getImage().setColor(x,32*frames+1,0xffffffff);
        }
        for(int i=0;i<1024*frames;i++) {
            int at=i*4;
            tex.getImage().setColor(i%32,i/32,(data[at+3]<<24)|((data[at+2]&255)<<16)|((data[at+1]&255)<<8)|(data[at]&255));
        }
        var textures=MinecraftClient.getInstance().getTextureManager();
        textures.registerTexture(key,tex); tex.upload();return frames;
    }
    static void tick() {
        long now=Util.getMeasuringTimeMs();
        bubbles.values().removeIf(b -> {
            if(b.expires>now) return false;
            MinecraftClient.getInstance().getTextureManager().destroyTexture(b.texture); return true;
        });
    }
    static void prune(MinecraftClient mc){
        bubbles.entrySet().removeIf(e->{
            if(Party.allowed(mc,e.getKey()))return false;
            mc.getTextureManager().destroyTexture(e.getValue().texture);
            return true;
        });
    }
    static void clear() {
        for(var b:bubbles.values()) MinecraftClient.getInstance().getTextureManager().destroyTexture(b.texture);
        bubbles.clear();
    }
    static void render(WorldRenderContext context) {
        var buffers=context.consumers();
        if(buffers==null) return;
        var camera=context.camera();
        for(var item:bubbles.entrySet()) {
            var p=context.world().getPlayerByUuid(item.getKey());
            if(p==null || (p==camera.getFocusedEntity() && !camera.isThirdPerson())) continue;
            Vec3d offset=p.getLerpedPos(context.tickDelta()).subtract(camera.getPos());
            MatrixStack stack=context.matrixStack(); stack.push();
            long remaining=item.getValue().expires-Util.getMeasuringTimeMs();
            double age=Math.max(0,3200-remaining);
            double bounce=Feedback.reducedMotion?0:Math.exp(-age/128)*Math.cos(age*.019);
            float scale=Feedback.reducedMotion?1f:(float)((1-.86*bounce)*Math.min(1,Math.max(0,remaining)/215.0));
            double rise=Feedback.reducedMotion?0:-.23*bounce+.038*Math.sin(age*.004);
            double size=net.minecraft.util.math.MathHelper.clamp(Math.sqrt(offset.length()/5.0),1,1.85);
            scale*=size;
            stack.translate(offset.x,offset.y+p.getHeight()+1.11+rise+.36*(size-1),offset.z);
            stack.multiply(camera.getRotation());
            // Match the horizontal axis of vanilla name labels. Text layers cull the back face.
            stack.scale(-scale,scale,scale);
            stack.translate(0,-.36,0);
            // Keep the artwork's colors independent of which way the viewer is facing.
            var v=buffers.getBuffer(RenderLayer.getText(item.getValue().texture));
            int alpha=(int)net.minecraft.util.math.MathHelper.clamp(remaining*.6,0,255);
            var mat=stack.peek();
            int n=item.getValue().frames;
            float texHeight=32*n+2;
            float top=32*frame((long)age,n)/texHeight,bottom=top+32/texHeight;
            corner(v,mat,-.36f,.72f,0,top,alpha);corner(v,mat,-.36f,0,0,bottom,alpha);
            corner(v,mat,.36f,0,1,bottom,alpha);corner(v,mat,.36f,.72f,1,top,alpha);
            if(!Feedback.reducedMotion && age<960){
                for(int i=0;i<5;i++){
                    float t=(float)((age-90-i*47)/650);
                    if(t<=0 || t>=1)continue;
                    double a=i*2*Math.PI/5+.32;
                    double r=.34+.25*(2*t-t*t);
                    float x=(float)(r*Math.cos(a)),y=.36f+(float)(r*Math.sin(a))+.08f*t;
                    float d=.048f*(float)Math.sin(Math.PI*t);
                    int ink=(i&1)==0?TacticalUi.GOLD:TacticalUi.ACCENT;
                    float uv=1-.5f/texHeight;
                    sparkle(v,mat,x-d,y,uv,ink);sparkle(v,mat,x,y-1.6f*d,uv,ink);
                    sparkle(v,mat,x+d,y,uv,ink);sparkle(v,mat,x,y+1.6f*d,uv,ink);
                }
            }
            stack.pop();
        }
    }
    private static void sparkle(VertexConsumer v,MatrixStack.Entry m,float x,float y,float uv,int color){
        v.vertex(m.getPositionMatrix(),x,y,0).color(color>>16&255,color>>8&255,color&255,229)
                .texture(.5f,uv).light(0xf000f0).next();
    }
    private static void corner(VertexConsumer v, MatrixStack.Entry m,float x,float y,float u,float t,int alpha){
        v.vertex(m.getPositionMatrix(),x,y,0).color(255,255,255,alpha).texture(u,t)
                .light(0xf000f0).next();
    }
}
