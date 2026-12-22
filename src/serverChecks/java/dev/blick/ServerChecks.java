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
