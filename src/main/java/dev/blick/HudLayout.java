package dev.blick;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Properties;
import java.util.Map.Entry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

final class HudLayout extends Screen {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("blick/hud.properties");
    private static final EnumMap<HudLayout.Part, HudLayout.Anchor> saved = new EnumMap<>(HudLayout.Part.class);
    private final BlickSettings parent;
    private final EnumMap<HudLayout.Part, HudLayout.Anchor> staged = new EnumMap<>(saved);
    private final EnumMap<HudLayout.Part, BlickClient.HudBox> boxes = new EnumMap<>(HudLayout.Part.class);
    private HudLayout.Part moving;
    private double dx;
    private double dy;
    private int gx = -1;
    private int gy = -1;

    static BlickClient.HudBox locate(HudLayout.Part part, int w, int h, int bw, int bh, List<BlickClient.HudBox> occupied) {
        return locate(saved.get(part), part, w, h, bw, bh, occupied);
    }

    private static BlickClient.HudBox locate(HudLayout.Anchor anchor, HudLayout.Part part, int w, int h, int bw, int bh, List<BlickClient.HudBox> occupied) {
        int xmax = w - bw - 7;
        int ymax = h - bh - 7;
        int tx = part == HudLayout.Part.HURT ? (w - bw) / 2 : 7;
        int ty = part == HudLayout.Part.CAST ? ymax : 7;
        if (anchor != null) {
            tx = 7 + (int)Math.round(anchor.x * (xmax - 7));
            ty = 7 + (int)Math.round(anchor.y * (ymax - 7));
        }

        ArrayList<Integer> xs = new ArrayList<>(List.of(tx, 7, xmax));
        ArrayList<Integer> ys = new ArrayList<>(List.of(ty, 7, ymax));

        for (BlickClient.HudBox b : occupied) {
            xs.add(b.left() - bw - 5);
            xs.add(b.right() + 5);
            ys.add(b.top() - bh - 5);
            ys.add(b.bottom() + 5);
        }

        int best = Integer.MAX_VALUE;
        BlickClient.HudBox choice = null;

        for (int x : xs) {
            for (int y : ys) {
                if (x >= 7 && x <= xmax && y >= 7 && y <= ymax) {
                    int d = (x - tx) * (x - tx) + (y - ty) * (y - ty);
                    if (part == HudLayout.Part.ROSTER && anchor == null && x != 7 && x != xmax) {
                        d += w * w;
                    }

                    if (d < best) {
                        boolean free = true;

                        for (BlickClient.HudBox b : occupied) {
                            if (b.overlaps(x - 2, y - 2, x + bw + 2, y + bh + 2)) {
                                free = false;
                                break;
                            }
                        }

                        if (free) {
                            choice = new BlickClient.HudBox(x, y, x + bw, y + bh);
                            best = d;
                            if (d == 0) {
                                return choice;
                            }
                        }
                    }
                }
            }
        }

        return choice;
    }

    HudLayout(BlickSettings parent) {
        super(Text.literal("调整布局"));
        this.parent = parent;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void close() {
        this.client.setScreen(this.parent);
    }

    private void apply() {
        Properties p = new Properties();
        this.staged.forEach((k, v) -> p.setProperty(k.name(), v.x + "," + v.y));

        try {
            Files.createDirectories(FILE.getParent());

            try (OutputStream out = Files.newOutputStream(FILE)) {
                p.store(out, "Blick HUD");
            }
        } catch (IOException e) {
            BlickClient.hint(this.client, "布局仅在本次游戏中生效");
        }

        saved.clear();
        saved.putAll(this.staged);
        this.close();
    }

    private void reset() {
        this.moving = null;
        this.staged.clear();
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == 257 || key == 335) {
            this.apply();
            return true;
        } else if (key == 82) {
            this.reset();
            return true;
        } else {
            return super.keyPressed(key, scan, mods);
        }
    }

    private HudLayout.Part hit(double x, double y) {
        for (Entry<HudLayout.Part, BlickClient.HudBox> e : this.boxes.entrySet()) {
            BlickClient.HudBox b = e.getValue();
            if (x >= b.left() && y >= b.top() && x < b.right() && y < b.bottom()) {
                return e.getKey();
            }
        }

        return null;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        HudLayout.Part p = this.hit(x, y);
        if (button == 1 && p != null) {
            this.staged.remove(p);
            return true;
        }

        if (button != 0) {
            return false;
        }

        if (y >= this.height - 27 && y < this.height - 5 && Math.abs(x - this.width / 2) <= 95.0) {
            if (x < this.width / 2 - 32) {
                this.reset();
            } else if (x < this.width / 2 + 32) {
                this.close();
            } else {
                this.apply();
            }

            return true;
        } else {
            if (p == null) {
                return false;
            }

            this.moving = p;
            this.dx = x - this.boxes.get(p).left();
            this.dy = y - this.boxes.get(p).top();
            return true;
        }
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double deltaX, double deltaY) {
        if (button == 0 && this.moving != null && this.boxes.containsKey(this.moving)) {
            BlickClient.HudBox b = this.boxes.get(this.moving);
            int bw = b.right() - b.left();
            int bh = b.bottom() - b.top();
            double u = x - this.dx;
            double v = y - this.dy;
            this.gx = this.gy = -1;
            if (!hasShiftDown()) {
                for (int edge : new int[]{7, (this.width - bw) / 2, this.width - bw - 7}) {
                    if (Math.abs(u - edge) < 6.0) {
                        this.gx = edge;
                        u = edge;
                    }
                }

                for (int edge : new int[]{7, (this.height - bh) / 2, this.height - bh - 7}) {
                    if (Math.abs(v - edge) < 6.0) {
                        this.gy = edge;
                        v = edge;
                    }
                }
            }

            this.staged
                .put(
                    this.moving,
                    new HudLayout.Anchor(
                        MathHelper.clamp((u - 7.0) / (this.width - bw - 14), 0.0, 1.0), MathHelper.clamp((v - 7.0) / (this.height - bh - 14), 0.0, 1.0)
                    )
                );
            return true;
        } else {
            return false;
        }
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        this.moving = null;
        this.gx = this.gy = -1;
        return true;
    }

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        c.fillGradient(0, 0, this.width, this.height, -1291315165, -603581924);

        for (int i = this.width / 2 % 16; i < this.width; i += 16) {
            c.fill(i, 0, i + 1, this.height, 407278248);
        }

        for (int i = this.height / 2 % 16; i < this.height; i += 16) {
            c.fill(0, i, this.width, i + 1, 407278248);
        }

        if (this.moving != null && this.gx >= 0) {
            c.fill(this.gx, 0, this.gx + 1, this.height, -1711287176);
        }

        if (this.moving != null && this.gy >= 0) {
            c.fill(0, this.gy, this.width, this.gy + 1, -1711287176);
        }

        int mid = this.width / 2;
        int cy = this.height / 2;
        ArrayList<BlickClient.HudBox> occupied = new ArrayList<>();
        occupied.add(new BlickClient.HudBox(mid - 12, cy - 12, mid + 12, cy + 12));
        occupied.add(new BlickClient.HudBox(mid - 96, this.height - 50, mid + 96, this.height));
        MiniProjection mini = MiniProjection.current();
        if (mini != null) {
            int r = mini.radius() + 6;
            occupied.add(new BlickClient.HudBox(mini.x() - r, mini.y() - r, mini.x() + r, mini.y() + r + 14));
        }

        this.boxes.clear();

        for (HudLayout.Part part : HudLayout.Part.values()) {
            int w = switch (part) {
                case HURT -> Math.min(184, this.width / 2 - 4);
                case ROSTER -> Math.min(115, this.width / 3);
                default -> 100;
            };

            int h = switch (part) {
                case HURT -> 30;
                case ROSTER -> 65;
                default -> 20;
            };
            BlickClient.HudBox b = locate(this.staged.get(part), part, this.width, this.height, w, h, occupied);
            if (b == null) {
                b = locate(this.staged.get(part), part, this.width, this.height, w, h, List.of());
            }

            this.boxes.put(part, b);
            occupied.add(b);
            int x = b.left();
            int y = b.top();
            int ink = part.ink;
            boolean active = this.moving == part || this.moving == null && this.hit(mx, my) == part;
            c.fill(x + 2, y + 3, x + w + 2, y + h + 3, 1879510548);
            c.fill(x, y, x + w, y + h, active ? -14334124 : -15721434);
            c.fill(x, y, x + 2, y + h, ink);
            if (active) {
                TacticalUi.corners(c, x - 2, y - 2, w + 4, h + 4, 6, -12430);
            }

            c.drawTextWithShadow(this.textRenderer, part.title, x + 8, y + 6, ink);

            for (int i = 0; i < 3; i++) {
                c.fill(x + w - 10, y + 6 + i * 3, x + w - 5, y + 7 + i * 3, -6178618);
            }

            if (part == HudLayout.Part.HURT) {
                c.fill(x + 8, y + 20, x + w - 8, y + 24, -13613742);
                c.fill(x + 8, y + 20, x + w / 4, y + 24, ink);
            }

            if (part == HudLayout.Part.ROSTER) {
                for (int i = 0; i < 2; i++) {
                    int top = y + 22 + i * 22;
                    TacticalUi.face(c, this.client.player.getUuid(), x + 8, top, 14);
                    c.fill(x + 28, top + 1, x + 65, top + 4, -6178618);
                    c.fill(x + 28, top + 9, x + w - 8, top + 12, -13613742);
                    c.fill(x + 28, top + 9, x + w - 14 - i * 28, top + 12, -8853054);
                }
            }
        }

        TacticalUi.corners(c, mid - 8, cy - 8, 17, 17, 4, -8853054);
        String tip = "拖动面板   右键复位   Shift 关闭吸附";
        int half = this.textRenderer.getWidth(tip) / 2 + 8;
        int ty = this.height - 49;
        c.fill(mid - half, ty, mid + half, ty + 17, -569631964);
        c.drawCenteredTextWithShadow(this.textRenderer, tip, mid, ty + 4, -1050369);
        String[] labels = new String[]{"重置 R", "取消 Esc", "保存 Enter"};

        for (int i = 0; i < 3; i++) {
            int cx = mid + (i - 1) * 64;
            boolean hover = Math.abs(mx - cx) < 31 && my >= this.height - 27 && my < this.height - 5;
            c.fill(cx - 30, this.height - 27, cx + 30, this.height - 5, hover ? -13613742 : -15127754);
            c.drawCenteredTextWithShadow(this.textRenderer, labels[i], cx, this.height - 20, i == 2 ? -8853054 : -1050369);
        }
    }

    static {
        if (Files.isRegularFile(FILE)) {
            Properties p = new Properties();

            try (InputStream in = Files.newInputStream(FILE)) {
                p.load(in);

                for (HudLayout.Part part : HudLayout.Part.values()) {
                    String value = p.getProperty(part.name());
                    if (value != null) {
                        String[] pair = value.split(",");
                        if (pair.length == 2) {
                            double x = Double.parseDouble(pair[0]);
                            double y = Double.parseDouble(pair[1]);
                            if (x >= 0.0 && x <= 1.0 && y >= 0.0 && y <= 1.0) {
                                saved.put(part, new HudLayout.Anchor(x, y));
                            }
                        }
                    }
                }
            } catch (IOException | IllegalArgumentException var14) {
            }
        }
    }

    private record Anchor(double x, double y) {
    }

    enum Part {
        WATCH("观察对象", -8853054),
        HURT("遇险提醒", -32135),
        ROSTER("队友状态", -8003585),
        CAST("正在分享游戏视角", -8853054);

        final String title;
        final int ink;

        Part(String title, int ink) {
            this.title = title;
            this.ink = ink;
        }
    }
}
