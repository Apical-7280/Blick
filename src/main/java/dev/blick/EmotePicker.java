package dev.blick;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

final class EmotePicker extends Screen {
    private static final Identifier PREVIEW = new Identifier("blick", "bubble_preview");
    private boolean loaded;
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
        int mid = this.width / 2;
        int row = this.height / 2 + 34;
        this.addDrawableChild(ButtonWidget.builder(Text.literal("‹"), b -> this.change(-1)).dimensions(mid - 72, row, 30, 20).build());
        this.addDrawableChild(ButtonWidget.builder(Text.literal("选用"), b -> this.close()).dimensions(mid - 36, row, 72, 20).build());
        this.addDrawableChild(ButtonWidget.builder(Text.literal("›"), b -> this.change(1)).dimensions(mid + 42, row, 30, 20).build());
        Emotes.reload();
        this.preview();
    }

    private void change(int step) {
        Emotes.cycle(step);
        this.preview();
    }

    private void preview() {
        this.releasePreview();

        try {
            Emotes.upload(PREVIEW, Emotes.selectedPixels());
            this.loaded = true;
            this.message = "";
        } catch (IOException e) {
            this.message = e.getMessage();
        }
    }

    @Override
    public void filesDragged(List<Path> paths) {
        for (Path path : paths) {
            try {
                Emotes.importPng(path);
                this.preview();
            } catch (IOException e) {
                this.message = e.getMessage();
                break;
            }
        }
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        this.renderBackground(c);
        int x = this.width / 2;
        int y = this.height / 2;
        c.fill(x - 100, y - 69, x + 100, y + 62, -199546580);
        c.drawCenteredTextWithShadow(this.textRenderer, this.title, x, y - 60, -4197411);
        if (this.loaded) {
            c.drawTexture(PREVIEW, x - 20, y - 38, 40, 40, 0.0F, 0.0F, 32, 32, 32, 32);
        }

        c.drawCenteredTextWithShadow(this.textRenderer, this.textRenderer.trimToWidth(Emotes.name(), 182), x, y + 7, -1);
        c.drawCenteredTextWithShadow(
            this.textRenderer, this.message.isEmpty() ? "将 PNG 拖入窗口导入" : this.message, x, y + 21, this.message.isEmpty() ? -5718859 : -21625
        );
        super.render(c, mx, my, delta);
    }

    private void releasePreview() {
        if (this.loaded) {
            this.client.getTextureManager().destroyTexture(PREVIEW);
        }

        this.loaded = false;
    }

    @Override
    public void removed() {
        this.releasePreview();
    }
}
