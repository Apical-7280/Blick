package dev.blick;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.Util;
import net.minecraft.util.math.MathHelper;

final class AllyAlerts {
    private static final Map<UUID, AllyAlerts.Alert> active = new HashMap<>();

    static void init() {
        ClientPlayNetworking.registerGlobalReceiver(
            Wire.HURT,
            (mc, handler, buf, reply) -> {
                if (buf.readableBytes() == 28) {
                    UUID id = buf.readUuid();
                    float hp = buf.readFloat();
                    float max = buf.readFloat();
                    float loss = buf.readFloat();
                    if (Float.isFinite(hp + max + loss) && !(max <= 0.0F) && !(hp < 0.0F) && !(loss <= 0.0F)) {
                        mc.execute(
                            () -> {
                                if (Feedback.alerts
                                    && Party.allowed(mc, id)
                                    && handler == mc.getNetworkHandler()
                                    && !id.equals(mc.player.getUuid())
                                    && handler.getPlayerListEntry(id) != null) {
                                    long now = Util.getMeasuringTimeMs();
                                    AllyAlerts.Alert old = active.get(id);
                                    boolean merge = old != null && old.hp > 0.0F && now - old.updated < 1500L;
                                    AllyAlerts.Alert next = new AllyAlerts.Alert(
                                        id,
                                        Math.min(hp, max),
                                        max,
                                        loss + (merge ? old.lost : 0.0F),
                                        Math.min(1.0F, (hp + loss) / max),
                                        merge ? old.start : now,
                                        now
                                    );
                                    active.put(id, next);
                                    if (!merge || !old.critical() && next.critical()) {
                                        Feedback.hurt(next.critical());
                                    }
                                }
                            }
                        );
                    }
                }
            }
        );
    }

    static void prune(MinecraftClient mc) {
        active.keySet().removeIf(id -> !Party.allowed(mc, id));
    }

    static void clear() {
        active.clear();
    }

    static void tick(MinecraftClient mc) {
        long now = Util.getMeasuringTimeMs();
        active.values().removeIf(a -> now - a.updated >= a.life() || mc.getNetworkHandler().getPlayerListEntry(a.id) == null);
    }

    private static AllyAlerts.Alert priority() {
        return active.values()
            .stream()
            .min(Comparator.<AllyAlerts.Alert>comparingInt(v -> v.hp == 0.0F ? 2 : (v.critical() ? 0 : 1)).thenComparingLong(v -> -v.updated))
            .orElse(null);
    }

    static UUID focus() {
        AllyAlerts.Alert a = priority();
        return a != null && !(a.hp <= 0.0F) ? a.id : null;
    }

    static UUID emergency() {
        AllyAlerts.Alert a = priority();
        return Feedback.locate && Feedback.alerts && a != null && a.critical() && a.hp > 0.0F ? a.id : null;
    }

    static boolean down(UUID id) {
        AllyAlerts.Alert a = active.get(id);
        return a != null && a.hp <= 0.0F;
    }

    static void draw(DrawContext c, MinecraftClient mc, int width, int height, List<BlickClient.HudBox> occupied) {
        if (!active.isEmpty() && mc.currentScreen == null) {
            AllyAlerts.Alert a = priority();
            long now = Util.getMeasuringTimeMs();
            boolean canWatch = a.hp > 0.0F && !a.id.equals(LiveView.watching);
            String key = mc.textRenderer.trimToWidth(BlickClient.assist.getBoundKeyLocalizedText().getString(), 28);
            if (a.critical() && Feedback.locate && width >= 400) {
                key = key + " / " + mc.textRenderer.trimToWidth(BlickClient.quickMap.getBoundKeyLocalizedText().getString(), 24);
            }

            int keyWidth = canWatch ? mc.textRenderer.getWidth(key) + 15 : 0;
            int w = Math.min(148 + keyWidth, width / 2 - 4);
            int x = 0;
            int y = 0;
            ArrayList<Integer> columns = new ArrayList<>();
            columns.add((width - w) / 2);
            columns.add(7);
            columns.add(width - w - 7);

            for (BlickClient.HudBox b : occupied) {
                columns.add(b.left() - w - 5);
                columns.add(b.right() + 5);
            }

            boolean found = false;

            for (int row = 7; row + 31 < height - 25 && !found; row += 8) {
                for (int col : columns) {
                    if (col >= 4 && col + w <= width - 4) {
                        boolean safe = true;

                        for (BlickClient.HudBox b : occupied) {
                            if (b.overlaps(col, row, col + w, row + 31)) {
                                safe = false;
                                break;
                            }
                        }

                        if (safe) {
                            x = col;
                            y = row;
                            found = true;
                            break;
                        }
                    }
                }
            }

            if (found) {
                occupied.add(new BlickClient.HudBox(x - 2, y - 2, x + w + 2, y + 32));
                float t = Feedback.reducedMotion
                    ? 1.0F
                    : MathHelper.clamp(Math.min((float)(now - a.start) / 155.0F, (float)(a.updated + a.life() - now) / 205.0F), 0.0F, 1.0F);
                float ease = 1.0F - (1.0F - t) * (1.0F - t);
                int accent = a.critical() ? -36502 : -12430;
                int left = x + 27;
                int right = x + w - 7 - keyWidth;
                c.getMatrices().push();
                c.getMatrices().translate(0.0F, -Math.round(6.0F * (1.0F - ease)), 0.0F);
                c.fill(x, y, x + w, y + 30, -233825242);
                c.fill(x, y, x + 2, y + 30, accent);
                TacticalUi.face(c, a.id, x + 6, y + 7, 16);
                if (canWatch) {
                    TacticalUi.key(c, key, right + 6, y + 8);
                }

                String health = (int)Math.ceil(a.hp) + "/" + (int)Math.ceil(a.max);
                String label = a.hp <= 0.0F ? "倒下" : (a.critical() ? "危急" : "受伤");
                String suffix = label + "  " + health;
                int end = right - mc.textRenderer.getWidth(suffix);
                c.drawTextWithShadow(mc.textRenderer, mc.textRenderer.trimToWidth(BlickClient.name(mc, a.id), end - left - 4), left, y + 5, -1050369);
                c.drawTextWithShadow(mc.textRenderer, suffix, end, y + 5, accent);
                String damage = "-" + (int)Math.ceil(a.lost);
                int span = right - left - mc.textRenderer.getWidth(damage) - 4;
                float trail = Feedback.reducedMotion ? 0.0F : MathHelper.clamp(1.0F - (float)(now - a.updated - 120L) / 590.0F, 0.0F, 1.0F);
                c.fill(left, y + 18, left + span, y + 24, -13090224);
                c.fill(left, y + 18, left + Math.round(span * MathHelper.lerp(trail, a.fraction(), a.trail)), y + 24, -7750);
                c.fill(left, y + 18, left + Math.round(span * a.fraction()), y + 24, accent);

                for (int i = 1; i < 10; i++) {
                    c.fill(left + span * i / 10, y + 18, left + span * i / 10 + 1, y + 24, -15721434);
                }

                c.drawTextWithShadow(mc.textRenderer, damage, right - mc.textRenderer.getWidth(damage), y + 16, -1050369);
                c.fill(
                    x + 2,
                    y + 29,
                    x + 2 + Math.round((w - 2) * MathHelper.clamp(1.0F - (float)(now - a.updated) / (float)a.life(), 0.0F, 1.0F)),
                    y + 30,
                    accent
                );
                c.getMatrices().pop();
            }
        }
    }

    private record Alert(UUID id, float hp, float max, float lost, float trail, long start, long updated) {
        boolean critical() {
            return this.hp <= this.max * 0.3F;
        }

        long life() {
            return this.critical() ? 4200L : 2900L;
        }

        float fraction() {
            return this.hp / this.max;
        }
    }
}
