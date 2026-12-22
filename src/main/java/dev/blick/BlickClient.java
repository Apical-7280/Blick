package dev.blick;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.Camera;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.InputUtil.Key;
import net.minecraft.client.util.InputUtil.Type;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.RaycastContext.FluidHandling;
import net.minecraft.world.RaycastContext.ShapeType;
import org.lwjgl.glfw.GLFW;

public final class BlickClient implements ClientModInitializer {
    private static KeyBinding observe;
    private static KeyBinding cycle;
    private static KeyBinding map;
    private static KeyBinding nextEmote;
    static KeyBinding emote;
    static KeyBinding interact;
    static KeyBinding assist;
    static KeyBinding reply;
    static KeyBinding settings;
    private static UUID assisting;
    static KeyBinding signal;
    static KeyBinding quickMap;
    static int kind = 8;
    private static int held;
    private static int emoteHeld;
    private static BlockPos pressedAt;
    private static boolean wasWatching;
    private static ClientWorld lastWorld;
    static final List<BlickClient.Ping> pings = new ArrayList<>();

    @Override
    public void onInitializeClient() {
        boolean xaero = FabricLoader.getInstance().isModLoaded("xaeroworldmap");
        observe = key("observe", 86);
        assist = key("assist", 82);
        cycle = key("cycle", xaero ? 91 : 93);
        map = key("map", xaero ? 74 : 77);
        signal = key("signal", 71);
        quickMap = key("quick_map", 72);
        interact = key("interact", 342);
        boolean mini = FabricLoader.getInstance().isModLoaded("xaerominimap");
        emote = key("emote", mini ? 75 : 66);
        nextEmote = key("choose_emote", 78);
        reply = key("reply", 73);
        settings = key("settings", 79);
        Party.register();
        Atlas.register();
        Emotes.reload();
        Feedback.init();
        AllyAlerts.init();
        LiveView.register();
        XaeroBridge.register();
        ClientPlayNetworking.registerGlobalReceiver(Wire.TILES, (mc, h, b, r) -> {
            UUID id = b.readUuid();
            String name = b.readString(32);
            BlockPos pos = b.readBlockPos();
            int count = b.readVarInt();
            if (count >= 0 && count <= 1600) {
                Map<BlockPos, Integer> cells = new HashMap<>();

                for (int i = 0; i < count; i++) {
                    cells.put(b.readBlockPos(), b.readInt());
                }

                mc.execute(() -> {
                    if (mc.getNetworkHandler() == h && Party.allowed(mc, id)) {
                        if (mc.currentScreen instanceof SightMap sm) {
                            sm.update(id, name, pos, cells);
                        } else if (mc.currentScreen instanceof CornerMap cm) {
                            cm.update(id, name, pos, cells);
                        } else {
                            XaeroBridge.update(id, name, pos, cells);
                        }
                    }
                });
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(
            Wire.SIGNAL,
            (mc, h, b, r) -> {
                long seq = b.readLong();
                UUID owner = b.readUuid();
                int type = b.readUnsignedByte();
                BlockPos pos = b.readBlockPos();
                String name = b.readString(32);
                UUID target = b.readBoolean() ? b.readUuid() : null;
                mc.execute(
                    () -> {
                        if (mc.getNetworkHandler() == h && Party.allowed(mc, owner) && type < Wire.NAMES.length) {
                            if (target == null || Party.allowed(mc, target)) {
                                pings.removeIf(
                                    p -> p.owner.equals(owner)
                                        && p.type == type
                                        && Objects.equals(p.target, target)
                                        && (target != null || p.origin.equals(pos))
                                );
                                if (pings.size() >= 32) {
                                    pings.remove(0);
                                }

                                pings.add(
                                    new BlickClient.Ping(
                                        seq, owner, type, pos, name, Util.getMeasuringTimeMs() + (target == null ? 5500 : 15000), new LinkedHashMap<>(), target
                                    )
                                );
                                Feedback.ping(type);
                            }
                        }
                    }
                );
            }
        );
        ClientPlayNetworking.registerGlobalReceiver(Wire.EMOTE, (mc, h, b, r) -> {
            UUID id = b.readUuid();
            byte[] data = new byte[4096];
            b.readBytes(data);
            mc.execute(() -> {
                if (mc.world != null && mc.getNetworkHandler() == h && Party.allowed(mc, id)) {
                    Emotes.receive(id, data);
                }
            });
        });
        ClientTickEvents.END_CLIENT_TICK.register(BlickClient::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> reset());
        HudRenderCallback.EVENT.register(BlickClient::hud);
        WorldRenderEvents.AFTER_ENTITIES.register(Emotes::render);
        WorldRenderEvents.LAST.register(SignalBeacon::draw);
    }

    private static void reset() {
        Party.reset();
        Atlas.reset();
        LiveView.reset();
        assisting = null;
        AllyAlerts.clear();
        Emotes.clear();
        pings.clear();
        held = emoteHeld = 0;
        wasWatching = false;
        lastWorld = null;
    }

    private static KeyBinding key(String name, int code) {
        return KeyBindingHelper.registerKeyBinding(new KeyBinding("key.blick." + name, Type.KEYSYM, code, "category.blick"));
    }

    static void hint(MinecraftClient mc, String s) {
        if (mc.player != null) {
            mc.player.sendMessage(Text.literal(s), true);
        }
    }

    static String name(MinecraftClient mc, UUID id) {
        PlayerListEntry entry = mc.getNetworkHandler().getPlayerListEntry(id);
        return entry == null ? "玩家" : entry.getProfile().getName();
    }

    private static void tick(MinecraftClient mc) {
        if (mc.player != null && mc.world != null && mc.getNetworkHandler() != null) {
            if (lastWorld != null && lastWorld != mc.world) {
                if (LiveView.watching != null) {
                    LiveView.watch(mc, null);
                }

                reset();
            }

            lastWorld = mc.world;
            if (LiveView.watching != null && mc.getNetworkHandler().getPlayerListEntry(LiveView.watching) == null) {
                LiveView.watch(mc, null);
            }

            Party.tick(mc);
            Atlas.tick(mc);
            LiveView.tick(mc);
            AllyAlerts.tick(mc);
            Emotes.tick();
            pings.removeIf(p -> p.expires < Util.getMeasuringTimeMs());
            if (mc.currentScreen != null) {
                if (mc.currentScreen instanceof InsetEditor && !LiveView.remote(mc)) {
                    mc.setScreen(null);
                }

                if (LiveView.watching != null && !(mc.currentScreen instanceof InsetEditor) && !keyDown(mc, assisting == null ? observe : assist)) {
                    LiveView.watch(mc, null);
                    assisting = null;
                    wasWatching = false;
                }

                held = emoteHeld = 0;
            } else if (settings.wasPressed()) {
                held = emoteHeld = 0;
                mc.setScreen(new BlickSettings());
            } else {
                if (reply.wasPressed()) {
                    Party.reply(mc, Screen.hasShiftDown());
                }

                while (cycle.wasPressed()) {
                    List<UUID> list = Party.roster();
                    LiveView.selected = list.isEmpty() ? mc.player.getUuid() : list.get((list.indexOf(LiveView.selected) + 1) % list.size());
                    hint(mc, "观察目标 · " + name(mc, LiveView.selected));
                    if (assisting == null && LiveView.watching != null) {
                        LiveView.watch(mc, LiveView.selected);
                    }
                }

                if (assist.wasPressed() && assist.isPressed()) {
                    assisting = AllyAlerts.focus();
                    if (assisting != null) {
                        LiveView.watch(mc, assisting);
                    } else {
                        hint(mc, "当前没有可观察的受伤队友");
                    }
                }

                if (assisting != null && (!assist.isPressed() || !assisting.equals(LiveView.watching) || AllyAlerts.down(assisting))) {
                    assisting = null;
                    wasWatching = false;
                }

                boolean down = observe.isPressed() || assisting != null;
                if (assisting == null && down && !wasWatching) {
                    if (LiveView.selected == null || mc.getNetworkHandler().getPlayerListEntry(LiveView.selected) == null) {
                        LiveView.selected = Party.roster().stream().findFirst().orElse(mc.player.getUuid());
                    }

                    LiveView.watch(mc, LiveView.selected);
                }

                if (!down && LiveView.watching != null) {
                    LiveView.watch(mc, null);
                }

                wasWatching = down;
                if (down && LiveView.near(mc) != null) {
                    long window = mc.getWindow().getHandle();
                    LiveView.panX = MathHelper.clamp(LiveView.panX + 0.25 * (axis(window, 262) - axis(window, 263)), -8.0, 8.0);
                    LiveView.panZ = MathHelper.clamp(LiveView.panZ + 0.25 * (axis(window, 264) - axis(window, 265)), -8.0, 8.0);
                }

                if (ClientPlayNetworking.canSend(Wire.SIGNAL)) {
                    if (interact.wasPressed() && interact.isPressed()) {
                        if (LiveView.remote(mc)) {
                            mc.setScreen(new InsetEditor());
                        } else {
                            LiveView.watch(mc, null);
                            mc.setScreen(new CornerMap());
                        }
                    } else if (quickMap.wasPressed() && quickMap.isPressed()) {
                        LiveView.watch(mc, null);
                        mc.setScreen(new SightMap(true));
                    } else if (map.wasPressed()) {
                        mc.setScreen(new SightMap());
                    } else if (nextEmote.wasPressed()) {
                        mc.setScreen(new EmotePicker());
                    } else {
                        boolean tapped = emote.wasPressed();
                        if (emote.isPressed()) {
                            if (++emoteHeld >= 4) {
                                mc.setScreen(new EmoteWheel());
                                emoteHeld = 0;
                                return;
                            }
                        } else {
                            if (tapped || emoteHeld > 0) {
                                Emotes.send();
                            }

                            emoteHeld = 0;
                        }

                        boolean clicked = signal.wasPressed();
                        if (signal.isPressed()) {
                            if (++held == 1) {
                                pressedAt = target(mc);
                            }

                            if (held == 4) {
                                mc.setScreen(new PingWheel(pressedAt, true));
                                held = 0;
                            }
                        } else {
                            if (held > 0 || clicked) {
                                send(mc, held > 0 ? pressedAt : target(mc), 8);
                            }

                            held = 0;
                        }
                    }
                }
            }
        }
    }

    private static int axis(long window, int key) {
        return InputUtil.isKeyPressed(window, key) ? 1 : 0;
    }

    static void resumeObservation(MinecraftClient mc) {
        if (LiveView.watching != null) {
            observe.setPressed(keyDown(mc, observe));
            if (assisting != null) {
                assist.setPressed(keyDown(mc, assist));
            }
        }
    }

    static boolean endObservation(MinecraftClient mc, int key, int scan, int button) {
        KeyBinding binding = assisting == null ? observe : assist;
        if (button < 0 ? binding.matchesKey(key, scan) : binding.matchesMouse(button)) {
            assisting = null;
            LiveView.watch(mc, null);
            wasWatching = false;
            return true;
        } else {
            return false;
        }
    }

    private static boolean keyDown(MinecraftClient mc, KeyBinding binding) {
        Key key = KeyBindingHelper.getBoundKeyOf(binding);
        long window = mc.getWindow().getHandle();

        return switch (key.getCategory()) {
            case MOUSE -> GLFW.glfwGetMouseButton(window, key.getCode()) == 1;
            case KEYSYM -> key.getCode() >= 0 && InputUtil.isKeyPressed(window, key.getCode());
            default -> binding.isPressed();
        };
    }

    static BlockPos aim(MinecraftClient mc, Camera camera) {
        Vec3d eye = camera.getPos();
        BlockHitResult hit = mc.world
            .raycast(
                new RaycastContext(
                    eye, eye.add(Vec3d.fromPolar(camera.getPitch(), camera.getYaw()).multiply(64.0)), ShapeType.OUTLINE, FluidHandling.ANY, mc.player
                )
            );
        return hit.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK ? hit.getBlockPos() : null;
    }

    static BlockPos target(MinecraftClient mc) {
        if (!LiveView.remote(mc)) {
            return aim(mc, mc.gameRenderer.getCamera());
        } else {
            return LiveView.fresh() && !LiveView.transitioning() ? LiveView.remoteHit : null;
        }
    }

    static void send(MinecraftClient mc, BlockPos pos, int type) {
        if (pos == null) {
            hint(mc, "请瞄准可见方块");
        } else {
            PacketByteBuf out = PacketByteBufs.create();
            out.writeByte(type);
            out.writeBlockPos(pos);
            ClientPlayNetworking.send(Wire.SIGNAL, out);
        }
    }

    private static int place(List<BlickClient.HudBox> occupied, int x, int y, int half, boolean altitude, int h) {
        int left = x - half - 17;
        int right = x + half + 2;
        int below = altitude ? 22 : 13;
        int base = MathHelper.clamp(y, 7, h - below - 2);

        for (int i = 0; i <= 12; i++) {
            int offset = (i + 1) / 2 * (i % 2 == 0 ? 1 : -1);
            int row = base + offset * 19;
            if (row >= 7 && row + below <= h - 2) {
                boolean clear = true;

                for (BlickClient.HudBox box : occupied) {
                    if (box.overlaps(left, row - 5, right, row + below)) {
                        clear = false;
                        break;
                    }
                }

                if (clear) {
                    occupied.add(new BlickClient.HudBox(left, row - 5, right, row + below));
                    return row;
                }
            }
        }

        return -1;
    }

    private static void hud(DrawContext ctx, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null && !mc.options.hudHidden && !(mc.currentScreen instanceof HudLayout)) {
            int w = mc.getWindow().getScaledWidth();
            int h = mc.getWindow().getScaledHeight();
            Camera cam = mc.gameRenderer.getCamera();
            boolean remote = LiveView.remote(mc) && LiveView.fresh();
            Vec3d eye = remote ? LiveView.remoteEye : cam.getPos();
            float yaw = remote ? LiveView.remoteYaw : cam.getYaw();
            float pitch = remote ? LiveView.remotePitch : cam.getPitch();
            Vec3d f = Vec3d.fromPolar(pitch, yaw);
            Vec3d right = Vec3d.fromPolar(0.0F, yaw + 90.0F);
            Vec3d up = right.crossProduct(f);
            ArrayList<BlickClient.HudBox> occupied = new ArrayList<>();
            MiniProjection mini = MiniProjection.current();
            if (mini != null) {
                int r = mini.radius() + 6;
                occupied.add(new BlickClient.HudBox(mini.x() - r, mini.y() - r, mini.x() + r, mini.y() + r + 14));
            }

            occupied.add(new BlickClient.HudBox(w / 2 - 11, h / 2 - 11, w / 2 + 11, h / 2 + 11));
            occupied.add(new BlickClient.HudBox(w / 2 - 96, h - (mc.interactionManager.hasStatusBars() ? 51 : 25), w / 2 + 96, h));
            InsetEditor.Box inset = InsetEditor.bounds(w, h);
            if (LiveView.insetActive()) {
                occupied.add(new BlickClient.HudBox(inset.x() - 3, inset.y() - 3, inset.x() + inset.w() + 3, inset.y() + inset.h() + 19));
            }

            BlickClient.HudBox badge = null;
            BlickClient.HudBox sharing = null;
            if (LiveView.watching != null) {
                int bw = mc.textRenderer.getWidth(name(mc, LiveView.watching)) + 92;
                badge = HudLayout.locate(HudLayout.Part.WATCH, w, h, bw, 20, occupied);
                if (badge != null) {
                    occupied.add(badge);
                }
            }

            if (LiveView.casting) {
                sharing = HudLayout.locate(HudLayout.Part.CAST, w, h, 100, 20, occupied);
                if (sharing == null) {
                    sharing = new BlickClient.HudBox(7, h - 27, 107, h - 7);
                }

                occupied.add(sharing);
            }

            AllyAlerts.draw(ctx, mc, w, h, occupied);
            Party.draw(ctx, mc, w, h, occupied);
            occupied.add(new BlickClient.HudBox(0, h - 76, w, h));
            BlickClient.Ping pending = Party.incoming(mc);

            for (int i = pings.size() - 1; i >= 0 && !LiveView.transitioning(); i--) {
                BlickClient.Ping p = pings.get(i);
                Vec3d d = Vec3d.ofCenter(p.pos()).subtract(eye);
                double depth = d.dotProduct(f);
                double x = d.dotProduct(right);
                double y = -d.dotProduct(up);
                double viewHeight = remote ? Math.min(h, w / LiveView.remoteAspect) : h;
                double fov = remote ? LiveView.remoteFov : mc.options.getFov().getValue().intValue();
                double focal = viewHeight * 0.5 / Math.tan(Math.toRadians(fov * 0.5));
                double dx = x * focal / Math.max(0.01, depth);
                double dy = y * focal / Math.max(0.01, depth);
                double limitX = Math.max(12.0, w * 0.5 - 45.0);
                double limitY = Math.max(12.0, h * 0.5 - 31.0);
                boolean edge = depth <= 0.0 || Math.abs(dx) > limitX || Math.abs(dy) > limitY;
                if (edge) {
                    if (depth <= 0.0 && Math.abs(x) + Math.abs(y) < 0.05 * d.length()) {
                        dx = 0.0;
                        dy = 1.0;
                    }

                    double k = Math.max(Math.abs(dx) / limitX, Math.abs(dy) / limitY);
                    if (k > 0.0) {
                        dx /= k;
                        dy /= k;
                    }
                }

                int sx = (int)(w * 0.5 + dx);
                int sy = (int)(h * 0.5 + dy);
                String arrow = edge ? (Math.abs(dx / limitX) > Math.abs(dy / limitY) ? (dx > 0.0 ? "→ " : "← ") : (dy > 0.0 ? "↓ " : "↑ ")) : "◆ ";
                int height = p.pos().getY() - MathHelper.floor(eye.y);
                String label = (edge ? arrow : "") + p.label(mc) + " " + Math.round(d.length()) + "m";
                label = label + Party.receipt(mc, p);
                if (p == pending) {
                    label = label + "  [" + reply.getBoundKeyLocalizedText().getString() + "] 回应";
                }

                label = mc.textRenderer.trimToWidth(label, w - 46);
                int half = mc.textRenderer.getWidth(label) / 2 + 3;
                sx = MathHelper.clamp(sx, half + 19, w - half - 5);
                if (LiveView.insetActive() && inset.contains(MathHelper.clamp(inset.x() + inset.w() / 2, sx - half - 15, sx + half), sy)) {
                    int bottom = inset.y() + inset.h() + 25;
                    sy = bottom < h - 25 ? bottom : inset.y() - 25;
                }

                int pulseX = (int)(w * 0.5 + dx);
                int pulseY = (int)(h * 0.5 + dy);
                if ((!LiveView.insetActive() || !inset.contains(pulseX, pulseY)) && (mini == null || !mini.inside(pulseX, pulseY))) {
                    TacticalUi.pulse(ctx, p, pulseX, pulseY, edge ? 18 : 30);
                }

                sy = place(occupied, sx, Math.min(sy, h - 91), half, Math.abs(height) > 3, h);
                if (sy >= 0) {
                    int color = 0xFF000000 | Wire.COLORS[p.type];
                    ctx.fill(sx - half - 15, sy - 4, sx + half, sy + 12, TacticalUi.alpha(TacticalUi.PANEL, 238));
                    TacticalUi.glyph(ctx, p.type, sx - half - 7, sy + 4, 1, color);
                    int length = Math.round((2 * half + 15) * MathHelper.clamp((float)(p.expires - Util.getMeasuringTimeMs()) / p.lifetime(), 0.0F, 1.0F));
                    ctx.fill(sx - half - 15, sy + 11, sx - half - 15 + length, sy + 12, color);
                    ctx.drawCenteredTextWithShadow(mc.textRenderer, label, sx, sy, 0xFF000000 | Wire.COLORS[p.type]);
                    if (Math.abs(height) > 3) {
                        ctx.drawCenteredTextWithShadow(mc.textRenderer, (height > 0 ? "↑" : "↓") + Math.abs(height), sx, sy + 11, -1118482);
                    }
                }
            }

            if (badge != null) {
                String player = name(mc, LiveView.watching);
                String status = remote ? Math.round(mc.player.getPos().distanceTo(eye)) + "m" : "跟随";
                if (LiveView.remote(mc) && !remote) {
                    status = "连接中";
                }

                if (LiveView.transitioning()) {
                    status = "切换中";
                }

                int split = 31 + mc.textRenderer.getWidth(player);
                ctx.getMatrices().push();
                ctx.getMatrices().translate(badge.left() - 7, badge.top() - 7, 0.0F);
                ctx.fill(7, 7, split + mc.textRenderer.getWidth(status) + 17, 27, TacticalUi.alpha(TacticalUi.PANEL, 239));
                ctx.fill(7, 7, 9, 27, TacticalUi.ACCENT);
                TacticalUi.face(ctx, LiveView.watching, 13, 11, 12);
                ctx.drawTextWithShadow(mc.textRenderer, player, 30, 13, -787713);
                ctx.fill(split + 3, 12, split + 4, 22, TacticalUi.LINE);
                ctx.drawTextWithShadow(mc.textRenderer, status, split + 10, 13, TacticalUi.ACCENT);
                ctx.getMatrices().pop();
            }

            if (sharing != null) {
                int x = sharing.left();
                int y = sharing.top();
                ctx.fill(x, y, x + 93, y + 20, TacticalUi.alpha(TacticalUi.PANEL, 231));
                ctx.fill(x + 6, y + 8, x + 10, y + 12, TacticalUi.ACCENT);
                ctx.drawTextWithShadow(mc.textRenderer, "正在分享游戏视角", x + 15, y + 6, TacticalUi.ACCENT);
            }
        }
    }

    record HudBox(int left, int top, int right, int bottom) {
        boolean overlaps(int l, int t, int r, int b) {
            return l < this.right && r > this.left && t < this.bottom && b > this.top;
        }
    }

    record Ping(long seq, UUID owner, int type, BlockPos origin, String sender, long expires, Map<UUID, Integer> answers, UUID target) {
        BlockPos pos() {
            if (this.target == null) {
                return this.origin;
            }

            ClientPlayerEntity self = MinecraftClient.getInstance().player;
            return self != null && this.target.equals(self.getUuid()) ? self.getBlockPos() : Party.position(this.target, this.origin);
        }

        int lifetime() {
            return this.target == null ? 5500 : 15000;
        }

        String label(MinecraftClient mc) {
            return this.target == null ? Wire.NAMES[this.type] : "跟踪 " + BlickClient.name(mc, this.target);
        }
    }
}
