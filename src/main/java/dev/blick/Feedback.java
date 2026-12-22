package dev.blick;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

final class Feedback {
    static final String[] CUES = new String[]{
        "retreat",
        "push",
        "on_way",
        "attack",
        "assist",
        "need_vision",
        "missing",
        "enemy_vision",
        "mark",
        "caution",
        "hold",
        "bait",
        "clear",
        "hurt",
        "critical",
        "reply"
    };
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("blick/feedback.properties");
    static int volume = 65;
    static int sharing = 0;
    static boolean roster = true;
    static boolean locate = true;
    static boolean alerts = true;
    static boolean reducedMotion;
    private static long lastPing;
    private static long lastHurt;

    static void init() {
        if (Files.isRegularFile(FILE)) {
            Properties p = new Properties();

            try (InputStream in = Files.newInputStream(FILE)) {
                p.load(in);
                volume = Math.min(100, Math.max(0, Integer.parseInt(p.getProperty("volume", "65"))));
                roster = Boolean.parseBoolean(p.getProperty("roster", "true"));
                locate = Boolean.parseBoolean(p.getProperty("locate", "true"));
                sharing = Math.min(2, Math.max(0, Integer.parseInt(p.getProperty("sharing", "0"))));
                alerts = Boolean.parseBoolean(p.getProperty("alerts", "true"));
                reducedMotion = Boolean.parseBoolean(p.getProperty("reducedMotion", "false"));
            } catch (IOException | IllegalArgumentException var6) {
            }
        }

        ClientCommandRegistrationCallback.EVENT
            .register(
                (dispatcher, access) -> dispatcher.register(
                    ClientCommandManager.literal("blick")
                        .executes(c -> status(false))
                        .then(
                            ClientCommandManager.literal("volume")
                                .then(ClientCommandManager.argument("percent", IntegerArgumentType.integer(0, 100)).executes(c -> {
                                    volume = IntegerArgumentType.getInteger(c, "percent");
                                    play(8);
                                    return status(true);
                                }))
                        )
                        .then(
                            ClientCommandManager.literal("preview")
                                .then(ClientCommandManager.argument("number", IntegerArgumentType.integer(1, CUES.length)).executes(c -> {
                                    int i = IntegerArgumentType.getInteger(c, "number") - 1;
                                    play(i);
                                    c.getSource().sendFeedback(Text.translatable("subtitles.blick." + CUES[i]));
                                    return 1;
                                }))
                        )
                        .then(ClientCommandManager.literal("alerts").then(ClientCommandManager.literal("on").executes(c -> {
                            alerts = true;
                            return status(true);
                        })).then(ClientCommandManager.literal("off").executes(c -> {
                            alerts = false;
                            AllyAlerts.clear();
                            return status(true);
                        })))
                        .then(ClientCommandManager.literal("motion").then(ClientCommandManager.literal("full").executes(c -> {
                            reducedMotion = false;
                            return status(true);
                        })).then(ClientCommandManager.literal("reduced").executes(c -> {
                            reducedMotion = true;
                            return status(true);
                        })))
                )
            );
    }

    static void apply(MinecraftClient mc, int scope, boolean show, boolean warn, boolean focus, boolean reduced, int level) {
        sharing = scope;
        roster = show;
        alerts = warn;
        locate = focus;
        reducedMotion = reduced;
        volume = level;
        if (!alerts) {
            AllyAlerts.clear();
        }

        Party.tick(mc);
        if (save()) {
            BlickClient.hint(mc, "协作设置已保存");
        }
    }

    private static boolean save() {
        Properties p = new Properties();
        p.setProperty("sharing", String.valueOf(sharing));
        p.setProperty("roster", String.valueOf(roster));
        p.setProperty("locate", String.valueOf(locate));
        p.setProperty("volume", String.valueOf(volume));
        p.setProperty("alerts", String.valueOf(alerts));
        p.setProperty("reducedMotion", String.valueOf(reducedMotion));

        try {
            Files.createDirectories(FILE.getParent());

            try (OutputStream out = Files.newOutputStream(FILE)) {
                p.store(out, "Blick");
            }
        } catch (IOException e) {
            MinecraftClient.getInstance().player.sendMessage(Text.literal("保存失败，本次游戏中仍有效"), false);
            return false;
        }
        return true;
    }

    private static int status(boolean save) {
        ClientPlayerEntity player = MinecraftClient.getInstance().player;
        if (save) {
            save();
        }

        player.sendMessage(Text.literal("Blick  ·  音量 " + volume + "%  ·  受伤提醒 " + (alerts ? "开" : "关") + "  ·  动效 " + (reducedMotion ? "精简" : "完整")), false);
        return 1;
    }

    static void ping(int type) {
        long now = Util.getMeasuringTimeMs();
        if (now - lastPing >= 110L) {
            lastPing = now;
            play(type);
        }
    }

    static void hurt(boolean critical) {
        long now = Util.getMeasuringTimeMs();
        if (now - lastHurt >= (critical ? 600 : 2200)) {
            lastHurt = now;
            play(critical ? 14 : 13);
        }
    }

    private static void play(int type) {
        play(type, volume);
    }

    static void play(int type, int volume) {
        if (volume != 0) {
            SoundEvent sound = SoundEvent.of(new Identifier("blick", CUES[type]));
            MinecraftClient.getInstance().getSoundManager().play(PositionedSoundInstance.master(sound, 1.0F, volume / 100.0F));
        }
    }
}
