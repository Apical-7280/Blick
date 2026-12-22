package dev.blick;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

/** A small test stage at the far end of the link. Generated in disposable QA worlds only. */
final class Pier {
    static final BlockPos POST=new BlockPos(4000,72,3);
    private final ServerWorld world;
    Pier(ServerWorld world){this.world=world;}
    private void set(int x,int y,int z,Block block){
        var state=block.getDefaultState();
        if(block instanceof LeavesBlock)state=state.with(LeavesBlock.PERSISTENT,true);
        world.setBlockState(new BlockPos(4000+x,71+y,z),state,Block.NOTIFY_LISTENERS);
    }
    void build(){
        for(int x=-15;x<=15;x++)for(int z=-14;z<=23;z++){
            int edge=Math.min(15-Math.abs(x),Math.min(z+14,23-z));
            int hill=Math.max(0,(int)Math.round(3+Math.sin(x*.45)+Math.cos(z*.59)-edge));
            if(edge<2 || hill>0){
                for(int y=0;y<=hill;y++)set(x,y,z,y==hill?Blocks.MOSS_BLOCK:Blocks.MOSSY_COBBLESTONE);
                if(edge==1 && (x+z)%6==0)tree(x,hill,z,(x*z&1)==0);
                else if((x+z*3)%11==0)set(x,hill+1,z,Blocks.ALLIUM);
            }else{
                set(x,-1,z,(x+z)%3==0?Blocks.DARK_PRISMARINE:Blocks.PRISMARINE);
                set(x,0,z,Blocks.WATER);
                if(Math.abs(x)>5 && (x*x+7*z)%17==0)set(x,1,z,Blocks.LILY_PAD);
            }
        }
        for(int z=-10;z<=19;z++)for(int x=-2;x<=2;x++){
            if(Math.abs(x)<2){
                set(x,0,z,z%6==0 && z!=0?Blocks.STRIPPED_SPRUCE_WOOD:Blocks.SPRUCE_PLANKS);
            }else if(z%3==0){
                set(x,0,z,Blocks.OAK_LOG);set(x,1,z,Blocks.OAK_LOG);set(x,2,z,Blocks.LANTERN);
            }
        }
        for(int z:new int[]{-8,14}){
            for(int x:new int[]{-2,2}){
                for(int y=1;y<5;y++)set(x,y,z,Blocks.STRIPPED_MANGROVE_LOG);
                set(x,1,z,Blocks.POLISHED_DEEPSLATE);
            }
            for(int x=-3;x<=3;x++){
                set(x,4,z,Blocks.MANGROVE_PLANKS);
                set(x,5,z,Blocks.DEEPSLATE_TILES);
            }
            set(0,6,z,Blocks.CHISELED_DEEPSLATE);
            set(0,7,z,Blocks.LANTERN);
        }
    }
    private void tree(int x,int height,int z,boolean pink){
        for(int y=1;y<=5;y++)set(x,height+y,z,pink?Blocks.CHERRY_LOG:Blocks.OAK_LOG);
        for(int y=3;y<=7;y++)for(int i=-3;i<=3;i++)for(int j=-3;j<=3;j++){
            if(i*i+j*j+(y-5)*(y-5)*2<=9 && (y>5 || i!=0 || j!=0))
                set(x+i,height+y,z+j,pink?Blocks.CHERRY_LEAVES:Blocks.OAK_LEAVES);
        }
    }
}
