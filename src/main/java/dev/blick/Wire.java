package dev.blick;

import net.minecraft.util.Identifier;

public final class Wire {
    public static final Identifier WATCH = id("watch_v6");
    public static final Identifier CAST = id("cast_v6");
    public static final Identifier FRAME = id("frame_v6");
    public static final Identifier STOP = id("stop_v6");
    public static final Identifier SIGNAL = id("signal_v6");
    public static final Identifier EMOTE = id("emote");
    public static final Identifier MAP = id("map");
    public static final Identifier TILES = id("tiles");
    static final Identifier SHARE = id("share");
    static final Identifier PARTY = id("party_v6");
    static final Identifier REPLY = id("reply");
    static final Identifier ROUTE = id("route");
    static final Identifier TRACK = id("track");
    static final Identifier FALL = id("fall");
    static final int MAX_NODES = 24;
    static final int ROUTE_MS = 45000;
    static final int TRACK_MS = 15000;
    static final int COOP = 0;
    static final int TEAM_ONLY = 1;
    static final int PRIVATE = 2;
    static final Identifier HURT = id("hurt");
    static final Identifier DEMAND = id("demand");
    static final Identifier CAPTURE = id("capture");
    static final int WIDTH = 640;
    static final int HEIGHT = 360;
    static final int MAX_JPEG = 31500;
    static final int MAX_AGE_MS = 750;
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
