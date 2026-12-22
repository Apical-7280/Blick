package dev.blick;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.fluid.FluidState;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.BlockView;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.chunk.WorldChunk;

/** Snapshot of available columns during one synchronous scan. Never retain chunks across ticks. */
final class SightView implements BlockView {
    private static final int RADIUS=(Wire.SIGHT+15)/16+1, SIDE=2*RADIUS+1;
    private final WorldChunk[] chunks=new WorldChunk[SIDE*SIDE];
    private final boolean[] queried=new boolean[SIDE*SIDE];
    private final ServerWorld world;
    private final int minX,minZ;
    SightView(ServerWorld world,BlockPos origin){
        this.world=world;
        minX=(origin.getX()>>4)-RADIUS;
        minZ=(origin.getZ()>>4)-RADIUS;
    }
    private WorldChunk column(BlockPos p){
        int x=(p.getX()>>4)-minX,z=(p.getZ()>>4)-minZ;
        if(x<0 || x>=SIDE || z<0 || z>=SIDE)return null;
        int index=z*SIDE+x;
        if(!queried[index]){
            queried[index]=true;
            // getWorldChunk returns null for unavailable columns without waiting for generation.
            chunks[index]=world.getChunkManager().getWorldChunk(x+minX,z+minZ);
        }
        return chunks[index];
    }
    boolean available(BlockPos pos){return column(pos)!=null;}
    @Override public int getHeight(){return world.getHeight();}
    @Override public int getBottomY(){return world.getBottomY();}
    @Override public BlockEntity getBlockEntity(BlockPos p){
        var chunk=column(p);
        return chunk==null?null:chunk.getBlockEntity(p,WorldChunk.CreationType.CHECK);
    }
    @Override public BlockState getBlockState(BlockPos p){
        var chunk=column(p);
        // A missing column stops the vanilla outline ray. Never publish its artificial hit.
        return chunk==null?Blocks.STONE.getDefaultState():chunk.getBlockState(p);
    }
    @Override public FluidState getFluidState(BlockPos p){return getBlockState(p).getFluidState();}

    BlockPos trace(ServerPlayerEntity source,Vec3d eye,Vec3d end){
        if(!available(BlockPos.ofFloored(eye)))return null;
        var hit=raycast(new RaycastContext(eye,end,RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.ANY,source));
        return hit.getType()==HitResult.Type.BLOCK && available(hit.getBlockPos())?hit.getBlockPos():null;
    }
    // Use the real top surface. A fixed y + .99 ray passes above paths, water and slabs.
    Vec3d surface(BlockPos pos){
        var state=getBlockState(pos);
        var outline=state.getOutlineShape(this,pos);
        double height=outline.isEmpty()?0:outline.getMax(Direction.Axis.Y);
        var fluid=state.getFluidState();
        if(!fluid.isEmpty())height=Math.max(height,fluid.getHeight(this,pos));
        return Vec3d.ofBottomCenter(pos).add(0,height<=0?.99:Math.min(1,height)-.001,0);
    }
}
