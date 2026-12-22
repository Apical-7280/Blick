package dev.blick;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.concurrent.*;
import java.util.function.Consumer;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.util.Util;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.*;

/** The render thread never waits for a codec. Two slots absorb network packets
 * arriving together. Every buffer has exactly one owner. */
final class FramePipe {
    record Picture(long session,long token,VideoFrame frame,FrameAxes axes,FrameSize size,ByteBuffer pixels,long readyAt){}
    private static final class Sender {
        static final ArrayBlockingQueue<ByteBuffer> free=buffers(2);
        static final Executor encoder=worker("Blick JPEG encoder",2);
        static final ThreadLocal<Jpeg.Encoder> codec=ThreadLocal.withInitial(Jpeg.Encoder::new);
    }
    private static final class Viewer {
        static final ArrayBlockingQueue<ByteBuffer> free=buffers(4);
        static final Executor decoder=worker("Blick JPEG decoder",2);
        static final ThreadLocal<Jpeg.Decoder> codec=ThreadLocal.withInitial(Jpeg.Decoder::new);
    }
    private static final ArrayDeque<Picture> ready=new ArrayDeque<>(2);
    private static volatile long active;
    private static int fullRenders;
    static void begin(long session){
        synchronized(ready){
            active=session;fullRenders=0;
            while(!ready.isEmpty())release(ready.removeFirst());
        }
    }
    private static ArrayBlockingQueue<ByteBuffer> buffers(int count){
        var queue=new ArrayBlockingQueue<ByteBuffer>(count);
        for(int i=0;i<count;i++)queue.add(BufferUtils.createByteBuffer(FrameSize.FULL.bytes));
        return queue;
    }
    private static Executor worker(String name,int size){
        return new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(size),task->{
            Thread thread=new Thread(task,name);thread.setDaemon(true);return thread;
        },new ThreadPoolExecutor.DiscardOldestPolicy());
    }
    private record Readback(int pbo,long fence,FrameSize size,int budget,Consumer<byte[]> send){}
    private static final ArrayDeque<Readback> pending=new ArrayDeque<>(2);
    private static final ArrayDeque<Integer> spare=new ArrayDeque<>(2);
    private static boolean synchronous=Boolean.getBoolean("blick.syncReadback");

    static boolean canRead(){return pending.size()<2 && !Sender.free.isEmpty();}

    // Let the GPU copy while Minecraft continues rendering. Check the fence after swap
    // and again at the next world pass. Never block waiting for an unfinished transfer.
    static void read(FrameSize size,int budget,int renderFps,Consumer<byte[]> send){
        // A deferred read costs a whole render on a low-refresh display. At high
        // refresh rates, overlap it with rendering to protect the source's frame time.
        if(!synchronous && (renderFps>=100 || !pending.isEmpty())){
            try(var ignored=new PixelStore(true)){
                boolean allocate=spare.isEmpty();
                int pbo=allocate?GL15.glGenBuffers():spare.removeFirst();
                boolean queued=false;
                try{
                    GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,pbo);
                    if(allocate)GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER,FrameSize.FULL.bytes,GL15.GL_STREAM_READ);
                    GL11.glReadPixels(0,0,size.width,size.height,GL12.GL_BGR,GL11.GL_UNSIGNED_BYTE,0L);
                    long fence=GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
                    if(fence==0L)throw new IllegalStateException("Missing GPU fence");
                    pending.addLast(new Readback(pbo,fence,size,budget,send));
                    queued=true;return;
                }finally{if(!queued)GL15.glDeleteBuffers(pbo);}
            }catch(RuntimeException error){fallback(error);}
        }
        try(var ignored=new PixelStore(true)){transfer(0,size,budget,send);}
    }

    static void drain(){
        while(!pending.isEmpty()){
            var request=pending.getFirst();
            try{
                int ready=GL32.glClientWaitSync(request.fence,0,0);
                if(ready==GL32.GL_TIMEOUT_EXPIRED)return;
                if(ready==GL32.GL_WAIT_FAILED)throw new IllegalStateException("GPU readback failed");
                transfer(request.pbo,request.size,request.budget,request.send);
                pending.removeFirst();
                GL32.glDeleteSync(request.fence);
                spare.addLast(request.pbo);
            }catch(RuntimeException error){fallback(error);return;}
        }
    }
    private static void fallback(RuntimeException error){
        synchronous=true;cancel();
        org.slf4j.LoggerFactory.getLogger("Blick").warn("Switching to direct framebuffer readback",error);
    }
    static void cancel(){
        com.mojang.blaze3d.systems.RenderSystem.assertOnRenderThread();
        while(!pending.isEmpty()){
            var task=pending.removeFirst();
            GL32.glDeleteSync(task.fence);GL15.glDeleteBuffers(task.pbo);
        }
        while(!spare.isEmpty())GL15.glDeleteBuffers(spare.removeFirst());
    }
    private static void transfer(int pbo,FrameSize size,int budget,Consumer<byte[]> send){
        var pixels=Sender.free.poll();
        if(pixels==null)return;
        boolean queued=false;
        try{
            pixels.clear().limit(size.bytes);
            if(pbo==0)GL11.glReadPixels(0,0,size.width,size.height,GL12.GL_BGR,GL11.GL_UNSIGNED_BYTE,pixels);
            else{
                int old=GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,pbo);
                try{GL15.glGetBufferSubData(GL21.GL_PIXEL_PACK_BUFFER,0,pixels);}
                finally{GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,old);}
            }
            Sender.encoder.execute(()->{
                try{
                    byte[] jpeg=Sender.codec.get().encode(pixels,size,budget);
                    if(jpeg!=null)send.accept(jpeg);
                }catch(IOException | RuntimeException ignored){
                    // Independent frames allow recovery on the next capture.
                }finally{Sender.free.add(pixels);}
            });
            queued=true;
        }finally{if(!queued)Sender.free.add(pixels);}
    }

    static void decode(long session,long token,VideoFrame frame,FrameAxes axes){
        Viewer.decoder.execute(()->{
            if(session!=active || Util.getMeasuringTimeMs()-token>Wire.MAX_AGE_MS)return;
            var pixels=Viewer.free.poll();
            if(pixels==null)return;
            try{
                FrameSize size=Viewer.codec.get().decode(frame.jpeg(),pixels);
                if(size==null)return;
                var picture=new Picture(session,token,frame,axes,size,pixels,System.nanoTime());
                synchronized(ready){
                    if(session!=active)return;
                    if(ready.size()==2)release(ready.removeFirst());
                    ready.addLast(picture);
                }
                pixels=null;
            }catch(IOException | RuntimeException ignored){
                // Keep showing the previous valid texture on an unsupported image.
            }finally{if(pixels!=null)Viewer.free.add(pixels);}
        });
    }
    static Picture take(boolean due){
        synchronized(ready){
            // A brief burst deserves both display slots. Sustained backlog at matching
            // refresh rates would otherwise cost an extra frame for the whole session.
            fullRenders=ready.size()==2?fullRenders+1:0;
            if(fullRenders>=8){release(ready.removeFirst());fullRenders=0;}
            if(!due && ready.size()<2)return null;
            return ready.pollFirst();
        }
    }
    static void release(Picture picture){if(picture!=null)Viewer.free.add(picture.pixels);}
    static void upload(NativeImageBackedTexture texture,Picture picture){
        texture.bindTexture();
        try(var ignored=new PixelStore(false)){
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,picture.size.width,picture.size.height,
                    GL12.GL_BGR,GL11.GL_UNSIGNED_BYTE,picture.pixels);
        }
    }

    // Minecraft and other renderers may leave non-default row/skip values or a PBO bound.
    // Every BGR row is aligned even for an eight-byte pack/unpack alignment.
    private static final class PixelStore implements AutoCloseable {
        private final int target,pbo,row,width,x,y;
        PixelStore(boolean pack){
            target=pack?GL21.GL_PIXEL_PACK_BUFFER:GL21.GL_PIXEL_UNPACK_BUFFER;
            pbo=GL11.glGetInteger(pack?GL21.GL_PIXEL_PACK_BUFFER_BINDING:GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
            if(pbo!=0)GL15.glBindBuffer(target,0);
            row=pack?GL11.GL_PACK_ROW_LENGTH:GL11.GL_UNPACK_ROW_LENGTH;
            width=reset(row);y=reset(row+1);x=reset(row+2);
        }
        private static int reset(int key){
            int value=GL11.glGetInteger(key);
            if(value!=0)GL11.glPixelStorei(key,0);
            return value;
        }
        @Override public void close(){
            if(width!=0)GL11.glPixelStorei(row,width);
            if(y!=0)GL11.glPixelStorei(row+1,y);
            if(x!=0)GL11.glPixelStorei(row+2,x);
            GL15.glBindBuffer(target,pbo);
        }
    }
}
