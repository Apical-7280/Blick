package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.SimpleFramebuffer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.render.Camera;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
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
    private static UUID preview;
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
    private static final ArrayDeque<Long> requests = new ArrayDeque<>();
    private static long captureRequest;
    private static long generation;
    private static boolean encoding;
    private static final ByteBuffer pixels = BufferUtils.createByteBuffer(691200);
    private static final BufferedImage image = new BufferedImage(640, 360, 5);
    private static SimpleFramebuffer small;
    private static final Executor encoder = worker("Blick JPEG encoder");
    private static final Executor decoder = worker("Blick JPEG decoder");
    private static NativeImageBackedTexture texture;
    private static final Identifier A = new Identifier("blick", "live/frame");
    private static final Identifier B = new Identifier("blick", "live/alternate");
    private static Identifier feed = A;
    private static Identifier outgoing;
    private static float outgoingAspect;
    private static long switchAt;
    private static long firstFrameAt;

    public static boolean isBroadcasting() {
        return casting;
    }

    private static Executor worker(String name) {
        return new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        }, new DiscardOldestPolicy());
    }

    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(Wire.CAST, (mc, h, b, r) -> {
            boolean on = b.readBoolean();
            mc.execute(() -> {
                casting = on;
                captureRequest = 0L;
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.CAPTURE, (mc, h, b, r) -> {
            long request = b.readLong();
            mc.execute(() -> {
                if (casting) {
                    captureRequest = request;
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(Wire.STOP, (mc, h, b, r) -> mc.execute(() -> {
            if (mc.player != null) {
                if (preview != null) {
                    preview(mc, null);
                } else {
                    watch(mc, null);
                }
            }

            BlickClient.hint(mc, "观察已结束");
        }));
        ClientPlayNetworking.registerGlobalReceiver(Wire.FRAME, (mc, h, b, r) -> {
            UUID source = b.readUuid();
            long token = b.readLong();
            VideoFrame frame = VideoFrame.read(b);
            if (frame != null) {
                mc.execute(() -> receive(mc, source, token, frame));
            }
        });
    }

    static void tick(MinecraftClient mc) {
        syncSubscription(mc);
        if (subscription != null) {
            long now = Util.getMeasuringTimeMs();

            while (!requests.isEmpty() && now - requests.getFirst() > 750L) {
                requests.removeFirst();
            }

            if (requests.size() < 7 && (requests.isEmpty() || now > requests.getLast())) {
                requests.addLast(now);
                PacketByteBuf out = PacketByteBufs.create();
                out.writeLong(now);
                ClientPlayNetworking.send(Wire.DEMAND, out);
            }
        }
    }

    private static void releaseOutgoing() {
        if (outgoing != null) {
            MinecraftClient.getInstance().getTextureManager().destroyTexture(outgoing);
        }

        outgoing = null;
    }

    private static void beginSwitch() {
        releaseOutgoing();
        outgoing = feed;
        outgoingAspect = remoteAspect;
        switchAt = Util.getMeasuringTimeMs();
        firstFrameAt = 0L;
        feed = feed == A ? B : A;
        texture = null;
        remoteEye = null;
        remoteHit = null;
        received = 0L;
    }

    static boolean transitioning() {
        return outgoing != null;
    }

    public static boolean reducedMotion() {
        return Feedback.reducedMotion;
    }

    static void prune(MinecraftClient mc) {
        if (selected != null && !Party.allowed(mc, selected)) {
            selected = null;
        }

        boolean lost = watching != null && !Party.allowed(mc, watching);
        if (lost) {
            watching = null;
        }

        if (preview != null && !Party.allowed(mc, preview)) {
            preview = null;
            lost = true;
        }

        if (lost) {
            clearFrame();
            syncSubscription(mc);
        }

        releaseOutgoing();
    }

    static void watch(MinecraftClient mc, UUID target) {
        if (target == null || Party.allowed(mc, target)) {
            if (!Objects.equals(target, watching)) {
                watching = target;
                panX = panZ = 0.0;
                syncSubscription(mc);
            }
        }
    }

    static void syncSubscription(MinecraftClient mc) {
        UUID target = preview != null ? preview : (remote(mc) ? watching : null);
        if (target != null && !ClientPlayNetworking.canSend(Wire.DEMAND)) {
            BlickClient.hint(mc, "远程观察需要服务器安装 Blick 0.7");
            watching = preview = target = null;
        }

        LocalView.perspective(mc, remote(mc));
        if (!Objects.equals(subscription, target)) {
            requests.clear();
            generation++;
            if (target != null && subscription != null && preview == null && LocalView.active() && fresh() && !Feedback.reducedMotion) {
                beginSwitch();
            } else if (target == null && LocalView.active()) {
                releaseOutgoing();
            } else {
                clearFrame();
            }

            subscription = target;
            if (!ClientPlayNetworking.canSend(Wire.WATCH)) {
                return;
            }

            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeUuid(target == null ? mc.player.getUuid() : target);
            ClientPlayNetworking.send(Wire.WATCH, buf);
        }
    }

    static void preview(MinecraftClient mc, UUID target) {
        if (target == null || Party.allowed(mc, target)) {
            if (!Objects.equals(preview, target)) {
                preview = target;
                syncSubscription(mc);
            }
        }
    }

    static void drawPreview(DrawContext ctx, int x, int y, int width, int height) {
        ctx.fill(x, y, x + width, y + height, -15984866);
        if (preview != null && fresh()) {
            int fw = Math.min(width, Math.round(height * remoteAspect));
            int fh = Math.min(height, Math.round(width / remoteAspect));
            ctx.drawTexture(feed, x + (width - fw) / 2, y + (height - fh) / 2, fw, fh, 0.0F, 0.0F, 640, 360, 640, 360);
            ctx.drawCenteredTextWithShadow(MinecraftClient.getInstance().textRenderer, "◇", x + width / 2, y + height / 2 - 4, -14239);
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
        if (casting && captureRequest != 0L && !encoding && mc.world != null && mc.player != null && mc.currentScreen == null) {
            long seq = captureRequest;
            captureRequest = 0L;
            int read = GL11.glGetInteger(36010);
            int draw = GL11.glGetInteger(36006);
            Framebuffer main = mc.getFramebuffer();

            try {
                if (small == null) {
                    small = new SimpleFramebuffer(640, 360, false, MinecraftClient.IS_SYSTEM_MAC);
                }

                GL30.glBindFramebuffer(36008, main.fbo);
                GL30.glBindFramebuffer(36009, small.fbo);
                GL30.glBlitFramebuffer(0, 0, main.viewportWidth, main.viewportHeight, 0, 360, 640, 0, 16384, 9729);
                GL30.glBindFramebuffer(36008, small.fbo);
                pixels.clear();
                GL11.glReadPixels(0, 0, 640, 360, 32992, 5121, pixels);
            } finally {
                GL30.glBindFramebuffer(36008, read);
                GL30.glBindFramebuffer(36009, draw);
                RenderSystem.viewport(0, 0, main.viewportWidth, main.viewportHeight);
            }

            Camera camera = mc.gameRenderer.getCamera();
            BlockPos hit = BlickClient.aim(mc, camera);
            Vec3d eye = camera.getPos();
            float yaw = camera.getYaw();
            float pitch = camera.getPitch();
            float fov = mc.options.getFov().getValue().intValue();
            float aspect = (float)main.viewportWidth / main.viewportHeight;
            ClientPlayNetworkHandler connection = mc.getNetworkHandler();
            encoding = true;
            encoder.execute(() -> {
                byte[] jpeg = null;

                try {
                    pixels.get(((DataBufferByte)image.getRaster().getDataBuffer()).getData());
                    jpeg = Jpeg.encode(image);
                } catch (IOException | RuntimeException var16) {
                } finally {
                    byte[] bytes = jpeg;
                    mc.execute(() -> {
                        encoding = false;
                        if (bytes != null && casting && mc.getNetworkHandler() == connection) {
                            PacketByteBuf buf = PacketByteBufs.create();
                            buf.writeLong(seq);
                            new VideoFrame(hit, eye, yaw, pitch, fov, aspect, bytes).write(buf);
                            ClientPlayNetworking.send(Wire.FRAME, buf);
                        }
                    });
                }
            });
        }
    }

    private static void receive(MinecraftClient mc, UUID source, long token, VideoFrame frame) {
        if (source.equals(subscription) && requests.contains(token)) {
            while (!requests.isEmpty() && requests.getFirst() <= token) {
                requests.removeFirst();
            }

            if (Util.getMeasuringTimeMs() - token <= 750L) {
                long session = generation;
                decoder.execute(() -> {
                    try {
                        int[] rgb = Jpeg.decode(frame.jpeg());
                        if (rgb != null) {
                            mc.execute(() -> {
                                if (session == generation && token > received && Util.getMeasuringTimeMs() - token <= 750L) {
                                    upload(frame, token, rgb);
                                }
                            });
                        }
                    } catch (IOException | RuntimeException var7) {
                    }
                });
            }
        }
    }

    private static void upload(VideoFrame frame, long token, int[] rgb) {
        if (texture == null) {
            firstFrameAt = Util.getMeasuringTimeMs();
            texture = new NativeImageBackedTexture(640, 360, false);
            MinecraftClient.getInstance().getTextureManager().registerTexture(feed, texture);
        }

        NativeImage dest = texture.getImage();

        for (int y = 0; y < 360; y++) {
            for (int x = 0; x < 640; x++) {
                dest.setColor(x, y, rgb[y * 640 + x]);
            }
        }

        texture.upload();
        remoteHit = frame.hit();
        remoteEye = frame.eye();
        remoteYaw = frame.yaw();
        remotePitch = frame.pitch();
        remoteFov = frame.fov();
        remoteAspect = frame.aspect();
        received = token;
    }

    static boolean fresh() {
        return texture != null && Util.getMeasuringTimeMs() - received <= 750L;
    }

    public static boolean remote(MinecraftClient mc) {
        return watching != null && mc.player != null && !watching.equals(mc.player.getUuid()) && near(mc) == null;
    }

    public static void background(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        LocalView.compose(ctx, mc, remote(mc));
    }

    public static int toastOffset(int w, int h) {
        InsetEditor.Box box = InsetEditor.bounds(w, h);
        return box.x() + box.w() > w - 163 && box.y() < 100 ? box.y() + box.h() + 22 : 0;
    }

    public static boolean insetActive() {
        return LocalView.active();
    }

    static void drawFeed(DrawContext ctx, MinecraftClient mc, int w, int h) {
        long now = Util.getMeasuringTimeMs();
        if (outgoing != null && now - switchAt >= 500L) {
            releaseOutgoing();
        }

        if (!fresh()) {
            ctx.fill(0, 0, w, h, -15194839);
            if (outgoing != null) {
                drawOutgoing(ctx, w, h, 1.0F - 0.5F * (float)(now - switchAt) / 500.0F);
            }

            ctx.drawCenteredTextWithShadow(mc.textRenderer, "等待对方游戏画面…", w / 2, h / 2 - 22, 12311510);
        } else {
            int fw = Math.min(w, Math.round(h * remoteAspect));
            int fh = Math.min(h, Math.round(w / remoteAspect));
            ctx.fill(0, 0, w, h, -15722984);
            ctx.drawTexture(feed, (w - fw) / 2, (h - fh) / 2, fw, fh, 0.0F, 0.0F, 640, 360, 640, 360);
            if (outgoing != null) {
                float t = MathHelper.clamp((float)(now - firstFrameAt) / 180.0F, 0.0F, 1.0F);
                if (t < 1.0F) {
                    drawOutgoing(ctx, w, h, 1.0F - t * t * (3.0F - 2.0F * t));
                    return;
                }

                releaseOutgoing();
            }

            int cx = w / 2;
            int cy = h / 2;

            for (int i = -5; i <= 5; i++) {
                int y = 5 - Math.abs(i);
                ctx.fill(cx + i, cy + y, cx + i + 1, cy + y + 1, -14239);
                ctx.fill(cx + i, cy - y, cx + i + 1, cy - y + 1, -14239);
            }
        }
    }

    private static void drawOutgoing(DrawContext ctx, int w, int h, float opacity) {
        int fw = Math.min(w, Math.round(h * outgoingAspect));
        int fh = Math.min(h, Math.round(w / outgoingAspect));
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, opacity);

        try {
            ctx.drawTexture(outgoing, (w - fw) / 2, (h - fh) / 2, fw, fh, 0.0F, 0.0F, 640, 360, 640, 360);
        } finally {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.disableBlend();
        }
    }

    static void clearFrame() {
        releaseOutgoing();
        remoteHit = null;
        remoteEye = null;
        received = 0L;
        if (texture != null) {
            MinecraftClient.getInstance().getTextureManager().destroyTexture(feed);
            texture = null;
        }
    }

    static void reset() {
        generation++;
        requests.clear();
        captureRequest = 0L;
        LocalView.reset();
        clearFrame();
        selected = watching = subscription = preview = null;
        casting = false;
        panX = panZ = 0.0;
        if (small != null) {
            small.delete();
            small = null;
        }
    }
}
