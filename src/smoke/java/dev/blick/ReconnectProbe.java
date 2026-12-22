package dev.blick;

import java.nio.file.*;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.*;
import net.minecraft.client.network.*;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

/** Close a live high-refresh connection from the server twice, then quit both
 * games with the third subscription still running. Only used in the QA mod. */
final class ReconnectProbe {
    private final boolean host;
    private final Path dir;
    private int round=1,seen,away;
    private long token;
    private boolean prepared,waiting,recorded;
    ReconnectProbe(boolean host,Path dir){this.host=host;this.dir=dir;}

    private Path flag(String key){return dir.resolve(key+"-"+round);}
    private boolean has(String key){return Files.isRegularFile(flag(key));}
    private void mark(String key,String data)throws Exception{
        Files.writeString(flag(key),data);
        System.out.println("[Blick test] "+key+" "+round+" "+data);
    }
    private void next(){
        round++;seen=away=0;token=0;
        prepared=waiting=recorded=false;
    }
    private void checkBuffers()throws Exception{
        for(String name:new String[]{"pending","spare","ready"}){
            var field=FramePipe.class.getDeclaredField(name);
            field.setAccessible(true);
            var queue=(java.util.Collection<?>)field.get(null);
            synchronized(queue){
                if(!queue.isEmpty())throw new AssertionError("GPU or decoded buffers retained: "+name);
            }
        }
    }
    void tick(MinecraftClient mc)throws Exception{
        if(mc.currentScreen instanceof GameMenuScreen)mc.setScreen(null);
        if(waiting || has("kick")){
            waiting=true;
            BlickClient.observe.setPressed(false);
            if(host){
                if(mc.getNetworkHandler().getPlayerList().size()!=1 || ++away<20)return;
            }else if(mc.player!=null || mc.world!=null || ++away<10 || !has("clean-host"))return;
            if(LiveView.watching!=null || LiveView.casting || LiveView.streamWidth()!=0 || RemoteOrbit.active())
                throw new AssertionError("Previous stream retained after disconnect");
            checkBuffers();
            mark(host?"clean-host":"clean-guest","released stream, frame queue and GPU buffers");
            next();
            if(!host){
                String addr="127.0.0.1:"+Files.readString(dir.resolve("port"));
                ConnectScreen.connect(new TitleScreen(),mc,ServerAddress.parse(addr),new ServerInfo("local test",addr,false),false);
            }
            return;
        }
        if(mc.player==null || mc.world==null || mc.currentScreen!=null)return;
        var players=Party.roster();
        if(players.size()!=1)return;
        var other=players.get(0);
        if(!prepared){
            Feedback.streamRate=120;Feedback.orbitRate=120;OrbitPass.offer();
            if(host){
                var server=mc.getServer();var local=mc.player.getUuid();
                server.execute(()->{
                    var world=server.getOverworld();
                    for(int center:new int[]{0,4000})for(int x=-5;x<=5;x++)for(int z=-5;z<=5;z++)
                        world.setBlockState(new BlockPos(center+x,71,z),Blocks.SPRUCE_PLANKS.getDefaultState());
                    server.getPlayerManager().getPlayer(local).teleport(world,.5,72,.5,0,20);
                    server.getPlayerManager().getPlayer(other).teleport(world,4000.5,72,.5,0,20);
                });
            }
            prepared=true;
        }
        if(Math.abs(mc.player.getX()-(host?.5:4000.5))>.1 || mc.player.getBlockY()!=72
                || mc.world.getPlayerByUuid(other)!=null)return;
        LiveView.selected=other;
        BlickClient.observe.setPressed(true);
        if(!LiveView.fresh() || LiveView.transitioning() || !LiveView.casting)return;
        if(!RemoteOrbit.active()){RemoteOrbit.begin(mc);return;}
        if(Math.abs(LiveView.remoteEye.x-(host?4000.5:.5))>6)throw new AssertionError("Stale camera");
        RemoteOrbit.turn(1.1,0);
        if(LiveView.received!=token){token=LiveView.received;seen++;}
        if(seen<42)return;
        if(!recorded){mark(host?"host":"guest",LiveView.stats());recorded=true;}
        if(!host || !has("guest"))return;
        if(round==3){
            Files.writeString(dir.resolve("finished"),"PASS");return;
        }
        mark("kick","server disconnect during bidirectional orbit");
        var server=mc.getServer();
        server.execute(()->server.getPlayerManager().getPlayer(other).networkHandler.disconnect(Text.literal("Blick reconnect QA")));
    }
}
