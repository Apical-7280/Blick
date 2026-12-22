package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.render.Camera;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.RaycastContext.FluidHandling;
import net.minecraft.world.RaycastContext.ShapeType;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

public final class LiveView {
    static UUID selected;
    static UUID watching;
    private static UUID subscription;
    static boolean casting;
    static BlockPos remoteHit;
    static Vec3d remoteEye;
    static float remoteYaw;
    static float remotePitch;
    static float remoteFov = 70.0F;
    static float remoteAspect = 1.6F;
    static long received;
    static double panX;
    static double panZ;
    private static long captured;
    private static final ByteBuffer pixels = BufferUtils.createByteBuffer(51840);
    private static SimpleFramebuffer small;
    private static NativeImageBackedTexture texture;
    private static final Identifier FEED = new Identifier("blick", "live/frame");

    public static boolean isBroadcasting() {
        return casting;
    }

    static void watch(MinecraftClient mc, UUID target) {
        if (target != null || watching != null) {
            watching = target;
            clearFrame();
            panX = panZ = 0.0;
            syncSubscription(mc);
        }
    }

    static void syncSubscription(MinecraftClient mc) {
        UUID target = remote(mc) && !mc.player.getUuid().equals(watching) ? watching : null;
        if (!Objects.equals(subscription, target) && ClientPlayNetworking.canSend(Wire.WATCH)) {
            subscription = target;
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeUuid(target == null ? mc.player.getUuid() : target);
            ClientPlayNetworking.send(Wire.WATCH, buf);
        }
    }

    public static PlayerEntity near(MinecraftClient mc) {
        if (watching != null && !casting && mc.world != null && mc.player != null) {
            PlayerEntity target = mc.world.getPlayerByUuid(watching);
            return target != null && target.squaredDistanceTo(mc.player) < 2304.0 ? target : null;
        } else {
            return null;
        }
    }

    public static Vec3d cameraDestination(MinecraftClient mc, float delta) {
        PlayerEntity target = near(mc);
        if (target == null) {
            return null;
        }

        Vec3d eye = target.getCameraPosVec(delta);
        Vec3d forward = Vec3d.fromPolar(0.0F, target.getYaw(delta));
        Vec3d offset = eye.subtract(forward.multiply(3.6)).add(panX, 1.8, panZ);
        BlockHitResult hit = mc.world.raycast(new RaycastContext(eye, offset, ShapeType.COLLIDER, FluidHandling.NONE, target));
        return hit.getPos().lerp(eye, 0.08);
    }

    public static void capture() {
        MinecraftClient mc = MinecraftClient.getInstance();
        long now = Util.getMeasuringTimeMs();
        if (casting && mc.world != null && mc.player != null && now - captured >= 160L && mc.currentScreen == null) {
            captured = now;
            int read = GL11.glGetInteger(36010);
            int draw = GL11.glGetInteger(36006);
            Framebuffer main = mc.getFramebuffer();

            try {
                if (small == null) {
                    small = new SimpleFramebuffer(144, 90, false, MinecraftClient.IS_SYSTEM_MAC);
                }

                GL30.glBindFramebuffer(36008, main.fbo);
                GL30.glBindFramebuffer(36009, small.fbo);
                GL30.glBlitFramebuffer(0, 0, main.viewportWidth, main.viewportHeight, 0, 0, 144, 90, 16384, 9729);
                GL30.glBindFramebuffer(36008, small.fbo);
                pixels.clear();
                GL11.glReadPixels(0, 0, 144, 90, 6408, 5121, pixels);
            } finally {
                GL30.glBindFramebuffer(36008, read);
                GL30.glBindFramebuffer(36009, draw);
                RenderSystem.viewport(0, 0, main.viewportWidth, main.viewportHeight);
            }

            Camera camera = mc.gameRenderer.getCamera();
            BlockPos hit = BlickClient.aim(mc, camera);
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeBoolean(hit != null);
            buf.writeBlockPos(hit == null ? BlockPos.ORIGIN : hit);
            Vec3d eye = camera.getPos();
            buf.writeDouble(eye.x);
            buf.writeDouble(eye.y);
            buf.writeDouble(eye.z);
            buf.writeFloat(camera.getYaw());
            buf.writeFloat(camera.getPitch());
            buf.writeFloat(mc.options.getFov().getValue().intValue());
            buf.writeFloat((float)main.viewportWidth / main.viewportHeight);

            for (int y = 89; y >= 0; y--) {
                for (int x = 0; x < 144; x++) {
                    int i = 4 * (y * 144 + x);
                    int rgb = (pixels.get(i) & 248) << 8 | (pixels.get(i + 1) & 252) << 3 | (pixels.get(i + 2) & 255) >> 3;
                    buf.writeShort(rgb);
                }
            }

            ClientPlayNetworking.send(Wire.FRAME, buf);
        }
    }

    static void receive(UUID target, BlockPos hit, Vec3d eye, float yaw, float pitch, float fov, float aspect, byte[] data) {
        if (target.equals(watching)) {
            remoteHit = hit;
            remoteEye = eye;
            remoteYaw = yaw;
            remotePitch = pitch;
            remoteFov = fov;
            remoteAspect = aspect;
            received = Util.getMeasuringTimeMs();
            if (near(MinecraftClient.getInstance()) == null) {
                if (texture == null) {
                    texture = new NativeImageBackedTexture(144, 90, false);
                    MinecraftClient.getInstance().getTextureManager().registerTexture(FEED, texture);
                }

                NativeImage image = texture.getImage();

                for (int y = 0; y < 90; y++) {
                    for (int x = 0; x < 144; x++) {
                        int i = 2 * (y * 144 + x);
                        int v = (data[i] & 255) << 8 | data[i + 1] & 255;
                        image.setColor(x, y, 0xFF000000 | (v & 31) * 255 / 31 << 16 | (v >> 5 & 63) * 255 / 63 << 8 | (v >> 11) * 255 / 31);
                    }
                }

                texture.upload();
            }
        }
    }

    static boolean remote(MinecraftClient mc) {
        return watching != null && mc.player != null && !watching.equals(mc.player.getUuid()) && near(mc) == null;
    }

    public static void background(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (remote(mc)) {
            int w = mc.getWindow().getScaledWidth();
            int h = mc.getWindow().getScaledHeight();
            if (texture != null && received != 0L && Util.getMeasuringTimeMs() - received <= 2000L) {
                int fw = Math.min(w, Math.round(h * remoteAspect));
                int fh = Math.min(h, Math.round(w / remoteAspect));
                ctx.fill(0, 0, w, h, -15722984);
                ctx.drawTexture(FEED, (w - fw) / 2, (h - fh) / 2, fw, fh, 0.0F, 0.0F, 144, 90, 144, 90);
            } else {
                ctx.fill(0, 0, w, h, -15194839);
                ctx.drawCenteredTextWithShadow(mc.textRenderer, "等待对方游戏画面…", w / 2, h / 2 - 22, 12311510);
            }
        }
    }

    static void clearFrame() {
        remoteHit = null;
        remoteEye = null;
        received = 0L;
        if (texture != null) {
            MinecraftClient.getInstance().getTextureManager().destroyTexture(FEED);
            texture = null;
        }
    }

    static void reset() {
        clearFrame();
        selected = watching = subscription = null;
        casting = false;
        panX = panZ = 0.0;
        if (small != null) {
            small.delete();
            small = null;
        }
    }
}
