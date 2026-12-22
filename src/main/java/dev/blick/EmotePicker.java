package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

final class EmotePicker extends Screen {
    private final Map<Integer, Identifier> previews = new HashMap<>();
    private final Map<Integer, String> errors = new HashMap<>();
    private int index = -1;
    private String message = "";

    EmotePicker() {
        super(Text.literal("头顶表情"));
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    protected void init() {
        if (this.index < 0) {
            Emotes.reload();
            this.index = Emotes.selected();
        }

        this.loadStrip();
    }

    private int slots() {
        return Math.min(5, Emotes.count());
    }

    private int first() {
        return Math.max(0, Math.min(this.index - 2, Emotes.count() - this.slots()));
    }

    private int left() {
        return this.width / 2 - this.slots() * 18;
    }

    private void loadStrip() {
        for (int i = this.first(); i < this.first() + this.slots(); i++) {
            if (!this.previews.containsKey(i) && !this.errors.containsKey(i)) {
                Identifier id = new Identifier("blick", "bubble_preview/" + i);

                try {
                    Emotes.upload(id, Emotes.pixels(i));
                    this.previews.put(i, id);
                } catch (IOException e) {
                    this.errors.put(i, "图片无法读取，请检查 PNG");
                }
            }
        }
    }

    private void change(int step) {
        this.index = Math.floorMod(this.index + step, Emotes.count());
        this.message = "";
        this.loadStrip();
    }

    private void apply() {
        if (this.previews.containsKey(this.index)) {
            try {
                Emotes.select(this.index);
                this.close();
            } catch (IOException e) {
                this.message = "无法保存，请检查配置目录";
            }
        }
    }

    @Override
    public void filesDragged(List<Path> paths) {
        if (!paths.isEmpty()) {
            this.releaseTextures();
            this.message = "";

            for (Path path : paths) {
                try {
                    this.index = Emotes.importPng(path);
                } catch (IOException e) {
                    this.message = "导入失败 · " + e.getMessage();
                    break;
                }
            }

            this.loadStrip();
        }
    }

    private void thumbnail(DrawContext c, int i, int x, int y, int size) {
        Identifier texture = this.previews.get(i);
        if (texture == null) {
            c.drawCenteredTextWithShadow(this.textRenderer, "?", x, y - 4, -12430);
        } else {
            RenderSystem.enableBlend();
            c.drawTexture(texture, x - size / 2, y - size / 2, size, size, 0.0F, 0.0F, 32, 32, 32, 32);
            RenderSystem.disableBlend();
        }
    }

    private int hit(double mx, double my) {
        int x = this.width / 2;
        int y = this.height / 2;
        if (my >= y + 6 && my < y + 40) {
            if (mx >= this.left() && mx < this.left() + 36 * this.slots()) {
                return this.first() + (int)(mx - this.left()) / 36;
            }

            if (mx >= x - 116 && mx < x - 92) {
                return -2;
            }

            if (mx >= x + 92 && mx < x + 116) {
                return -3;
            }
        }

        if (my >= y + 66 && my < y + 89) {
            if (mx >= x - 108 && mx < x - 10) {
                return -4;
            }

            if (mx >= x && mx < x + 108) {
                return -5;
            }
        }

        return -1;
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        this.renderBackground(c);
        int x = this.width / 2;
        int y = this.height / 2;
        int over = this.hit(mx, my);
        c.fill(x - 120, y - 100, x + 120, y + 100, TacticalUi.PANEL);
        c.fill(x - 120, y - 100, x + 120, y - 75, TacticalUi.SURFACE);
        c.fill(x - 120, y - 100, x - 118, y - 75, TacticalUi.ACCENT);
        c.drawTextWithShadow(this.textRenderer, this.title, x - 108, y - 91, -787713);
        String count = this.index + 1 + " / " + Emotes.count();
        c.drawTextWithShadow(this.textRenderer, count, x + 108 - this.textRenderer.getWidth(count), y - 91, TacticalUi.ACCENT);
        this.thumbnail(c, this.index, x, y - 43, 48);
        c.drawCenteredTextWithShadow(this.textRenderer, this.textRenderer.trimToWidth(Emotes.name(this.index), 216), x, y - 11, -787713);

        for (int i = this.first(); i < this.first() + this.slots(); i++) {
            int pos = this.left() + 18 + (i - this.first()) * 36;
            c.fill(pos - 16, y + 7, pos + 16, y + 39, i == this.index ? TacticalUi.SELECTED : (over == i ? TacticalUi.LINE : TacticalUi.SURFACE));
            if (i == this.index) {
                c.drawBorder(pos - 16, y + 7, 32, 32, TacticalUi.ACCENT);
            }

            this.thumbnail(c, i, pos, y + 23, 24);
        }

        c.drawCenteredTextWithShadow(this.textRenderer, "<", x - 104, y + 19, over == -2 ? TacticalUi.ACCENT : -787713);
        c.drawCenteredTextWithShadow(this.textRenderer, ">", x + 104, y + 19, over == -3 ? TacticalUi.ACCENT : -787713);
        String error = this.errors.getOrDefault(this.index, this.message);
        String tip = error.isEmpty() ? "拖入 PNG 导入   ·   滚轮或左右键切换" : error;
        c.drawCenteredTextWithShadow(this.textRenderer, this.textRenderer.trimToWidth(tip, 224), x, y + 48, error.isEmpty() ? TacticalUi.MUTED : -12430);
        c.fill(x - 108, y + 66, x - 10, y + 89, over == -4 ? TacticalUi.LINE : TacticalUi.SURFACE);
        c.fill(x, y + 66, x + 108, y + 89, this.errors.containsKey(this.index) ? TacticalUi.LINE : (over == -5 ? -787713 : TacticalUi.ACCENT));
        c.drawCenteredTextWithShadow(this.textRenderer, "Esc  取消", x - 59, y + 73, -787713);
        String confirm = "Enter  选用";
        c.drawText(this.textRenderer, confirm, x + 54 - this.textRenderer.getWidth(confirm) / 2, y + 73, TacticalUi.PANEL, false);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button != 0) {
            return false;
        }

        int n = this.hit(x, y);
        switch (n) {
            case -5:
                this.apply();
                break;
            case -4:
                this.close();
                break;
            case -3:
                this.change(1);
                break;
            case -2:
                this.change(-1);
                break;
            default:
                if (n >= 0) {
                    this.change(n - this.index);
                }
        }

        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double delta) {
        this.change(delta > 0.0 ? -1 : 1);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        switch (key) {
            case 257:
            case 335:
                this.apply();
                break;
            case 262:
                this.change(1);
                break;
            case 263:
                this.change(-1);
                break;
            default:
                return super.keyPressed(key, scan, mods);
        }

        return true;
    }

    private void releaseTextures() {
        for (Identifier id : this.previews.values()) {
            this.client.getTextureManager().destroyTexture(id);
        }

        this.previews.clear();
        this.errors.clear();
    }

    @Override
    public void removed() {
        this.releaseTextures();
    }
}
