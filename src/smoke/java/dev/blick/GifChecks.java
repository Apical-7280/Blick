package dev.blick;

import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.IndexColorModel;
import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import javax.imageio.*;
import javax.imageio.metadata.IIOMetadataNode;

/** Generate an original pixel-art example plus a partial-frame disposal fixture. */
final class GifChecks {
    private static final int[] PALETTE={0,0xffe8844a,0xffffc04d,0xffffea8b,0xff49304b,0xffff907c,0xfffbf8da,0xff68f0de};
    private static BufferedImage blank(int w,int h){
        var model=new IndexColorModel(3,8,PALETTE,0,true,0,DataBuffer.TYPE_BYTE);
        return new BufferedImage(w,h,BufferedImage.TYPE_BYTE_INDEXED,model);
    }
    private static void pixel(BufferedImage b,int x,int y,int i){
        if(x>=0 && y>=0 && x<b.getWidth() && y<b.getHeight())b.getRaster().setSample(x,y,0,i);
    }
    private static void sparkle(BufferedImage b,int x,int y,int r,int ink){
        for(int i=-r;i<=r;i++){pixel(b,x+i,y,ink);pixel(b,x,y+i,ink);}
        pixel(b,x,y,6);
    }
    private static BufferedImage wish(int frame){
        var b=blank(32,32);
        int lift=(int)Math.round(Math.cos(frame*Math.PI/5)*1.5);
        for(int y=-12;y<=12;y++)for(int x=-12;x<=12;x++){
            double radius=Math.hypot(x,y);
            double limit=9+2.6*Math.cos(5*Math.atan2(x,-y));
            if(radius>limit)continue;
            int c=radius>limit-1.45?1:y>4?2:3;
            if(y==-1 && Math.abs(x)==3 || frame!=4 && y==0 && Math.abs(x)==3)c=4;
            if(y==1 && (Math.abs(x)==4 || Math.abs(x)==5))c=5;
            if(y==2 && Math.abs(x)==1 || y==3 && x==0)c=4;
            if(y<=-3 && x+y==-6)c=6;
            pixel(b,15+x,16+y+lift,c);
        }
        sparkle(b,5,7+lift,(frame/2)%3,7);
        sparkle(b,26,23-lift,(frame+2)%3,7);
        sparkle(b,23,5-lift,1+frame%2,2);
        return b;
    }
    private static IIOMetadataNode element(IIOMetadataNode root,String name){
        var list=root.getElementsByTagName(name);
        if(list.getLength()>0)return (IIOMetadataNode)list.item(0);
        var created=new IIOMetadataNode(name);root.appendChild(created);return created;
    }
    private static void write(Path file,boolean partial)throws IOException{
        var writer=ImageIO.getImageWritersByFormatName("gif").next();
        try(var output=ImageIO.createImageOutputStream(file.toFile())){
            writer.setOutput(output);writer.prepareWriteSequence(null);
            for(int i=0;i<(partial?4:10);i++){
                int side=i==0?32:8;
                var image=partial?blank(side,side):wish(i);
                if(partial)for(int x=0;x<5;x++)for(int y=0;y<5;y++)pixel(image,x,y,i+1);
                var meta=writer.getDefaultImageMetadata(new ImageTypeSpecifier(image),writer.getDefaultWriteParam());
                String name=meta.getNativeMetadataFormatName();
                var root=(IIOMetadataNode)meta.getAsTree(name);
                var region=element(root,"ImageDescriptor");
                region.setAttribute("imageLeftPosition",""+(partial?8*i:0));
                region.setAttribute("imageTopPosition","0");
                region.setAttribute("interlaceFlag","FALSE");
                var ctrl=element(root,"GraphicControlExtension");
                ctrl.setAttribute("transparentColorFlag","TRUE");ctrl.setAttribute("transparentColorIndex","0");
                ctrl.setAttribute("delayTime",partial?"15":"9");
                ctrl.setAttribute("disposalMethod",!partial?"restoreToBackgroundColor":
                        i==1?"restoreToPrevious":i==2?"restoreToBackgroundColor":"doNotDispose");
                if(i==0){
                    var loop=element(element(root,"ApplicationExtensions"),"ApplicationExtension");
                    loop.setAttribute("applicationID","NETSCAPE");loop.setAttribute("authenticationCode","2.0");
                    loop.setUserObject(new byte[]{1,0,0});
                }
                meta.setFromTree(name,root);
                writer.writeToSequence(new IIOImage(image,null,meta),null);
            }
            writer.endWriteSequence();
        }finally{writer.dispose();}
    }
    static Path prepare(Path dir)throws IOException{
        var src=dir.resolve("wish.gif");
        write(src,false);
        var partial=dir.resolve("partial.gif");write(partial,true);
        var decoded=GifEmote.convert(partial);
        var b=ImageIO.read(new ByteArrayInputStream(decoded.png()));
        for(int frame=0;frame<4;frame++)for(int column=0;column<4;column++){
            int argb=b.getRGB(32*frame+8*column+2,2);
            if((argb>>>24)!=(column==0 || column==frame?255:0))
                throw new AssertionError("GIF disposal "+frame+" "+column+" "+Integer.toHexString(argb));
        }
        var invalid=dir.resolve("bad.gif");Files.writeString(invalid,"GIF89a!");
        try{GifEmote.convert(invalid);throw new AssertionError("corrupt GIF");}catch(IOException expected){}
        var wide=Files.readAllBytes(src);
        wide[6]=1;wide[7]=5;
        Files.write(invalid,wide);
        try{GifEmote.convert(invalid);throw new AssertionError("oversized GIF");}catch(IOException expected){}
        return src;
    }
    static void verify()throws IOException{
        if(!Emotes.name(Emotes.selected()).equals("wish.anim.png"))throw new AssertionError("GIF selection");
        byte[] rgba=Emotes.pixels(Emotes.selected());
        if(rgba.length!=6*4096 || Arrays.equals(rgba,0,4096,rgba,4096,8192))throw new AssertionError("GIF motion");
        for(int i=0;i<6;i++)if((rgba[i*4096+3]&255)!=0 || (rgba[i*4096+(16*32+15)*4+3]&255)!=255)
            throw new AssertionError("GIF alpha frame "+i);
    }
}
