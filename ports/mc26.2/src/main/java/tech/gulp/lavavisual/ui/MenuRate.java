package tech.gulp.lavavisual.ui;

// Whether one of LavaVisual's own menus is on screen outside a world.
public final class MenuRate {
    private static Object menu;
    private MenuRate() { }
    public static void opened(Object screen) { menu = screen; }
    public static void closed(Object screen) { if (menu == screen) menu = null; }
    public static boolean menu() { return menu != null; }
}
