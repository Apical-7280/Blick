package dev.blick;

import io.netty.channel.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.network.packet.s2c.play.CustomPayloadS2CPacket;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;

/** Measure the presentation end of the pipe on each actual HUD pass, without screen capture. */
final class PerfProbe {
    private static final int WARM=2500, MEASURE=8000, PERIOD=WARM+MEASURE;
    private final boolean host,viewer;
    private final String[] modes;
    final int fps=Integer.getInteger("blick.smoke.maxfps",120);
    private final StringBuilder result=new StringBuilder("mode,render_fps,new_fps,frames,mean_latency_ms,p95_latency_ms,p50_gap_ms,p95_gap_ms,p99_gap_ms,longest_gap_ms,p95_game_ms,payload_mbps,rx_fps,distinct_yaw,full,medium,compact,tiny,identical_jpeg,first_live_ms\n");
    private volatile boolean still;
    private final LongAdder repeats=new LongAdder();
    private long repeatsAt;
    private int full,medium,compact,tiny,firstLive=-1;
    private final LongAdder traffic=new LongAdder(),packets=new LongAdder();
    private volatile int link;
    private long start,bytesAt,packetsAt,lastGame,lastDisplay,lastToken,stageAt;
    private int stage=-1,rendered;
    private boolean prepared,ready,finished;
    private FrameFilm film;
    private UUID other;
    private final List<Integer> latency=new ArrayList<>(),gaps=new ArrayList<>(),game=new ArrayList<>();
    private final Set<Float> yaws=new HashSet<>();
    static PerfProbe create(boolean host){
        String config=System.getProperty("blick.smoke.bench","");
        return config.isEmpty()?null:new PerfProbe(host,config.split(","));
    }
    private PerfProbe(boolean host,String[] modes){
        this.host=host;viewer=host!=Boolean.getBoolean("blick.smoke.reverse");this.modes=modes;
    }
    private void monitor(MinecraftClient mc)throws Exception{
        var connection=mc.getNetworkHandler().getConnection();
        var field=Arrays.stream(connection.getClass().getDeclaredFields())
                .filter(f->f.getType()==Channel.class).findFirst().orElseThrow();
        field.setAccessible(true);
        var pipe=((Channel)field.get(connection)).pipeline();
        pipe.addBefore(pipe.context(connection).name(),"blick-counter",new ChannelInboundHandlerAdapter(){
            long finish;
            byte[] prior;
            @Override public void channelRead(ChannelHandlerContext ctx,Object msg) throws Exception {
                if(msg instanceof CustomPayloadS2CPacket packet && (packet.getChannel().equals(Wire.VIEW_FRAME)
                        || packet.getChannel().equals(Wire.FRAME))){
                    var data=packet.getData();
                    int size;
                    try {
                        size=data.readableBytes();
                        if(still){
                            int header=24+49+(packet.getChannel().equals(Wire.VIEW_FRAME)?FrameAxes.BYTES:0);
                            byte[] image=new byte[size-header];
                            data.getBytes(data.readerIndex()+header,image);
                            if(Arrays.equals(image,prior))repeats.increment();
                            prior=image;
                        }else prior=null;
                    }finally{data.release();}
                    int mbps=link;
                    if(mbps!=0){
                        // Shape only the test video payload. One FIFO link plus 60 ms of extra transit.
                        long now=System.nanoTime();
                        finish=Math.max(finish,now)+size*8000L/mbps;
                        ctx.executor().schedule(()->{
                            traffic.add(size);packets.increment();
                            ctx.fireChannelRead(msg);
                        },finish-now+60_000_000,java.util.concurrent.TimeUnit.NANOSECONDS);
                        return;
                    }
                    traffic.add(size);packets.increment();
                }
                super.channelRead(ctx,msg);
            }
        });
    }
    void tick(MinecraftClient mc,Path dir)throws Exception{
        if(finished){
            if(host && Files.isRegularFile(dir.resolve("bench-Guest.csv")))Files.writeString(dir.resolve("finished"),"PASS");
            return;
        }
        if(!prepared){
            var players=Party.roster();
            if(players.size()!=1)return;
            other=players.get(0);
            if(viewer){
                monitor(mc);
                if(Boolean.getBoolean("blick.smoke.record"))film=new FrameFilm();
            }
            if(host){
                var server=mc.getServer();
                UUID local=mc.player.getUuid();
                server.execute(()->{
                    var w=server.getOverworld();
                    w.setTimeOfDay(10500);
                    new Pier(w).build();
                    for(int x=-8;x<=8;x++)for(int z=-8;z<=8;z++)
                        w.setBlockState(new BlockPos(x,71,z),Blocks.SPRUCE_PLANKS.getDefaultState());
                    w.setBlockState(new BlockPos(0,73,3),Blocks.STONE.getDefaultState());
                    server.getPlayerManager().getPlayer(viewer?local:other).teleport(w,.5,72,.5,0,0);
                    server.getPlayerManager().getPlayer(viewer?other:local).teleport(w,4000.5,72,.5,0,20);
                });
            }
            prepared=true;
        }
        if(!ready){
            if(Math.abs(mc.player.getX()-(viewer?.5:4000.5))>.1 || mc.player.getBlockY()!=72
                    || mc.world.getPlayerByUuid(other)!=null || mc.world.getBlockState(mc.player.getBlockPos().down()).isAir())return;
            var fb=mc.getFramebuffer();
            String setup="role="+(viewer?"viewer":"source")+"\nresolution="+fb.viewportWidth+"x"+fb.viewportHeight
                    +"\nchunks="+mc.options.getViewDistance().getValue()+"\ngameLimit="+fps
                    +"\ngpu="+org.lwjgl.opengl.GL11.glGetString(org.lwjgl.opengl.GL11.GL_RENDERER)
                    +"\nrecord="+(film!=null)+"\n";
            Files.writeString(dir.resolve(host?"bench-h":"bench-g"),setup);
            System.out.println("[Blick bench] "+setup.replace('\n',' '));
            ready=true;
        }
        if(start==0){
            var path=dir.resolve("bench-start");
            if(host && Files.exists(dir.resolve("bench-g")))Files.writeString(path,""+(System.currentTimeMillis()+2200));
            if(!Files.isRegularFile(path) || Files.size(path)<12)return;
            start=Long.parseLong(Files.readString(path));
        }
        if(film!=null){
            mc.getToastManager().clear();
            mc.inGameHud.getChatHud().clear(false);
        }
        long elapsed=System.currentTimeMillis()-start;
        if(elapsed<0)return;
        int next=(int)(elapsed/PERIOD);
        if(next!=stage){
            if(stage>=0)closeSample();
            if(next==modes.length){
                if(film!=null)film.finish();
                Files.writeString(dir.resolve(host?"bench-Host.csv":"bench-Guest.csv"),result);
                finished=true;return;
            }
            stage=next;
            stageAt=Util.getMeasuringTimeMs();
            String[] settings=modes[stage].split("-");
            String profile=settings[0];
            still=profile.startsWith("still");
            link=profile.startsWith("wan")?Integer.parseInt(profile.substring(3)):0;
            Feedback.bandwidth=profile.startsWith("cap")?Integer.parseInt(profile.substring(3)):0;
            int rate=orbit()?Integer.parseInt(profile.substring(5)):profile.startsWith("fpp") && profile.length()>3?
                    Integer.parseInt(profile.substring(3)):profile.startsWith("small") && profile.length()>5?
                    Integer.parseInt(profile.substring(5)):60;
            if(settings.length==2)rate=Integer.parseInt(settings[1]);
            Feedback.streamRate=Math.max(orbit()?60:20,rate);
            if(orbit())Feedback.orbitRate=rate;
            OrbitPass.offer();
            if(viewer){
                boolean on=!modes[stage].equals("idle");
                LiveView.selected=other;
                BlickClient.observe.setPressed(on);
                if(!orbit() && RemoteOrbit.active())RemoteOrbit.set(mc,null);
            }
        }
        if(viewer && !modes[stage].equals("idle")){
            if(Lens.swapped!=modes[stage].startsWith("small") && LiveView.fresh())Lens.swap(mc);
            if(orbit() && elapsed%PERIOD>350 && !RemoteOrbit.active() && LiveView.fresh() && !LiveView.transitioning())
                RemoteOrbit.begin(mc);
        }
    }
    private boolean orbit(){return modes[stage].startsWith("orbit");}
    void frame(){
        if(stage<0 || finished)return;
        long elapsed=System.currentTimeMillis()-start-(long)stage*PERIOD;
        if(elapsed<0 || elapsed>=PERIOD)return;
        var mc=MinecraftClient.getInstance();
        double t=elapsed*.001;
        if(!viewer && mc.player!=null){
            mc.player.setYaw(still?0:(float)(38*Math.sin(t*1.36)));
            mc.player.setPitch(still?(modes[stage].startsWith("stillsky")?-65:20):(float)(20+10*Math.cos(t*1.16)));
        }
        if(viewer && orbit() && RemoteOrbit.active()){
            float yaw=(float)(62*Math.sin(t*1.2));
            RemoteOrbit.turn((yaw-RemoteOrbit.goal().yaw())/.8,0);
        }
        if(viewer && firstLive<0 && LiveView.received>=stageAt && !modes[stage].equals("idle") && LiveView.fresh() && !LiveView.transitioning()
                && orbit()==RemoteOrbit.active())firstLive=(int)elapsed;
        if(elapsed<WARM)return;
        long now=System.nanoTime();
        rendered++;
        if(lastGame==0){bytesAt=traffic.sum();packetsAt=packets.sum();repeatsAt=repeats.sum();}
        else game.add((int)((now-lastGame)/1000));
        lastGame=now;
        if(!viewer || modes[stage].equals("idle") || !LiveView.fresh()
                || LiveView.transitioning() || orbit()!=RemoteOrbit.active() || LiveView.received==lastToken)return;
        lastToken=LiveView.received;
        if(film!=null)film.record(mc,stage,modes[stage],elapsed-WARM,Util.getMeasuringTimeMs()-lastToken);
        latency.add((int)(Util.getMeasuringTimeMs()-lastToken));
        yaws.add(LiveView.remoteYaw);
        switch(LiveView.streamWidth()){
            case 640->full++;case 480->medium++;case 384->compact++;case 320->tiny++;
        }
        if(lastDisplay!=0)gaps.add((int)((now-lastDisplay)/1000));
        lastDisplay=now;
    }
    private static int percentile(List<Integer> values,double p){
        if(values.isEmpty())return 0;
        Collections.sort(values);
        return values.get((int)Math.ceil(values.size()*p)-1);
    }
    private void closeSample(){
        double seconds=MEASURE/1000d;
        String line=String.format(Locale.ROOT,"%s,%.2f,%.2f,%d,%.1f,%d,%.2f,%.2f,%.2f,%.2f,%.2f,%.3f,%.2f,%d,%d,%d,%d,%d,%d,%d%n",
                modes[stage],rendered/seconds,latency.size()/seconds,latency.size(),
                latency.stream().mapToInt(i->i).average().orElse(0),percentile(latency,.95),
                percentile(gaps,.5)/1e3,percentile(gaps,.95)/1e3,percentile(gaps,.99)/1e3,
                percentile(gaps,1)/1e3,percentile(game,.95)/1e3,(traffic.sum()-bytesAt)*8e-6/seconds,
                (packets.sum()-packetsAt)/seconds,yaws.size(),full,medium,compact,tiny,still?repeats.sum()-repeatsAt:-1,firstLive);
        System.out.print("[Blick metrics] "+line);
        result.append(line);
        if(viewer && !modes[stage].equals("idle") && (latency.size()<12 || !still && yaws.size()<10))
            throw new AssertionError("No advancing pictures "+line);
        firstLive=-1;rendered=full=medium=compact=tiny=0;lastGame=lastDisplay=lastToken=0;
        latency.clear();gaps.clear();game.clear();yaws.clear();
    }
}
