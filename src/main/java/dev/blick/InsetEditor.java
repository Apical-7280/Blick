package dev.blick;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

final class InsetEditor extends Screen {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("blick/inset.txt");
    private static final InsetEditor.Layout DEFAULT = new InsetEditor.Layout(1.0, 0.0, 34);
    private static InsetEditor.Layout layout = load();
    private final InsetEditor.Layout before = layout;
    private boolean moving;
    private boolean commit;
    private double offX;
    private double offY;

    private static InsetEditor.Layout load() {
        try {
            String[] s = Files.readString(FILE).trim().split(" ");
            double x = Double.parseDouble(s[0]);
            double y = Double.parseDouble(s[1]);
            int size = Integer.parseInt(s[2]);
            if (x >= 0.0 && x <= 1.0 && y >= 0.0 && y <= 1.0 && size >= 22 && size <= 48) {
                return new InsetEditor.Layout(x, y, size);
            }
        } catch (IOException | RuntimeException var6) {
        }

        return DEFAULT;
    }

    static InsetEditor.Box bounds(int w, int h) {
        InsetEditor.Box r = layout.box(w, h);
        MiniProjection mini = MiniProjection.current();
        if (mini == null || MinecraftClient.getInstance().currentScreen instanceof InsetEditor editor && editor.moving) {
            return r;
        }
        int pad = mini.radius() + 9;
        int left = mini.x() - pad;
        int top = mini.y() - pad;
        int right = mini.x() + pad;
        int bottom = mini.y() + pad + 14;
        if (r.x < right && r.x + r.w > left && r.y < bottom && r.y + r.h + 18 > top) {
            InsetEditor.Box best = r;
            int distance = Integer.MAX_VALUE;

            for (InsetEditor.Box choice : new InsetEditor.Box[]{
                new InsetEditor.Box(r.x, bottom, r.w, r.h),
                new InsetEditor.Box(r.x, top - 18 - r.h, r.w, r.h),
                new InsetEditor.Box(right, r.y, r.w, r.h),
                new InsetEditor.Box(left - r.w, r.y, r.w, r.h)
            }) {
                if (choice.x >= 8 && choice.y >= 8 && choice.x + choice.w <= w - 8 && choice.y + choice.h <= h - 42) {
                    int delta = Math.abs(choice.x - r.x) + Math.abs(choice.y - r.y);
                    if (delta < distance) {
                        distance = delta;
                        best = choice;
                    }
                }
            }

            return best;
        } else {
            return r;
        }
    }

    InsetEditor() {
        super(Text.literal("调整本体小窗"));
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    private void move(double x, double y, int size) {
        InsetEditor.Box next = new InsetEditor.Layout(0.0, 0.0, size).box(this.width, this.height);
        layout = new InsetEditor.Layout(
            MathHelper.clamp((x - 8.0) / (this.width - next.w - 16), 0.0, 1.0), MathHelper.clamp((y - 8.0) / (this.height - next.h - 50), 0.0, 1.0), size
        );
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        InsetEditor.Box r = bounds(this.width, this.height);
        TacticalUi.corners(c, r.x - 3, r.y - 3, r.w + 6, r.h + 22, 10, this.moving ? -12430 : TacticalUi.ACCENT);
        String pct = layout.size + "%";
        c.fill(r.x + 3, r.y + 3, r.x + 34, r.y + 18, -368042970);
        c.drawTextWithShadow(this.textRenderer, pct, r.x + 7, r.y + 6, TacticalUi.ACCENT);
        String tip = "拖动定位   滚轮缩放   右键重置   松键保存   Esc 取消";
        int half = this.textRenderer.getWidth(tip) / 2 + 8;
        c.fill(this.width / 2 - half, this.height - 24, this.width / 2 + half, this.height - 5, TacticalUi.PANEL);
        c.drawCenteredTextWithShadow(this.textRenderer, tip, this.width / 2, this.height - 19, -787713);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        InsetEditor.Box r = bounds(this.width, this.height);
        if (button == 1) {
            layout = DEFAULT;
            this.moving = false;
            return true;
        } else if (button == 0 && r.contains(x, y)) {
            this.moving = true;
            this.offX = x - r.x;
            this.offY = y - r.y;
            return true;
        } else {
            return false;
        }
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (this.moving && button == 0) {
            this.move(x - this.offX, y - this.offY, layout.size);
            return true;
        } else {
            return false;
        }
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (BlickClient.endObservation(this.client, -1, 0, button)) {
            this.close();
            return true;
        } else if (BlickClient.interact.matchesMouse(button)) {
            this.save();
            return true;
        } else {
            this.moving = false;
            return true;
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        InsetEditor.Box old = bounds(this.width, this.height);
        int size = MathHelper.clamp(layout.size + (amount > 0.0 ? 2 : -2), 22, 48);
        InsetEditor.Box next = new InsetEditor.Layout(0.0, 0.0, size).box(this.width, this.height);
        double fx = old.contains(x, y) ? (x - old.x) / old.w : 0.5;
        double fy = old.contains(x, y) ? (y - old.y) / old.h : 0.5;
        this.move(old.x + fx * (old.w - next.w), old.y + fy * (old.h - next.h), size);
        if (this.moving) {
            InsetEditor.Box r = bounds(this.width, this.height);
            this.offX = x - r.x;
            this.offY = y - r.y;
        }

        return true;
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        if (BlickClient.endObservation(this.client, key, scan, -1)) {
            this.close();
            return true;
        } else if (BlickClient.interact.matchesKey(key, scan)) {
            this.save();
            return true;
        } else {
            return super.keyReleased(key, scan, mods);
        }
    }

    private void save() {
        this.commit = true;

        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, layout.x + " " + layout.y + " " + layout.size);
        } catch (IOException e) {
            BlickClient.hint(this.client, "小窗布局仅在本次游戏中生效");
        }

        this.close();
    }

    @Override
    public void removed() {
        if (!this.commit) {
            layout = this.before;
        }

        BlickClient.resumeObservation(this.client);
    }

    record Box(int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return mx >= this.x - 3 && my >= this.y - 3 && mx < this.x + this.w + 3 && my < this.y + this.h + 18;
        }
    }

    private record Layout(double x, double y, int size) {
        InsetEditor.Box box(int width, int height) {
            int w = Math.max(82, width * this.size / 100);
            int h = w * height / width;
            return new InsetEditor.Box(8 + (int)Math.round(this.x * (width - w - 16)), 8 + (int)Math.round(this.y * (height - h - 50)), w, h);
        }
    }
}
