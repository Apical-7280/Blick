package dev.blick;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.block.Blocks;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.test.GameTest;
import net.minecraft.test.TestContext;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

public final class ServerChecks implements FabricGameTest {
    private static ServerPlayerEntity viewer(TestContext test){
        var world=test.getWorld();
        var p=new ServerPlayerEntity(world.getServer(),world,new GameProfile(UUID.randomUUID(),"Viewer"));
        var at=Vec3d.ofBottomCenter(test.getAbsolutePos(new BlockPos(3,3,1)));
        p.setPosition(at.x,at.y,at.z);
        return p;
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void visibleSurfaces(TestContext test){
        var p=viewer(test);
        var view=new SightView(test.getWorld(),p.getBlockPos());
        var local=new BlockPos(3,2,5);
        var at=test.getAbsolutePos(local);
        for(var material:new net.minecraft.block.Block[]{Blocks.STONE,Blocks.OAK_SLAB,Blocks.DIRT_PATH,Blocks.WATER}){
            test.setBlockState(local,material);
            var hit=view.trace(p,p.getEyePos(),view.surface(at));
            test.assertTrue(at.equals(hit) && Blick.sees(p,at),"Visible surface missed for "+material+" hit "+hit);
        }
        test.setBlockState(local,Blocks.AIR);
        test.assertFalse(Blick.sees(p,at),"Removed block remained a valid target");
        test.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void solidWall(TestContext test){
        var p=viewer(test);
        var goal=new BlockPos(3,3,6);
        test.setBlockState(goal,Blocks.GOLD_BLOCK);
        var at=test.getAbsolutePos(goal);
        test.assertTrue(Blick.sees(p,at),"Open line of sight");
        for(int x=2;x<=4;x++)for(int y=2;y<=5;y++)
            test.setBlockState(x,y,3,Blocks.STONE);
        test.assertFalse(Blick.sees(p,at),"Mark went through wall");
        test.assertFalse(Blick.sees(p,at.south(Wire.SIGHT)),"Far block must be refused");
        test.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void missingColumns(TestContext test){
        var p=viewer(test);
        var world=test.getWorld();
        var empty=new BlockPos(-350001,76,271998);
        var view=new SightView(world,empty);
        test.assertFalse(world.isChunkLoaded(empty),"Test needs an unloaded column");
        int count=world.getChunkManager().getLoadedChunkCount();
        for(int yaw=0;yaw<360;yaw+=6){
            var eye=Vec3d.ofCenter(empty);
            var end=eye.add(Vec3d.fromPolar(12,yaw).multiply(Wire.SIGHT));
            test.assertTrue(view.trace(p,eye,end)==null,"Unloaded column yielded a visible tile");
            test.assertFalse(view.available(BlockPos.ofFloored(end)),"Column became available during scan");
        }
        test.assertTrue(count==world.getChunkManager().getLoadedChunkCount(),"Map scan caused a chunk load");
        test.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void traceAcrossChunkEdge(TestContext test){
        var p=viewer(test);
        var world=test.getWorld();
        var manager=world.getChunkManager();
        int x=p.getBlockX()>>4,z=p.getBlockZ()>>4;
        int start=x;
        while(x-start<1024 && manager.getWorldChunk(x,z)!=null)x++;
        test.assertTrue(x>start && x-start<1024,"Unable to locate a real chunk boundary");
        int count=manager.getLoadedChunkCount();
        var edge=new BlockPos((x<<4)-1,world.getTopY()-2,(z<<4)+5);
        var view=new SightView(world,edge);
        test.assertTrue(view.available(edge) && !view.available(edge.east()),"Availability mismatch");
        Vec3d from=Vec3d.ofCenter(edge.west(2));
        test.assertTrue(view.trace(p,from,from.add(9,0,0))==null,"Unloaded column created a fake target");
        test.assertTrue(manager.getWorldChunk(x,z)==null && manager.getLoadedChunkCount()==count,
                "Casting across an edge should not load additional columns");
        test.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void renderScheduling(TestContext test){
        for(int fps:new int[]{10,20,30,45,60,90,120}){
            FrameClock clock=new FrameClock(1);
            long now=0;
            int issued=0;
            while(now<10_000_000_000L){
                if(clock.ready(fps,now)){clock.take(fps,now);issued++;}
                now+=6_000_000+(issued%3)*480_000L;
            }
            test.assertTrue(Math.abs(issued-fps*10)<=1,"Clock drift "+fps+" fps, got "+issued);
            now+=30_000_000_000L;
            test.assertTrue(clock.ready(fps,now),"Failed to resume");
            clock.take(fps,now);
            test.assertTrue(!clock.ready(fps,now),"Replayed a pause");
        }
        var clock=new FrameClock(2);
        int granted=0;
        for(int i=0;i<10000;i++){
            long at=i*100_000L;
            if(clock.ready(120,at)){clock.take(120,at);granted++;}
        }
        test.assertTrue(granted>=120 && granted<=122,"Capture budget not enforced");
        test.assertTrue(!clock.ready(0,1_000_000_000L) && !FrameClock.valid(10) && FrameClock.validOrbit(10)
                && !FrameClock.valid(121) && !FrameClock.validOrbit(255),"Frame rate validation");
        test.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void requestWindow(TestContext test){
        var window=new FrameWindow();
        var session=new Object();
        UUID source=UUID.randomUUID();
        long generation=window.begin(session,source);
        window.budget(60,0);
        test.assertTrue(window.request(100) && !window.request(100) && window.request(116),"Duplicate tokens");
        test.assertTrue(window.accept(new Object(),source,116,120,1000)<0
                && window.accept(session,UUID.randomUUID(),116,120,1000)<0,"Foreign picture");
        test.assertTrue(window.accept(session,source,116,123,12500)==generation
                && window.accept(session,source,100,130,1000)<0,"Reordered picture");
        test.assertTrue(window.tenthsMbps(124)==1 && window.tenthsMbps(1123)==0,"Traffic window");
        for(int i=0;i<3;i++)test.assertTrue(window.request(1200+16*i),"Short startup window");
        test.assertTrue(!window.request(1500) && window.request(2100),"Unbounded backlog");
        test.assertTrue(window.budget(60,0)==StreamBudget.MIN,"No fallback after a timeout");
        test.assertTrue(window.accept(session,source,2100,2900,100)<0,"Old frame");
        window.request(3000);
        long fresh=window.begin(session,source);
        test.assertTrue(generation!=fresh && !window.request(3000)
                && window.accept(session,source,3000,3001,1000)<0,"Frame from previous watch");
        test.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void limitedLink(TestContext test){
        // Delayed, FIFO video only. Keep the real request, expiry and rate-control code.
        record Arrival(long at,long token,int bytes){}
        for(int rate:new int[]{60,120})for(int mbps:new int[]{1,2,5,32}){
            var clock=new FrameClock(1);
            var window=new FrameWindow();
            Object connection=new Object();
            UUID source=UUID.randomUUID();
            long generation=window.begin(connection,source);
            var queue=new java.util.ArrayDeque<Arrival>();
            long free=0,shown=0,peak=0;
            for(long t=1;t<=10500;t++){
                while(!queue.isEmpty() && queue.getFirst().at()<=t){
                    var frame=queue.removeFirst();
                    if(window.accept(connection,source,frame.token(),t,frame.bytes())==generation && t>2500)shown++;
                }
                if(t%6!=0)continue;
                int fps=window.cadence(rate,0);
                if(!clock.ready(fps,t*1_000_000L) || !window.request(t))continue;
                clock.take(fps,t*1_000_000L);
                int bytes=window.budget(fps,0)*96/100;
                free=Math.max(free,t*1000)+bytes*8L/mbps;
                queue.add(new Arrival((free+999)/1000+70,t,bytes));
                peak=Math.max(peak,queue.size());
            }
            String label=rate+" fps at "+mbps+" Mb/s";
            test.assertTrue(peak<=StreamBudget.MAX_WINDOW,"Backlog at "+label);
            test.assertTrue(shown>=8*Math.min(rate*9/10,mbps*22),"Stalled at "+label+" frames "+shown);
        }
        test.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void streamQuality(TestContext test){
        var control=new StreamBudget();
        test.assertTrue(control.limit(60,0)==Wire.MAX_JPEG,"Default quality");
        for(int i=0;i<120;i++)control.received(1000+i*33L,38,24000);
        test.assertTrue(control.limit(60,0)==Wire.MAX_JPEG,"A slow PC should keep full quality");
        for(int i=0;i<45;i++)control.received(4960+i*34L,45+9L*i,22000);
        int low=control.limit(60,0);
        test.assertTrue(low<14000 && low>=StreamBudget.MIN,"No reaction to a congested link");
        for(int i=0;i<900;i++)control.received(6500+i*17L,40,10000);
        test.assertTrue(control.limit(60,0)>low && control.limit(60,8)==16666,"Quality recovery and manual cap");
        test.assertTrue(FrameSize.at(StreamBudget.MIN)==FrameSize.TINY
                && FrameSize.at(StreamBudget.target(4,60))==FrameSize.SMALL
                && FrameSize.at(StreamBudget.target(8,60))==FrameSize.MEDIUM
                && FrameSize.at(StreamBudget.target(12,60))==FrameSize.FULL,"Budget to resolution");
        test.assertTrue(!StreamBudget.valid(1) && !StreamBudget.valid(Wire.MAX_JPEG+1)
                && StreamBudget.valid(0) && FrameSize.match(1024,1024)==null,"Invalid video sizes");
        test.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void displayPacing(TestContext test){
        var pacer=new FramePacer();
        // Render 4x as often as the stream. Incoming frames sometimes arrive together.
        int shown=0,waiting=0,previous=-1,min=99,max=0;
        for(int slot=0;slot<2400;slot++){
            long time=slot*1_000_000_000L/240;
            if(slot%4==0)waiting++;
            if(pacer.ready(60,time) && waiting>0){
                if(previous>0){min=Math.min(min,slot-previous);max=Math.max(max,slot-previous);}
                pacer.shown(time,time);previous=slot;waiting--;shown++;
            }
        }
        test.assertTrue(shown>=599 && min>=3 && max<=5,"Unexpected frame jitter "+shown+" "+min+".."+max);
        pacer.reset();
        for(int i=0;i<120;i++){
            long time=i*16_700_000L;
            test.assertTrue(pacer.ready(60,time),"A matching display must not wait for another frame");
            pacer.shown(time,time);
        }
        test.assertTrue(pacer.ready(60,5_000_000_000L),"Pacer stalled after a long render");
        test.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void videoBuffers(TestContext test){
        var encoder=new Jpeg.Encoder();
        var decoder=new Jpeg.Decoder();
        var src=java.nio.ByteBuffer.allocateDirect(FrameSize.FULL.bytes);
        var dst=java.nio.ByteBuffer.allocateDirect(FrameSize.FULL.bytes);
        try{
            for(FrameSize size:new FrameSize[]{FrameSize.FULL,FrameSize.TINY,FrameSize.SMALL,FrameSize.MEDIUM,FrameSize.FULL}){
                src.clear();
                for(int i=0;i<size.bytes;i+=3)src.put((byte)25).put((byte)90).put((byte)234);
                byte[] encoded=encoder.encode(src.flip(),size,Wire.MAX_JPEG);
                test.assertTrue(encoded!=null && encoded.length<=Wire.MAX_JPEG,"JPEG size");
                test.assertTrue(decoder.decode(encoded,dst)==size && dst.remaining()==size.bytes,"Dimensions changed");
                test.assertTrue(Math.abs((dst.get(0)&255)-25)<5 && Math.abs((dst.get(1)&255)-90)<5
                        && Math.abs((dst.get(2)&255)-234)<5,"BGR order changed");
                test.assertTrue(decoder.decode(java.util.Arrays.copyOf(encoded,encoded.length-2),dst)==null,
                        "Truncated JPEG");
            }
            var out=new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(384,217,5),"jpeg",out);
            test.assertTrue(decoder.decode(out.toByteArray(),dst)==null,"Unsupported dimensions");
            byte[] noise=new byte[FrameSize.FULL.bytes];
            new java.util.Random(112233).nextBytes(noise);
            byte[] noisy=encoder.encode(src.clear().put(noise).flip(),FrameSize.FULL,Wire.MAX_JPEG);
            test.assertTrue(noisy!=null && noisy.length<=Wire.MAX_JPEG
                    && decoder.decode(noisy,dst)==FrameSize.FULL,"Recovery on a complex frame");
        }catch(java.io.IOException failure){throw new AssertionError(failure);}
        test.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void cameraPackets(TestContext test){
        var data=PacketByteBufs.create();
        try{
            var pose=new OrbitPose(-179,24,4.2f,-1);
            pose.write(data);
            test.assertTrue(pose.equals(OrbitPose.read(data)),"Orbit angles changed");
            new OrbitPose(Float.NaN,3,5,0).write(data);
            test.assertTrue(OrbitPose.read(data)==null,"Invalid orbit");
            var axes=FrameAxes.perspective(33,24,70,16f/9);
            axes.write(data);
            var read=FrameAxes.read(data);
            test.assertTrue(read!=null && read.ray(.65f,-.2f).distanceTo(axes.ray(.65f,-.2f))<1e-5,"Off-center aim shifted");
            var bytes=new byte[Wire.MAX_JPEG];
            var frame=new VideoFrame(null,Vec3d.ZERO,0,0,70,16f/9,bytes);
            frame.write(data);
            test.assertTrue(VideoFrame.read(data)!=null && !data.isReadable(),"Largest frame");
            frame.write(data);data.writeByte(1);
            test.assertTrue(VideoFrame.read(data)==null,"Oversize frame");
            test.assertTrue(Wire.validEmote(6*Wire.EMOTE_BYTES) && !Wire.validEmote(6*Wire.EMOTE_BYTES+1),"Frame limits");
        }finally{data.release();}
        test.complete();
    }
}
