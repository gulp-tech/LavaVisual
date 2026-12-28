package tech.gulp.lavavisual.hud;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.biome.Biome;
import tech.gulp.lavavisual.LavaVisualClient;
import tech.gulp.lavavisual.ui.UiDraw;
import tech.gulp.lavavisual.ui.UiFont;

// A small pill when the biome changes. Walking back into a biome within half
// a minute stays quiet, so drifting along a border does not spam the screen.
public final class BiomeToast {
    private BiomeToast() { }

    private static final Map<String, Long> LEFT_AT = new HashMap<>();
    private static String currentId, currentName;
    private static long shownAt;
    private static BlockPos lastPos;

    public static void tick(Minecraft mc) {
        if (!LavaVisualClient.config().biomeToast || mc.player == null || mc.level == null) {
            currentId = null;
            lastPos = null;
            return;
        }
        BlockPos pos = mc.player.blockPosition();
        if (pos.equals(lastPos)) return;
        lastPos = pos;
        var key = mc.level.getBiome(pos).unwrapKey();
        if (key.isEmpty()) return;
        var biomeKey = key.get();
        String id = biomeKey.location().toString();
        if (id.equals(currentId)) return;
        long now = System.currentTimeMillis();
        if (currentId != null) LEFT_AT.put(currentId, now);
        currentId = id;
        Long left = LEFT_AT.get(id);
        if (left != null && now - left < 30_000) return;   // just came back: stay quiet
        var loc = biomeKey.location();
        currentName = Component.translatable("biome." + loc.getNamespace() + "." + loc.getPath()).getString();
        shownAt = now;
    }

    public static void draw(GuiGraphicsExtractor g, Minecraft mc) {
        if (currentName == null || mc.font == null) return;
        long visibleMs = 3400, age = System.currentTimeMillis() - shownAt;
        if (age > visibleMs) { currentName = null; return; }
        double slideIn = Math.min(1, age / 220.0);
        double fadeOut = age > visibleMs - 500 ? Math.max(0, (visibleMs - age) / 500.0) : 1;
        double a = Math.min(slideIn, fadeOut);
        Font font = mc.font;
        int tw = UiFont.width(g, font, currentName, UiFont.Face.BOLD);
        int w = tw + 34, h = 22;
        int x = (g.guiWidth() - w) / 2, y = (int) (26 - (1 - slideIn) * 6);
        UiDraw.round(g, x, y, w, h, 11, UiDraw.alpha(0x0E1014, 0.78 * a));
        UiDraw.circle(g, x + 12, y + h / 2.0, 3, UiDraw.alpha(LavaVisualClient.config().accent(), a));
        UiFont.text(g, font, currentName, x + 20, y + 7, UiDraw.alpha(0xF1F3F7, a), tw + 2, UiFont.Face.BOLD);
    }
}
