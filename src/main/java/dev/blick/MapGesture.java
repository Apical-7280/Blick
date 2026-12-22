package dev.blick;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.util.Window;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.glfw.GLFW;

final class MapGesture {
    private long started;
    private int x;
    private int y;
    private int page;
    private int hover;
    private boolean opened;
    private boolean held;
    private BlockPos target;
    private long rejectedUntil;

    boolean active() {
        return this.target != null;
    }

    BlockPos target() {
        return this.target;
    }

    void begin(BlockPos pos, int mx, int my) {
        if (!this.held) {
            this.held = true;
            this.opened = false;
            if (pos == null) {
                this.rejectedUntil = Util.getMeasuringTimeMs() + 1200L;
            } else {
                this.rejectedUntil = 0L;
                this.target = pos;
                this.x = mx;
                this.y = my;
                this.page = 0;
                this.hover = -1;
                this.started = Util.getMeasuringTimeMs();
            }
        }
    }

    void cancel() {
        this.target = null;
    }

    void page() {
        this.page = 1 - this.page;
        this.hover = -1;
    }

    void release(MinecraftClient client) {
        this.held = false;
        if (this.active()) {
            int type = !this.opened && Util.getMeasuringTimeMs() - this.started < 160L ? 8 : this.hover;
            if (type >= 0) {
                BlickClient.kind = type;
                BlickClient.send(client, this.target, type);
            }

            this.cancel();
        }
    }

    void render(DrawContext c, int width, int height, int mx, int my) {
        MinecraftClient mc = MinecraftClient.getInstance();
        TextRenderer font = mc.textRenderer;
        boolean flick = Math.hypot(mx - this.x, my - this.y) >= 14.0;
        if (this.active() && (this.opened || Util.getMeasuringTimeMs() - this.started >= 160L || flick)) {
            if (!this.opened && !flick && mc.isWindowFocused()) {
                int radius = PingWheel.radius(width, height);
                int cx = PingWheel.centerX(width, radius, this.x);
                int cy = PingWheel.centerY(height, radius, this.y);
                if (cx != this.x || cy != this.y) {
                    Window window = mc.getWindow();
                    GLFW.glfwSetCursorPos(window.getHandle(), (cx + 0.5) * window.getWidth() / width, (cy + 0.5) * window.getHeight() / height);
                    this.x = mx = cx;
                    this.y = my = cy;
                }
            }

            this.opened = true;
            c.getMatrices().push();
            c.getMatrices().translate(0.0F, 0.0F, 100.0F);
            c.fill(0, 0, width, height, -2146428380);
            this.hover = PingWheel.draw(c, font, width, height, this.x, this.y, mx, my, this.page, true);
            c.getMatrices().pop();
        } else if (!this.active() && Util.getMeasuringTimeMs() < this.rejectedUntil) {
            c.drawCenteredTextWithShadow(font, "此处暂无共享视野", width / 2, 34, -13193);
        }
    }
}
