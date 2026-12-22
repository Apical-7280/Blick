package dev.blick;

import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.*;
import javax.imageio.stream.*;

final class Jpeg {
    // Used by one encoder thread. Change quality before a complex scene can exceed the packet limit.
    private static float quality = .78f;

    static byte[] encode(BufferedImage image) throws IOException {
        var writer = ImageIO.getImageWritersByFormatName("JPEG").next();
        try {
            var params = writer.getDefaultWriteParam();
            params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            while (true) {
                var bytes = new ByteArrayOutputStream(Wire.MAX_JPEG);
                try (var stream = new MemoryCacheImageOutputStream(bytes)) {
                    writer.setOutput(stream);
                    params.setCompressionQuality(quality);
                    writer.write(null, new IIOImage(image,null,null),params);
                }
                if (bytes.size() <= Wire.MAX_JPEG) {
                    if (bytes.size() < Wire.MAX_JPEG*.7) quality = Math.min(.83f,quality+.025f);
                    return bytes.toByteArray();
                }
                if (quality <= .045f) return null;
                quality = Math.max(.045f,quality*.62f);
            }
        } finally { writer.dispose(); }
    }

    static int[] decode(byte[] data) throws IOException {
        var reader = ImageIO.getImageReadersByFormatName("JPEG").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            reader.setInput(input,true,true);
            if (reader.getWidth(0)!=Wire.WIDTH || reader.getHeight(0)!=Wire.HEIGHT) return null;
            BufferedImage image = reader.read(0);
            int[] rgb = image.getRGB(0,0,Wire.WIDTH,Wire.HEIGHT,null,0,Wire.WIDTH);
            for (int i=0;i<rgb.length;i++) {
                int color = rgb[i];
                rgb[i] = 0xff000000 | (color & 255)<<16 | (color & 0xff00) | ((color>>16)&255);
            }
            return rgb;
        } finally { reader.dispose(); }
    }
}
