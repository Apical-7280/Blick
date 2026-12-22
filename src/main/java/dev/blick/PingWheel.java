package dev.blick;

import net.minecraft.client.font.TextRenderer;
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
        this.hover = draw(c, this.textRenderer, this.width, this.height, this.width / 2, this.height / 2, mx, my, this.page, this.releaseToSend);
    }

    static int radius(int width, int height) {
        return Math.min(98, Math.min(width / 2 - 8, height / 2 - 27));
    }

    static int centerX(int width, int radius, int x) {
        return Math.max(radius + 4, Math.min(width - radius - 4, x));
    }

    static int centerY(int height, int radius, int y) {
        return Math.max(radius + 4, Math.min(height - radius - 27, y));
    }

    static int draw(DrawContext c, TextRenderer textRenderer, int width, int height, int cx, int cy, int mx, int my, int page, boolean releaseToSend) {
        int radius = radius(width, height);
        int count = page == 0 ? 8 : 5;
        int start = page == 0 ? 0 : 8;
        double angle = Math.atan2(my - cy, mx - cx) + (Math.PI / 2);
        double sector = (Math.PI * 2) / count;
        int hover = Math.hypot(mx - cx, my - cy) < 14.0 ? -1 : Math.floorMod((int)Math.round(angle / sector), count) + start;
        cx = centerX(width, radius, cx);
        cy = centerY(height, radius, cy);
        int inner = Math.max(27, radius / 3);
        int accent = hover < 0 ? -6178618 : 0xFF000000 | Wire.COLORS[hover];
        c.draw();
        TacticalUi.arc(c, cx, cy, 0.0, radius + 3, 0.0, Math.PI * 2, -16182757);
        TacticalUi.arc(c, cx, cy, inner - 2, inner - 1, 0.0, Math.PI * 2, accent);

        for (int i = 0; i < count; i++) {
            double a = sector * i - (Math.PI / 2);
            double from = a - sector / 2.0 + 0.014;
            double to = a + sector / 2.0 - 0.014;
            int id = start + i;
            int color = 0xFF000000 | Wire.COLORS[id];
            TacticalUi.arc(c, cx, cy, inner + 1, radius, from, to, id == hover ? -13349280 : -15062474);
            TacticalUi.arc(c, cx, cy, radius - (id == hover ? 4 : 1), radius, from, to, id == hover ? color : -13613742);
            int offset = (radius + inner) / 2 + 2;
            int x = cx + (int)Math.round(offset * Math.cos(a));
            int y = cy + (int)Math.round(offset * Math.sin(a));
            boolean compact = radius < 84;
            TacticalUi.glyph(c, id, x, y - (compact ? 0 : 6), compact ? 1 : 2, color);
            if (!compact) {
                c.drawCenteredTextWithShadow(textRenderer, Wire.NAMES[id], x, y + 6, id == hover ? color : -1050369);
            }
        }

        if (hover >= 0) {
            TacticalUi.glyph(c, hover, cx, cy - 9, 1, accent);
        }

        c.drawCenteredTextWithShadow(textRenderer, hover < 0 ? "取消" : Wire.NAMES[hover], cx, cy + (hover < 0 ? -4 : 2), accent);
        String help = (page == 0 ? "战术" : "更多") + "  ·  滚轮换页  ·  " + (releaseToSend ? "松键发送" : "点击发送") + "  ·  Esc 取消";
        int half = textRenderer.getWidth(help) / 2 + 6;
        int hintX = Math.max(half, Math.min(width - half, cx));
        c.fill(hintX - half, cy + radius + 6, hintX + half, cy + radius + 22, -15721434);
        c.drawCenteredTextWithShadow(textRenderer, help, hintX, cy + radius + 10, -1050369);
        return hover;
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
