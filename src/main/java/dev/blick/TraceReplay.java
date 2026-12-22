package dev.blick;

import java.util.List;
import java.util.Locale;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

final class TraceReplay {
    final Atlas.Fall fall;
    private long last = Util.getMeasuringTimeMs();
    private double progress;
    private boolean paused;
    private boolean dragging;

    TraceReplay(Atlas.Fall fall) {
        this.fall = fall;
        this.paused = Feedback.reducedMotion;
        if (this.paused) {
            this.progress = 1.0;
        }
    }

    void toggle() {
        if (this.progress >= 1.0) {
            this.progress = 0.0;
        }

        this.paused = !this.paused;
    }

    void seek(double x, int width) {
        this.progress = MathHelper.clamp((x - 54.0) / (width - 86), 0.0, 1.0);
        this.paused = true;
    }

    boolean click(double x, double y, int w, int h) {
        if (y < h - 50) {
            return false;
        }

        if (x < 48.0) {
            this.toggle();
        } else {
            this.dragging = true;
            this.seek(x, w);
        }

        return true;
    }

    void drag(double x, int w) {
        if (this.dragging) {
            this.seek(x, w);
        }
    }

    void release() {
        this.dragging = false;
    }

    private static String seconds(double ms) {
        return String.format(Locale.ROOT, "%.1fs", ms / 1000.0);
    }

    void draw(DrawContext c, int w, int h) {
        MinecraftClient mc = MinecraftClient.getInstance();
        TextRenderer font = mc.textRenderer;
        long now = Util.getMeasuringTimeMs();
        if (!this.paused) {
            this.progress = Math.min(1.0, this.progress + (double)(now - this.last) / MathHelper.clamp((float)this.fall.span(), 3000.0F, 8000.0F));
            if (this.progress >= 1.0) {
                this.paused = true;
            }
        }

        this.last = now;
        List<Atlas.Sample> path = this.fall.path();
        BlockPos end = this.fall.end();
        int minX = end.getX();
        int maxX = minX;
        int minZ = end.getZ();
        int maxZ = minZ;

        for (Atlas.Sample s : path) {
            minX = Math.min(minX, s.pos().getX());
            maxX = Math.max(maxX, s.pos().getX());
            minZ = Math.min(minZ, s.pos().getZ());
            maxZ = Math.max(maxZ, s.pos().getZ());
        }

        double scale = Math.min(14.0, Math.min((w - 90.0) / Math.max(maxX - minX, 1), (h - 154.0) / Math.max(maxZ - minZ, 1)));
        int cx = w / 2;
        int cy = (h - 10) / 2;
        double bx = (maxX + minX) * 0.5;
        double bz = (maxZ + minZ) * 0.5;
        c.fillGradient(0, 0, w, h, -15126466, -16050657);
        c.enableScissor(0, 36, w, h - 51);
        int step = Math.max(12, (int)Math.round(scale * 4.0));

        for (int i = cx % step; i < w; i += step) {
            c.fill(i, 36, i + 1, h - 51, 876900740);
        }

        for (int i = cy % step; i < h; i += step) {
            c.fill(0, i, w, i + 1, 876900740);
        }

        int ex = cx + (int)Math.round((end.getX() - bx) * scale);
        int ey = cy + (int)Math.round((end.getZ() - bz) * scale);
        c.fill(0, ey, w, ey + 1, 905937529);
        c.fill(ex, 36, ex + 1, h - 51, 905937529);
        c.draw();

        for (int r = 18; r <= 90; r += 24) {
            TacticalUi.arc(c, ex, ey, r, r + 1, 0.0, Math.PI * 2, 905937529);
        }

        long at = this.fall.at() - (long)((1.0 - this.progress) * this.fall.span());
        int px = 0;
        int py = 0;
        int ax = ex;
        int ay = ey;
        long prev = 0L;
        BlockPos current = path.get(0).pos();

        for (int i = 0; i < path.size(); i++) {
            Atlas.Sample s = path.get(i);
            int x = cx + (int)Math.round((s.pos().getX() - bx) * scale);
            int y = cy + (int)Math.round((s.pos().getZ() - bz) * scale);
            if (i > 0) {
                Atlas.line(c, px, py, x, y, 6, -15984350);
                Atlas.line(c, px, py, x, y, 3, s.at() <= at ? -8853054 : -11440512);
                if (s.at() > at && prev <= at) {
                    double f = (double)(at - prev) / (s.at() - prev);
                    ax = (int)Math.round(MathHelper.lerp(f, px, x));
                    ay = (int)Math.round(MathHelper.lerp(f, py, y));
                    Atlas.line(c, px, py, ax, ay, 3, -8853054);
                }
            }

            if (s.at() <= at || i == 0) {
                current = s.pos();
                ax = x;
                ay = y;
            }

            if (px != x || py != y) {
                c.fill(x - 1, y - 1, x + 2, y + 2, s.at() <= at ? -1050369 : -6178618);
            }

            px = x;
            py = y;
            prev = s.at();
        }

        if (this.progress < 1.0 && Math.hypot(ex - ax, ey - ay) > 8.0) {
            c.fill(ax - 7, ay - 7, ax + 7, ay + 7, -15721434);
            TacticalUi.face(c, this.fall.owner(), ax - 5, ay - 5, 10);
            TacticalUi.corners(c, ax - 8, ay - 8, 16, 16, 5, -8853054);
        }

        Atlas.cross(c, ex, ey);
        String where = "倒下  " + end.toShortString();
        int half = font.getWidth(where) / 2 + 6;
        int tx = MathHelper.clamp(ex, half + 4, w - half - 4);
        c.fill(tx - half, ey - 26, tx + half, ey - 11, -15721434);
        c.drawCenteredTextWithShadow(font, where, tx, ey - 23, -32135);
        c.disableScissor();
        c.fill(0, 0, w, 36, -15721434);
        c.fill(0, 35, w, 36, -13613742);
        TacticalUi.face(c, this.fall.owner(), 10, 9, 18);
        c.drawTextWithShadow(font, "倒下前的轨迹", 36, 6, -32135);
        c.drawTextWithShadow(font, BlickClient.name(mc, this.fall.owner()) + "  ·  " + seconds(this.fall.span()), 36, 20, -1050369);
        c.drawTextWithShadow(font, "C  切换    Esc  返回", w - 106, 13, -6178618);
        c.fill(0, h - 51, w, h, -15721434);
        c.fill(0, h - 51, w, h - 50, -13613742);
        int head = 54 + (int)((w - 86) * this.progress);
        c.fill(54, h - 32, w - 32, h - 29, -13613742);
        c.fill(54, h - 32, head, h - 29, -8853054);
        c.fill(head - 2, h - 35, head + 2, h - 26, -1050369);
        c.fill(9, h - 40, 44, h - 21, -15127754);
        c.drawCenteredTextWithShadow(font, this.paused ? (this.progress >= 1.0 ? "重播" : "播放") : "暂停", 26, h - 35, -8853054);
        c.drawTextWithShadow(font, "-" + seconds(this.fall.at() - at) + "   ·   " + current.toShortString(), 54, h - 18, -1050369);
        String hint = "拖动回看";
        c.drawTextWithShadow(font, hint, w - 32 - font.getWidth(hint), h - 18, -6178618);
    }
}
