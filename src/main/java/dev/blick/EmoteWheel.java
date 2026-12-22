package dev.blick;

import com.mojang.blaze3d.systems.RenderSystem;
import java.io.IOException;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

final class EmoteWheel extends Screen {
    private final Identifier[] images = new Identifier[8];
    private int page;
    private int hover = -1;

    EmoteWheel() {
        super(Text.literal("快捷表情"));
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    protected void init() {
        this.page = Emotes.selected() / 8;
        this.loadPage();
    }

    private int count() {
        return Math.min(8, Emotes.count() - 8 * this.page);
    }

    private int pages() {
        return (Emotes.count() + 7) / 8;
    }

    private void loadPage() {
        this.removed();

        for (int i = 0; i < this.count(); i++) {
            Identifier id = new Identifier("blick", "wheel/" + i);

            try {
                Emotes.upload(id, Emotes.pixels(this.page * 8 + i));
                this.images[i] = id;
            } catch (IOException var4) {
            }
        }

        this.hover = -1;
    }

    @Override
    public void removed() {
        for (int i = 0; i < 8; i++) {
            if (this.images[i] != null) {
                this.client.getTextureManager().destroyTexture(this.images[i]);
                this.images[i] = null;
            }
        }
    }

    private void drawIcon(DrawContext c, int i, int x, int y, int size) {
        if (this.images[i] == null) {
            c.drawCenteredTextWithShadow(this.textRenderer, "?", x, y - 4, -6178618);
        } else {
            RenderSystem.enableBlend();
            c.drawTexture(this.images[i], x - size / 2, y - size / 2, size, size, 0.0F, 0.0F, 32, 32, 32, 32);
            RenderSystem.disableBlend();
        }
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        int x = this.width / 2;
        int y = this.height / 2;
        int r = PingWheel.radius(this.width, this.height);
        int inner = r / 3;
        double step = (Math.PI * 2) / this.count();
        this.hover = Math.hypot(mx - x, my - y) < 16.0 ? -1 : Math.floorMod((int)Math.round((Math.atan2(my - y, mx - x) + (Math.PI / 2)) / step), this.count());
        c.fill(0, 0, this.width, this.height, 1410341412);
        c.getMatrices().push();
        c.getMatrices().translate(0.0F, 0.0F, 100.0F);
        c.draw();
        TacticalUi.arc(c, x, y, 0.0, r + 3, 0.0, Math.PI * 2, -150400485);

        for (int i = 0; i < this.count(); i++) {
            double a = i * step - (Math.PI / 2);
            double from = a - step / 2.0 + 0.017;
            double to = a + step / 2.0 - 0.017;
            boolean over = i == this.hover;
            TacticalUi.arc(c, x, y, inner + 1, r, from, to, over ? -14265009 : -15127754);
            TacticalUi.arc(c, x, y, r - (over ? 4 : 2), r, from, to, over ? -8853054 : (this.page * 8 + i == Emotes.selected() ? -12430 : -13613742));
            int ix = x + (int)Math.round(0.68 * r * Math.cos(a));
            int iy = y + (int)Math.round(0.68 * r * Math.sin(a));
            this.drawIcon(c, i, ix, iy, over ? 36 : 28);
        }

        if (this.hover >= 0) {
            this.drawIcon(c, this.hover, x, y - 7, 26);
            String name = this.images[this.hover] == null ? "无法读取" : Emotes.name(this.page * 8 + this.hover);
            c.drawCenteredTextWithShadow(this.textRenderer, this.textRenderer.trimToWidth(name, inner * 2 - 10), x, y + 10, -1050369);
        } else {
            c.drawCenteredTextWithShadow(this.textRenderer, "取消", x, y - 4, -6178618);
        }

        String tip = (this.pages() > 1 ? this.page + 1 + "/" + this.pages() + "  滚轮换页   " : "") + "松键发送   回中取消";
        int half = this.textRenderer.getWidth(tip) / 2 + 7;
        c.fill(x - half, y + r + 6, x + half, y + r + 22, -15721434);
        c.drawCenteredTextWithShadow(this.textRenderer, tip, x, y + r + 10, -1050369);
        c.getMatrices().pop();
    }

    private void finish() {
        if (this.hover >= 0 && this.images[this.hover] != null) {
            Emotes.send(this.page * 8 + this.hover);
        }

        this.close();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (this.pages() > 1) {
            this.page = Math.floorMod(this.page + (amount > 0.0 ? -1 : 1), this.pages());
            this.loadPage();
        }

        return true;
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        if (BlickClient.emote.matchesKey(key, scan)) {
            this.finish();
            return true;
        } else {
            return super.keyReleased(key, scan, mods);
        }
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (BlickClient.emote.matchesMouse(button)) {
            this.finish();
            return true;
        } else {
            return super.mouseReleased(x, y, button);
        }
    }
}
