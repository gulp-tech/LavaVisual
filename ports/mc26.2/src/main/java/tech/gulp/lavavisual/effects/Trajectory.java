package tech.gulp.lavavisual.effects;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.EggItem;
import net.minecraft.world.item.EnderPearlItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.LingeringPotionItem;
import net.minecraft.world.item.SnowballItem;
import net.minecraft.world.item.SplashPotionItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.phys.Vec3;
import tech.gulp.lavavisual.LavaVisualClient;
import tech.gulp.lavavisual.ui.UiDraw;

// Where a throw is going: pearls, eggs, snowballs, splash potions, tridents
// and a drawn bow. Vanilla numbers per projectile: launch speed, gravity,
// air drag. The path stops at the first block it would hit.
public final class Trajectory {
    private Trajectory() { }

    private record Shot(double speed, double gravity) { }

    private static final List<Vec3> POINTS = new ArrayList<>();
    private static final List<float[]> SCREEN = new ArrayList<>();
    private static int bowTicks;

    public static void tick(Minecraft mc) {
        POINTS.clear();
        if (!LavaVisualClient.config().trajectory || mc.player == null || mc.level == null) { bowTicks = 0; return; }
        ItemStack held = mc.player.getMainHandItem();
        Shot shot = null;
        if (held.getItem() instanceof BowItem) {
            if (mc.player.isUsingItem() && mc.player.getUseItem() == held) {
                bowTicks++;
                float power = BowItem.getPowerForTime(bowTicks);
                if (power > 0.05f) shot = new Shot(power * 3.0, 0.05);
            } else bowTicks = 0;
        } else {
            bowTicks = 0;
            if (held.getItem() instanceof EnderPearlItem || held.getItem() instanceof EggItem || held.getItem() instanceof SnowballItem) shot = new Shot(1.5, 0.03);
            else if (held.getItem() instanceof SplashPotionItem || held.getItem() instanceof LingeringPotionItem) shot = new Shot(0.5, 0.03);
            else if (held.getItem() instanceof TridentItem) shot = new Shot(2.5, 0.05);
        }
        if (shot == null) return;
        Vec3 pos = mc.player.getEyePosition(1f).add(mc.player.getViewVector(1f).scale(0.3)).add(0, -0.06, 0);
        Vec3 vel = mc.player.getViewVector(1f).scale(shot.speed());
        for (int step = 0; step < 90; step++) {
            Vec3 next = pos.add(vel);
            Vec3 hit = blocked(mc, pos, next);
            if (hit != null) { POINTS.add(hit); break; }
            pos = next;
            if (step % 3 == 0) POINTS.add(pos);
            vel = vel.multiply(0.99).add(0, -shot.gravity(), 0);
        }
    }

    /** First sample point along the segment that sits inside a solid block, or null when the way is clear. */
    private static Vec3 blocked(Minecraft mc, Vec3 from, Vec3 to) {
        double length = from.distanceTo(to);
        int samples = Math.max(1, (int) Math.ceil(length / 0.25));
        for (int i = 1; i <= samples; i++) {
            double t = (double) i / samples;
            Vec3 p = from.lerp(to, t);
            BlockPos bp = BlockPos.containing(p.x, p.y, p.z);
            var shape = mc.level.getBlockState(bp).getCollisionShape(mc.level, bp);
            if (!shape.isEmpty() && shape.bounds().inflate(-0.04).contains(p.x, p.y, p.z)) return p;
        }
        return null;
    }

    /** Runs during level extraction; stores screen positions for the HUD pass. */
    public static void extract(Minecraft mc, CameraRenderState camera, float partial) {
        SCREEN.clear();
        if (POINTS.isEmpty() || mc.player == null || camera == null) return;
        for (Vec3 p : POINTS) {
            float[] ndc = WorldProject.project(mc, camera, p.x, p.y, p.z);
            if (ndc != null && ndc[2] > 0) SCREEN.add(ndc);
        }
    }

    public static void draw(GuiGraphicsExtractor g, Minecraft mc) {
        if (SCREEN.isEmpty() || mc.player == null) return;
        int ac = LavaVisualClient.config().accent();
        int width = g.guiWidth(), height = g.guiHeight(), n = SCREEN.size();
        for (int i = 0; i < n; i++) {
            float[] p = SCREEN.get(i);
            float fade = 1 - (float) i / n;
            double r = 1 + 1.4 * fade;
            int color = UiDraw.alpha(UiDraw.mix(ac, 0xFFFFFF, 0.45), 0.2 + 0.7 * fade);
            UiDraw.circle(g, (p[0] + 1) / 2 * width, (1 - p[1]) / 2 * height, r, color);
        }
        float[] last = SCREEN.get(n - 1);
        float lx = (last[0] + 1) / 2 * width, ly = (1 - last[1]) / 2 * height;
        UiDraw.circle(g, lx, ly, 3.4, UiDraw.alpha(ac, 0.95));
        UiDraw.circle(g, lx, ly, 1.3, 0xFFFFFFFF);
    }
}
