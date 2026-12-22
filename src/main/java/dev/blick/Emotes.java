package dev.blick;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

final class Emotes {
    static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("blick/emotes");
    private static final String[] BUILTIN = new String[]{"笑脸", "爱心", "惊讶", "眨眼", "难过", "得意"};
    private static List<Path> files = List.of();
    private static int selected;
    private static final Map<UUID, Emotes.Bubble> bubbles = new HashMap<>();

    static void reload() {
        try {
            Files.createDirectories(DIR);

            try (Stream<Path> entries = Files.list(DIR)) {
                files = entries.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png"))
                    .sorted()
                    .limit(64L)
                    .toList();
            }
        } catch (IOException e) {
            files = List.of();
        }

        selected = 0;
        Path saved = DIR.resolveSibling("selected.txt");

        try {
            if (Files.isRegularFile(saved) && Files.size(saved) <= 2048L) {
                String choice = Files.readString(saved);

                for (int i = 0; i < count(); i++) {
                    if (name(i).equals(choice)) {
                        selected = i;
                        break;
                    }
                }
            }
        } catch (IOException var4) {
        }
    }

    static int count() {
        return BUILTIN.length + files.size();
    }

    static int selected() {
        return selected;
    }

    static String name(int i) {
        return i < BUILTIN.length ? BUILTIN[i] : files.get(i - BUILTIN.length).getFileName().toString();
    }

    static void select(int index) throws IOException {
        Files.writeString(DIR.resolveSibling("selected.txt"), name(index));
        selected = index;
    }

    static int importPng(Path src) throws IOException {
        read(src);
        if (files.size() >= 64) {
            throw new IOException("表情库已满（64 张）");
        }

        String filename = src.getFileName().toString();
        if (!filename.toLowerCase(Locale.ROOT).endsWith(".png")) {
            throw new IOException("请选择 PNG 文件");
        }

        Path dest = DIR.resolve(filename);
        String stem = filename.substring(0, filename.length() - 4);
        int suffix = 2;

        while (Files.exists(dest) && !Files.isSameFile(src, dest)) {
            dest = DIR.resolve(stem + "-" + suffix++ + ".png");
        }

        if (!Files.exists(dest)) {
            Files.copy(src, dest);
        }

        reload();
        int i = files.indexOf(dest);
        if (i < 0) {
            throw new IOException("无法载入导入的表情");
        } else {
            return BUILTIN.length + i;
        }
    }

    static byte[] pixels(int index) throws IOException {
        return index < BUILTIN.length ? builtin(index) : read(files.get(index - BUILTIN.length));
    }

    static void send() {
        send(selected);
    }

    static void send(int index) {
        if (ClientPlayNetworking.canSend(Wire.EMOTE)) {
            byte[] data;
            try {
                data = pixels(index);
            } catch (IOException e) {
                MinecraftClient.getInstance().player.sendMessage(Text.literal("无法读取 PNG · " + e.getMessage()), true);
                return;
            }

            PacketByteBuf out = PacketByteBufs.create();
            out.writeBytes(data);
            ClientPlayNetworking.send(Wire.EMOTE, out);
        }
    }

    private static byte[] builtin(int index) {
        byte[] out = new byte[4096];

        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                double dx = (x - 15.5) / 14.0;
                double dy = (15.5 - y) / 14.0;
                int rgb = 0;
                if (index != 1 && dx * dx + dy * dy < 1.0) {
                    boolean eye = (Math.abs(x - 10) < 2 || Math.abs(x - 21) < 2) && y > 9 && y < 15;
                    boolean smile = Math.abs(dx) < 0.58 && Math.abs(dy + 0.48 - 0.7 * dx * dx) < 0.09;
                    if (index == 2) {
                        smile = dx * dx + Math.pow(dy + 0.42, 2.0) < 0.048;
                    }

                    if (index == 3 && x > 16) {
                        eye = Math.abs(x - 21) <= 3 && y == 12 + Math.abs(x - 21) / 2;
                    }

                    if (index == 4) {
                        smile = Math.abs(dx) < 0.49 && Math.abs(dy + 0.29 + 0.76 * dx * dx) < 0.09;
                    }

                    if (index == 5) {
                        eye = y >= 9 && (y < 12 || y < 16 && Math.abs(x - 16) > 1 && Math.abs(x - 16) < 11);
                    }

                    rgb = !eye && !smile ? (index == 4 ? -5911814 : -11421) : -11981519;
                    if (index == 4 && Math.abs(x - 9) < 2 && y > 15 && y < 21) {
                        rgb = -13071378;
                    }

                    if (index == 3 && y >= 16 && y <= 18 && (Math.abs(x - 7) < 3 || Math.abs(x - 24) < 3)) {
                        rgb = -27536;
                    }
                }

                if (index == 1 && Math.pow(dx * dx + dy * dy - 0.73, 3.0) - dx * dx * dy * dy * dy < 0.0) {
                    rgb = -372102;
                }

                set(out, 4 * (y * 32 + x), rgb);
            }
        }

        return out;
    }

    private static void set(byte[] out, int i, int argb) {
        out[i] = (byte)(argb >> 16);
        out[i + 1] = (byte)(argb >> 8);
        out[i + 2] = (byte)argb;
        out[i + 3] = (byte)(argb >>> 24);
    }

    static byte[] read(Path path) throws IOException {
        if (Files.size(path) > 2000000L) {
            throw new IOException("文件超过 2 MB");
        }

        BufferedImage src;
        try (ImageInputStream input = ImageIO.createImageInputStream(path.toFile())) {
            if (input == null) {
                throw new IOException("文件无法打开");
            }

            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IOException("无效图片");
            }

            ImageReader reader = readers.next();

            try {
                reader.setInput(input);
                if (!reader.getFormatName().equalsIgnoreCase("png") || reader.getWidth(0) > 1024 || reader.getHeight(0) > 1024) {
                    throw new IOException("请选择 1024×1024 以内的 PNG");
                }

                src = reader.read(0);
            } finally {
                reader.dispose();
            }
        }

        byte[] out = new byte[4096];
        double scale = 32.0 / Math.max(src.getWidth(), src.getHeight());
        int w = Math.max(1, (int)Math.round(src.getWidth() * scale));
        int h = Math.max(1, (int)Math.round(src.getHeight() * scale));

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                set(out, 4 * ((y + (32 - h) / 2) * 32 + x + (32 - w) / 2), src.getRGB(x * src.getWidth() / w, y * src.getHeight() / h));
            }
        }

        return out;
    }

    static void receive(UUID id, byte[] data) {
        Identifier key = new Identifier("blick", "bubble/" + id);
        TextureManager textures = MinecraftClient.getInstance().getTextureManager();
        if (bubbles.containsKey(id)) {
            textures.destroyTexture(key);
        }

        upload(key, data);
        bubbles.put(id, new Emotes.Bubble(key, Util.getMeasuringTimeMs() + 3200L));
    }

    static void upload(Identifier key, byte[] data) {
        NativeImageBackedTexture tex = new NativeImageBackedTexture(32, 32, false);

        for (int i = 0; i < 1024; i++) {
            int at = i * 4;
            tex.getImage().setColor(i % 32, i / 32, data[at + 3] << 24 | (data[at + 2] & 255) << 16 | (data[at + 1] & 255) << 8 | data[at] & 255);
        }

        TextureManager textures = MinecraftClient.getInstance().getTextureManager();
        textures.registerTexture(key, tex);
        tex.upload();
    }

    static void tick() {
        long now = Util.getMeasuringTimeMs();
        bubbles.values().removeIf(b -> {
            if (b.expires > now) {
                return false;
            }

            MinecraftClient.getInstance().getTextureManager().destroyTexture(b.texture);
            return true;
        });
    }

    static void prune(MinecraftClient mc) {
        bubbles.entrySet().removeIf(e -> {
            if (Party.allowed(mc, e.getKey())) {
                return false;
            }

            mc.getTextureManager().destroyTexture(e.getValue().texture);
            return true;
        });
    }

    static void clear() {
        for (Emotes.Bubble b : bubbles.values()) {
            MinecraftClient.getInstance().getTextureManager().destroyTexture(b.texture);
        }

        bubbles.clear();
    }

    static void render(WorldRenderContext context) {
        VertexConsumerProvider buffers = context.consumers();
        if (buffers != null) {
            Camera camera = context.camera();

            for (Entry<UUID, Emotes.Bubble> item : bubbles.entrySet()) {
                PlayerEntity p = context.world().getPlayerByUuid(item.getKey());
                if (p != null && (p != camera.getFocusedEntity() || camera.isThirdPerson())) {
                    Vec3d offset = p.getLerpedPos(context.tickDelta()).subtract(camera.getPos());
                    MatrixStack stack = context.matrixStack();
                    stack.push();
                    long remaining = item.getValue().expires - Util.getMeasuringTimeMs();
                    double age = Math.max(0L, 3200L - remaining);
                    double bounce = Feedback.reducedMotion ? 0.0 : Math.exp(-age / 128.0) * Math.cos(age * 0.019);
                    float scale = Feedback.reducedMotion ? 1.0F : (float)((1.0 - 0.86 * bounce) * Math.min(1.0, Math.max(0L, remaining) / 215.0));
                    double rise = Feedback.reducedMotion ? 0.0 : -0.23 * bounce + 0.038 * Math.sin(age * 0.004);
                    stack.translate(offset.x, offset.y + p.getHeight() + 1.11 + rise, offset.z);
                    stack.multiply(camera.getRotation());
                    stack.scale(scale, scale, scale);
                    stack.translate(0.0, -0.36, 0.0);
                    VertexConsumer v = buffers.getBuffer(RenderLayer.getEntityTranslucent(item.getValue().texture));
                    int alpha = (int)MathHelper.clamp(remaining * 0.6, 0.0, 255.0);
                    net.minecraft.client.util.math.MatrixStack.Entry mat = stack.peek();
                    corner(v, mat, -0.36F, 0.72F, 0.0F, 0.0F, alpha);
                    corner(v, mat, -0.36F, 0.0F, 0.0F, 1.0F, alpha);
                    corner(v, mat, 0.36F, 0.0F, 1.0F, 1.0F, alpha);
                    corner(v, mat, 0.36F, 0.72F, 1.0F, 0.0F, alpha);
                    stack.pop();
                }
            }
        }
    }

    private static void corner(VertexConsumer v, net.minecraft.client.util.math.MatrixStack.Entry m, float x, float y, float u, float t, int alpha) {
        v.vertex(m.getPositionMatrix(), x, y, 0.0F)
            .color(255, 255, 255, alpha)
            .texture(u, t)
            .overlay(OverlayTexture.DEFAULT_UV)
            .light(15728880)
            .normal(m.getNormalMatrix(), 0.0F, 0.0F, 1.0F)
            .next();
    }

    private record Bubble(Identifier texture, long expires) {
    }
}
