package dev.blick;

import java.io.IOException;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.concurrent.*;
import net.minecraft.client.MinecraftClient;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

/** Optional QA recording, separate from the timing run. One screenshot per presented
 * token, with wall time so the demo can preserve holds and skips. */
final class FrameFilm {
    private final Path root=Path.of(System.getProperty("blick.smoke.dir")).resolve("film");
    private final StringBuilder frames=new StringBuilder("stage,mode,ms,id,latency\n");
    // OpenGL and a positive-height bitmap both store bottom-up rows. A bounded
    // pool of direct buffers avoids a flip, PNG compression and per-frame allocation.
    private final ArrayBlockingQueue<ByteBuffer> pool=new ArrayBlockingQueue<>(12);
    private final ExecutorService writer=new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(12),task->{
                var t=new Thread(task,"Blick comparison capture");t.setDaemon(true);return t;
            },new ThreadPoolExecutor.CallerRunsPolicy());
    private int count,width,height;
    private void init(int w,int h){
        width=w;height=h;
        int bytes=((w*3+3)&~3)*h;
        for(int i=0;i<12;i++){
            var pixels=ByteBuffer.allocateDirect(54+bytes).order(ByteOrder.LITTLE_ENDIAN);
            pixels.putShort((short)0x4d42).putInt(54+bytes).putInt(0).putInt(54);
            pixels.putInt(40).putInt(w).putInt(h).putShort((short)1).putShort((short)24);
            pixels.putInt(0).putInt(bytes).putInt(0).putInt(0).putInt(0).putInt(0);
            pool.add(pixels);
        }
    }
    private volatile IOException failure;
    FrameFilm()throws IOException{Files.createDirectories(root);}
    void record(MinecraftClient mc,int stage,String mode,long ms,long latency){
        if(ms>=6500 || failure!=null)return;
        String id=String.format(java.util.Locale.ROOT,"%05d",count++);
        frames.append(stage).append(',').append(mode).append(',').append(ms).append(',').append(id).append(',').append(latency).append('\n');
        var fb=mc.getFramebuffer();
        if(width==0)init(fb.textureWidth,fb.textureHeight);
        if(width!=fb.textureWidth || height!=fb.textureHeight)throw new AssertionError("Capture size changed");
        final ByteBuffer pixels;
        try{pixels=pool.poll(2,TimeUnit.SECONDS);}
        catch(InterruptedException ex){Thread.currentThread().interrupt();throw new AssertionError(ex);}
        if(pixels==null)throw new AssertionError("Disk stalled during video capture");
        int texture=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int alignment=GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
        int rows=GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH);
        int skipRows=GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS);
        int skipPixels=GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS);
        try{
            RenderSystem.bindTexture(fb.getColorAttachment());
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,4);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH,0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS,0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS,0);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D,0,GL12.GL_BGR,GL11.GL_UNSIGNED_BYTE,pixels.position(54));
        }finally{
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,alignment);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH,rows);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS,skipRows);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS,skipPixels);
            RenderSystem.bindTexture(texture);
        }
        writer.execute(()->{
            try(var out=FileChannel.open(root.resolve(id+".bmp"),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
                pixels.rewind();
                while(pixels.hasRemaining())out.write(pixels);
            }catch(IOException error){failure=error;}
            finally{pool.add(pixels);}
        });
    }
    void finish()throws Exception{
        writer.shutdown();
        if(!writer.awaitTermination(20,TimeUnit.SECONDS))throw new IOException("Recorder did not drain");
        if(failure!=null)throw failure;
        Files.writeString(root.resolve("frames.csv"),frames);
    }
}
