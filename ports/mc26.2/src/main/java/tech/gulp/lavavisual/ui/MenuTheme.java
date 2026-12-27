package tech.gulp.lavavisual.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import tech.gulp.lavavisual.Edition;
import tech.gulp.lavavisual.LavaVisualClient;

// Decoration for the vanilla screens that pick or create a world and the server list: a thin theme
public final class MenuTheme {
    private MenuTheme() { }

    /** True for the screens LavaVisual decorates. */
    public static boolean styled(Screen screen) {
        return screen instanceof SelectWorldScreen || screen instanceof CreateWorldScreen || screen instanceof JoinMultiplayerScreen;
    }

    private static double frac(double v) { return v - Math.floor(v); }

    /** Called once a decorated screen has drawn its widgets. */
    public static void frame(GuiGraphicsExtractor g, Screen screen, int mouseX, int mouseY) {
        if (!styled(screen)) return;
        var c = LavaVisualClient.config();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) return;
        int w = screen.width, h = screen.height;
        int ac = c.color("menu"), ac2 = c.color2("menu");
        double time = System.nanoTime() / 1e9;
        // Snow falling over the vanilla screens, the same weather as the title screen; positions are pure
        // functions of time, so nothing is stored and every frame is identical for the same clock.
        double span = h + 24;
        for (int i = 0, n = 30; i < n; i++) {
            double r1 = frac(Math.sin(i * 12.9898) * 43758.5453), r2 = frac(Math.sin(i * 78.233) * 24634.6345), r3 = frac(Math.sin(i * 39.425) * 12345.6789);
            double fall = (time * (9 + 16 * r2) + r3 * span) % span, life = fall / span;
            double x = 24 + r1 * (w - 48) + Math.sin(time * (0.5 + r3) + i * 1.7) * 7, y = fall - 12;
            double size = 0.9 + 1.3 * r1, alpha = (0.10 + 0.30 * r3) * Math.sin(Math.PI * life);
            UiDraw.circle(g, x, y, size, UiDraw.alpha(0xFFFFFF, alpha));
        }
        // Top accent: a plain theme bar with a faint frost gradient falling into the screen.
        UiDraw.roundH(g, 0, 0, w, 3, 0, UiDraw.alpha(ac, 0.95), UiDraw.alpha(ac2, 0.95));
        g.fillGradient(0, 3, w, 21, UiDraw.alpha(0xFFFFFF, 0.06), 0x00000000);
        // Bottom: the screen fades into the dark, with a thinner bar mirroring the top one.
        g.fillGradient(0, h - 30, w, h - 3, 0x00000000, UiDraw.alpha(0x05070C, 0.55));
        UiDraw.roundH(g, 0, h - 3, w, 3, 0, UiDraw.alpha(ac, 0.5), UiDraw.alpha(ac2, 0.5));
        // Corner brackets: four L-shaped marks in the theme colours.
        int len = 30, th = 2, pad = 7;
        for (int i = 0; i < 4; i++) {
            boolean left = i % 2 == 0, top = i < 2;
            int x = left ? pad : w - pad - len, y = top ? pad : h - pad - len;
            int a = UiDraw.alpha(ac, 0.7), b = UiDraw.alpha(ac2, 0.7);
            UiDraw.roundH(g, x, top ? y : y + len - th, len, th, 0, a, b);
            UiDraw.roundH(g, left ? x : x + len - th, y, th, len, 0, a, b);
        }
        // Brand: the crest in the bottom-left corner and its label, faded while the pointer is near.
        int logoY = h - Logo.HUD_H - 8;
        double near = Math.clamp(1 - Math.hypot(mouseX - 20, mouseY - (logoY + Logo.HUD_H / 2.0)) / 90.0, 0, 1);
        Logo.draw(g, true, 8, logoY, UiDraw.alpha(0xFFFFFF, 0.55 + 0.35 * near));
        String brand = "LavaVisual " + Edition.label();
        int brandW = UiFont.width(g, mc.font, brand, UiFont.Face.SMALL);
        UiDraw.glass(g, 8, logoY - 16, brandW + 12, 12, 4, 0x1B1E25, 0x12141A, UiDraw.alpha(0xEAF6FF, 0.22 + 0.22 * near), 0.55 + 0.25 * near);
        UiFont.text(g, mc.font, brand, 14, logoY - 13, UiDraw.alpha(0xC5CCD6, 0.6 + 0.35 * near), brandW + 2, UiFont.Face.SMALL);
        // Version chip in the opposite corner, mirroring the brand.
        String version = "v" + Edition.version().replaceFirst("-mc.*$", "");
        int versionW = UiFont.width(g, mc.font, version, UiFont.Face.SMALL);
        int chipX = w - versionW - 22;
        UiDraw.glass(g, chipX, logoY - 16, versionW + 14, 12, 4, 0x1B1E25, 0x12141A, UiDraw.alpha(0xEAF6FF, 0.25), 0.5);
        UiDraw.roundH(g, chipX, logoY - 16, versionW + 14, 12, 4, UiDraw.alpha(ac, 0.10), UiDraw.alpha(ac2, 0.10));
        UiFont.text(g, mc.font, version, chipX + 7, logoY - 13, UiDraw.alpha(0x8F98A6, 0.85), versionW + 2, UiFont.Face.SMALL);
    }
}
