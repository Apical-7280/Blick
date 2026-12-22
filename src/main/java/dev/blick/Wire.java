package dev.blick;

import net.minecraft.util.Identifier;

public final class Wire {
    public static final Identifier WATCH = id("watch_v6"), CAST = id("cast_v6"), FRAME = id("frame_v6"),
            STOP = id("stop_v6"), SIGNAL = id("signal_v6"), EMOTE = id("emote_v8"), MAP = id("map"), TILES = id("tiles");
    static final Identifier SHARE=id("share"), PARTY=id("party_v6"), REPLY=id("reply");
    static final Identifier ROUTE=id("route"), TRACK=id("track"), FALL=id("fall");
    static final int MAX_NODES=24, ROUTE_MS=45000, TRACK_MS=15000;
    static final int COOP=0, TEAM_ONLY=1, PRIVATE=2;
    static final Identifier HURT = id("hurt"), DEMAND = id("demand"), CAPTURE = id("capture");
    static final Identifier RATES=id("rates_v10");
    static final Identifier ORBIT_OFFER=id("orbit_offer_v9"), ORBIT_DEMAND=id("orbit_demand_v9"),
            ORBIT_CAPTURE=id("orbit_capture_v9"), ORBIT_DECLINE=id("orbit_decline_v9");
    static final Identifier VIEW_FRAME=id("view_frame_v9"),PICK=id("pick_v9"),PICK_SEND=id("pick_send_v9");
    static final int ORBIT_DISABLED=1, ORBIT_UNSUPPORTED=2, ORBIT_BLOCKED=3, ORBIT_BUSY=4;
    static final int WIDTH = 640, HEIGHT = 360, MAX_JPEG = 31500, MAX_AGE_MS = 750;
    public static final int EMOTE_SIZE = 32, EMOTE_BYTES = EMOTE_SIZE * EMOTE_SIZE * 4;
    public static final int SIGHT = 64;
    public static final String[] NAMES = {"撤退", "推进", "正在路上", "全力进攻", "请求协助", "需要视野", "敌人消失", "敌方有视野",
            "标记", "谨慎", "按兵不动", "诱敌", "视野已清除"};
    public static final int[] COLORS = {0xff635e,0x6cd0ff,0x56dfbb,0xf67c44,0x56b8ff,0x81ecec,0xffdc58,
            0xee83c2,0xb1e7fa,0xffad55,0xb7accd,0xdfae68,0x92dc86};
    static final int MAX_EMOTE_FRAMES=6;
    static boolean validEmote(int bytes){return bytes>0 && bytes<=MAX_EMOTE_FRAMES*EMOTE_BYTES && bytes%EMOTE_BYTES==0;}
    private static Identifier id(String path) { return new Identifier("blick", path); }
    private Wire() {}
}
