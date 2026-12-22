package dev.blick;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.EnumMap;
import javax.imageio.*;
import javax.imageio.stream.*;

/** One reusable image per worker and resolution. BGR goes directly to/from OpenGL. */
final class Jpeg {
    private static final class Pixels {
        final BufferedImage image;
        final byte[] bgr;
        final IIOImage source;
        float quality=.78f;
        Pixels(FrameSize size){
            image=new BufferedImage(size.width,size.height,BufferedImage.TYPE_3BYTE_BGR);
            bgr=((DataBufferByte)image.getRaster().getDataBuffer()).getData();
            source=new IIOImage(image,null,null);
        }
    }

    static final class Encoder {
        private final ImageWriter writer=ImageIO.getImageWritersByFormatName("JPEG").next();
        private final ImageWriteParam params=writer.getDefaultWriteParam();
        private final ByteArrayOutputStream bytes=new ByteArrayOutputStream(Wire.MAX_JPEG);
        private final EnumMap<FrameSize,Pixels> pool=new EnumMap<>(FrameSize.class);

        Encoder(){params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);}

        byte[] encode(ByteBuffer pixels,FrameSize size,int budget) throws IOException {
            var buffer=pool.computeIfAbsent(size,Pixels::new);
            pixels.get(buffer.bgr);
            while(true){
                bytes.reset();
                try(var stream=new MemoryCacheImageOutputStream(bytes)){
                    writer.setOutput(stream);
                    params.setCompressionQuality(buffer.quality);
                    writer.write(null,buffer.source,params);
                }finally{writer.reset();}
                if(bytes.size()<=Wire.MAX_JPEG){
                    // A soft target avoids encoding a second time except at the hard packet limit.
                    float ratio=(float)budget/bytes.size();
                    if(ratio<.98f)buffer.quality=Math.max(.045f,buffer.quality*(.4f+.6f*ratio));
                    else if(ratio>1.08f)buffer.quality=Math.min(.83f,buffer.quality+.018f);
                    return bytes.toByteArray();
                }
                if(buffer.quality<=.045f)return null;
                buffer.quality=Math.max(.045f,buffer.quality*.62f);
            }
        }
    }

    static final class Decoder {
        private final ImageReader reader=ImageIO.getImageReadersByFormatName("JPEG").next();
        private final ImageReadParam params=reader.getDefaultReadParam();
        private final EnumMap<FrameSize,Pixels> pool=new EnumMap<>(FrameSize.class);

        FrameSize decode(byte[] data,ByteBuffer target) throws IOException {
            if(data.length<4 || data[0]!=(byte)0xff || data[1]!=(byte)0xd8
                    || data[data.length-2]!=(byte)0xff || data[data.length-1]!=(byte)0xd9)return null;
            try(var input=new MemoryCacheImageInputStream(new ByteArrayInputStream(data))){
                reader.setInput(input,true,true);
                var size=FrameSize.match(reader.getWidth(0),reader.getHeight(0));
                if(size==null)return null;
                var buffer=pool.computeIfAbsent(size,Pixels::new);
                params.setDestination(buffer.image);
                if(reader.read(0,params)!=buffer.image)return null;
                target.clear().put(buffer.bgr).flip();
                return size;
            }finally{reader.reset();}
        }
    }
}
