package dev.blick;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

final class PingWheel extends Screen {
    private final BlockPos pos;
    private final boolean releaseToSend;
    private int page;
    private int hover = -1;

    PingWheel(BlockPos pos, boolean release) {
        super(Text.literal("信号轮盘"));
        this.pos = pos;
        this.releaseToSend = release;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void render(DrawContext c, int mx, int my, float dt) {
        int cx = this.width / 2;
        int cy = this.height / 2;
        int radius = Math.min(69, Math.min(this.width / 5, this.height / 4));
        double angle = Math.atan2(my - cy, mx - cx) + (Math.PI / 2);
        int n = this.page == 0 ? 8 : 5;
        int start = this.page == 0 ? 0 : 8;
        this.hover = Math.hypot(mx - cx, my - cy) < 14.0 ? -1 : Math.floorMod((int)Math.round(angle * n / (Math.PI * 2)), n) + start;

        for (int i = 0; i < n; i++) {
            double a = (Math.PI * 2) * i / n - (Math.PI / 2);
            int x = cx + (int)(radius * 1.35 * Math.cos(a));
            int y = cy + (int)(radius * Math.sin(a));
            int id = start + i;
            int color = 0xFF000000 | Wire.COLORS[id];
            int half = this.textRenderer.getWidth(Wire.NAMES[id]) / 2 + 6;
            c.fill(x - half, y - 5, x + half, y + 12, id == this.hover ? -13348774 : -602528981);
            c.fill(x - half, y + 10, x + half, y + 12, color);
            c.drawCenteredTextWithShadow(this.textRenderer, Wire.NAMES[id], x, y - 1, color);
        }

        c.drawCenteredTextWithShadow(this.textRenderer, this.hover == -1 ? "取消" : Wire.NAMES[this.hover], cx, cy - 4, -1);
        c.drawCenteredTextWithShadow(this.textRenderer, "滚轮换页  ·  " + (this.releaseToSend ? "松键发送" : "点击发送") + "  ·  Esc 取消", cx, cy + radius + 23, -2235162);
    }

    private void finish() {
        if (this.hover >= 0) {
            BlickClient.kind = this.hover;
            BlickClient.send(this.client, this.pos, this.hover);
        }

        this.close();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double n) {
        this.page = 1 - this.page;
        this.hover = -1;
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        if (this.releaseToSend && BlickClient.signal.matchesKey(key, scan)) {
            this.finish();
            return true;
        } else {
            return super.keyReleased(key, scan, mods);
        }
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (this.releaseToSend && BlickClient.signal.matchesMouse(button)) {
            this.finish();
            return true;
        } else {
            return super.mouseReleased(x, y, button);
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == 0) {
            this.finish();
        } else {
            this.close();
        }

        return true;
    }
}
