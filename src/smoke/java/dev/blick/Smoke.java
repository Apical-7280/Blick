package dev.blick;

import java.nio.file.*;
import java.net.*;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.block.Blocks;
import net.minecraft.client.*;
import net.minecraft.client.gui.screen.*;
import net.minecraft.client.network.*;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.item.*;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.resource.DataConfiguration;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import net.minecraft.world.*;
import net.minecraft.world.gen.*;
import net.minecraft.world.level.LevelInfo;

// This initializer is present only in the opt-in test clients.
public final class Smoke implements ClientModInitializer {
    private final boolean host="Host".equals(System.getProperty("blick.smoke.role"));
    private final Path dir=Path.of(System.getProperty("blick.smoke.dir"));
    private final ReconnectProbe reconnect="reconnect".equals(System.getProperty("blick.smoke.bench"))
            ?new ReconnectProbe(host,dir):null;
    private final PerfProbe benchmark=reconnect==null?PerfProbe.create(host):null;
    private int phase,ticks,hurtStep;
    private final boolean third=Boolean.getBoolean("blick.smoke.third");
    private final boolean scout="Scout".equals(System.getProperty("blick.smoke.role"));
    private final java.util.Set<String> heard=new java.util.HashSet<>();
    private UUID scoutId;
    private boolean blending;
    private int walking;
    private int guestRow;
    private BlockPos excluded;
    private int recorded,guestFrames,gifFrames;
    private int observedStages;
    private int originalKind;
    private int concurrentStart;
    private boolean restoredPlank;
    private final java.util.concurrent.ExecutorService writer=new java.util.concurrent.ThreadPoolExecutor(
            2,2,0,java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.ArrayBlockingQueue<>(10),
            task->{Thread t=new Thread(task,"Blick test video");t.setDaemon(true);return t;},
            new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());
    private void videoShot(MinecraftClient mc,String file){
        var frame=ScreenshotRecorder.takeScreenshot(mc.getFramebuffer());
        writer.execute(()->{
            try(frame){frame.writeTo(dir.resolve(file+".png"));}
            catch(Exception error){mark("FAIL-host",error.toString());}
        });
    }
    private final boolean record=Boolean.getBoolean("blick.smoke.record");
    private final StringBuilder soundtrack=new StringBuilder(),timeline=new StringBuilder();
    private void capture(MinecraftClient mc)throws Exception {
        if(!record || scout || mc.world==null || mc.player==null)return;
        if(host && phase>=3 && phase!=41){
            mc.getToastManager().clear();
            mc.inGameHud.getChatHud().clear(false);
            timeline.append(recorded).append(' ').append(phase).append('\n');
            videoShot(mc,String.format(java.util.Locale.ROOT,"video-%04d",recorded++));
        } else if(!host && has("gif-guest") && gifFrames<55){
            mc.getToastManager().clear();mc.inGameHud.getChatHud().clear(false);
            videoShot(mc,String.format(java.util.Locale.ROOT,"gif-%04d",gifFrames++));
        } else if(!host && (activeBubbleCount()>0 || guestFrames>0) && guestFrames<68){
            mc.getToastManager().clear();mc.inGameHud.getChatHud().clear(false);
            videoShot(mc,String.format(java.util.Locale.ROOT,"emoji-%04d",guestFrames++));
        }
    }
    private void command(MinecraftClient mc,String args)throws Exception{
        var dispatcher=net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.getActiveDispatcher();
        var source=(net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource)mc.getNetworkHandler().getCommandSource();
        if(dispatcher.execute("blick "+args,source)!=1)throw new AssertionError(args);
    }
    private void checkSounds(MinecraftClient mc)throws Exception{
        if(Feedback.CUES.length!=Wire.NAMES.length+3)throw new AssertionError("missing cues");
        for(String cue:Feedback.CUES){
            var sound=mc.getSoundManager().get(new net.minecraft.util.Identifier("blick",cue));
            if(sound==null || sound.getWeight()!=1 || sound.getSubtitle()==null)throw new AssertionError(cue);
        }
        mc.getSoundManager().registerListener((instance,set)->{
            if(instance.getId().getNamespace().equals("blick")){
                heard.add(instance.getId().getPath());
                if(recorded>0)soundtrack.append(recorded).append(' ').append(instance.getId().getPath()).append('\n');
            }
        });
        command(mc,"alerts off");
        command(mc,"motion reduced");
        if(Feedback.alerts || !Feedback.reducedMotion)throw new AssertionError("client preferences");
        command(mc,"alerts on");
        command(mc,"motion full");
        command(mc,"volume 0");
        command(mc,"preview 6");
        if(heard.contains("need_vision"))throw new AssertionError("mute failed");
        command(mc,"volume 65");
        command(mc,"preview 6");
        mark("audio-assets","16 registered sound sets with subtitles, commands checked");
    }
    private void checkHealth(MinecraftClient mc)throws Exception{
        long elapsed=net.minecraft.util.Util.getMeasuringTimeMs()-begin;
        if(hurtStep==0 && elapsed>900 || hurtStep==1 && elapsed>2400){
            float hp=hurtStep++==0?15:5;
            var server=mc.getServer();
            server.execute(()->server.getPlayerManager().getPlayer(guestId).setHealth(hp));
        }
        if(elapsed>1450 && elapsed<2400 && !has("hurt.png"))shot(mc,"hurt");
        if(elapsed>2900 && !has("critical.png")){
            shot(mc,"critical");
            var f=AllyAlerts.class.getDeclaredField("active");f.setAccessible(true);
            var alerts=(java.util.Map<?,?>)f.get(null);
            if(alerts.size()!=1 || !alerts.containsKey(guestId))throw new AssertionError("health alert "+alerts);
            mark("health",alerts.toString());
            mark("played",heard.toString());
        }
    }
    private long lastToken,begin;
    private int frames;
    private long totalLatency;
    private float minYaw=360,maxYaw=-360;
    private BlockPos remoteMapPos;
    private final java.util.Map<BlockPos,net.minecraft.block.BlockState> targetFloor=new java.util.HashMap<>();
    private int orbitFrames;
    private int peerStage;
    private int buildStage;
    private float initialOrbit;
    private long orbitStart,orbitToken,orbitLatency;
    private int stepAt;
    private void observeFrames() {
        if((phase>=101 && phase<=103 || phase>=150 && phase<=154 || phase==126)
                && LiveView.fresh() && LiveView.received!=orbitToken && RemoteOrbit.active()){
            long now=net.minecraft.util.Util.getMeasuringTimeMs();
            if(orbitStart==0)orbitStart=now;
            orbitFrames++;orbitToken=LiveView.received;orbitLatency+=now-orbitToken;
        }
        if (phase!=9 || !LiveView.fresh() || LiveView.received==lastToken || LiveView.remoteEye.x<3990) return;
        long now=net.minecraft.util.Util.getMeasuringTimeMs();
        if(begin==0) begin=now;
        lastToken=LiveView.received;
        frames++;
        minYaw=Math.min(minYaw,LiveView.remoteYaw);
        maxYaw=Math.max(maxYaw,LiveView.remoteYaw);
        totalLatency+=now-lastToken;
    }
    private final boolean mini=net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("xaerominimap");
    private BlockPos mapPing;
    private UUID guestId;
    private BlockPos first=new BlockPos(0,73,3),second=first.south();
    private boolean done,started;
    private final long deadline=System.currentTimeMillis()+320_000;
    private String lastScreen="";
    @Override public void onInitializeClient(){
        if(record){
            Path game=net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
            Path options=game.resolve("options.txt");
            if(game.startsWith(dir.toAbsolutePath().normalize()) && !Files.exists(options)){
                try{Files.writeString(options,"version:3465\nlang:zh_cn\nguiScale:2\ntutorialStep:none\npauseOnLostFocus:false\n",StandardOpenOption.CREATE_NEW);}
                catch(java.io.IOException problem){throw new IllegalStateException(problem);}
            }
        }
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register((ctx,delta)->{
            if(benchmark!=null)benchmark.frame();else observeFrames();
        });
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            if(done)return;
            try {capture(mc);step(mc);} catch(Throwable ex){ex.printStackTrace();mark("FAIL-"+(host?"host":"guest"),ex.toString());done=true;mc.scheduleStop();}
        });
    }
    private void mark(String file,String content){try{Files.writeString(dir.resolve(file),content);}catch(Exception e){throw new RuntimeException(e);}}
    private static void holdView(MinecraftClient mc,boolean down){
        for(var key:mc.options.allKeys)if(key.getTranslationKey().equals("key.blick.observe"))key.setPressed(down);
    }
    // A hidden GLFW window never receives the focus event that normally locks the
    // game cursor. Reproduce only that client event before holding the attack key.
    private boolean startDig(MinecraftClient mc){
        if(hidden && !mc.mouse.isCursorLocked()){
            boolean focused=mc.isWindowFocused();
            mc.onWindowFocusChanged(true);
            try{mc.mouse.lockCursor();}finally{mc.onWindowFocusChanged(focused);}
            holdView(mc,true);
            // Vanilla guards against accidental attacks on focus. Allow a released
            // input tick to clear that guard before the simulated mouse press.
            mc.options.attackKey.setPressed(false);
            return false;
        }
        if(!mc.mouse.isCursorLocked())throw new AssertionError("Cannot hold attack with an unlocked cursor");
        mc.options.attackKey.setPressed(true);
        return true;
    }
    private void sharedView(MinecraftClient mc)throws Exception{
        if(!third || !has("dual-start"))return;
        if(!scout){
            if(peerStage==0){
                Feedback.orbitRate=60;OrbitPass.offer();
                mark("dual-ready","60 fps");peerStage=1;
            }else if(peerStage==1 && has("dual-close")){
                Feedback.orbitRate=0;OrbitPass.offer();peerStage=2;
            }else if(peerStage==2 && has("dual-open")){
                Feedback.orbitRate=60;OrbitPass.offer();
                mark("dual-reopened","60 fps");peerStage=3;
            }
            return;
        }
        if(peerStage==0 && has("dual-ready")){
            var entry=mc.getNetworkHandler().getPlayerList().stream().filter(e->e.getProfile().getName().equals("Guest")).findFirst();
            if(entry.isEmpty() || !Party.allowed(mc,entry.get().getProfile().getId()))return;
            Feedback.bandwidth=4;
            LiveView.selected=entry.get().getProfile().getId();holdView(mc,true);peerStage=5;stepAt=ticks;
        }else if(peerStage==5 && LiveView.fresh() && ticks-stepAt>36){
            if(LiveView.streamWidth()!=384)throw new AssertionError("Shared FPP exceeded Scout's network setting");
            mark("dual-metered",LiveView.stats());peerStage=6;
        }else if(peerStage==6 && has("dual-shared")){
            Feedback.bandwidth=0;mark("dual-unlimited","restore full quality");peerStage=7;
        }else if(peerStage==7 && has("dual-orbit")){
            if(LiveView.streamWidth()!=640)throw new AssertionError("Scout resolution did not recover");
            peerStage=1;stepAt=ticks;
        }else if(peerStage==1 && LiveView.fresh() && ticks-stepAt>20 && !LiveView.transitioning()){
            if(LiveView.remoteEye.x<3990 || Math.abs(LiveView.remoteEye.z-.5)>.3 || Math.abs(LiveView.remoteFov-66)<.02)throw new AssertionError("orbit crossed into FPP");
            shot(mc,"scout-fpp");mark("dual-fpp","simultaneous regular stream");
            RemoteOrbit.set(mc,new OrbitPose(-180,23,3.7f));peerStage=2;stepAt=ticks;
        }else if(peerStage==2 && LiveView.fresh() && ticks-stepAt>20 && !LiveView.transitioning()){
            if(!RemoteOrbit.active() || LiveView.remoteEye.z<3 || Math.abs(LiveView.remoteYaw+180)>1)throw new AssertionError("wrong Scout orbit "+LiveView.remoteEye);
            shot(mc,"scout-orbit");mark("dual-scout","front orbit "+LiveView.remoteEye);peerStage=3;
        }else if(peerStage==3 && has("dual-close") && !RemoteOrbit.active() && LiveView.fresh() && !LiveView.transitioning()){
            if(Math.abs(LiveView.remoteEye.z-.5)>.3)throw new AssertionError("scout didn't fall back");
            holdView(mc,false);mark("dual-left","fallback and release");peerStage=4;
        }
    }
    private boolean has(String file){return Files.exists(dir.resolve(file));}
    private void place(MinecraftClient mc,int slot,BlockPos base){
        mc.player.getInventory().selectedSlot=slot;
        var hit=block(mc);
        if(!hit.getBlockPos().equals(base) || hit.getSide()!=Direction.UP)
            throw new AssertionError("builder not aiming at "+base+": "+hit);
        if(!mc.interactionManager.interactBlock(mc.player,Hand.MAIN_HAND,hit).isAccepted())
            throw new AssertionError("failed placing above "+base);
        mc.player.swingHand(Hand.MAIN_HAND);
    }
    private void buildOnPier(MinecraftClient mc)throws Exception{
        var post=Pier.POST;
        mc.player.setYaw(0);
        if(buildStage==0){
            mc.player.setPitch(28);mc.player.getInventory().selectedSlot=2;
            buildStage++;stepAt=ticks;
        }else if(buildStage==1 && ticks-stepAt>=10){
            place(mc,2,post.down());buildStage++;stepAt=ticks;
        }else if(buildStage==2 && ticks-stepAt>=10 && mc.world.getBlockState(post).isOf(Blocks.GOLD_BLOCK)){
            mc.player.setPitch(11.5f);mc.player.getInventory().selectedSlot=3;
            buildStage++;stepAt=ticks;
        }else if(buildStage==3 && ticks-stepAt>=10){
            place(mc,3,post);buildStage++;stepAt=ticks;
        }else if(buildStage==4 && ticks-stepAt>=10 && mc.world.getBlockState(post.up()).isOf(Blocks.LANTERN)){
            shot(mc,"source-built");mark("source-built","real placement");buildStage++;stepAt=ticks;
        }else if(buildStage==5 && has("remove-post")){
            mc.player.setPitch(28);mc.player.getInventory().selectedSlot=0;
            var hit=block(mc);
            if(!hit.getBlockPos().equals(post))throw new AssertionError("wrong post "+hit);
            mc.interactionManager.attackBlock(post,hit.getSide());mc.player.swingHand(Hand.MAIN_HAND);
            buildStage++;stepAt=ticks;
        }else if(buildStage==6 && ticks-stepAt>=10 && mc.world.getBlockState(post).isAir() && mc.world.getBlockState(post.up()).isAir()){
            mc.player.setPitch(32);mark("post-removed","real break");buildStage++;
        }
    }
    private boolean hidden;
    private void step(MinecraftClient mc) throws Exception {
        if(!hidden && Boolean.getBoolean("blick.smoke.hidden")){
            org.lwjgl.glfw.GLFW.glfwHideWindow(mc.getWindow().getHandle());hidden=true;
        }
        if(System.currentTimeMillis()>deadline)throw new AssertionError("Timed out in phase "+phase);
        if(has("FAIL-guest")||has("FAIL-host")||has("finished")){done=true;mc.scheduleStop();return;}
        mc.options.pauseOnLostFocus=false;
        mc.options.getMaxFps().setValue(reconnect!=null?160:benchmark==null?60:benchmark.fps);
        if((benchmark!=null || reconnect!=null) && mc.options.getEnableVsync().getValue())mc.options.getEnableVsync().setValue(false);
        if(!started && mc.getOverlay()==null && mc.currentScreen!=null){
            if(!host && (!has("port") || scout && !has("invite")))return;
            started=true;
            mc.options.tutorialStep=net.minecraft.client.tutorial.TutorialStep.NONE;
            mc.options.getViewDistance().setValue(Boolean.getBoolean("blick.smoke.hd")?10:4);
            mc.options.getSimulationDistance().setValue(5);
            if(host) {
                var info=new LevelInfo("Blick QA",GameMode.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),DataConfiguration.SAFE_MODE);
                mc.createIntegratedServerLoader().createAndStart("smoke-"+System.currentTimeMillis(),info,new GeneratorOptions(42L,false,false),
                        r->r.get(RegistryKeys.WORLD_PRESET).get(WorldPresets.FLAT).createDimensionsRegistryHolder());
            } else {
                String addr="127.0.0.1:"+Files.readString(dir.resolve("port"));
                ConnectScreen.connect(new TitleScreen(),mc,ServerAddress.parse(addr),new ServerInfo("local test",addr,false),false);
            }
        }
        String screen=mc.currentScreen==null?"world":mc.currentScreen.getClass().getSimpleName();
        if(!screen.equals(lastScreen)){System.out.println("[Blick test] "+screen);lastScreen=screen;}
        if(reconnect!=null && (!host || phase>0)){reconnect.tick(mc);return;}
        if(mc.player==null || mc.world==null)return;
        if(mc.currentScreen instanceof GameMenuScreen)mc.setScreen(null);
        if(benchmark!=null && (!host || phase>0)){benchmark.tick(mc,dir);return;}
        if(host && phase==9 && begin>0)checkHealth(mc);
        if(host && phase==43 && LiveView.transitioning()){
            if(BlickClient.target(mc)!=null)throw new AssertionError("stale aim");
            if(LiveView.fresh() && LiveView.remoteEye.x< -3990){
                if(blending && !has("switch.png"))shot(mc,"switch");
                blending=true;
            }
        }
        // Drag the map once per frame tick so the recording follows the cursor smoothly.
        if(++ticks%5!=0 && phase!=161 && phase!=181 && phase!=152)return;
        if(!host){
            sharedView(mc);
            if(!scout && has("guide-start") && !has("guide")){
                if(!has("guide-listening")){
                    BlickClient.pings.clear();
                    mark("guide-listening","watch for accidental pings");
                }else if(!BlickClient.pings.isEmpty())throw new AssertionError("practice signal reached Guest");
                else if(has("guide-done"))mark("guide-clear","no incoming pings");
            }
            if(!scout && has("build-post") && !has("post-removed"))buildOnPier(mc);
            else if(mc.player.getX()>3990 && LiveView.casting) {
                if(OrbitPass.currentViewer()!=null && !has("broadcaster.png")){
                    if(mc.gameRenderer.getCamera().isThirdPerson() || mc.gameRenderer.getCamera().getPos().distanceTo(mc.player.getEyePos())>.3
                            || !mc.options.getPerspective().isFirstPerson())throw new AssertionError("orbit moved broadcaster");
                    shot(mc,"broadcaster");
                }
                boolean fixed=has("hold-still") && !has("turn-again") || has("align-xaero") && !has("xaero-picked");
                mc.player.setYaw(fixed?0:(float)(12*Math.sin(ticks*.11)));
                mc.player.getInventory().selectedSlot=(ticks/20)%2;
                if (ticks%20==0) mc.player.swingHand(Hand.MAIN_HAND);
            }
            if(!scout && has("ask") && !has("answered") && Party.incoming(mc)!=null && Party.incoming(mc).type()==4){
                press(mc,73,true);press(mc,73,false);
                mark("answered","I");
            }
            if(!scout && has("request-help") && !has("coming") && Party.incoming(mc)!=null && Party.incoming(mc).type()==9){
                Party.reply(mc,true);mark("coming","on my way");
            }
            if(has("route-start")){
                for(var e:mc.getNetworkHandler().getPlayerList())if(e.getProfile().getName().equals("Host") && Atlas.hasRoute(e.getProfile().getId())){
                    if(scout)throw new AssertionError("route leaked");
                    mark("route-guest","received");
                }
                if(scout && (Atlas.next(null)!=null || BlickClient.pings.stream().anyMatch(p->p.target()!=null)))throw new AssertionError("tracking leaked");
            }
            if(scout && has("separate") && Party.size()==0 && !LiveView.casting)mark("isolated","no peers or cast");
            if(!BlickClient.pings.isEmpty())mark("guest-ping","received");
            if(!has("guest-emote") && activeBubbleCount()>0){
                var f=Emotes.class.getDeclaredField("bubbles");f.setAccessible(true);
                Object bubble=((java.util.Map<?,?>)f.get(null)).values().iterator().next();
                var frames=bubble.getClass().getDeclaredMethod("frames");frames.setAccessible(true);
                if((int)frames.invoke(bubble)!=4)throw new AssertionError("expected 4 animation frames");
                mark("guest-emote","received animated custom sprite, four frames");stepAt=ticks;
            }
            if(!scout && has("gif-sent") && !has("gif-guest") && activeBubbleCount()>0){
                var f=Emotes.class.getDeclaredField("bubbles");f.setAccessible(true);
                Object bubble=((java.util.Map<?,?>)f.get(null)).values().iterator().next();
                var frames=bubble.getClass().getDeclaredMethod("frames");frames.setAccessible(true);
                if((int)frames.invoke(bubble)==6){
                    mark("gif-guest","received six GIF frames from Host");stepAt=ticks;
                }
            }
            if(!scout && has("gif-guest") && !has("gif-bubble.png") && ticks-stepAt>=12)shot(mc,"gif-bubble");
            if(!scout && has("use-favorite") && !has("favorite-received") && activeBubbleCount()>0){
                var f=Emotes.class.getDeclaredField("bubbles");f.setAccessible(true);
                var b=((java.util.Map<?,?>)f.get(null)).values().iterator().next();
                var getter=b.getClass().getDeclaredMethod("frames");getter.setAccessible(true);
                if((int)getter.invoke(b)==4)mark("favorite-received","received four-frame PNG from favorite sector 2");
            }
            if(has("guest-emote") && !has("bubble.png") && ticks-stepAt>=5 && !scout){
                shot(mc,"bubble");
                var picture=javax.imageio.ImageIO.read(dir.resolve("bubble.png").toFile());
                int visible=0,cx=picture.getWidth()/2,cy=picture.getHeight()/2;
                for(int x=cx-38;x<cx+38;x++)for(int y=cy-54;y<cy+14;y++){
                    var color=new java.awt.Color(picture.getRGB(x,y));
                    if(color.getGreen()>170 && color.getGreen()>color.getRed()+55 && color.getGreen()>color.getBlue()+45)visible++;
                }
                if(visible<24)throw new AssertionError("missing or dark custom emote pixels: "+visible);
                mark("visible-emote",visible+" green sprite pixels above Host");
            }
            return;
        }
        var server=mc.getServer();
        if(phase==0){
            phase++;
            server.execute(()->{
                try{
                    int port;
                    try(var probe=new ServerSocket(0,1,InetAddress.getLoopbackAddress())){port=probe.getLocalPort();}
                    server.setOnlineMode(false);server.getNetworkIo().bind(InetAddress.getLoopbackAddress(),port);
                    // Match open-to-LAN pause semantics while keeping the listener loopback-only.
                    var lan=net.minecraft.server.integrated.IntegratedServer.class.getDeclaredField(gameField("class_1132","field_5522","I"));
                    lan.setAccessible(true);lan.setInt(server,port);
                    mark("port",Integer.toString(port));
                } catch(Exception e){mark("FAIL-host",e.toString());}
            });return;
        }
        if(phase==1 && mc.getNetworkHandler().getPlayerList().size()>1){
            checkSounds(mc);
            guestId=mc.getNetworkHandler().getPlayerList().stream().map(e->e.getProfile().getId()).filter(id->!id.equals(mc.player.getUuid())).findFirst().orElseThrow();
            phase++;
            server.execute(()->{
                server.getGameRules().get(GameRules.NATURAL_REGENERATION).set(false,server);
                var w=server.getOverworld();var me=server.getPlayerManager().getPlayer(mc.player.getUuid());
                var other=server.getPlayerManager().getPlayer(guestId);
                w.setTimeOfDay(10500);
                for(int x=-7;x<=16;x++)for(int z=-7;z<=13;z++){
                    var p=new BlockPos(x,71,z);
                    boolean edge=x==-7 || x==16 || z==-7 || z==13;
                    var floor=edge?Blocks.DEEPSLATE_TILES:x%6==4 || z==7?Blocks.DARK_OAK_PLANKS:
                            x>11 || x< -3 || z< -3 || z>9?Blocks.MOSS_BLOCK:Blocks.SPRUCE_PLANKS;
                    w.setBlockState(p,floor.getDefaultState());
                    if(edge){
                        if((x+z)%4==0){
                            w.setBlockState(p.up(),Blocks.STONE_BRICKS.getDefaultState());
                            w.setBlockState(p.up(2),Blocks.LANTERN.getDefaultState());
                        }else w.setBlockState(p.up(),Blocks.DARK_OAK_FENCE.getDefaultState());
                    }else if((x==14 || x==-5) && (z==-4 || z==3 || z==10)){
                        for(int j=1;j<=4;j++)w.setBlockState(p.up(j),Blocks.CHERRY_LOG.getDefaultState());
                        for(int j=3;j<=6;j++)for(int i=-2;i<=2;i++)for(int k=-2;k<=2;k++)
                            if(i*i+k*k<=6-(j-4)*(j-4))w.setBlockState(p.add(i,j,k),Blocks.CHERRY_LEAVES.getDefaultState());
                    }
                }
                w.setBlockState(second.south(),Blocks.STONE.getDefaultState());
                me.getInventory().setStack(1,new ItemStack(Items.TORCH,32));
                w.setBlockState(first,Blocks.STONE.getDefaultState());w.setBlockState(second,Blocks.STONE.getDefaultState());
                me.teleport(w,.5,72,.5,0,0);other.teleport(w,8.5,72,2.5,104,-7);
                me.getInventory().setStack(0,new ItemStack(Items.OAK_PLANKS,32));me.currentScreenHandler.sendContentUpdates();
            });return;
        }
        if(phase==2 && Party.allowed(mc,guestId) && mc.world.getPlayerByUuid(guestId)!=null && mc.world.getBlockState(first).isOf(Blocks.STONE)){
            LiveView.selected=guestId;
            for(var key:mc.options.allKeys)if(key.getTranslationKey().equals("key.blick.observe"))key.setPressed(true);
            phase++;return;
        }
        if(phase==3 && LiveView.near(mc)!=null && mc.gameRenderer.getCamera().getPos().distanceTo(mc.player.getEyePos())>4){
            mark("near","camera separated from body");
            press(mc,342,true);phase=90;stepAt=ticks;return;
        }
        if(phase==90 && ticks-stepAt>=10){
            if(!(mc.currentScreen instanceof OrbitEditor ui))throw new AssertionError("missing orbit editor");
            shot(mc,"follow");
            ui.mouseDragged(210,120,0,28,-4);ui.mouseScrolled(210,120,1);
            phase=91;stepAt=ticks;return;
        }
        if(phase==91 && mc.currentScreen instanceof OrbitEditor ui){
            ui.mouseDragged(275,120,0,28,ticks-stepAt==5?-4:0);
            if(ticks-stepAt<30)return;
            ui.mouseScrolled(275,120,1);
            phase=92;stepAt=ticks;return;
        }
        if(phase==92 && ticks-stepAt>=20 && mc.currentScreen instanceof OrbitEditor ui){
            if(!Lens.orbit || Lens.zoom(false)<1.2 || Math.abs(mc.player.getYaw())>1 || Math.abs(MathHelper.wrapDegrees(mc.gameRenderer.getCamera().getYaw()-Lens.yaw))>3)
                throw new AssertionError("orbit yaw or zoom");
            shot(mc,"orbit");
            press(mc,342,false);
            for(var key:mc.options.allKeys)if(key.getTranslationKey().equals("key.blick.observe"))key.setPressed(true);
            phase=93;stepAt=ticks;return;
        }
        if(phase==93 && ticks-stepAt>=12){
            if(!Lens.orbit || LiveView.near(mc)==null)throw new AssertionError("orbit did not persist");
            var hit=block(mc);
            if(!hit.getBlockPos().equals(first))throw new AssertionError("body ray "+hit.getBlockPos());
            mc.interactionManager.attackBlock(first,hit.getSide());phase=4;return;
        }
        if(phase==4 && mc.world.getBlockState(first).isAir()){
            var hit=block(mc);if(!hit.getBlockPos().equals(second))throw new AssertionError("second body ray");
            mc.interactionManager.interactBlock(mc.player,Hand.MAIN_HAND,hit);
            phase++;return;
        }
        if(phase==5 && mc.world.getBlockState(first).isOf(Blocks.OAK_PLANKS)){
            mark("local-blocks","broke stone and placed oak with camera detached");
            BlickClient.send(mc,first,0);
            var sprite=new java.awt.image.BufferedImage(8,8,java.awt.image.BufferedImage.TYPE_INT_ARGB);
            String[] icon={"  ####  "," #++++# ","#++====#","#=#==#=#","#=#==#=#","#======#"," #=##=# ","  ####  "};
            for(int y=0;y<8;y++)for(int x=0;x<8;x++)sprite.setRGB(x,y,switch(icon[y].charAt(x)){
                case '#' -> 0xff236259; case '+' -> 0xffddffbd; case '=' -> 0xff85e28c; default -> 0;});
            var input=dir.resolve("smoke.png");
            javax.imageio.ImageIO.write(sprite,"png",input.toFile());
            var strip=new java.awt.image.BufferedImage(32,8,java.awt.image.BufferedImage.TYPE_INT_ARGB);
            for(int frame=0;frame<4;frame++)for(int y=0;y<8;y++)for(int x=0;x<8;x++){
                int rgb=sprite.getRGB(x,y);
                if(frame==1 && y==3 && (x==2 || x==5))rgb=0xff85e28c;
                if(frame==2 && y==4 && (x==1 || x==6))rgb=0xffff9470;
                if(frame==3 && y==5 && (x==3 || x==4))rgb=0xff236259;
                strip.setRGB(frame*8+x,y,rgb);
            }
            var animated=dir.resolve("sprout.anim.png");
            javax.imageio.ImageIO.write(strip,"png",animated.toFile());
            var invalid=dir.resolve("bad.anim.png");
            javax.imageio.ImageIO.write(sprite,"png",invalid.toFile());
            try{Emotes.read(invalid);throw new AssertionError("invalid strip");}catch(java.io.IOException ok){}
            if(Emotes.read(input).length!=4096 || Emotes.read(animated).length!=4*4096 || Wire.validEmote(7*4096) || Wire.validEmote(4097))
                throw new AssertionError("frame validation");
            var picker=new EmotePicker();
            mc.setScreen(picker);picker.filesDragged(java.util.List.of(input,animated));
            mc.getToastManager().clear();
            picker.mouseScrolled(0,0,1);
            picker.keyPressed(262,0,0);
            stepAt=ticks;phase=24;return;
        }
        if(phase==24 && ticks-stepAt>=(record?28:5)){
            shot(mc,"emotes");
            mc.currentScreen.keyPressed(257,0,0);
            Emotes.reload();
            if(!Emotes.name(Emotes.selected()).equals("sprout.anim.png"))throw new AssertionError("custom PNG not selected");
            mc.setScreen(new EmotePicker());
            mc.currentScreen.keyPressed(263,0,0);
            mc.currentScreen.keyPressed(256,0,0);
            if(!Emotes.name(Emotes.selected()).equals("sprout.anim.png"))throw new AssertionError("cancel changed emote");
            press(mc,mini?75:66,true);phase=30;stepAt=ticks;return;
        }
        if(phase==30 && ticks-stepAt>=9){
            if(!(mc.currentScreen instanceof EmoteWheel))throw new AssertionError("emote key "+mc.currentScreen);
            mouse(mc,mc.currentScreen.width/2-55,mc.currentScreen.height/2-44);
            phase=31;stepAt=ticks;return;
        }
        if(phase==31 && ticks-stepAt>=(record?20:3)){
            shot(mc,"emote-wheel");
            press(mc,mini?75:66,false);
            if(!Emotes.name(Emotes.selected()).equals("sprout.anim.png"))throw new AssertionError("wheel replaced default");
            phase=6;return;
        }
        if(phase==6 && has("guest-ping") && has("guest-emote") && has("bubble.png")){
            for(var key:mc.options.allKeys)if(key.getTranslationKey().equals("key.blick.observe"))key.setPressed(false);
            Path gif=GifChecks.prepare(dir);
            var picker=new EmotePicker();mc.setScreen(picker);picker.filesDragged(java.util.List.of(gif));
            phase=170;stepAt=ticks;return;
        }
        if(phase==170 && ticks-stepAt>=35 && mc.currentScreen instanceof EmotePicker ui && !ui.importing()){
            shot(mc,"gif-preview");
            ui.keyPressed(70,0,0);ui.keyReleased(70,0,0);
            ui.mouseClicked(ui.width/2+36,ui.height/2+20,1);
            phase=175;stepAt=ticks;return;
        }
        if(phase==175 && ticks-stepAt>=17 && mc.currentScreen instanceof EmotePicker ui){
            shot(mc,"starred");ui.keyPressed(257,0,0);
            Emotes.reload();GifChecks.verify();
            if(!Emotes.favorites().equals(java.util.List.of("wish.anim.png","sprout.anim.png"))
                    || !java.util.Arrays.equals(Emotes.wheelOrder(),new int[]{8,7,0,1,2,3,4,5,6}))
                throw new AssertionError("wheel favorites "+Emotes.favorites());
            var cancel=new EmotePicker();mc.setScreen(cancel);cancel.keyPressed(70,0,0);cancel.keyPressed(256,0,0);
            Emotes.reload();
            if(Emotes.favorites().size()!=2)throw new AssertionError("Esc lost favorites");
            mark("gif","10 -> 6 frames, saved, alpha, partial disposal, rejected corrupt and oversize");
            phase=171;stepAt=ticks;return;
        }
        if(phase==171 && ticks-stepAt>=22 && mc.currentScreen==null){
            press(mc,mini?75:66,true);press(mc,mini?75:66,false);
            mark("gif-sent","tap");phase=172;stepAt=ticks;return;
        }
        if(phase==172 && ticks-stepAt>=55 && has("gif-guest") && has("gif-bubble.png")){
            press(mc,mini?75:66,true);phase=173;stepAt=ticks;return;
        }
        if(phase==173 && ticks-stepAt>=10 && mc.currentScreen instanceof EmoteWheel wheel){
            mouse(mc,wheel.width/2+54,wheel.height/2-54);
            phase=174;stepAt=ticks;return;
        }
        if(phase==174 && ticks-stepAt>=20){
            shot(mc,"favorite-wheel");press(mc,mini?75:66,false);
            if(!Emotes.name(Emotes.selected()).equals("wish.anim.png"))throw new AssertionError("favorite changed tap");
            mark("use-favorite","send second favorite");stepAt=ticks;phase=176;return;
        }
        if(phase==176 && ticks-stepAt>=15 && has("favorite-received")){
            mc.setScreen(new SightMap());phase=7;return;
        }
        if(phase==7 && mc.currentScreen instanceof SightMap sm){
            var field=SightMap.class.getDeclaredField("patches");field.setAccessible(true);
            if(((java.util.Map<?,?>)field.get(sm)).size()<2)return;
            var picks=SightMap.class.getDeclaredField("pick");picks.setAccessible(true);
            var visible=(java.util.Map<?,?>)picks.get(sm);
            if(visible.isEmpty())return;
            mapPing=(BlockPos)visible.values().iterator().next();
            try(var shot=ScreenshotRecorder.takeScreenshot(mc.getFramebuffer())){shot.writeTo(dir.resolve("map.png"));}
            var sx=SightMap.class.getDeclaredMethod("sx",int.class);
            var sy=SightMap.class.getDeclaredMethod("sy",int.class);
            sx.setAccessible(true);sy.setAccessible(true);
            double x=(int)sx.invoke(sm,mapPing.getX())+1, y=(int)sy.invoke(sm,mapPing.getZ())+1;
            sm.mouseClicked(x,y,0);sm.mouseReleased(x,y,0);
            phase=11;return;
        }
        if(phase==11 && BlickClient.pings.stream().anyMatch(p->p.type()==8 && p.pos().equals(mapPing))){
            mark("map","received both sight patches; clicked a rendered tile and got the server-approved ping");
            mc.setScreen(null);
            server.execute(()->{
                var w=server.getOverworld();
                new Pier(w).build();
                var guest=server.getPlayerManager().getPlayer(guestId);
                guest.getInventory().setStack(0,new ItemStack(Items.TORCH,32));
                guest.getInventory().setStack(1,new ItemStack(Items.OAK_PLANKS,32));
                guest.getInventory().setStack(2,new ItemStack(Items.GOLD_BLOCK,32));
                guest.getInventory().setStack(3,new ItemStack(Items.LANTERN,32));
                guest.currentScreenHandler.sendContentUpdates();
                guest.teleport(w,4000.5,72,.5,0,32);
            });phase=8;return;
        }
        if(phase==8 && mc.world.getPlayerByUuid(guestId)==null){
            for(var key:mc.options.allKeys)if(key.getTranslationKey().equals("key.blick.observe"))key.setPressed(true);
            phase++;return;
        }
        if(phase==9 && frames>0 && net.minecraft.util.Util.getMeasuringTimeMs()-begin>5100 && LiveView.fresh() && LiveView.remoteHit!=null){
            double fps=(frames-1)*1000.0/(net.minecraft.util.Util.getMeasuringTimeMs()-begin);
            if(maxYaw-minYaw<5 || fps<25 || fps>63)throw new AssertionError("remote motion missing "+fps);
            mark("stream",String.format(java.util.Locale.ROOT,"%d frames, %.1f fps, %d ms mean request to display",frames,fps,totalLatency/frames));
            if(!LiveView.insetActive() || mc.world.getBlockState(first).isAir())throw new AssertionError("inset/body missing");
            shot(mc,"remote");press(mc,342,true);
            stepAt=ticks;phase=100;return;
        }
        if(phase==100 && ticks-stepAt>=10){
            var editor=(InsetEditor)mc.currentScreen;
            var bar=editor.toolbar();
            editor.mouseClicked(bar.x()+90,bar.y()+10,0);
            if(!RemoteOrbit.active() || BlickClient.target(mc)!=null)throw new AssertionError("orbit toggle");
            stepAt=ticks;phase=101;return;
        }
        if(phase>=101 && phase<=103 && !RemoteOrbit.active())throw new AssertionError("orbit stopped "+RemoteOrbit.notice());
        if(phase==101 && ticks-stepAt>=28 && LiveView.fresh() && !LiveView.transitioning()){
            if(LiveView.remoteEye.z>-.5 || Math.abs(LiveView.remoteFov-66)>.02 || !has("broadcaster.png"))
                throw new AssertionError("orbit eye "+LiveView.remoteEye+" fov="+LiveView.remoteFov+" guest="+has("broadcaster.png"));
            shot(mc,"orbit-far");
            initialOrbit=RemoteOrbit.goal().yaw();
            RemoteOrbit.turn((-35-initialOrbit)/.8,0);
            press(mc,342,false);holdView(mc,true);
            server.execute(()->{
                var me=server.getPlayerManager().getPlayer(mc.player.getUuid());
                me.changeGameMode(GameMode.SURVIVAL);
                me.getInventory().setStack(2,new ItemStack(Items.WOODEN_PICKAXE));
                me.currentScreenHandler.sendContentUpdates();
                server.getOverworld().setBlockState(first,Blocks.COAL_ORE.getDefaultState());
            });
            stepAt=ticks;phase=150;return;
        }
        if(phase==150 && ticks-stepAt>=20 && LiveView.fresh()){
            if(mc.currentScreen!=null || mc.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL
                    || !mc.world.getBlockState(first).isOf(Blocks.COAL_ORE))throw new AssertionError("concurrent setup");
            mc.player.getInventory().selectedSlot=2;
            shot(mc,"pre-build");mark("build-post","use guest controls");stepAt=ticks;phase=151;return;
        }
        if(phase==151 && ticks-stepAt>=24 && concurrentStart==0){
            var hit=block(mc);
            if(!hit.getBlockPos().equals(first) || !mc.player.getMainHandStack().isOf(Items.WOODEN_PICKAXE))
                throw new AssertionError("wrong ore / pick for concurrent dig");
            if(!startDig(mc))return;
            if(!mc.interactionManager.attackBlock(first,hit.getSide()))throw new AssertionError("cannot mine ore");
            concurrentStart=ticks;
        }
        if(phase==151 && concurrentStart!=0 && has("source-built") && LiveView.fresh()){
            stepAt=ticks;phase=152;return;
        }
        if(phase==152){
            if(ticks-concurrentStart>110 || Lens.swapped || !RemoteOrbit.active())
                throw new AssertionError("lost simultaneous gameplay, stage "+BodyStatus.stage(mc)
                        +" locked="+mc.mouse.isCursorLocked()+" held="+mc.options.attackKey.isPressed()
                        +" orbit="+RemoteOrbit.active()+" swapped="+Lens.swapped);
            if(ticks-stepAt>=4 && LiveView.fresh() && BodyStatus.stage(mc)>=5 && !has("watch-build.png")){
                shot(mc,"watch-build");
                int change=goldPixels("watch-build")-goldPixels("pre-build");
                if(change<100)throw new AssertionError("gold post did not appear while mining, change="+change);
                mark("gold-gain","gold pixel gain "+change+" at mining stage "+BodyStatus.stage(mc));
            }
            if(mc.world.getBlockState(first).isAir() && !restoredPlank){
                mc.options.attackKey.setPressed(false);mc.player.getInventory().selectedSlot=0;
                var hit=block(mc);
                if(!has("gold-gain") || !hit.getBlockPos().equals(second)
                        || !mc.interactionManager.interactBlock(mc.player,Hand.MAIN_HAND,hit).isAccepted())
                    throw new AssertionError("survival replace plank during active orbit");
                mc.player.swingHand(Hand.MAIN_HAND);restoredPlank=true;
                stepAt=ticks;
            }
            // Client-side prediction runs before the local channel forwards the interaction to the server.
            if(restoredPlank && ticks-stepAt>=5 && (ticks-stepAt)%5==0 && !has("concurrent")){
                boolean lastAttempt=ticks-stepAt>=35;
                server.execute(()->{
                    var w=server.getOverworld();var me=server.getPlayerManager().getPlayer(mc.player.getUuid());
                    if(!w.getBlockState(Pier.POST).isOf(Blocks.GOLD_BLOCK) || !w.getBlockState(Pier.POST.up()).isOf(Blocks.LANTERN)
                            || !w.getBlockState(first).isOf(Blocks.OAK_PLANKS) || me.getInventory().getStack(0).getCount()!=31
                            || me.getInventory().getStack(2).getDamage()!=1){
                        if(lastAttempt)mark("FAIL-host","unexpected state: "+w.getBlockState(first)+" post="+w.getBlockState(Pier.POST)
                                +" top="+w.getBlockState(Pier.POST.up())+" wood="+me.getInventory().getStack(0)
                                +" wear="+me.getInventory().getStack(2).getDamage());
                    }else mark("concurrent","Guest built a gold lantern post while Host mined coal ore and placed planks 4000 blocks away in survival");
                });
            }
            if(restoredPlank && ticks-stepAt>=13 && has("concurrent") && LiveView.fresh()){
                shot(mc,"watch-placed");mark("remove-post","placement confirmed");
                server.execute(()->{
                    var me=server.getPlayerManager().getPlayer(mc.player.getUuid());
                    me.changeGameMode(GameMode.CREATIVE);
                    me.getInventory().setStack(2,ItemStack.EMPTY);
                    me.currentScreenHandler.sendContentUpdates();
                });
                stepAt=ticks;phase=153;
            }
            return;
        }
        if(phase==153 && ticks-stepAt>=25 && has("post-removed") && LiveView.fresh()){
            shot(mc,"watch-break");
            if(goldPixels("watch-build")-goldPixels("watch-break")<100)throw new AssertionError("gold post still in stream");
            mark("builder","guest placed gold + lantern and broke them, confirmed on stream");
            press(mc,342,true);
            RemoteOrbit.turn((initialOrbit+35)/.8,0);stepAt=ticks;phase=154;return;
        }
        if(phase==154 && ticks-stepAt>=12 && LiveView.fresh()){
            var editor=(InsetEditor)mc.currentScreen;
            editor.mouseClicked(155,110,0);editor.mouseScrolled(155,110,1);
            stepAt=ticks;phase=102;return;
        }
        if(phase==102 && mc.currentScreen instanceof InsetEditor editor){
            editor.mouseDragged(180,110,0,23,ticks-stepAt<=15?4:0);
            if(ticks-stepAt<45)return;
            editor.mouseReleased(240,110,0);
            stepAt=ticks;phase=103;return;
        }
        if(phase==103 && ticks-stepAt>=22 && LiveView.fresh()){
            if(LiveView.remoteEye.z<2 || Math.abs(MathHelper.wrapDegrees(LiveView.remoteYaw-RemoteOrbit.goal().yaw()))>4)
                throw new AssertionError("orbit did not rotate "+LiveView.remoteEye+" yaw="+LiveView.remoteYaw+" wanted "+RemoteOrbit.goal());
            shot(mc,"orbit-front");
            if(BlickClient.target(mc)==null || BlickClient.target(mc).getX()<3990)throw new AssertionError("orbit missing aim");
            var target=BlickClient.target(mc);
            mark("orbit-stream",String.format(java.util.Locale.ROOT,"%d frames, %.1f fps, %d ms mean request to display; target %s",
                    orbitFrames,(orbitFrames-1)*1000.0/(net.minecraft.util.Util.getMeasuringTimeMs()-orbitStart),orbitLatency/Math.max(1,orbitFrames),target));
            server.execute(()->{
                var world=server.getOverworld();
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
                    var pos=target.add(dx,0,dz);
                    targetFloor.put(pos,world.getBlockState(pos));world.setBlockState(pos,Blocks.LIME_CONCRETE.getDefaultState());
                }
            });
            Feedback.bandwidth=4;
            phase=108;stepAt=ticks;return;
        }
        if(phase==108 && ticks-stepAt>=22 && LiveView.fresh()){
            if(LiveView.streamWidth()!=384)throw new AssertionError("compact profile did not apply");
            shot(mc,"orbit-calibration");
            var pic=javax.imageio.ImageIO.read(dir.resolve("orbit-calibration.png").toFile());
            int matches=0;
            for(int dx=-4;dx<=4;dx++)for(int dy=-4;dy<=4;dy++){
                var c=new java.awt.Color(pic.getRGB(pic.getWidth()/2+dx,pic.getHeight()/2+dy));
                if(c.getGreen()>c.getRed()+25 && c.getGreen()>c.getBlue()+30)matches++;
            }
            if(matches<35)throw new AssertionError("reticle does not see targeted green block "+matches);
            mark("calibration",matches+" green pixels / 81 inside the reticle");
            server.execute(()->targetFloor.forEach((p,s)->server.getOverworld().setBlockState(p,s)));
            phase=109;stepAt=ticks;return;
        }
        if(phase==109 && ticks-stepAt>=12){
            BlickClient.pings.clear();
            aimAt(mc,new BlockPos(4001,71,0));
            press(mc,71,true);press(mc,71,false);
            phase=130;stepAt=ticks;return;
        }
        if(phase==130 && ticks-stepAt>=15){
            shot(mc,"orbit-pointer");
            if(BlickClient.pings.stream().noneMatch(p->p.type()==8 && p.pos().equals(new BlockPos(4001,71,0))))
                throw new AssertionError("off-center orbit pick "+BlickClient.pings);
            mark("pointer-orbit","off-center 4001 71 0 on 384x216");
            Feedback.bandwidth=8;
            BlickClient.pings.clear();
            press(mc,342,false);
            for(var key:mc.options.allKeys)if(key.getTranslationKey().equals("key.blick.observe"))key.setPressed(true);
            stepAt=ticks;phase=104;return;
        }
        if(phase==104 && ticks-stepAt>=10 && LiveView.fresh()){
            if(LiveView.streamWidth()!=480)throw new AssertionError("medium profile did not apply");
            if(!RemoteOrbit.active() || !block(mc).getBlockPos().equals(first))throw new AssertionError("lost orbit or local hit");
            press(mc,71,true);press(mc,71,false);
            stepAt=ticks;phase=105;return;
        }
        if(phase==105 && ticks-stepAt>=10 && BlickClient.pings.stream().anyMatch(p->p.pos().getX()>3990 && p.type()==8)){
            Feedback.bandwidth=0;
            mark("resizing","full to 384x216 off-axis pick to 480x270 center ping to full");
            shot(mc,"orbit-aim");BlickClient.pings.clear();
            press(mc,342,true);stepAt=ticks;phase=106;return;
        }
        if(phase==106 && ticks-stepAt>=5 && mc.currentScreen instanceof InsetEditor editor){
            editor.mouseClicked(50,100,1);press(mc,342,false);
            for(var key:mc.options.allKeys)if(key.getTranslationKey().equals("key.blick.observe"))key.setPressed(true);
            if(RemoteOrbit.active())throw new AssertionError("failed to restore first person");
            stepAt=ticks;phase=107;return;
        }
        if(phase==107 && ticks-stepAt>=12 && LiveView.fresh() && !LiveView.transitioning()){
            if(Math.abs(LiveView.remoteEye.z-.5)>.4 || LiveView.remoteHit==null)throw new AssertionError("stale orbit frame");
            mark("orbit","4000 blocks: real third person, body independent, drag, zoom, certified ping and first-person return");
            press(mc,61,true);stepAt=ticks;phase=94;return;
        }
        if(phase==94 && ticks-stepAt>=5){
            press(mc,61,false);stepAt=ticks;phase=95;return;
        }
        if(phase==95 && ticks-stepAt>=18 && LiveView.fresh()){
            if(Lens.zoom(true)<1.4 || BlickClient.target(mc)==null || BlickClient.target(mc).getX()<=3990)throw new AssertionError("zoom sight");
            shot(mc,"zoom");press(mc,92,true);press(mc,92,false);
            stepAt=ticks;phase=96;return;
        }
        if(phase==96 && ticks-stepAt>=26 && LiveView.fresh()){
            if(!Lens.swapped || LiveView.hideBodyCrosshair() || !first.equals(BlickClient.target(mc)))throw new AssertionError("wrong local aim when swapped "+BlickClient.target(mc));
            shot(mc,"swapped");
            var hit=block(mc);mc.interactionManager.attackBlock(hit.getBlockPos(),hit.getSide());
            press(mc,45,true);stepAt=ticks;phase=97;return;
        }
        if(phase==97 && ticks-stepAt>=10){
            press(mc,45,false);
            if(!mc.world.getBlockState(first).isAir())throw new AssertionError("block unchanged after swap");
            press(mc,92,true);press(mc,92,false);stepAt=ticks;phase=98;return;
        }
        if(phase==98 && ticks-stepAt>=16 && LiveView.fresh() && LiveView.remoteHit!=null){
            if(Lens.swapped || !LiveView.hideBodyCrosshair() || Lens.zoom(true)>1.05)throw new AssertionError("view not restored");
            mark("lens","near orbit, restored input, zoom, swap, mine, reset, return to remote point");
            BlickClient.send(mc,BlickClient.target(mc),4);
            phase=10;return;
        }
        if(phase==10 && mc.world.getBlockState(first).isAir() && BlickClient.pings.stream().anyMatch(p->p.pos().getX()>3990)){
            server.execute(()->{
                var me=server.getPlayerManager().getPlayer(mc.player.getUuid());
                me.changeGameMode(GameMode.SURVIVAL);
                me.teleport(server.getOverworld(),.5,72,.9,0,0);
                me.getInventory().setStack(0,new ItemStack(Items.WOODEN_PICKAXE));
                me.currentScreenHandler.sendContentUpdates();
            });
            stepAt=ticks;phase=180;return;
        }
        if(phase==180 && ticks-stepAt>=14 && mc.interactionManager.getCurrentGameMode()==GameMode.SURVIVAL
                && mc.player.getMainHandStack().isOf(Items.WOODEN_PICKAXE)){
            var hit=block(mc);
            if(!hit.getBlockPos().equals(second))throw new AssertionError("wrong second block");
            if(Feedback.bodyMode!=1)throw new AssertionError("expected alert only as default");
            if(!startDig(mc))return;
            if(!mc.interactionManager.attackBlock(second,hit.getSide()))throw new AssertionError("start survival digging");
            stepAt=ticks;phase=181;return;
        }
        if(phase==181){
            if(!LiveView.remote(mc) || Lens.swapped)throw new AssertionError("lost remote view during survival mining");
            int stage=BodyStatus.stage(mc);
            if(stage>=0)observedStages|=1<<stage;
            if(ticks-stepAt==6)server.execute(()->{
                var me=server.getPlayerManager().getPlayer(mc.player.getUuid());
                me.damage(me.getDamageSources().generic(),6);
            });
            if(stage>=6 && !has("body-mining.png") && BodyStatus.warning(mc,net.minecraft.util.Util.getMeasuringTimeMs()))
                shot(mc,"body-mining");
            if(mc.world.getBlockState(second).isAir()){
                mc.options.attackKey.setPressed(false);
                if(Integer.bitCount(observedStages)<7 || !has("body-mining.png") || mc.player.getHealth()!=14)
                    throw new AssertionError("mining stages "+Integer.toBinaryString(observedStages)+" health "+mc.player.getHealth());
                stepAt=ticks;phase=12;
            }else if(ticks-stepAt>65)throw new AssertionError("survival dig stalled "+observedStages+" "+mc.mouse.isCursorLocked());
            return;
        }
        if(phase==12 && ticks-stepAt>=5 && mc.world.getBlockState(second).isAir()){
            mc.player.getInventory().selectedSlot=1;
            var hit=block(mc);
            if(!mc.interactionManager.interactBlock(mc.player,Hand.MAIN_HAND,hit).isAccepted())
                throw new AssertionError("survival place failed "+hit);
            phase=13;return;
        }
        if(phase==13 && mc.world.getBlockState(second).isOf(Blocks.WALL_TORCH)){
            shot(mc,"torch");
            server.execute(()->{
                var me=server.getPlayerManager().getPlayer(mc.player.getUuid());
                if(!server.getOverworld().getBlockState(second).isOf(Blocks.WALL_TORCH)
                        || me.getInventory().getStack(1).getCount()!=31 || me.getInventory().getStack(0).getDamage()!=1)
                    mark("FAIL-host","survival placement / inventory confirmation");
                else mark("survival",Integer.bitCount(observedStages)+" breaking stages, 14/20 hp, 1 pick wear and 1 torch used on server");
            });
            stepAt=ticks;phase=182;return;
        }
        if(phase==182 && ticks-stepAt>=14 && has("survival")){
            if(Lens.swapped || BodyStatus.stage(mc)!=-1)throw new AssertionError("unexpected switch or lingering progress");
            Feedback.bodyMode=2;
            server.execute(()->{
                var me=server.getPlayerManager().getPlayer(mc.player.getUuid());
                me.damage(me.getDamageSources().generic(),2);
            });
            phase=183;stepAt=ticks;return;
        }
        if(phase==183 && ticks-stepAt>=19){
            if(!Lens.swapped || !guestId.equals(LiveView.watching) || LiveView.hideBodyCrosshair() || mc.player.getHealth()!=12)
                throw new AssertionError("damaged body did not become primary "+mc.player.getHealth());
            shot(mc,"body-return");Feedback.bodyMode=1;
            press(mc,92,true);press(mc,92,false);
            stepAt=ticks;phase=184;return;
        }
        if(phase==184 && ticks-stepAt>=16){
            if(Lens.swapped || !LiveView.hideBodyCrosshair() || !LiveView.fresh())throw new AssertionError("manual restore failed");
            mark("body-return","alert only, auto swap on next hit, restore with swap key");
            server.execute(()->{
                var me=server.getPlayerManager().getPlayer(mc.player.getUuid());
                me.changeGameMode(GameMode.CREATIVE);
                me.teleport(server.getOverworld(),.5,72,.5,0,0);
                me.setHealth(me.getMaxHealth());
                me.getInventory().setStack(0,new ItemStack(Items.OAK_PLANKS,32));me.currentScreenHandler.sendContentUpdates();
            });
            stepAt=ticks;phase=25;return;
        }
        if(phase==25 && ticks-stepAt>=9 && LiveView.fresh() && LiveView.remoteHit!=null) {
            BlickClient.send(mc,LiveView.remoteHit,2);
            phase=26;return;
        }
        if(phase==26 && BlickClient.pings.stream().anyMatch(p->p.type()==2 && p.pos().getX()>3990)){
            stepAt=ticks;phase=27;return;
        }
        if(phase==27 && ticks-stepAt>=3){
            shot(mc,"signals");
            mark("far","4000 blocks: remote frame and ping, local two blocks broken, wall torch placed");
            press(mc,342,true);phase=32;stepAt=ticks;return;
        }
        if(phase==32 && ticks-stepAt>=(record?10:4)) {
            if(!(mc.currentScreen instanceof InsetEditor editor))throw new AssertionError("no editor "+mc.currentScreen);
            var b=InsetEditor.bounds(editor.width,editor.height);
            editor.mouseClicked(b.x()+10,b.y()+10,0);
            editor.mouseDragged(27,74,0,-275,56);
            editor.mouseReleased(27,74,0);
            var moved=InsetEditor.bounds(editor.width,editor.height);
            editor.mouseScrolled(moved.x()+10,moved.y()+10,1);
            editor.mouseScrolled(moved.x()+10,moved.y()+10,1);
            var after=InsetEditor.bounds(editor.width,editor.height);
            if(after.w()<=b.w() || after.x()>25 || after.y()<55)throw new AssertionError("drag "+after);
            phase=33;stepAt=ticks;return;
        }
        if(phase==33 && ticks-stepAt>=(record?15:4)) {
            shot(mc,"inset");
            var editor=(InsetEditor)mc.currentScreen;
            int bx=editor.toolbar().x()+28;
            editor.mouseClicked(bx,editor.height-36,0);
            if(!Lens.swapped)throw new AssertionError("swap button did not activate");
            editor.mouseScrolled(editor.width-1,editor.height-1,2);
            phase=99;stepAt=ticks;return;
        }
        if(phase==99 && ticks-stepAt>=15 && mc.currentScreen instanceof InsetEditor editor){
            if(Lens.zoom(true)<1.2)throw new AssertionError("outside zoom");
            shot(mc,"inset-swapped");
            editor.keyPressed(92,0,0);
            if(Lens.swapped)throw new AssertionError("swap binding in editor");
            press(mc,342,false);
            if(!Files.isRegularFile(Emotes.DIR.resolveSibling("inset.txt")))throw new AssertionError("layout not saved");
            mark("layout","drag, zoom and save");
            for(var key:mc.options.allKeys)if(key.getTranslationKey().equals("key.blick.observe"))key.setPressed(false);
            phase=14;return;
        }
        if(phase==14 && !LiveView.insetActive() && LiveView.watching==null){
            mark("hold-still","align target");
            press(mc,72,true);phase=15;return;
        }
        if(phase==15 && mc.currentScreen instanceof SightMap sm){
            var field=SightMap.class.getDeclaredField("patches");field.setAccessible(true);
            var ids=new java.util.ArrayList<>(((java.util.Map<?,?>)field.get(sm)).keySet());
            if(!ids.contains(guestId))return;
            mouse(mc,20,41+21*ids.indexOf(guestId));
            phase=16;return;
        }
        if(phase==16 && mc.currentScreen instanceof SightMap sm && LiveView.fresh()){
            var field=SightMap.class.getDeclaredField("pick");field.setAccessible(true);
            var cells=(java.util.Map<?,?>)field.get(sm);
            remoteMapPos=cells.values().stream().map(p->(BlockPos)p).filter(p->p.getX()==4000 && p.getY()==71 && p.getZ()==6).findFirst().orElse(null);
            if(remoteMapPos==null)return;
            var sx=SightMap.class.getDeclaredMethod("sx",int.class);
            var sy=SightMap.class.getDeclaredMethod("sy",int.class);
            sx.setAccessible(true);sy.setAccessible(true);
            mouse(mc,(int)sx.invoke(sm,remoteMapPos.getX())+1,(int)sy.invoke(sm,remoteMapPos.getZ())+1);
            phase=17;return;
        }
        if(phase==17){
            shot(mc,"tactical"); press(mc,71,true);
            mouse(mc,mc.getWindow().getScaledWidth()*.67,mc.getWindow().getScaledHeight()*.12);
            phase=18;return;
        }
        if(phase==18){shot(mc,"wheel");press(mc,71,false);phase=19;return;}
        if(phase==19 && BlickClient.pings.stream().anyMatch(p->p.pos().equals(remoteMapPos) && p.type()==0)){
            mark("tactical","H hover + video preview + G wheel at "+remoteMapPos);
            startPreviewPick(mc,mc.currentScreen,140);
            return;
        }
        if(phase==140 && ticks-stepAt>=18){
            sendPreviewPick(mc,"tactical-video");return;
        }
        if(phase==141 && ticks-stepAt>=15){
            checkPreviewPick("tactical-picked");
            press(mc,72,false);
            phase=20;return;
        }
        if(phase==20 && mc.currentScreen==null){
            press(mc,342,true);phase=34;stepAt=ticks;return;
        }
        if(phase==34 && ticks-stepAt>=16){
            if(!(mc.currentScreen instanceof CornerMap cm))throw new AssertionError("no minimap "+mc.currentScreen);
            var f=CornerMap.class.getDeclaredField("map");f.setAccessible(true);
            MiniProjection projection=(MiniProjection)f.get(cm);
            mark("projection",projection+" active="+MiniProjection.current());
            var pos=new BlockPos(2,71,2);
            mouse(mc,projection.sx(pos),projection.sy(pos));
            phase=35;stepAt=ticks;return;
        }
        if(phase==35 && ticks-stepAt>=4) {
            shot(mc,"mini-local");
            if(mini && MiniProjection.current()==null)throw new AssertionError("Xaero native projection inactive");
            var f=CornerMap.class.getDeclaredField("cursor");f.setAccessible(true);
            var pos=(BlockPos)f.get(mc.currentScreen);
            if(!new BlockPos(2,71,2).equals(pos))throw new AssertionError("native cursor "+pos);
            remoteMapPos=pos;BlickClient.pings.clear();
            press(mc,71,true);press(mc,71,false);
            phase=36;return;
        }
        if(phase==36 && BlickClient.pings.stream().anyMatch(p->p.pos().equals(remoteMapPos))) {
            mark("mini-local","accepted "+remoteMapPos);
            press(mc,69,true);press(mc,69,false);
            phase=37;stepAt=ticks;return;
        }
        if(phase==37 && LiveView.fresh() && ticks-stepAt>12){
            var f=CornerMap.class.getDeclaredField("map");f.setAccessible(true);
            MiniProjection projection=(MiniProjection)f.get(mc.currentScreen);
            remoteMapPos=new BlockPos(4000,71,6);
            mc.currentScreen.mouseScrolled(projection.x(),projection.y(),1);
            mouse(mc,projection.x(),projection.y()+30);
            stepAt=ticks;phase=38;return;
        }
        if(phase==38 && ticks-stepAt>=3) {
            shot(mc,"mini-remote");BlickClient.pings.clear();
            var f=CornerMap.class.getDeclaredField("cursor");f.setAccessible(true);
            var pos=(BlockPos)f.get(mc.currentScreen);
            if(!remoteMapPos.equals(pos))throw new AssertionError("remote corner "+pos);
            press(mc,71,true);press(mc,71,false);
            phase=39;return;
        }
        if(phase==39 && BlickClient.pings.stream().anyMatch(p->p.pos().equals(remoteMapPos))) {
            mark("mini-remote","accepted "+remoteMapPos);
            startPreviewPick(mc,mc.currentScreen,142);
            return;
        }
        if(phase==142 && ticks-stepAt>=18){
            sendPreviewPick(mc,"mini-video");return;
        }
        if(phase==143 && ticks-stepAt>=15){
            checkPreviewPick("mini-picked");
            press(mc,70,true);press(mc,70,false);
            phase=160;stepAt=ticks;return;
        }
        if(phase==160 && ticks-stepAt>=15){
            var cm=(CornerMap)mc.currentScreen;
            var map=corner(cm);
            if(!BlockPos.ofFloored(map.origin()).equals(PREVIEW_POINT))throw new AssertionError("event focus "+map);
            shot(mc,"mini-event");
            BlickClient.pings.clear();
            cm.mouseClicked(map.x(),map.y(),0);
            phase=161;stepAt=ticks;return;
        }
        if(phase==161 && ticks-stepAt>0){
            var cm=(CornerMap)mc.currentScreen;
            var map=corner(cm);
            int d=Math.min(14,ticks-stepAt);
            int x=map.x()+2*d,y=map.y()-d;
            mouse(mc,x,y);cm.mouseDragged(x,y,0,2,-1);
            if(d==14){
                cm.mouseReleased(x,y,0);
                for(int i=0;i<3;i++)cm.mouseScrolled(x,y,1);
                phase=162;stepAt=ticks;
            }
            return;
        }
        if(phase==162 && ticks-stepAt>=17){
            var cm=(CornerMap)mc.currentScreen;
            var projection=corner(cm);
            if(!BlickClient.pings.isEmpty() || projection.zoom()!=8
                    || Math.abs(projection.worldX(projection.x()+28,projection.y()-14)-PREVIEW_POINT.getX()-.5)>.01
                    || Math.abs(projection.worldZ(projection.x()+28,projection.y()-14)-PREVIEW_POINT.getZ()-.5)>.01)
                throw new AssertionError("minimap moved underneath cursor or accidental ping "+projection);
            shot(mc,"mini-panned");
            remoteMapPos=new BlockPos(4001,71,3);
            mouse(mc,projection.sx(remoteMapPos),projection.sy(remoteMapPos));
            phase=163;stepAt=ticks;return;
        }
        if(phase==163 && ticks-stepAt>=12){
            var cm=(CornerMap)mc.currentScreen;
            var projection=corner(cm);
            int x=projection.sx(remoteMapPos),y=projection.sy(remoteMapPos);
            cm.mouseClicked(x,y,0);cm.mouseReleased(x,y,0);
            phase=164;stepAt=ticks;return;
        }
        if(phase==164 && ticks-stepAt>=15){
            if(BlickClient.pings.size()!=1 || !BlickClient.pings.get(0).pos().equals(remoteMapPos))
                throw new AssertionError("wrong map click after pan "+BlickClient.pings);
            shot(mc,"mini-clicked");
            BlickClient.pings.clear();
            // Mouse press, movement and release before another render callback.
            var projection=corner((CornerMap)mc.currentScreen);
            press(mc,71,true);
            mouse(mc,projection.sx(remoteMapPos)+35,projection.sy(remoteMapPos));
            press(mc,71,false);
            phase=166;stepAt=ticks;return;
        }
        if(phase==166 && ticks-stepAt>=12){
            if(BlickClient.pings.size()!=1 || BlickClient.pings.get(0).type()!=2
                    || !BlickClient.pings.get(0).pos().equals(remoteMapPos))
                throw new AssertionError("missed one-frame signal flick "+BlickClient.pings);
            mark("flick","right flick before next render, posted on-way at 4001 71 3");
            shot(mc,"mini-flick");
            press(mc,81,true);press(mc,81,false);
            phase=165;stepAt=ticks;return;
        }
        if(phase==165 && ticks-stepAt>=10){
            var cm=(CornerMap)mc.currentScreen;
            if(corner(cm).origin().squaredDistanceTo(new Vec3d(4000.5,72.5,.5))>.01)throw new AssertionError("Q did not recenter "+corner(cm));
            shot(mc,"mini-recentered");
            mark("mini-pan","F to event, drag 28/-14, zoom 5 to 8, click 4001/71/3, Q to guest");
            var row=cm.portrait(guestId);
            if(row==null)throw new AssertionError("missing map portrait");
            mouse(mc,row.left()+11,row.top()+10);
            cm.mouseClicked(row.left()+11,row.top()+10,0);
            if(!guestId.equals(LiveView.selected))throw new AssertionError("portrait did not select");
            cm.mouseClicked(row.left()+11,row.top()+10,1);
            if(!BlickClient.pinned(guestId))throw new AssertionError("map portrait did not pin");
            phase=110;stepAt=ticks;return;
        }
        if(phase==110 && ticks-stepAt>=15){
            shot(mc,"pin-map");press(mc,342,false);phase=111;stepAt=ticks;return;
        }
        if(phase==111 && ticks-stepAt>=28 && LiveView.fresh()){
            if(!Lens.swapped || !BlickClient.pinned(guestId) || LiveView.hideBodyCrosshair()
                    || !guestId.equals(LiveView.watching) || BlickClient.target(mc).getX()>5)throw new AssertionError("pin not local");
            shot(mc,"pinned");HudChecks.compass(mc);phase=155;stepAt=ticks;return;
        }
        if(phase==155 && ticks-stepAt>=24){
            shot(mc,"compass");BlickClient.pings.clear();
            mark("edges","8 bearings, layout collision tests at 6 sizes, zoom projection and remote axes");
            press(mc,342,true);phase=156;stepAt=ticks;return;
        }
        if(phase==156 && ticks-stepAt>=8){
            if(!(mc.currentScreen instanceof InsetEditor))throw new AssertionError("expected pin editor");
            press(mc,69,true);press(mc,69,false);phase=157;stepAt=ticks;return;
        }
        if(phase==157 && ticks-stepAt>=12){
            if(!(mc.currentScreen instanceof CornerMap) || !BlickClient.pinned(guestId))throw new AssertionError("E to map lost pin");
            press(mc,342,false);phase=158;stepAt=ticks;return;
        }
        if(phase==158 && ticks-stepAt>=19 && LiveView.fresh()){
            if(!Lens.swapped || !BlickClient.pinned(guestId))throw new AssertionError("pin lost on map close");
            mark("shortcut","E to map and restore pin");press(mc,86,true);phase=112;stepAt=ticks;return;
        }
        if(phase==112 && ticks-stepAt>=20 && LiveView.fresh()){
            if(Lens.swapped || !LiveView.hideBodyCrosshair() || BlickClient.target(mc).getX()<3990)
                throw new AssertionError("pin did not expand");
            shot(mc,"pin-expanded");press(mc,86,false);phase=113;stepAt=ticks;return;
        }
        if(phase==113 && ticks-stepAt>=18){
            if(!Lens.swapped || !BlickClient.pinned(guestId) || !LiveView.fresh())throw new AssertionError("pin not restored");
            press(mc,342,true);phase=114;stepAt=ticks;return;
        }
        if(phase==114 && ticks-stepAt>=12){
            if(!(mc.currentScreen instanceof InsetEditor))throw new AssertionError("pinned editor");
            BlickClient.pings.clear();
            aimAt(mc,new BlockPos(4001,71,6));
            phase=131;stepAt=ticks;return;
        }
        if(phase==131 && ticks-stepAt>=14){
            shot(mc,"pin-pointer");
            press(mc,71,true);
            double px=mc.mouse.getX()*mc.currentScreen.width/mc.getWindow().getWidth();
            double py=mc.mouse.getY()*mc.currentScreen.height/mc.getWindow().getHeight();
            mouse(mc,px,py-52);mark("turn-again","view moves with wheel held");
            phase=132;stepAt=ticks;return;
        }
        if(phase==132 && ticks-stepAt>=25){
            shot(mc,"pin-wheel");press(mc,71,false);
            phase=133;stepAt=ticks;return;
        }
        if(phase==133 && ticks-stepAt>=15){
            if(BlickClient.pings.stream().noneMatch(p->p.type()==0 && p.pos().equals(new BlockPos(4001,71,6))))
                throw new AssertionError("off-center pin pick "+BlickClient.pings);
            mark("pointer-pin","off-center 4001 71 6, wheel held for 1.25s while source turns");
            shot(mc,"pin-pointed");
            var row=Party.row(guestId);
            if(row==null)throw new AssertionError("missing HUD portrait");
            mouse(mc,row.left()+12,row.top()+10);
            stepAt=ticks;phase=115;return;
        }
        if(phase==115 && ticks-stepAt>=14){
            shot(mc,"pin-controls");
            var row=Party.row(guestId);
            mc.currentScreen.mouseClicked(row.left()+12,row.top()+10,1);
            if(BlickClient.pinned(guestId))throw new AssertionError("HUD portrait did not release");
            press(mc,342,false);phase=116;stepAt=ticks;return;
        }
        if(phase==116 && ticks-stepAt>=10 && mc.currentScreen==null){
            if(LiveView.watching!=null || LiveView.insetActive())throw new AssertionError("still watching");
            mark("pin","map select, pin, release Alt, expand and restore V, HUD portrait unpin");
            var ui=new BlickSettings();mc.setScreen(ui);ui.keyPressed(67,0,0);ui.keyPressed(263,0,0);
            ui.keyPressed(265,0,0);ui.keyPressed(263,0,0);
            ui.keyPressed(256,0,0);
            if(Feedback.streamRate!=60 || Feedback.orbitRate!=60 || Feedback.bodyMode!=1)
                throw new AssertionError("did not cancel camera preferences");
            ui=new BlickSettings();mc.setScreen(ui);ui.keyPressed(67,0,0);
            // Select high refresh for both sources, leave bandwidth automatic and enable metrics.
            ui.keyPressed(262,0,0);ui.keyPressed(262,0,0);
            ui.keyPressed(264,0,0);ui.keyPressed(262,0,0);ui.keyPressed(262,0,0);
            ui.keyPressed(264,0,0);
            ui.keyPressed(264,0,0);ui.keyPressed(262,0,0);
            ui.keyPressed(264,0,0);ui.keyPressed(262,0,0);
            ui.keyPressed(264,0,0);ui.keyPressed(262,0,0);
            phase=117;stepAt=ticks;return;
        }
        if(phase==117 && ticks-stepAt>=25){
            shot(mc,"camera-settings");
            originalKind=BlickClient.kind;BlickClient.pings.clear();
            heard.remove("clear");heard.remove("retreat");
            mark("guide-start","open before saving camera changes");
            mc.currentScreen.keyPressed(47,0,0);
            if(!(mc.currentScreen instanceof FieldGuide))throw new AssertionError("guide did not open");
            mouse(mc,mc.currentScreen.width/2,mc.currentScreen.height/2);
            phase=190;stepAt=ticks;return;
        }
        if(phase==190 && ticks-stepAt>=21 && has("guide-listening")){
            shot(mc,"guide-view");
            mc.currentScreen.mouseScrolled(0,0,-1);
            phase=191;stepAt=ticks;return;
        }
        if(phase==191 && ticks-stepAt>=15){
            shot(mc,"guide-map");
            var ui=mc.currentScreen;
            ui.keyPressed(262,0,0);
            ui.mouseClicked((ui.width-300)/2+45,(ui.height-224)/2+70,0);
            phase=192;stepAt=ticks;return;
        }
        if(phase==192 && ticks-stepAt>=22){
            shot(mc,"guide-signals");
            if(!heard.contains("retreat"))throw new AssertionError("guide sound missing");
            var ui=mc.currentScreen;
            press(mc,71,true);
            ui.mouseScrolled(0,0,1);
            mouse(mc,ui.width/2-45,ui.height/2-10);
            phase=193;stepAt=ticks;return;
        }
        if(phase==193 && ticks-stepAt>=22){
            shot(mc,"guide-practice");
            press(mc,71,false);
            phase=194;stepAt=ticks;return;
        }
        if(phase==194 && ticks-stepAt>=18){
            if(!heard.contains("clear") || !BlickClient.pings.isEmpty() || originalKind!=BlickClient.kind)
                throw new AssertionError("practice changed real signal or failed to preview "+heard);
            shot(mc,"guide-tried");
            mark("guide-done","audition complete");
            mc.currentScreen.keyPressed(262,0,0);
            phase=195;stepAt=ticks;return;
        }
        if(phase==195 && ticks-stepAt>=18 && has("guide-clear")){
            shot(mc,"guide-emote");
            mc.currentScreen.keyPressed(256,0,0);
            if(!(mc.currentScreen instanceof BlickSettings) || Feedback.bodyMode!=1)
                throw new AssertionError("guide did not retain unsaved settings");
            mark("guide","4 pages, click and G practice on second wheel page, no guest ping, original type preserved");
            mc.currentScreen.keyPressed(257,0,0);
            if(Feedback.streamRate!=120 || Feedback.orbitRate!=120 || Feedback.speed!=2 || !Feedback.stats || Feedback.bodyMode!=2 ||
                !Files.readString(Emotes.DIR.resolveSibling("feedback.properties")).contains("bodyMode=2") ||
                !Files.readString(Emotes.DIR.resolveSibling("feedback.properties")).contains("streamRate=120") ||
                !Files.readString(Emotes.DIR.resolveSibling("feedback.properties")).contains("orbitRate=120"))
                throw new AssertionError("camera settings not applied");
            mark("camera-settings","Esc cancel, 120 fps, responsive camera, metrics and damage swap saved");
            phase=40;stepAt=ticks;return;
        }
        if(phase==40 && mc.currentScreen==null && ticks-stepAt>=5){
            if(!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("xaeroworldmap")) { finish(mc);return; }
            mark("align-xaero","hold target");
            press(mc,77,true);phase=23;stepAt=ticks;return;
        }
        if(phase==23 && ticks-stepAt>=15){
            press(mc,77,false);
            var gui=mc.currentScreen;
            if(gui==null || !gui.getClass().getName().equals("xaero.map.gui.GuiMap"))
                throw new AssertionError("Xaero M binding did not open a map");
            var type=gui.getClass();
            var attached=type.getDeclaredField("attachedCamera");attached.setAccessible(true);attached.setBoolean(null,false);
            var x=type.getDeclaredField("cameraX");x.setAccessible(true);x.setDouble(gui,4000.5);
            var z=type.getDeclaredField("cameraZ");z.setAccessible(true);z.setDouble(gui,.5);
            mouse(mc,gui.width/2,gui.height/2);
            stepAt=ticks;phase=21;return;
        }
        if(phase==21 && ticks-stepAt>=35){
            if(!LiveView.fresh() || LiveView.remoteEye.x<3990){
                shot(mc,"xaero-missing");
                var current=XaeroBridge.class.getDeclaredField("current");current.setAccessible(true);
                Object bridge=current.get(null);
                StringBuilder status=new StringBuilder("Xaero hover missing remote preview");
                if(bridge!=null)for(String key:new String[]{"preview","candidate","hovered","mx","my"}){
                    var v=XaeroBridge.class.getDeclaredField(key);v.setAccessible(true);
                    status.append(" ").append(key).append("=").append(v.get(bridge));
                }
                throw new AssertionError(status+" frame="+LiveView.received+" width="+LiveView.streamWidth());
            }
            shot(mc,"xaero");
            var f=XaeroBridge.class.getDeclaredField("current");f.setAccessible(true);
            var hover=XaeroBridge.class.getDeclaredField("hovered");hover.setAccessible(true);
            var pos=(BlockPos)hover.get(f.get(null));
            if(pos==null || pos.getX()<3999) {
                var visible=XaeroBridge.class.getDeclaredField("patches");visible.setAccessible(true);
                var patches=(java.util.Map<?,?>)visible.get(f.get(null));
                var g=mc.currentScreen;
                StringBuilder coords=new StringBuilder();
                for(String name:new String[]{"mouseBlockPosX","mouseBlockPosY","mouseBlockPosZ","mouseBlockDim","cameraX","cameraZ"}){
                    var v=g.getClass().getDeclaredField(name);v.setAccessible(true);coords.append(" ").append(name).append("=").append(v.get(g));
                }
                throw new AssertionError("Xaero hover "+pos+" contributors="+patches.keySet()+" paused="+mc.isPaused()+coords);
            }
            remoteMapPos=pos;BlickClient.pings.clear();
            press(mc,71,true);press(mc,71,false);
            phase=22;return;
        }
        if(phase==22 && BlickClient.pings.stream().anyMatch(p->p.pos().equals(remoteMapPos))){
            mark("xaero","Xaero hover preview + native cursor G ping at "+remoteMapPos);
            var field=XaeroBridge.class.getDeclaredField("current");field.setAccessible(true);
            startPreviewPick(mc,field.get(null),144);return;
        }
        if(phase==144 && ticks-stepAt>=25){
            sendPreviewPick(mc,"xaero-video");return;
        }
        if(phase==145 && ticks-stepAt>=14){
            checkPreviewPick("xaero-picked");
            finish(mc);
        }
        if(phase==41 && mc.getNetworkHandler().getPlayerList().size()>=3) {
            scoutId=mc.getNetworkHandler().getPlayerList().stream().map(e->e.getProfile()).filter(p->p.getName().equals("Scout")).findFirst().orElseThrow().getId();
            server.execute(()->{
                var w=server.getOverworld();
                for(int x=-7;x<=7;x++)for(int z=-3;z<=10;z++)
                    w.setBlockState(new BlockPos(-4000+x,71,z),x%2==0?Blocks.RED_TERRACOTTA.getDefaultState():Blocks.SANDSTONE.getDefaultState());
                server.getPlayerManager().getPlayer(scoutId).teleport(w,-3999.5,72,.5,0,45);
            });
            LiveView.selected=guestId;
            for(var key:mc.options.allKeys)if(key.getTranslationKey().equals("key.blick.observe"))key.setPressed(true);
            phase=42;stepAt=ticks;return;
        }
        if(phase==42 && Party.allowed(mc,scoutId) && LiveView.fresh() && ticks-stepAt>35 && LiveView.remoteEye.x>3990){
            shot(mc,"team");
            mark("dual-start","ordinary FPP, Host unrestricted and Scout on 4 Mb/s");
            stepAt=ticks;phase=119;return;
        }
        if(phase==119 && has("dual-metered") && LiveView.fresh()){
            if(LiveView.streamWidth()!=384)throw new AssertionError("Different FPP profiles were not coalesced");
            mark("dual-shared",LiveView.stats());stepAt=ticks;phase=118;return;
        }
        if(phase==118 && has("dual-unlimited") && ticks-stepAt>=32 && LiveView.fresh()){
            if(LiveView.streamWidth()!=640)throw new AssertionError("Host resolution did not recover");
            mark("dual-orbit",LiveView.stats());
            RemoteOrbit.set(mc,new OrbitPose(0,21,4.4f));stepAt=ticks;phase=120;return;
        }
        if(phase==120 && ticks-stepAt>=25 && has("dual-fpp") && LiveView.fresh() && !LiveView.transitioning()){
            if(!RemoteOrbit.active() || LiveView.remoteEye.z>=-2 || Math.abs(LiveView.remoteYaw)>1)throw new AssertionError("host did not keep view");
            shot(mc,"dual-host");stepAt=ticks;phase=121;return;
        }
        if(phase==121 && ticks-stepAt>=24 && has("dual-scout") && LiveView.fresh()){
            if(LiveView.remoteEye.z>=-2 || Math.abs(LiveView.remoteYaw)>1)throw new AssertionError("cameras crossed");
            mark("dual-close","turn off while two clients orbit");
            stepAt=ticks;phase=122;return;
        }
        if(phase==122 && has("dual-left") && !RemoteOrbit.active() && LiveView.fresh() && !LiveView.transitioning()){
            if(Math.abs(LiveView.remoteEye.z-.5)>.3)throw new AssertionError("host didn't fall back");
            mark("dual-open","reopen after denial");
            server.execute(()->{
                for(int x=3998;x<=4002;x++)for(int y=72;y<=75;y++)
                    server.getOverworld().setBlockState(new BlockPos(x,y,-1),Blocks.STONE_BRICKS.getDefaultState());
            });
            stepAt=ticks;phase=123;return;
        }
        if(phase==123 && ticks-stepAt>=18 && has("dual-reopened")){
            RemoteOrbit.set(mc,new OrbitPose(0,21,4.4f));stepAt=ticks;phase=124;return;
        }
        if(phase==124 && ticks-stepAt>=14 && !RemoteOrbit.active() && LiveView.fresh() && !LiveView.transitioning()){
            if(!RemoteOrbit.notice().contains("受阻"))throw new AssertionError("missing collision fallback "+RemoteOrbit.notice());
            mark("dual","independent FPP + orbit, two separate orbits, disable returns both, solid wall blocks orbit");
            server.execute(()->{
                for(int x=3998;x<=4002;x++)for(int y=72;y<=75;y++)
                    server.getOverworld().setBlockState(new BlockPos(x,y,-1),Blocks.AIR.getDefaultState());
            });
            stepAt=ticks;phase=125;return;
        }
        if(phase==125 && ticks-stepAt>=30 && LiveView.fresh()){
            orbitFrames=0;orbitToken=orbitStart=orbitLatency=0;
            RemoteOrbit.set(mc,new OrbitPose(-30,21,4.4f));stepAt=ticks;phase=126;return;
        }
        if(phase==126 && ticks-stepAt>=80 && LiveView.fresh()){
            double fps=(orbitFrames-1)*1000.0/(net.minecraft.util.Util.getMeasuringTimeMs()-orbitStart);
            if(!RemoteOrbit.active() || fps<25 || fps>63 || Math.abs(LiveView.remoteYaw+30)>1)
                throw new AssertionError("60 fps profile "+fps+" frames="+orbitFrames+" "+RemoteOrbit.notice());
            shot(mc,"orbit-fast");
            mark("orbit-fast",String.format(java.util.Locale.ROOT,"%d frames, %.1f fps, %d ms mean request to display",
                    orbitFrames,fps,orbitLatency/orbitFrames));
            press(mc,net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("xaeroworldmap")?91:93,true);
            phase=43;return;
        }
        if(phase==43 && LiveView.fresh() && !LiveView.transitioning() && LiveView.remoteEye.x< -3990 && LiveView.remoteHit!=null){
            if(!blending || !scoutId.equals(LiveView.watching) || BlickClient.target(mc).getX()>-3990)throw new AssertionError("switch failed");
            shot(mc,"scout");
            mark("transition","Switched from +4000 to -4000, aim unavailable during blend, then correct");
            server.execute(()->server.getPlayerManager().getPlayer(guestId).setHealth(3));
            stepAt=ticks;phase=44;return;
        }
        if(phase==44 && ticks-stepAt>16 && guestId.equals(AllyAlerts.focus())){
            shot(mc,"assist-prompt");
            press(mc,82,true);phase=45;stepAt=ticks;return;
        }
        if(phase==45 && ticks-stepAt>22 && guestId.equals(LiveView.watching) && !LiveView.transitioning()
                && LiveView.fresh() && LiveView.remoteEye.x>3990){
            shot(mc,"assist");
            if(!scoutId.equals(LiveView.selected))throw new AssertionError("assist replaced V selection");
            press(mc,82,false);phase=46;stepAt=ticks;return;
        }
        if(phase==46 && ticks-stepAt>20 && scoutId.equals(LiveView.watching) && !LiveView.transitioning()
                && LiveView.fresh() && LiveView.remoteEye.x< -3990){
            mark("assist","R held guest, released back to Scout while V still held");
            if(LiveView.remoteHit==null)return;
            excluded=LiveView.remoteHit;
            server.execute(()->{
                var board=server.getScoreboard();
                var t=board.addTeam("Blick");
                board.addPlayerToTeam("Host",t);board.addPlayerToTeam("Guest",t);
            });
            mark("separate","changed team while watching Scout");
            stepAt=ticks;phase=47;return;
        }
        if(phase==47 && ticks-stepAt>=14 && has("isolated") && !LiveView.insetActive() && LiveView.watching==null){
            if(Party.size()!=1 || !Party.allowed(mc,guestId) || Party.allowed(mc,scoutId))throw new AssertionError("team scope");
            for(var key:mc.options.allKeys)if(key.getTranslationKey().equals("key.blick.observe"))key.setPressed(false);
            BlickClient.pings.clear();
            BlickClient.send(mc,excluded,8);
            stepAt=ticks;phase=48;return;
        }
        if(phase==48 && ticks-stepAt>=20){
            if(!BlickClient.pings.isEmpty())throw new AssertionError("accepted outsider vision");
            mark("ask","cross-team signal rejected");
            BlickClient.send(mc,new BlockPos(0,71,1),4);
            stepAt=ticks;phase=49;return;
        }
        if(phase==49 && ticks-stepAt>=25 && BlickClient.pings.stream().anyMatch(p->p.type()==4 && Integer.valueOf(0).equals(p.answers().get(guestId)))){
            if(!heard.contains("reply"))throw new AssertionError("no reply sound");
            shot(mc,"reply");
            mark("request-help","test second answer type");BlickClient.send(mc,new BlockPos(0,71,3),9);
            phase=57;stepAt=ticks;return;
        }
        if(phase==57 && ticks-stepAt>=30 && BlickClient.pings.stream().anyMatch(p->p.type()==9 && Integer.valueOf(1).equals(p.answers().get(guestId)))){
            shot(mc,"coming");
            press(mc,79,true);press(mc,79,false);
            stepAt=ticks;phase=50;return;
        }
        if(phase==50 && ticks-stepAt>=(record?46:12) && mc.currentScreen instanceof BlickSettings ui){
            shot(mc,"settings");
            ui.keyPressed(262,0,0);ui.keyPressed(256,0,0);
            if(Feedback.sharing!=Wire.COOP)throw new AssertionError("cancel changed settings");
            press(mc,79,true);press(mc,79,false);
            phase=51;return;
        }
        if(phase==51 && mc.currentScreen instanceof BlickSettings ui){
            ui.keyPressed(263,0,0);ui.keyPressed(257,0,0);
            if(Feedback.sharing!=Wire.PRIVATE)throw new AssertionError("did not save");
            stepAt=ticks;phase=52;return;
        }
        if(phase==52 && ticks-stepAt>=15 && Party.size()==0){
            if(!BlickClient.pings.isEmpty() && BlickClient.pings.stream().anyMatch(p->!p.answers().isEmpty()))throw new AssertionError("stale receipt");
            press(mc,79,true);press(mc,79,false);
            phase=53;return;
        }
        if(phase==53 && mc.currentScreen instanceof BlickSettings ui){
            ui.keyPressed(263,0,0);ui.keyPressed(257,0,0);
            if(Feedback.sharing!=Wire.TEAM_ONLY)throw new AssertionError("team only");
            stepAt=ticks;phase=54;return;
        }
        if(phase==54 && ticks-stepAt>=20 && Party.size()==1 && Party.allowed(mc,guestId)){
            mc.inGameHud.getChatHud().clear(false);
            AllyAlerts.clear();
            server.execute(()->server.getPlayerManager().getPlayer(guestId).setHealth(1));
            phase=55;return;
        }
        if(phase==55 && guestId.equals(AllyAlerts.emergency())){
            press(mc,72,true);phase=56;stepAt=ticks;return;
        }
        if(phase==56 && ticks-stepAt>=25 && mc.currentScreen instanceof SightMap && LiveView.fresh() && LiveView.remoteEye.x>3990){
            var field=SightMap.class.getDeclaredField("patches");field.setAccessible(true);
            var sources=((java.util.Map<?,?>)field.get(mc.currentScreen)).keySet();
            if(sources.size()!=2 || !sources.contains(guestId) || sources.contains(scoutId))throw new AssertionError("map isolation "+sources);
            shot(mc,"rescue");
            press(mc,72,false);
            phase=58;stepAt=ticks;return;
        }
        if(phase==58 && ticks-stepAt>=5 && mc.currentScreen==null){
            press(mc,342,true);phase=59;stepAt=ticks;return;
        }
        if(phase==59 && ticks-stepAt>=23 && mc.currentScreen instanceof CornerMap && LiveView.fresh() && LiveView.remoteEye.x>3990){
            shot(mc,"rescue-mini");
            press(mc,342,false);
            mark("coop","team isolation, denial, I receipt, on my way, O save/cancel, private, team-only, H and Alt rescue");
            AllyAlerts.clear();BlickClient.pings.clear();
            press(mc,79,true);press(mc,79,false);phase=60;stepAt=ticks;return;
        }
        if(phase==60 && mc.currentScreen instanceof BlickSettings ui){
            ui.keyPressed(76,0,0);phase=61;stepAt=ticks;return;
        }
        if(phase==61 && mc.currentScreen instanceof HudLayout ui && ticks-stepAt>=12){
            var f=HudLayout.class.getDeclaredField("boxes");f.setAccessible(true);
            var box=(BlickClient.HudBox)((java.util.Map<?,?>)f.get(ui)).get(HudLayout.Part.ROSTER);
            if(!ui.mouseClicked(box.left()+5,box.top()+6,0))throw new AssertionError("missing layout box");
            mouse(mc,ui.width-118,115);
            ui.mouseDragged(ui.width-118,115,0,0,0);
            phase=62;stepAt=ticks;return;
        }
        if(phase==62 && ticks-stepAt>=20 && mc.currentScreen instanceof HudLayout ui){
            shot(mc,"layout-editor");ui.mouseReleased(ui.width-118,115,0);
            ui.keyPressed(257,0,0);
            if(!Files.readString(Emotes.DIR.resolveSibling("hud.properties")).contains("ROSTER="))throw new AssertionError("no saved layout");
            mc.setScreen(null);
            mark("route-start","test blocked nodes and moving mark");
            Atlas.send(java.util.List.of(excluded,excluded.east()));Atlas.track(scoutId);
            phase=63;stepAt=ticks;return;
        }
        if(phase==63 && ticks-stepAt>=20){
            if(Atlas.hasRoute(mc.player.getUuid()) || !BlickClient.pings.isEmpty())throw new AssertionError("unauthorized map content");
            press(mc,72,true);phase=64;stepAt=ticks;return;
        }
        if(phase==64 && ticks-stepAt>=20 && mc.currentScreen instanceof SightMap sm){
            var field=SightMap.class.getDeclaredField("patches");field.setAccessible(true);
            var ids=new java.util.ArrayList<>(((java.util.Map<?,?>)field.get(sm)).keySet());
            if(!ids.contains(guestId))return;
            guestRow=41+21*ids.indexOf(guestId);
            mouse(mc,20,guestRow);
            phase=65;stepAt=ticks;return;
        }
        if(phase==65 && ticks-stepAt>=20 && mc.currentScreen instanceof SightMap sm && LiveView.fresh()){
            sm.mouseClicked(20,guestRow,1);sm.mouseReleased(20,guestRow,1);
            phase=66;stepAt=ticks;return;
        }
        if(phase==66 && ticks-stepAt>=15 && mc.currentScreen instanceof SightMap sm){
            if(BlickClient.pings.stream().noneMatch(p->guestId.equals(p.target())))throw new AssertionError("no tracking signal");
            sm.keyPressed(70,0,0);
            var sx=SightMap.class.getDeclaredMethod("sx",int.class);sx.setAccessible(true);
            var sy=SightMap.class.getDeclaredMethod("sy",int.class);sy.setAccessible(true);
            int[][] pts={{3999,1},{3996,1},{3994,3},{3994,6},{3996,8},{4000,8},{4004,8},{4006,6},{4006,3}};
            int x=0,y=0;
            for(int i=0;i<pts.length;i++){
                x=(int)sx.invoke(sm,pts[i][0])+4;y=(int)sy.invoke(sm,pts[i][1])+4;
                if(i==0)sm.mouseClicked(x,y,0);else sm.mouseDragged(x,y,0,0,0);
            }
            var draft=SightMap.class.getDeclaredField("draft");draft.setAccessible(true);
            mark("drawn-nodes",draft.get(sm).toString());
            mouse(mc,x,y);sm.mouseReleased(x,y,0);
            phase=67;stepAt=ticks;return;
        }
        if(phase==67 && ticks-stepAt>=24 && mc.currentScreen instanceof SightMap sm){
            if(!Atlas.hasRoute(mc.player.getUuid()) || !has("route-guest")){
                shot(mc,"route-failed");
                throw new AssertionError("route missing "+Files.readString(dir.resolve("drawn-nodes")));
            }
            shot(mc,"route");sm.keyPressed(70,0,0);phase=68;stepAt=ticks;return;
        }
        if(phase==68 && ticks-stepAt>=10 && walking<8){
            int z=++walking;
            server.execute(()->server.getPlayerManager().getPlayer(guestId).teleport(server.getOverworld(),4000.5+4*Math.sin(z*.8),72,z+.5,0,30));
            stepAt=ticks;return;
        }
        if(phase==68 && walking==8 && ticks-stepAt>=22 && mc.currentScreen instanceof SightMap sm){
            if(BlickClient.pings.stream().noneMatch(p->guestId.equals(p.target()) && p.pos().getZ()>=7))throw new AssertionError("tracking lost");
            shot(mc,"trail");sm.keyPressed(259,0,0);press(mc,72,false);stepAt=ticks;phase=69;return;
        }
        if(phase==69 && ticks-stepAt>=20){
            if(Atlas.hasRoute(mc.player.getUuid()))throw new AssertionError("withdrawal failed");
            shot(mc,"moving");
            server.execute(()->server.getPlayerManager().getPlayer(guestId).kill());
            phase=70;stepAt=ticks;return;
        }
        if(phase==70 && ticks-stepAt>=15){
            var fall=Atlas.next(null);
            if(fall==null || !fall.owner().equals(guestId) || fall.path().size()<4 || fall.end().getZ()!=8)throw new AssertionError("missing death path "+fall);
            if(BlickClient.pings.stream().anyMatch(p->guestId.equals(p.target())))throw new AssertionError("stale tracking");
            press(mc,72,true);phase=71;stepAt=ticks;return;
        }
        if(phase==71 && mc.currentScreen instanceof SightMap sm){
            sm.keyPressed(67,0,0);phase=72;stepAt=ticks;return;
        }
        if(phase==72 && ticks-stepAt>=42 && mc.currentScreen instanceof SightMap sm){
            sm.mouseClicked(80,sm.height-28,0);sm.mouseDragged(sm.width*.77,sm.height-28,0,0,0);
            sm.mouseReleased(sm.width*.77,sm.height-28,0);phase=73;stepAt=ticks;return;
        }
        if(phase==73 && ticks-stepAt>=24 && mc.currentScreen instanceof SightMap sm){
            var rf=SightMap.class.getDeclaredField("replay");rf.setAccessible(true);
            if(rf.get(sm)==null || Atlas.next(null)==null)throw new AssertionError("lost pending replay");
            shot(mc,"replay");sm.keyPressed(32,0,0);stepAt=ticks;phase=74;return;
        }
        if(phase==74 && ticks-stepAt>=46 && mc.currentScreen instanceof SightMap sm){
            var rf=SightMap.class.getDeclaredField("replay");rf.setAccessible(true);
            var progress=TraceReplay.class.getDeclaredField("progress");progress.setAccessible(true);
            if(rf.get(sm)==null || progress.getDouble(rf.get(sm))<.99)throw new AssertionError("failed to finish replay");
            shot(mc,"replay-end");press(mc,72,false);
            mark("atlas","HUD drag, cross-team denial, remote route, withdrawal, moving mark, trail, death replay and seeking");
            mc.inGameHud.getChatHud().clear(false);
            server.execute(()->{
                var w=server.getOverworld();
                w.setTimeOfDay(12550);
                for(int x=-11;x<=11;x++)for(int z=-4;z<=25;z++){
                    var pos=new BlockPos(32+x,71,z);
                    var floor=Math.abs(x)==6 || z%9==0?Blocks.DARK_OAK_PLANKS:
                            Math.abs(x)>6?Blocks.MOSS_BLOCK:Math.abs(x)==5?Blocks.STRIPPED_OAK_WOOD:Blocks.SPRUCE_PLANKS;
                    w.setBlockState(pos,floor.getDefaultState());
                    if(Math.abs(x)==6 && z%5==0){
                        w.setBlockState(pos.up(),Blocks.STRIPPED_SPRUCE_LOG.getDefaultState());
                        w.setBlockState(pos.up(2),Blocks.LANTERN.getDefaultState());
                    }else if(Math.abs(x)==6)w.setBlockState(pos.up(),Blocks.SPRUCE_FENCE.getDefaultState());
                    if(Math.abs(x)==9 && z%5==1){
                        for(int d=1;d<7;d++)w.setBlockState(pos.up(d),Blocks.OAK_LOG.getDefaultState());
                        for(int d=4;d<=8;d++)for(int i=-2;i<=2;i++)for(int k=-2;k<=2;k++)
                            if(i*i+k*k<=9-(d-5)*(d-5))w.setBlockState(pos.add(i,d,k),Blocks.MANGROVE_LEAVES.getDefaultState());
                    }
                }
                server.getPlayerManager().getPlayer(mc.player.getUuid()).teleport(w,32.5,72,.5,0,7);
            });
            phase=75;stepAt=ticks;return;
        }
        if(phase==75 && ticks-stepAt>=40 && mc.player.getX()>31 && mc.currentScreen==null){
            BlickClient.pings.clear();BlickClient.send(mc,new BlockPos(35,71,7),0);
            phase=76;stepAt=ticks;return;
        }
        if(phase==76 && ticks-stepAt>=15){
            BlickClient.send(mc,new BlockPos(32,71,11),2);phase=77;stepAt=ticks;return;
        }
        if(phase==77 && ticks-stepAt>=15){
            BlickClient.send(mc,new BlockPos(29,71,7),4);phase=78;stepAt=ticks;return;
        }
        if(phase==78 && ticks-stepAt>=14){
            if(BlickClient.pings.size()!=3)throw new AssertionError("world signal test "+BlickClient.pings.size());
            shot(mc,"beacons");phase=79;stepAt=ticks;return;
        }
        if(phase==79 && ticks-stepAt>=25){
            server.execute(()->{
                var w=server.getOverworld();
                for(int x=31;x<=33;x++)for(int y=72;y<=76;y++)
                    w.setBlockState(new BlockPos(x,y,6),Blocks.DEEPSLATE_BRICKS.getDefaultState());
            });
            phase=88;stepAt=ticks;return;
        }
        if(phase==88 && ticks-stepAt>=15 && mc.world.getBlockState(new BlockPos(32,73,6)).isOf(Blocks.DEEPSLATE_BRICKS)){
            shot(mc,"occlusion");
            server.execute(()->{
                var w=server.getOverworld();
                for(int x=31;x<=33;x++)for(int y=72;y<=76;y++)
                    w.setBlockState(new BlockPos(x,y,6),Blocks.AIR.getDefaultState());
            });
            phase=89;stepAt=ticks;return;
        }
        if(phase==89 && ticks-stepAt>=10 && mc.world.getBlockState(new BlockPos(32,73,6)).isAir()){
            mc.setScreen(new PingWheel(new BlockPos(32,71,7),false));phase=80;stepAt=ticks;return;
        }
        if(phase==80 && ticks-stepAt>=8){
            var ui=mc.currentScreen;mouse(mc,ui.width/2+68,ui.height/2);phase=81;stepAt=ticks;return;
        }
        if(phase==81 && ticks-stepAt>=22 && mc.currentScreen instanceof PingWheel ui){
            shot(mc,"wheel-primary");ui.mouseScrolled(0,0,1);mouse(mc,ui.width/2+43,ui.height/2+65);
            phase=82;stepAt=ticks;return;
        }
        if(phase==82 && ticks-stepAt>=25){
            shot(mc,"wheel-more");mc.setScreen(new BlickSettings());mc.currentScreen.keyPressed(84,0,0);
            phase=83;stepAt=ticks;return;
        }
        if(phase==83 && ticks-stepAt>=20 && mc.currentScreen instanceof BlickSettings ui){
            shot(mc,"tide");ui.keyPressed(262,0,0);phase=84;stepAt=ticks;return;
        }
        if(phase==84 && ticks-stepAt>=20 && mc.currentScreen instanceof BlickSettings ui){
            shot(mc,"nebula");ui.keyPressed(262,0,0);phase=85;stepAt=ticks;return;
        }
        if(phase==85 && ticks-stepAt>=20 && mc.currentScreen instanceof BlickSettings ui){
            shot(mc,"amber");ui.keyPressed(256,0,0);
            if(TacticalUi.ACCENT!=TacticalUi.Theme.TIDE.accent || Feedback.theme!=TacticalUi.Theme.TIDE)throw new AssertionError("cancel theme");
            mc.setScreen(new BlickSettings());ui=(BlickSettings)mc.currentScreen;
            ui.keyPressed(84,0,0);ui.keyPressed(262,0,0);ui.keyPressed(264,0,0);ui.keyPressed(32,0,0);
            ui.keyPressed(264,0,0);ui.keyPressed(32,0,0);ui.keyPressed(257,0,0);
            if(Feedback.theme!=TacticalUi.Theme.NEBULA || Feedback.beams || !Feedback.reducedMotion
                    || !Files.readString(Emotes.DIR.resolveSibling("feedback.properties")).contains("theme=NEBULA"))throw new AssertionError("save style");
            BlickClient.send(mc,new BlockPos(35,71,7),0);phase=86;stepAt=ticks;return;
        }
        if(phase==86 && ticks-stepAt>=20){
            shot(mc,"no-beacons");mc.setScreen(new PingWheel(new BlockPos(32,71,7),false));
            mouse(mc,mc.currentScreen.width/2-65,mc.currentScreen.height/2);phase=87;stepAt=ticks;return;
        }
        if(phase==87 && ticks-stepAt>=24){
            shot(mc,"wheel-nebula");mc.setScreen(null);
            mark("style","world pings, 13 icons, 3 palettes, preview rollback, save, reduced motion and beacon toggle");
            if(record){mark("sounds.txt",soundtrack.toString());mark("timeline.txt",timeline.toString());}
            finish(mc);
        }
    }
    private void finish(MinecraftClient mc){
        if(third && !has("invite")){
            mc.setScreen(null);mark("invite","ready");phase=41;return;
        }
        for(String item:new String[]{"flick","favorite-received","gif","gif-guest","mini-pan","edges","shortcut","builder","guest-emote","visible-emote","calibration","orbit","pin","pointer-orbit","pointer-pin","lens",
                "local-blocks","concurrent","survival","body-return","guide","far","layout","mini-remote","tactical","mini-picked","tactical-picked","camera-settings"})
            if(!has(item))throw new AssertionError("missing required smoke step "+item);
        if(net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("xaeroworldmap") && (!has("xaero") || !has("xaero-picked")))
            throw new AssertionError("missing Xaero steps");
        if(third)for(String item:new String[]{"dual","orbit-fast","transition","assist","atlas","style"})
            if(!has(item))throw new AssertionError("missing three-client step "+item);
        writer.shutdown();
        try { if(!writer.awaitTermination(10,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("video frames outstanding"); }
        catch(InterruptedException e){throw new AssertionError(e);}
        mark("finished","PASS");done=true;mc.scheduleStop();
    }
    private int goldPixels(String name)throws Exception{
        var pic=javax.imageio.ImageIO.read(dir.resolve(name+".png").toFile());
        int n=0;
        for(int x=pic.getWidth()/3;x<pic.getWidth()*2/3;x++)for(int y=pic.getHeight()/5;y<pic.getHeight()*4/5;y++){
            int rgb=pic.getRGB(x,y);
            if((rgb>>16&255)>165 && (rgb>>8&255)>140 && (rgb&255)<100)n++;
        }
        return n;
    }
    private void shot(MinecraftClient mc,String name)throws Exception{
        try(var shot=ScreenshotRecorder.takeScreenshot(mc.getFramebuffer())){shot.writeTo(dir.resolve(name+".png"));}
    }
    private void aimAt(MinecraftClient mc,BlockPos pos)throws Exception{
        aimAt(mc,pos,LocalView.picture);
    }
    private static final BlockPos PREVIEW_POINT=new BlockPos(3999,71,5);
    private MiniProjection corner(CornerMap cm)throws Exception{
        var f=CornerMap.class.getDeclaredField("map");f.setAccessible(true);return (MiniProjection)f.get(cm);
    }
    private void startPreviewPick(MinecraftClient mc,Object panel,int next)throws Exception{
        var field=panel.getClass().getDeclaredField("picture");field.setAccessible(true);
        var preview=(PicturePointer)field.get(panel);
        if(preview==null)throw new AssertionError("preview missing "+panel);
        BlickClient.pings.clear();
        aimAt(mc,PREVIEW_POINT,preview);stepAt=ticks;phase=next;
    }
    private void sendPreviewPick(MinecraftClient mc,String label)throws Exception{
        shot(mc,label);
        press(mc,71,true);press(mc,71,false);
        stepAt=ticks;phase++;
    }
    private void checkPreviewPick(String label){
        if(BlickClient.pings.stream().noneMatch(p->p.type()==8 && p.pos().equals(PREVIEW_POINT)))
            throw new AssertionError(label+" wrong preview pick "+BlickClient.pings);
        mark(label,"off-center "+PREVIEW_POINT);
    }
    private void aimAt(MinecraftClient mc,BlockPos pos,PicturePointer area)throws Exception{
        Vec3d rel=Vec3d.ofBottomCenter(pos).add(0,1,0).subtract(LiveView.remoteEye);
        Vec3d forward=Vec3d.fromPolar(LiveView.remotePitch,LiveView.remoteYaw);
        Vec3d right=Vec3d.fromPolar(0,LiveView.remoteYaw+90);
        double scale=rel.dotProduct(forward)*Math.tan(Math.toRadians(LiveView.remoteFov*.5));
        double u=rel.dotProduct(right)/(scale*LiveView.remoteAspect);
        double v=rel.dotProduct(right.crossProduct(forward))/scale;
        double x=area.left()+area.w()*.5*(1+u*Wire.WIDTH/area.sw());
        double y=area.top()+area.h()*.5*(1-v*Wire.HEIGHT/area.sh());
        if(!area.inside(x,y))throw new AssertionError("point "+pos+" out of frame "+x+" "+y+" "+area);
        mouse(mc,x,y);
    }
    private static String gameField(String owner,String intermediary,String descriptor){
        return net.fabricmc.loader.api.FabricLoader.getInstance().getMappingResolver()
                .mapFieldName("intermediary","net.minecraft."+owner,intermediary,descriptor);
    }
    private void mouse(MinecraftClient mc,double x,double y)throws Exception{
        var xf=Mouse.class.getDeclaredField(gameField("class_312","field_1795","D"));xf.setAccessible(true);
        var yf=Mouse.class.getDeclaredField(gameField("class_312","field_1794","D"));yf.setAccessible(true);
        xf.setDouble(mc.mouse,x*mc.getWindow().getWidth()/mc.getWindow().getScaledWidth());
        yf.setDouble(mc.mouse,y*mc.getWindow().getHeight()/mc.getWindow().getScaledHeight());
    }
    private void press(MinecraftClient mc,int key,boolean down){
        mc.keyboard.onKey(mc.getWindow().getHandle(),key,0,down?1:0,0);
    }
    private int activeBubbleCount() throws Exception{
        var field=Emotes.class.getDeclaredField("bubbles");field.setAccessible(true);
        return ((java.util.Map<?,?>)field.get(null)).size();
    }
    private BlockHitResult block(MinecraftClient mc){
        mc.gameRenderer.updateTargetedEntity(1);
        if(mc.crosshairTarget instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK)return hit;
        throw new AssertionError("missing body block");
    }
}
