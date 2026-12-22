package dev.blick;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.Camera;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.InputUtil.Key;
import net.minecraft.client.util.InputUtil.Type;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.sound.SoundEvents;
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
    private static KeyBinding emote;
    private static KeyBinding nextEmote;
    static KeyBinding signal;
    static int kind = 8;
    private static int held;
    private static BlockPos pressedAt;
    private static boolean wasWatching;
    private static ClientWorld lastWorld;
    static final List<BlickClient.Ping> pings = new ArrayList<>();

    @Override
    public void onInitializeClient() {
        observe = key("observe", 86);
        cycle = key("cycle", 93);
        map = key("map", 77);
        signal = key("signal", 71);
        emote = key("emote", 66);
        nextEmote = key("choose_emote", 78);
        Emotes.reload();
        ClientPlayNetworking.registerGlobalReceiver(Wire.CAST, (mc, h, b, r) -> {
            boolean on = b.readBoolean();
            mc.execute(() -> LiveView.casting = on);
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.STOP, (mc, h, b, r) -> mc.execute(() -> {
            LiveView.watching = null;
            LiveView.clearFrame();
            hint(mc, "观察已结束");
        }));
        ClientPlayNetworking.registerGlobalReceiver(Wire.FRAME, (mc, h, b, r) -> {
            UUID id = b.readUuid();
            boolean valid = b.readBoolean();
            BlockPos pos = b.readBlockPos();
            Vec3d eye = new Vec3d(b.readDouble(), b.readDouble(), b.readDouble());
            float yaw = b.readFloat();
            float pitch = b.readFloat();
            float fov = b.readFloat();
            float aspect = b.readFloat();
            byte[] pixels = new byte[25920];
            b.readBytes(pixels);
            mc.execute(() -> LiveView.receive(id, valid ? pos : null, eye, yaw, pitch, fov, aspect, pixels));
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.TILES, (mc, h, b, r) -> {
            UUID id = b.readUuid();
            String name = b.readString(32);
            BlockPos pos = b.readBlockPos();
            int count = b.readVarInt();
            if (count >= 0 && count <= 1000) {
                Map<BlockPos, Integer> cells = new HashMap<>();

                for (int i = 0; i < count; i++) {
                    cells.put(b.readBlockPos(), b.readInt());
                }

                mc.execute(() -> {
                    if (mc.currentScreen instanceof SightMap sm) {
                        sm.update(id, name, pos, cells);
                    }
                });
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.SIGNAL, (mc, h, b, r) -> {
            int type = b.readUnsignedByte();
            BlockPos pos = b.readBlockPos();
            String name = b.readString(32);
            mc.execute(() -> {
                if (mc.player != null && type < Wire.NAMES.length) {
                    if (pings.size() >= 32) {
                        pings.remove(0);
                    }

                    pings.add(new BlickClient.Ping(type, pos, name, Util.getMeasuringTimeMs() + 5500L));
                    mc.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 0.7F, 0.7F + type * 0.07F);
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.EMOTE, (mc, h, b, r) -> {
            UUID id = b.readUuid();
            byte[] data = new byte[4096];
            b.readBytes(data);
            mc.execute(() -> {
                if (mc.world != null) {
                    Emotes.receive(id, data);
                }
            });
        });
        ClientTickEvents.END_CLIENT_TICK.register(BlickClient::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> reset());
        HudRenderCallback.EVENT.register(BlickClient::hud);
        WorldRenderEvents.AFTER_ENTITIES.register(Emotes::render);
    }

    private static void reset() {
        LiveView.reset();
        Emotes.clear();
        pings.clear();
        held = 0;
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

    private static List<UUID> roster(MinecraftClient mc) {
        return mc.getNetworkHandler().getPlayerList().stream().map(e -> e.getProfile().getId()).filter(id -> !id.equals(mc.player.getUuid())).sorted().toList();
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

            LiveView.syncSubscription(mc);
            Emotes.tick();
            pings.removeIf(p -> p.expires < Util.getMeasuringTimeMs());
            if (mc.currentScreen != null) {
                if (LiveView.watching != null && !observationKeyDown(mc)) {
                    LiveView.watch(mc, null);
                    wasWatching = false;
                }

                held = 0;
            } else {
                while (cycle.wasPressed()) {
                    List<UUID> list = roster(mc);
                    LiveView.selected = list.isEmpty() ? mc.player.getUuid() : list.get((list.indexOf(LiveView.selected) + 1) % list.size());
                    hint(mc, "观察目标 · " + name(mc, LiveView.selected));
                    if (LiveView.watching != null) {
                        LiveView.watch(mc, LiveView.selected);
                    }
                }

                boolean down = observe.isPressed();
                if (down && !wasWatching) {
                    if (LiveView.selected == null || mc.getNetworkHandler().getPlayerListEntry(LiveView.selected) == null) {
                        LiveView.selected = roster(mc).stream().findFirst().orElse(mc.player.getUuid());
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
                    if (map.wasPressed()) {
                        mc.setScreen(new SightMap());
                    } else if (nextEmote.wasPressed()) {
                        mc.setScreen(new EmotePicker());
                    } else {
                        if (emote.wasPressed()) {
                            Emotes.send();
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

    private static boolean observationKeyDown(MinecraftClient mc) {
        Key key = KeyBindingHelper.getBoundKeyOf(observe);
        long window = mc.getWindow().getHandle();

        return switch (key.getCategory()) {
            case MOUSE -> GLFW.glfwGetMouseButton(window, key.getCode()) == 1;
            case KEYSYM -> key.getCode() >= 0 && InputUtil.isKeyPressed(window, key.getCode());
            default -> observe.isPressed();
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
        if (LiveView.remote(mc)) {
            return Util.getMeasuringTimeMs() - LiveView.received < 2000L ? LiveView.remoteHit : null;
        } else {
            return aim(mc, mc.gameRenderer.getCamera());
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

    private static void hud(DrawContext ctx, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null && !mc.options.hudHidden) {
            int w = mc.getWindow().getScaledWidth();
            int h = mc.getWindow().getScaledHeight();
            Camera cam = mc.gameRenderer.getCamera();
            boolean remote = LiveView.remote(mc) && LiveView.remoteEye != null;
            Vec3d eye = remote ? LiveView.remoteEye : cam.getPos();
            float yaw = remote ? LiveView.remoteYaw : cam.getYaw();
            float pitch = remote ? LiveView.remotePitch : cam.getPitch();
            Vec3d f = Vec3d.fromPolar(pitch, yaw);
            Vec3d right = Vec3d.fromPolar(0.0F, yaw + 90.0F);
            Vec3d up = right.crossProduct(f);

            for (BlickClient.Ping p : pings) {
                Vec3d d = Vec3d.ofCenter(p.pos).subtract(eye);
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
                int height = p.pos.getY() - MathHelper.floor(eye.y);
                String label = arrow + Wire.NAMES[p.type] + " " + Math.round(d.length()) + "m";
                int half = mc.textRenderer.getWidth(label) / 2 + 3;
                ctx.fill(sx - half, sy - 3, sx + half, sy + 10, -1256579033);
                ctx.drawCenteredTextWithShadow(mc.textRenderer, label, sx, sy, 0xFF000000 | Wire.COLORS[p.type]);
                if (Math.abs(height) > 3) {
                    ctx.drawCenteredTextWithShadow(mc.textRenderer, (height > 0 ? "↑" : "↓") + Math.abs(height), sx, sy + 11, -1118482);
                }
            }

            if (LiveView.watching != null) {
                ctx.drawCenteredTextWithShadow(mc.textRenderer, "观察 · " + name(mc, LiveView.watching) + "   |   操作本体", w / 2, 8, -6886450);
            }

            if (LiveView.casting) {
                ctx.drawTextWithShadow(mc.textRenderer, "正在分享游戏视角", 6, h - 14, -6886450);
            }
        }
    }

    record Ping(int type, BlockPos pos, String sender, long expires) {
    }
}
