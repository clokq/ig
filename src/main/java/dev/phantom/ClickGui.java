package dev.phantom;

import java.util.*;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

public class ClickGui extends Screen {
    private record Item(Supplier<String> label, Runnable left, Runnable right) {}
    private static final int W = 108, H = 14;
    private static final int[] COLORS = {0xFF9B5CFF, 0xFFFF2E55, 0xFF55DD66, 0xFF44AAFF, 0xFFFFAA33, 0xFFFFFFFF};
    private final Map<String, List<Item>> panels = new LinkedHashMap<>();
    private final Set<String> collapsed = new HashSet<>();
    private String query = "", dragging;
    private int offX, offY;

    public ClickGui() { super(Component.literal("PHANTOM CLIENT")); }

    private static Phantom.Config c() { return Phantom.config(); }

    private static int step(int value, int by, int min, int max) {
        int next = value + by;
        return next > max ? min : next < min ? max : next;
    }

    private static int nextColor(int current) {
        for (int i = 0; i < COLORS.length; i++) if (COLORS[i] == current) return COLORS[(i + 1) % COLORS.length];
        return COLORS[0];
    }

    private void item(String panel, Supplier<String> label, Runnable left, Runnable right) {
        panels.computeIfAbsent(panel, k -> new ArrayList<>()).add(new Item(label, left, right));
    }

    private void toggle(String panel, String name, Supplier<Boolean> get, Runnable flip) {
        item(panel, () -> name + (get.get() ? ": ON" : ": OFF"), flip, flip);
    }

    @Override
    protected void init() {
        panels.clear();
        toggle("Detection", "Base Finder", () -> c().enabled, () -> c().enabled ^= true);
        toggle("Detection", "Storage", () -> c().storage, () -> c().storage ^= true);
        toggle("Detection", "Sus Chunks", () -> c().sus, () -> c().sus ^= true);
        toggle("Detection", "Players", () -> c().players, () -> c().players ^= true);
        toggle("Detection", "Player alert", () -> c().alert, () -> c().alert ^= true);
        for (Category cat : Category.values()) {
            String n = cat.name();
            // left click: on/off, right click: colour
            item("Sounds", () -> n + (c().hidden.contains(n) ? ": OFF" : ": ON"),
                    () -> { if (!c().hidden.remove(n)) c().hidden.add(n); },
                    () -> c().colors.put(n, nextColor(Phantom.color(cat))));
        }
        item("Tuning", () -> "Range: " + c().range, () -> c().range = step(c().range, 128, 128, 10112), () -> c().range = step(c().range, -128, 128, 10112));
        item("Tuning", () -> "Min storage: " + c().storageMin, () -> c().storageMin = step(c().storageMin, 1, 1, 32), () -> c().storageMin = step(c().storageMin, -1, 1, 32));
        item("Tuning", () -> "Sus score: " + c().susMin, () -> c().susMin = step(c().susMin, 1, 2, 20), () -> c().susMin = step(c().susMin, -1, 2, 20));
        item("Tuning", () -> "Sound secs: " + c().seconds, () -> c().seconds = step(c().seconds, 5, 5, 300), () -> c().seconds = step(c().seconds, -5, 5, 300));
        toggle("Visuals", "Tracers", () -> c().tracers, () -> c().tracers ^= true);
        toggle("Visuals", "CSV log", () -> c().log, () -> c().log ^= true);
        item("Visuals", () -> "Accent colour", () -> c().accent = nextColor(c().accent), () -> c().accent = 0xFF9B5CFF);
        item("Visuals", () -> "Opacity: " + c().alpha, () -> c().alpha = step(c().alpha, 16, 64, 240), () -> c().alpha = step(c().alpha, -16, 64, 240));
        for (int i = 1; i <= 3; i++) {
            int n = i;
            item("Profiles", () -> "L load / R save " + n, () -> Phantom.profile(n, false), () -> Phantom.profile(n, true));
        }
        item("Profiles", () -> "Clear sites", Phantom::clearSites, () -> {});

        EditBox search = new EditBox(font, width / 2 - 70, height - 24, 140, 16, Component.literal("Search"));
        search.setValue(query);
        search.setResponder(text -> query = text.toLowerCase(Locale.ROOT));
        addRenderableWidget(search);
    }

    private int[] position(String name) {
        int i = new ArrayList<>(panels.keySet()).indexOf(name);
        return c().panels.computeIfAbsent(name, k -> new int[]{8 + (i % 3) * (W + 6), 8 + (i / 3) * 105});
    }

    private List<Item> shown(String name) {
        if (!query.isEmpty())
            return panels.get(name).stream().filter(i -> i.label().get().toLowerCase(Locale.ROOT).contains(query)).toList();
        return collapsed.contains(name) ? List.of() : panels.get(name);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        for (String name : panels.keySet()) {
            int[] p = position(name);
            g.fill(p[0] - 1, p[1] - 1, p[0] + W + 1, p[1] + H, c().accent);
            g.text(font, name, p[0] + 4, p[1] + 3, 0xFF000000);
            int y = p[1] + H;
            for (Item item : shown(name)) {
                boolean hover = mx >= p[0] && mx < p[0] + W && my >= y && my < y + H;
                g.fill(p[0], y, p[0] + W, y + H, c().alpha << 24 | (hover ? 0x33164A : 0x0D0A12));
                g.text(font, item.label().get(), p[0] + 4, y + 3, 0xFFFFFFFF);
                y += H;
            }
        }
        super.extractRenderState(g, mx, my, delta);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        for (String name : panels.keySet()) {
            int[] p = position(name);
            if (e.x() < p[0] || e.x() >= p[0] + W || e.y() < p[1]) continue;
            if (e.y() < p[1] + H) {
                if (e.button() == 1) { if (!collapsed.remove(name)) collapsed.add(name); }
                else { dragging = name; offX = (int) e.x() - p[0]; offY = (int) e.y() - p[1]; }
                return true;
            }
            List<Item> items = shown(name);
            int index = (int) (e.y() - p[1] - H) / H;
            if (index < items.size()) {
                (e.button() == 1 ? items.get(index).right() : items.get(index).left()).run();
                Phantom.save();
                return true;
            }
        }
        return super.mouseClicked(e, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (dragging == null) return super.mouseDragged(e, dx, dy);
        int[] p = position(dragging);
        p[0] = Math.clamp((long) e.x() - offX, 0, width - W);
        p[1] = Math.clamp((long) e.y() - offY, 0, height - H);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        if (dragging != null) { dragging = null; Phantom.save(); }
        return super.mouseReleased(e);
    }
}
