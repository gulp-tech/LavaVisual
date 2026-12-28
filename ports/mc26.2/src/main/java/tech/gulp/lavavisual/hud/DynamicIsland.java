package tech.gulp.lavavisual.hud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import tech.gulp.lavavisual.LavaVisualClient;
import tech.gulp.lavavisual.audio.MusicPlayer;
import tech.gulp.lavavisual.input.Binds;
import tech.gulp.lavavisual.ui.Motion;
import tech.gulp.lavavisual.ui.UiDraw;
import tech.gulp.lavavisual.ui.UiFont;

// Dynamic-island style pill at the top centre: the playing track (title,
// progress, level bars) or the latest notification, morphing between the two.
public final class DynamicIsland {
    private DynamicIsland() { }

    private static double width, height = 12, appear, lastNs;

    public static void draw(GuiGraphicsExtractor g, Minecraft mc) {
        var c = LavaVisualClient.config();
        if (!c.dynamicIsland || mc.player == null || mc.font == null) {
            width = appear = 0;
            return;
        }
        long nowNs = System.nanoTime();
        double dt = lastNs == 0 ? 0.016 : Math.min(0.1, (nowNs - lastNs) / 1e9);
        lastNs = nowNs;
        Font font = mc.font;
        MusicPlayer.Track track = MusicPlayer.active() ? MusicPlayer.current() : null;
        String title = null;
        double progress = -1;
        boolean music = track != null;
        if (music) {
            title = track.line();
            double dur = MusicPlayer.duration();
            progress = dur > 0 ? Math.clamp(MusicPlayer.position() / dur, 0, 1) : -1;
        } else if (MusicPlayer.radioActive()) {
            title = "Радио";
            music = true;
        } else {
            String toast = Binds.Toast.text;
            if (toast != null && System.currentTimeMillis() - Binds.Toast.at < 2200) title = toast;
        }
        appear = Motion.damp(appear, title != null ? 1 : 0, 12, dt);
        int tw = title == null ? 0 : UiFont.width(g, font, title, UiFont.Face.BOLD);
        double targetW = title == null ? 26 : Math.clamp(tw + (music ? 78 : 42), 92, 330);
        double targetH = title == null ? 12 : music ? 36 : 26;
        width = Motion.damp(width, targetW, 14, dt);
        height = Motion.damp(height, targetH, 14, dt);
        if (appear < 0.02 || width < 8) return;

        int w = (int) Math.round(width), h = (int) Math.round(height);
        int x = (g.guiWidth() - w) / 2, y = 8;
        int ac = c.accent(), ac2 = c.accent2();
        UiDraw.glass(g, x, y, w, h, h / 2, 0x171B21, 0x101318, UiDraw.alpha(0xFFFFFF, 0.10), appear);
        if (title == null) return;
        double a = appear;
        UiDraw.circle(g, x + 12, y + h / 2.0 - (music ? 3 : 0), 3, UiDraw.alpha(UiDraw.mix(ac, ac2, 0.4), a));
        int maxText = w - (music ? 84 : 26);
        String shown = truncate(g, font, title, maxText);
        UiFont.text(g, font, shown, x + (music ? 21 : 19), y + (music ? 6 : h / 2 - 4),
                UiDraw.alpha(0xF1F3F7, a), UiFont.width(g, font, shown, UiFont.Face.BOLD) + 2, UiFont.Face.BOLD);
        if (music) {
            double time = nowNs / 1e9;
            boolean live = MusicPlayer.playing();
            for (int i = 0; i < 3; i++) {
                double bh = live ? 4 + 5 * (0.5 + 0.5 * Math.sin(time * 7 + i * 1.35)) : 3;
                UiDraw.roundV(g, x + w - 26 + i * 6, y + 15 - (int) bh, 3, (int) bh, 1,
                        UiDraw.alpha(ac, a), UiDraw.alpha(ac2, a));
            }
            if (progress >= 0) {
                UiDraw.round(g, x + 12, y + h - 6, w - 24, 2, 1, UiDraw.alpha(0xFFFFFF, 0.14 * a));
                UiDraw.roundH(g, x + 12, y + h - 6, (int) ((w - 24) * progress), 2, 1,
                        UiDraw.alpha(ac, 0.9 * a), UiDraw.alpha(ac2, 0.9 * a));
            }
        }
    }

    private static String truncate(GuiGraphicsExtractor g, Font font, String title, int maxWidth) {
        if (UiFont.width(g, font, title, UiFont.Face.BOLD) <= maxWidth) return title;
        String cut = title;
        while (cut.length() > 1 && UiFont.width(g, font, cut + "…", UiFont.Face.BOLD) > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return cut + "…";
    }
}
