package dev.blick;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadata;
import org.w3c.dom.Node;

/** Turn a local GIF into the same compact sprite strip as a user-authored PNG.
 * Only selected frames are kept, but composite every intervening partial frame. */
record GifEmote(byte[] png,int frames) {
    private record Frame(int x,int y,int w,int h,String disposal,int delay,boolean transparent){}
    private static Node child(Node node,String key){
        for(Node c=node.getFirstChild();c!=null;c=c.getNextSibling())if(key.equals(c.getNodeName()))return c;
        return null;
    }
    private static String value(Node node,String key,String fallback){
        if(node==null || node.getAttributes()==null)return fallback;
        var a=node.getAttributes().getNamedItem(key);
        return a==null?fallback:a.getNodeValue();
    }
    private static int number(Node node,String key){return Integer.parseInt(value(node,key,"0"));}
    private static Node tree(IIOMetadata meta){return meta.getAsTree(meta.getNativeMetadataFormatName());}
    private static int background(Node global){
        var table=child(global,"GlobalColorTable");
        if(table==null)return 0;
        int index=number(table,"backgroundColorIndex");
        for(Node c=table.getFirstChild();c!=null;c=c.getNextSibling())if(number(c,"index")==index)
            return 0xff000000 | number(c,"red")<<16 | number(c,"green")<<8 | number(c,"blue");
        return 0;
    }
    private static Frame frame(ImageReader reader,int i)throws IOException{
        var root=tree(reader.getImageMetadata(i));
        var region=child(root,"ImageDescriptor");
        var ctrl=child(root,"GraphicControlExtension");
        int delay=number(ctrl,"delayTime");
        return new Frame(number(region,"imageLeftPosition"),number(region,"imageTopPosition"),
                reader.getWidth(i),reader.getHeight(i),value(ctrl,"disposalMethod","none"),
                delay<=0?10:delay,"TRUE".equalsIgnoreCase(value(ctrl,"transparentColorFlag","FALSE")));
    }
    static GifEmote convert(Path file)throws IOException{
        if(!Files.isRegularFile(file) || Files.size(file)>2_000_000)throw new IOException("请选择 2 MB 以内的 GIF");
        try(var input=ImageIO.createImageInputStream(file.toFile())){
            if(input==null)throw new IOException("文件无法打开");
            var it=ImageIO.getImageReaders(input);
            if(!it.hasNext())throw new IOException("无效 GIF");
            var reader=it.next();
            try{
                if(!reader.getFormatName().equalsIgnoreCase("GIF"))throw new IOException("文件并非 GIF");
                reader.setInput(input);
                return render(reader);
            }finally{reader.dispose();}
        }catch(RuntimeException e){throw new IOException("无法解析 GIF",e);}
    }
    private static GifEmote render(ImageReader reader)throws IOException{
        Node global=tree(reader.getStreamMetadata());
        Node screen=child(global,"LogicalScreenDescriptor");
        int w=number(screen,"logicalScreenWidth"),h=number(screen,"logicalScreenHeight");
        if(w<1 || h<1 || w>1024 || h>1024)throw new IOException("GIF 画布最大 1024 × 1024");
        int n=reader.getNumImages(true);
        if(n<1 || n>120)throw new IOException("GIF 需包含 1 到 120 帧");
        Frame[] frames=new Frame[n];
        int elapsed=0;
        long pixels=0;
        for(int i=0;i<n;i++){
            Frame f=frames[i]=frame(reader,i);
            if(f.x<0 || f.y<0 || f.w<1 || f.h<1 || f.x+f.w>w || f.y+f.h>h)
                throw new IOException("GIF 帧超出画布");
            pixels+=(long)f.w*f.h;
            if(pixels>32_000_000)throw new IOException("GIF 过大，请降低分辨率或帧数");
            elapsed+=f.delay;
        }
        int count=Math.min(Wire.MAX_EMOTE_FRAMES,n);
        var canvas=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        var strip=new BufferedImage(count*32,32,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=canvas.createGraphics(),dest=strip.createGraphics();
        try{
            int bg=background(global);
            if(!frames[0].transparent)clear(g,bg,0,0,w,h);
            int dst=0,time=0;
            int dw=Math.max(1,Math.round(32f*w/Math.max(w,h))),dh=Math.max(1,Math.round(32f*h/Math.max(w,h)));
            dest.setRenderingHint(RenderingHints.KEY_INTERPOLATION,Math.max(w,h)<=32
                    ?RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR:RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            for(int i=0;i<n;i++){
                Frame f=frames[i];
                boolean restore=f.disposal.equals("restoreToPrevious");
                int[] before=restore?canvas.getRGB(f.x,f.y,f.w,f.h,null,0,f.w):null;
                g.drawImage(reader.read(i),f.x,f.y,null);
                time+=f.delay;
                // Keep both endpoints, with the remaining samples distributed over the loop.
                long t=(long)dst*(elapsed-1)/Math.max(1,count-1);
                if(dst<count && (time>t || n-i==count-dst)){
                    dest.drawImage(canvas,dst*32+(32-dw)/2,(32-dh)/2,dw,dh,null);
                    dst++;
                }
                if(restore)canvas.setRGB(f.x,f.y,f.w,f.h,before,0,f.w);
                else if(f.disposal.equals("restoreToBackgroundColor"))clear(g,f.transparent?0:bg,f.x,f.y,f.w,f.h);
            }
        }finally{g.dispose();dest.dispose();}
        var bytes=new ByteArrayOutputStream();
        if(!ImageIO.write(strip,"png",bytes))throw new IOException("无法生成表情");
        return new GifEmote(bytes.toByteArray(),count);
    }
    private static void clear(Graphics2D g,int bg,int x,int y,int w,int h){
        g.setComposite(AlphaComposite.Src);
        g.setColor(new Color(bg,true));g.fillRect(x,y,w,h);
        g.setComposite(AlphaComposite.SrcOver);
    }
}
