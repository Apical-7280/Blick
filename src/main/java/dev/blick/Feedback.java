package dev.blick;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.*;

final class Feedback {
    static final String[] CUES={"retreat","push","on_way","attack","assist","need_vision","missing","enemy_vision","mark","caution","hold","bait","clear","hurt","critical","reply"};
    private static final Path FILE=FabricLoader.getInstance().getConfigDir().resolve("blick/feedback.properties");
    static int volume=65,streamRate=60,orbitRate=60;
    static volatile int sharing=Wire.COOP;
    static int bandwidth;
    static boolean stats;
    static int bodyMode=1;
    static int speed=1;
    static float motionRate(){return speed==0?.72f:speed==2?1.55f:1f;}
    static boolean roster=true,locate=true;
    static TacticalUi.Theme theme=TacticalUi.Theme.TIDE;
    static boolean beams=true;
    static boolean alerts=true, reducedMotion;
    private static long lastPing,lastHurt,lastReply;

    static void init(){
        if(Files.isRegularFile(FILE)){
            Properties p=new Properties();
            try(var in=Files.newInputStream(FILE)){
                p.load(in);
                streamRate=loadRate(p,"streamRate",false);
                bandwidth=switch(p.getProperty("bandwidth","0")){case "4"->4;case "8"->8;case "12"->12;default->0;};
                orbitRate=loadRate(p,"orbitRate",true);
                speed=switch(p.getProperty("speed","1")){case "0"->0;case "2"->2;default->1;};
                stats=Boolean.parseBoolean(p.getProperty("stats","false"));
                bodyMode=switch(p.getProperty("bodyMode","1")){case "0"->0;case "2"->2;default->1;};
                beams=Boolean.parseBoolean(p.getProperty("beams","true"));
                try{theme=TacticalUi.Theme.valueOf(p.getProperty("theme","TIDE"));}catch(IllegalArgumentException ignored){}
                TacticalUi.use(theme);
                volume=Math.min(100,Math.max(0,Integer.parseInt(p.getProperty("volume","65"))));
                roster=Boolean.parseBoolean(p.getProperty("roster","true"));
                locate=Boolean.parseBoolean(p.getProperty("locate","true"));
                sharing=Math.min(Wire.PRIVATE,Math.max(0,Integer.parseInt(p.getProperty("sharing","0"))));
                alerts=Boolean.parseBoolean(p.getProperty("alerts","true"));
                reducedMotion=Boolean.parseBoolean(p.getProperty("reducedMotion","false"));
            }catch(IOException | IllegalArgumentException ignored){}
        }
        ClientCommandRegistrationCallback.EVENT.register((dispatcher,access)->dispatcher.register(
            literal("blick").executes(c->status(false))
            .then(literal("volume").then(argument("percent",IntegerArgumentType.integer(0,100)).executes(c->{
                volume=IntegerArgumentType.getInteger(c,"percent");play(8);return status(true);
            })))
            .then(literal("preview").then(argument("number",IntegerArgumentType.integer(1,CUES.length)).executes(c->{
                int i=IntegerArgumentType.getInteger(c,"number")-1;
                play(i);
                c.getSource().sendFeedback(Text.translatable("subtitles.blick."+CUES[i]));return 1;
            })))
            .then(literal("alerts")
                .then(literal("on").executes(c->{alerts=true;return status(true);}))
                .then(literal("off").executes(c->{alerts=false;AllyAlerts.clear();return status(true); })))
            .then(literal("motion")
                .then(literal("full").executes(c->{reducedMotion=false;return status(true);}))
                .then(literal("reduced").executes(c->{reducedMotion=true;return status(true);})))
        ));
    }
    static void apply(MinecraftClient mc,int scope,boolean show,boolean warn,boolean focus,boolean reduced,int level,TacticalUi.Theme style,boolean showBeams){
        theme=style;beams=showBeams;TacticalUi.use(theme);
        sharing=scope;roster=show;alerts=warn;locate=focus;reducedMotion=reduced;volume=level;
        if(!alerts)AllyAlerts.clear();
        Party.tick(mc);
        if(save())BlickClient.hint(mc,"协作设置已保存");
    }
    private static int loadRate(Properties p,String key,boolean orbit){
        try{
            int fps=Integer.parseInt(p.getProperty(key,"60"));
            if(orbit?FrameClock.validOrbit(fps):FrameClock.valid(fps))return fps;
        }catch(NumberFormatException ignored){}
        return 60;
    }
    private static boolean save(){
        var p=new Properties();
        p.setProperty("streamRate",String.valueOf(streamRate));
        p.setProperty("bandwidth",String.valueOf(bandwidth));
        p.setProperty("orbitRate",String.valueOf(orbitRate));
        p.setProperty("speed",String.valueOf(speed));
        p.setProperty("stats",String.valueOf(stats));
        p.setProperty("bodyMode",String.valueOf(bodyMode));
        p.setProperty("theme",theme.name());p.setProperty("beams",String.valueOf(beams));
        p.setProperty("sharing",String.valueOf(sharing));
        p.setProperty("roster",String.valueOf(roster));
        p.setProperty("locate",String.valueOf(locate));
        p.setProperty("volume",String.valueOf(volume));
        p.setProperty("alerts",String.valueOf(alerts));
        p.setProperty("reducedMotion",String.valueOf(reducedMotion));
        try{
            Files.createDirectories(FILE.getParent());
            try(var out=Files.newOutputStream(FILE)){p.store(out,"Blick");}
        }catch(IOException e){
            MinecraftClient.getInstance().player.sendMessage(Text.literal("保存失败，本次游戏中仍有效"),false);
            return false;
        }
        return true;
    }
    private static int status(boolean save) {
        var player=MinecraftClient.getInstance().player;
        if(save)save();
        player.sendMessage(Text.literal("Blick  ·  音量 "+volume+"%  ·  受伤提醒 "+(alerts?"开":"关")+"  ·  动效 "+(reducedMotion?"精简":"完整")),false);
        return 1;
    }
    static void ping(int type) {
        long now=Util.getMeasuringTimeMs();
        if(now-lastPing<110)return;
        lastPing=now;
        play(type);
    }
    // A quick acknowledgement must still be audible over the signal it answers.
    static void reply() {
        long now=Util.getMeasuringTimeMs();
        if(now-lastReply<200)return;
        lastReply=now;
        play(15);
    }
    static void hurt(boolean critical) {
        long now=Util.getMeasuringTimeMs();
        if(now-lastHurt<(critical?600:2200))return;
        lastHurt=now;
        play(critical?14:13);
    }
    private static void play(int type){play(type,volume);}
    static void play(int type,int volume){
        if(volume==0)return;
        var sound=SoundEvent.of(new Identifier("blick",CUES[type]));
        MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.master(sound,1f,volume/100f));
    }
}
