package dev.blick;

import net.minecraft.util.Identifier;

public final class Wire {
    public static final Identifier WATCH = id("watch");
    public static final Identifier CAST = id("cast");
    public static final Identifier FRAME = id("frame");
    public static final Identifier STOP = id("stop");
    public static final Identifier SIGNAL = id("signal");
    public static final Identifier EMOTE = id("emote");
    public static final Identifier MAP = id("map");
    public static final Identifier TILES = id("tiles");
    public static final int WIDTH = 144;
    public static final int HEIGHT = 90;
    public static final int FRAME_BYTES = 25920;
    public static final int EMOTE_SIZE = 32;
    public static final int EMOTE_BYTES = 4096;
    public static final int SIGHT = 64;
    public static final String[] NAMES = new String[]{"撤退", "推进", "正在路上", "全力进攻", "请求协助", "需要视野", "敌人消失", "敌方有视野", "标记", "谨慎", "按兵不动", "诱敌", "视野已清除"};
    public static final int[] COLORS = new int[]{
        16737118, 7131391, 5693371, 16153668, 5683455, 8514796, 16768088, 15631298, 11659258, 16756053, 12037325, 14659176, 9624710
    };

    private static Identifier id(String path) {
        return new Identifier("blick", path);
    }

    private Wire() {
    }
}
