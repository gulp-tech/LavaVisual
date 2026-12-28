package tech.gulp.lavavisual.hud;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import tech.gulp.lavavisual.LavaVisualClient;
import tech.gulp.lavavisual.ui.UiDraw;
import tech.gulp.lavavisual.ui.UiFont;

// Pickup feed at the bottom right: the inventory is counted every tick and
// whatever grew since last tick is listed. Taking things out never shows;
// gathering a stack piece by piece merges into one line for a few seconds.
public final class PickupToast {
    private PickupToast() { }

    private static final class Entry {
        Item item;
        ItemStack sample;
        int amount;
        long at;
    }

    private static final Map<Item, Integer> LAST = new HashMap<>();
    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static boolean seeded;

    public static void tick(Minecraft mc) {
        var c = LavaVisualClient.config();
        if (!c.pickupToast || mc.player == null || mc.level == null) {
            LAST.clear();
            ENTRIES.clear();
            seeded = false;
            return;
        }
        long now = System.currentTimeMillis();
        ENTRIES.removeIf(e -> now - e.at > 3200);
        Map<Item, Integer> counts = new HashMap<>();
        Map<Item, ItemStack> samples = new HashMap<>();
        var inventory = mc.player.getInventory();
        for (int i = 0; i < 36; i++) count(counts, samples, inventory.getItem(i));
        count(counts, samples, mc.player.getOffhandItem());
        if (!seeded) {          // first tick in a world: remember, do not announce the whole bag
            LAST.putAll(counts);
            seeded = true;
            return;
        }
        for (Map.Entry<Item, Integer> e : counts.entrySet()) {
            int delta = e.getValue() - LAST.getOrDefault(e.getKey(), 0);
            if (delta > 0) notify(e.getKey(), samples.get(e.getKey()), delta, now);
        }
        LAST.clear();
        LAST.putAll(counts);
    }

    private static void count(Map<Item, Integer> counts, Map<Item, ItemStack> samples, ItemStack stack) {
        if (stack.isEmpty()) return;
        counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
        samples.putIfAbsent(stack.getItem(), stack);
    }

    private static void notify(Item item, ItemStack sample, int delta, long now) {
        for (Entry e : ENTRIES) {
            if (e.item == item && now - e.at < 2500) {
                e.amount += delta;
                e.at = now;
                e.sample = sample;
                return;
            }
        }
        Entry entry = new Entry();
        entry.item = item;
        entry.sample = sample;
        entry.amount = delta;
        entry.at = now;
        ENTRIES.add(entry);
        if (ENTRIES.size() > 5) ENTRIES.remove(0);
    }

    public static void draw(GuiGraphicsExtractor g, Minecraft mc) {
        if (ENTRIES.isEmpty() || mc.player == null) return;
        Font font = mc.font;
        long now = System.currentTimeMillis();
        int y = g.guiHeight() - 84;
        for (Iterator<Entry> it = ENTRIES.iterator(); it.hasNext(); ) {
            Entry e = it.next();
            long age = now - e.at;
            if (age > 3200) { it.remove(); continue; }
            double a = Math.min(1, age / 200.0);
            if (age > 2700) a *= Math.max(0, (3200 - age) / 500.0);
            String label = e.sample.getHoverName().getString() + (e.amount > 1 ? " ×" + e.amount : "");
            int tw = UiFont.width(g, font, label, UiFont.Face.REGULAR);
            int w = tw + 20, h = 18;
            int x = g.guiWidth() - w - 14;
            UiDraw.round(g, x, y, w, h, 6, UiDraw.alpha(0x0E1014, 0.72 * a));
            UiFont.text(g, font, label, x + 10, y + 5, UiDraw.alpha(0xE8EAF0, a), tw + 2);
            y -= h + 5;
        }
    }
}
