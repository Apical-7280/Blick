package dev.blick;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

final class BlickSettings extends Screen {
    private static final String[] LABELS = new String[]{"共享范围", "常驻队友栏", "受伤提醒", "遇险定位", "界面动效", "信号音量"};
    private static final String[] MODES = new String[]{"未分队互通", "仅限同队", "关闭共享"};
    private static final String[] SCOPE_HINT = new String[]{"未分队时与所有未分队玩家共享，入队后仅限同队。", "仅与原版同队玩家共享，未分队时仅自己可见。", "停止互相观察、共享视野、状态、信号和表情。"};
    private int scope = Feedback.sharing;
    private int level = Feedback.volume;
    private boolean show = Feedback.roster;
    private boolean warn = Feedback.alerts;
    private boolean focus = Feedback.locate;
    private boolean reduced = Feedback.reducedMotion;
    private int x;
    private int y;
    private int row;
    private boolean dragging;

    BlickSettings() {
        super(Text.literal("协作设置"));
    }

    @Override
    protected void init() {
        this.x = (this.width - 300) / 2;
        this.y = (this.height - 224) / 2;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    private void apply() {
        Feedback.apply(this.client, this.scope, this.show, this.warn, this.focus, this.reduced, this.level);
        this.close();
    }

    private String hint() {
        return switch (this.row) {
            case 0 -> SCOPE_HINT[this.scope];
            case 1 -> "显示最多四名队友的生命和距离，危急队友优先。";
            case 2 -> "队友受伤时提示血量，按住 " + BlickClient.assist.getBoundKeyLocalizedText().getString() + " 临时观察。";
            case 3 -> this.warn ? "危急提醒期间打开战术地图或小地图，自动定位队友。" : "请先开启受伤提醒。";
            case 4 -> "精简模式可减少信号扩散、提示滑动和镜头过渡。";
            default -> "拖动滑块试听，调至零可静音。";
        };
    }

    private void change(int step) {
        switch (this.row) {
            case 0:
                this.scope = Math.floorMod(this.scope + step, 3);
                break;
            case 1:
                this.show = !this.show;
                break;
            case 2:
                this.warn = !this.warn;
                break;
            case 3:
                if (this.warn) {
                    this.focus = !this.focus;
                }
                break;
            case 4:
                this.reduced = !this.reduced;
                break;
            case 5:
                this.level = MathHelper.clamp(this.level + step * 5, 0, 100);
                Feedback.play(8, this.level);
        }
    }

    private int hovered(double mx, double my) {
        return !(mx < this.x + 9) && !(mx >= this.x + 291) && !(my < this.y + 32) && !(my >= this.y + 176) ? (int)(my - this.y - 32.0) / 24 : -1;
    }

    @Override
    public void mouseMoved(double mx, double my) {
        int h = this.hovered(mx, my);
        if (h >= 0 && !this.dragging) {
            this.row = h;
        }
    }

    private void slide(double mx) {
        this.level = MathHelper.clamp((int)Math.round(mx - this.x - 146.0), 0, 100);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) {
            return false;
        }

        if (mx >= this.x + 108 && mx < this.x + 164 && my >= this.y + 5 && my < this.y + 23) {
            this.client.setScreen(new HudLayout(this));
            return true;
        }

        int h = this.hovered(mx, my);
        if (h >= 0) {
            this.row = h;
            if (this.row == 5) {
                this.dragging = true;
                this.slide(mx);
            } else {
                this.change(this.row == 0 && mx >= this.x + 164 && mx < this.x + 210 ? -1 : 1);
            }

            return true;
        } else if (my >= this.y + 197 && my < this.y + 217) {
            if (mx >= this.x + 154 && mx < this.x + 291) {
                this.apply();
            } else if (mx >= this.x + 9 && mx < this.x + 146) {
                this.close();
            }

            return true;
        } else {
            return false;
        }
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (this.dragging && button == 0) {
            this.slide(mx);
            return true;
        } else {
            return false;
        }
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && this.dragging) {
            this.dragging = false;
            Feedback.play(8, this.level);
            return true;
        } else {
            return false;
        }
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        switch (key) {
            case 32:
            case 262:
                this.change(1);
                break;
            case 76:
                this.client.setScreen(new HudLayout(this));
                break;
            case 257:
            case 335:
                this.apply();
                break;
            case 258:
            case 264:
                this.row = Math.floorMod(this.row + (hasShiftDown() ? -1 : 1), 6);
                break;
            case 263:
                this.change(-1);
                break;
            case 265:
                this.row = Math.floorMod(this.row - 1, 6);
                break;
            default:
                return super.keyPressed(key, scan, mods);
        }

        return true;
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        c.fill(0, 0, this.width, this.height, -1442509290);
        c.fill(this.x, this.y, this.x + 300, this.y + 224, -15721434);
        TacticalUi.corners(c, this.x, this.y, 300, 224, 8, -8853054);
        c.drawTextWithShadow(this.textRenderer, "BLICK", this.x + 13, this.y + 11, -8853054);
        c.drawTextWithShadow(this.textRenderer, "协作设置", this.x + 55, this.y + 10, -1050369);
        c.fill(
            this.x + 108,
            this.y + 5,
            this.x + 164,
            this.y + 23,
            mx >= this.x + 108 && mx < this.x + 164 && my >= this.y + 5 && my < this.y + 23 ? -13613742 : -15127754
        );
        c.drawCenteredTextWithShadow(this.textRenderer, "布局  L", this.x + 136, this.y + 10, -8853054);
        String team = Party.team.isEmpty() ? "未分队" : Party.team;
        String status = this.textRenderer.trimToWidth(team, 58) + "  ·  " + Party.size() + " 名队友";
        c.drawTextWithShadow(this.textRenderer, status, this.x + 286 - this.textRenderer.getWidth(status), this.y + 10, -6178618);
        c.fill(this.x + 9, this.y + 27, this.x + 291, this.y + 28, -13613742);

        for (int i = 0; i < 6; i++) {
            int top = this.y + 32 + i * 24;
            boolean selected = this.row == i;
            boolean disabled = i == 3 && !this.warn;
            c.fill(this.x + 9, top, this.x + 291, top + 22, selected ? -14662849 : -15127754);
            if (selected) {
                c.fill(this.x + 9, top, this.x + 11, top + 22, -8853054);
            }

            c.drawTextWithShadow(this.textRenderer, LABELS[i], this.x + 18, top + 7, disabled ? -6178618 : -1050369);
            if (i == 0) {
                c.drawCenteredTextWithShadow(this.textRenderer, MODES[this.scope], this.x + 228, top + 7, this.scope == 0 ? -12430 : -8853054);
                c.drawTextWithShadow(this.textRenderer, "<", this.x + 176, top + 7, -6178618);
                c.drawTextWithShadow(this.textRenderer, ">", this.x + 276, top + 7, -6178618);
            } else if (i == 5) {
                int p = this.x + 146;
                c.fill(p, top + 10, p + 100, top + 13, -13613742);
                c.fill(p, top + 10, p + this.level, top + 13, -8853054);
                c.fill(p + this.level - 2, top + 6, p + this.level + 2, top + 17, -1050369);
                c.drawCenteredTextWithShadow(this.textRenderer, this.level + "%", this.x + 268, top + 7, -1050369);
            } else {
                boolean on = i == 1 ? this.show : (i == 2 ? this.warn : (i == 3 ? this.warn && this.focus : !this.reduced));
                String value = i == 4 ? (on ? "完整" : "精简") : (on ? "开启" : "关闭");
                c.drawTextWithShadow(this.textRenderer, value, this.x + 226, top + 7, on ? -8853054 : -6178618);
                c.fill(this.x + 258, top + 6, this.x + 281, top + 16, on ? -8853054 : -13613742);
                int p = on ? this.x + 272 : this.x + 260;
                c.fill(p, top + 8, p + 7, top + 14, on ? -15721434 : -6178618);
            }
        }

        c.drawTextWithShadow(
            this.textRenderer, this.textRenderer.trimToWidth(this.hint(), 282), this.x + 11, this.y + 181, this.row == 0 && this.scope == 0 ? -12430 : -6178618
        );
        boolean bottom = my >= this.y + 197 && my < this.y + 217;
        c.fill(this.x + 9, this.y + 197, this.x + 146, this.y + 217, bottom && mx >= this.x + 9 && mx < this.x + 146 ? -13613742 : -15127754);
        c.fill(this.x + 154, this.y + 197, this.x + 291, this.y + 217, bottom && mx >= this.x + 154 && mx < this.x + 291 ? -1050369 : -8853054);
        c.drawCenteredTextWithShadow(this.textRenderer, "取消  Esc", this.x + 77, this.y + 203, -1050369);
        String save = "保存  Enter";
        c.drawText(this.textRenderer, save, this.x + 222 - this.textRenderer.getWidth(save) / 2, this.y + 203, -15721434, false);
    }
}
