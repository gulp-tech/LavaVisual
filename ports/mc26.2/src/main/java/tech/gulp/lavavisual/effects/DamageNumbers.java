package tech.gulp.lavavisual.effects;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import tech.gulp.lavavisual.LavaVisualClient;
import tech.gulp.lavavisual.ui.UiDraw;
import tech.gulp.lavavisual.ui.UiFont;

// Floating damage numbers over hurt mobs and players. Health is watched per
// tick; hits landing close together merge into one number that refreshes, so
// a flurry of small hits reads as one rising total instead of noise.
public final class DamageNumbers {
    private DamageNumbers() { }

    private static final class Entry {
        final LivingEntity entity;
        float value, jitter, ndcX, ndcY;
        boolean crit, front;
        long born;
        Entry(LivingEntity entity) { this.entity = entity; }
    }

    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static final Map<Integer, Float> LAST_HEALTH = new HashMap<>();
    private static final long LIFE_NS = 1_100_000_000L;

    public static void tick(Minecraft mc) {
        var c = LavaVisualClient.config();
        if (!c.damageNumbers || mc.player == null || mc.level == null) {
            ENTRIES.clear();
            LAST_HEALTH.clear();
            return;
        }
        long now = System.nanoTime();
        ENTRIES.removeIf(e -> now - e.born > LIFE_NS || !e.entity.isAlive() || e.entity.isRemoved());
        boolean fallingHit = !mc.player.onGround() && mc.player.fallDistance > 0.05f && mc.player.getAttackStrengthScale(0.5f) > 0.9f;
        Set<Integer> seen = new HashSet<>();
        var area = mc.player.getBoundingBox().inflate(32);
        for (var entity : mc.level.getEntities(mc.player, area, e -> e instanceof LivingEntity living && living.isAlive())) {
            LivingEntity living = (LivingEntity) entity;
            if (living == mc.player || living instanceof Player p && p.isSpectator()) continue;
            int id = living.getId();
            seen.add(id);
            float health = living.getHealth();
            Float prev = LAST_HEALTH.put(id, health);
            if (prev == null || health >= prev - 0.5f) continue;   // just appeared, or healed: baseline only
            float delta = prev - health;
            Entry entry = null;
            for (Entry e : ENTRIES) if (e.entity == living && now - e.born < 260_000_000L) { entry = e; break; }
            if (entry == null) {
                entry = new Entry(living);
                entry.jitter = ((id * 31 + ENTRIES.size() * 17) % 7 - 3) * 0.07f;
                ENTRIES.add(entry);
                if (ENTRIES.size() > 24) ENTRIES.remove(0);
            }
            entry.value += delta;
            entry.crit = fallingHit;
            entry.born = now;
        }
        LAST_HEALTH.keySet().retainAll(seen);
    }

    /** Runs during level extraction; stores screen positions for the HUD pass. */
    public static void extract(Minecraft mc, CameraRenderState camera, float partial) {
        if (!LavaVisualClient.config().damageNumbers || mc.player == null || camera == null) return;
        long now = System.nanoTime();
        for (Entry e : ENTRIES) {
            if (!e.entity.isAlive() || e.entity.isRemoved()) { e.front = false; continue; }
            var pos = e.entity.getPosition(partial);
            float age = (now - e.born) / (float) LIFE_NS;
            float[] ndc = WorldProject.project(mc, camera,
                    pos.x + e.jitter, pos.y + e.entity.getBbHeight() + 0.35 + age * 0.9, pos.z);
            if (ndc == null) { e.front = false; continue; }
            e.ndcX = ndc[0]; e.ndcY = ndc[1]; e.front = ndc[2] > 0;
        }
    }

    public static void draw(GuiGraphicsExtractor g, Minecraft mc) {
        if (ENTRIES.isEmpty() || mc.player == null) return;
        Font font = mc.font;
        int width = g.guiWidth(), height = g.guiHeight();
        long now = System.nanoTime();
        for (Entry e : ENTRIES) {
            float age = (now - e.born) / (float) LIFE_NS;
            if (age >= 1 || !e.front) continue;
            float sx = (e.ndcX + 1) / 2 * width, sy = (1 - e.ndcY) / 2 * height;
            if (sx < -30 || sx > width + 30 || sy < -10 || sy > height + 10) continue;
            float pop = 1 + 0.55f * (float) Math.exp(-age * 13);
            float alpha = age < 0.55f ? 1 : Math.max(0, 1 - (age - 0.55f) / 0.45f);
            String text = format(e.value);
            int w = UiFont.width(g, font, text, UiFont.Face.BOLD);
            int color = e.crit ? 0xFF6A55 : 0xFFE9B8;
            g.pose().pushMatrix();
            g.pose().translate(sx, sy - age * 8);
            g.pose().scale(pop * (e.crit ? 1.3f : 1f));
            int outline = UiDraw.alpha(0x000000, 0.55 * alpha);
            UiFont.text(g, font, text, -w / 2 + 1, -5, outline, w + 2, UiFont.Face.BOLD);
            UiFont.text(g, font, text, -w / 2 - 1, -5, outline, w + 2, UiFont.Face.BOLD);
            UiFont.text(g, font, text, -w / 2, -4, outline, w + 2, UiFont.Face.BOLD);
            UiFont.text(g, font, text, -w / 2, -6, outline, w + 2, UiFont.Face.BOLD);
            UiFont.text(g, font, text, -w / 2, -5, UiDraw.alpha(color, alpha), w + 2, UiFont.Face.BOLD);
            g.pose().popMatrix();
        }
    }

    private static String format(float value) {
        float rounded = Math.round(value * 2) / 2f;
        return rounded == Math.rint(rounded) ? Integer.toString((int) rounded) : Float.toString(rounded);
    }
}
