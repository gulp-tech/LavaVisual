package tech.gulp.lavavisual.effects;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import tech.gulp.lavavisual.LavaVisualClient;
import tech.gulp.lavavisual.ui.UiDraw;

// Lines streaming past the camera at sprint speed and on elytra.
// Dashes are dotted rows of small discs; the vanishing point slides
// against lateral drift so the tunnel stays glued to the view.
public final class SpeedLines {
    private SpeedLines() { }

    private static double fade, lastSpeed;
    private static long lastNow;

    public static void draw(GuiGraphicsExtractor g, Minecraft mc) {
        if (!LavaVisualClient.config().speedLines || mc.player == null || LavaVisualClient.STATE.hudHidden) {
            fade = 0;
            return;
        }
        var v = mc.player.getDeltaMovement();
        double speed = v.length();
        double accel = speed - lastSpeed;
        lastSpeed = speed;

        long now = System.nanoTime();
        double dt = lastNow == 0 ? 0.016 : Math.clamp((now - lastNow) / 1e9, 0, 0.1);
        lastNow = now;

        double factor = Math.clamp((speed - 0.27) / 0.75, 0, 1);
        double target = Math.max(factor * 0.6, Math.clamp(accel * 5, 0, 1) * 0.85);
        fade += (target - fade) * Math.min(1, dt * 6);
        if (fade < 0.02) return;

        int sw = mc.getWindow().getGuiScaledWidth(), sh = mc.getWindow().getGuiScaledHeight();
        double yaw = Math.toRadians(mc.player.getYRot());
        double side = v.x * -Math.cos(yaw) + v.z * -Math.sin(yaw);
        double cx = sw / 2.0 - Math.clamp(side * 42, -90, 90);
        double cy = sh / 2.0 + Math.clamp(v.y * 26, -46, 64);
        double t = now / 1e9;

        double reach = Math.max(sw, sh) * 0.45;
        double inner = Math.min(sw, sh) * 0.17;
        for (int i = 0; i < 22; i++) {
            double seed = frac(Math.sin(i * 12.9898) * 43758.5453);
            double ang = i * 2.39996 + seed * 0.6;
            double flow = frac(t * (0.55 + factor * 0.9) * (0.7 + seed * 0.6) + seed * 9.31);
            double r0 = inner + flow * reach;
            double len = (24 + seed * 64) * (0.45 + factor * 0.8);
            for (int d = 0; d < 4; d++) {
                double rr = r0 + len * d / 3.0;
                double lead = 0.25 + 0.75 * d / 3.0;
                UiDraw.circle(g, cx + Math.cos(ang) * rr, cy + Math.sin(ang) * rr, 1.15,
                        UiDraw.alpha(0xFFFFFF, fade * 0.32 * lead));
            }
        }
    }

    private static double frac(double v) { return v - Math.floor(v); }
}
