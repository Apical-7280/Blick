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

// This initializer is present only in the two opt-in development test clients.
public final class Smoke implements ClientModInitializer {
    private final boolean host="Host".equals(System.getProperty("blick.smoke.role"));
    private final Path dir=Path.of(System.getProperty("blick.smoke.dir"));
    private int phase,ticks,hurtStep;
    private final boolean third=Boolean.getBoolean("blick.smoke.third");
    private final boolean scout="Scout".equals(System.getProperty("blick.smoke.role"));
    private final java.util.Set<String> heard=new java.util.HashSet<>();
    private UUID scoutId;
    private boolean blending;
    private int walking;
    private int guestRow;
    private BlockPos excluded;
    private int recorded,guestFrames;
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
    private int stepAt;
    private void observeFrames() {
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
    private final long deadline=System.currentTimeMillis()+180_000;
    private String lastScreen="";
    @Override public void onInitializeClient(){
        net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register((ctx,delta)->observeFrames());
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            if(done)return;
            try {capture(mc);step(mc);} catch(Throwable ex){ex.printStackTrace();mark("FAIL-"+(host?"host":"guest"),ex.toString());done=true;mc.scheduleStop();}
        });
    }
    private void mark(String file,String content){try{Files.writeString(dir.resolve(file),content);}catch(Exception e){throw new RuntimeException(e);}}
    private boolean has(String file){return Files.exists(dir.resolve(file));}
    private void step(MinecraftClient mc) throws Exception {
        if(System.currentTimeMillis()>deadline)throw new AssertionError("Timed out in phase "+phase);
        if(has("FAIL-guest")||has("FAIL-host")||has("finished")){done=true;mc.scheduleStop();return;}
        mc.options.pauseOnLostFocus=false;
        mc.options.getMaxFps().setValue(60);
        if(!started && mc.getOverlay()==null && mc.currentScreen!=null){
            if(!host && (!has("port") || scout && !has("invite")))return;
            started=true;
            mc.options.tutorialStep=net.minecraft.client.tutorial.TutorialStep.NONE;
            mc.options.getViewDistance().setValue(4);mc.options.getSimulationDistance().setValue(5);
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
        if(mc.player==null || mc.world==null)return;
        if(mc.currentScreen instanceof GameMenuScreen)mc.setScreen(null);
        if(host && phase==9 && begin>0)checkHealth(mc);
        if(host && phase==43 && LiveView.transitioning()){
            if(BlickClient.target(mc)!=null)throw new AssertionError("stale aim");
            if(LiveView.fresh() && LiveView.remoteEye.x< -3990){
                if(blending && !has("switch.png"))shot(mc,"switch");
                blending=true;
            }
        }
        if(++ticks%5!=0)return;
        if(!host){
            if(mc.player.getX()>3990 && LiveView.casting) {
                mc.player.setYaw((float)(12*Math.sin(ticks*.11)));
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
                    var lan=net.minecraft.server.integrated.IntegratedServer.class.getDeclaredField("lanPort");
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
            mc.setScreen(new SightMap());phase++;return;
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
                for(int x=-9;x<=9;x++) for(int z=-3;z<=18;z++){
                    var pos=new BlockPos(4000+x,71,z);
                    w.setBlockState(pos,Math.abs(x)<=1?Blocks.SPRUCE_PLANKS.getDefaultState():Blocks.BLUE_CONCRETE.getDefaultState());
                    if(Math.abs(x)==2 && z%3==0){
                        w.setBlockState(pos.up(),Blocks.OAK_LOG.getDefaultState());
                        w.setBlockState(pos.up(2),Blocks.LANTERN.getDefaultState());
                    }
                }
                var guest=server.getPlayerManager().getPlayer(guestId);
                guest.getInventory().setStack(0,new ItemStack(Items.TORCH,32));
                guest.getInventory().setStack(1,new ItemStack(Items.OAK_PLANKS,32));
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
            if(maxYaw-minYaw<5 || frames<15)throw new AssertionError("remote motion missing");
            mark("stream",String.format(java.util.Locale.ROOT,"%d frames, %.1f fps, %d ms mean request to display",frames,fps,totalLatency/frames));
            if(!LiveView.insetActive() || mc.world.getBlockState(first).isAir())throw new AssertionError("inset/body missing");
            shot(mc,"remote");press(mc,61,true);
            stepAt=ticks;phase=94;return;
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
            var hit=block(mc);
            if(!hit.getBlockPos().equals(second))throw new AssertionError("wrong second block");
            mc.interactionManager.attackBlock(second,hit.getSide());
            phase=12;return;
        }
        if(phase==12 && mc.world.getBlockState(second).isAir()){
            mc.player.getInventory().selectedSlot=1;
            var hit=block(mc);
            mc.interactionManager.interactBlock(mc.player,Hand.MAIN_HAND,hit);
            phase=13;return;
        }
        if(phase==13 && mc.world.getBlockState(second).isOf(Blocks.WALL_TORCH)){
            shot(mc,"torch");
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
            int bx=(editor.width-102-mc.textRenderer.getWidth("拖动定位   窗内滚轮缩放   窗外滚轮推拉   松键保存"))/2+40;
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
            press(mc,342,false);phase=40;stepAt=ticks;return;
        }
        if(phase==40 && mc.currentScreen==null && ticks-stepAt>=5){
            if(!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("xaeroworldmap")) { finish(mc);return; }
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
            if(!LiveView.fresh() || LiveView.remoteEye.x<3990)throw new AssertionError("Xaero hover missing remote preview");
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
            mouse(mc,x,y);sm.mouseReleased(x,y,0);
            phase=67;stepAt=ticks;return;
        }
        if(phase==67 && ticks-stepAt>=24 && mc.currentScreen instanceof SightMap sm){
            if(!Atlas.hasRoute(mc.player.getUuid()) || !has("route-guest"))throw new AssertionError("route missing");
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
        if(third && phase<41){
            mc.setScreen(null);mark("invite","ready");phase=41;return;
        }
        writer.shutdown();
        try { if(!writer.awaitTermination(10,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("video frames outstanding"); }
        catch(InterruptedException e){throw new AssertionError(e);}
        mark("finished","PASS");done=true;mc.scheduleStop();
    }
    private void shot(MinecraftClient mc,String name)throws Exception{
        try(var shot=ScreenshotRecorder.takeScreenshot(mc.getFramebuffer())){shot.writeTo(dir.resolve(name+".png"));}
    }
    private void mouse(MinecraftClient mc,double x,double y)throws Exception{
        var xf=Mouse.class.getDeclaredField("x");xf.setAccessible(true);
        var yf=Mouse.class.getDeclaredField("y");yf.setAccessible(true);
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
