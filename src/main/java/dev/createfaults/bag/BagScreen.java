package dev.createfaults.bag;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Metallurgy;
import net.minecraft.client.gui.GuiGraphics;
import dev.createfaults.client.WorkshopPanel;
import dev.createfaults.client.WorkshopPanel.Key;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

import java.util.*;
import static dev.createfaults.bag.BagItem.ui;
import static dev.createfaults.client.WorkshopPanel.*;

/** Client-side group and filter views. Only a batch index and the menu revision return to the server. */
@EventBusSubscriber(modid = CreateFaults.ID, value = Dist.CLIENT)
public final class BagScreen extends AbstractContainerScreen<BagMenu> {
    private static final int ROWS = 6;
    private int page, revision = -1;
    private Item detail;
    private ResourceLocation companion;
    private Metallurgy.Grade grade;
    private final List<ResourceLocation> companions = new ArrayList<>();
    private final List<Metallurgy.Grade> grades = new ArrayList<>();
    private List<Bags.Lot> lots = List.of();
    private final List<Row> rows = new ArrayList<>();
    private final Key[][] controls = new Key[ROWS][4];
    private Key back, traces, steel, auto, prev, next;
    private record Row(Bags.Lot lot, int amount, Component text) {}

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) {
        event.register(Bags.MENU.get(), BagScreen::new);
    }

    public BagScreen(BagMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 292;
        imageHeight = 222;
    }

    private Key button(int x, int y, int w, String key, Runnable action) {
        var b = new Key(leftPos + x, topPos + y, w, 18, ui(key), ignored -> action.run());
        b.setTooltip(Tooltip.create(ui(key + "_hint")));
        return addRenderableWidget(b);
    }

    @Override protected void init() {
        super.init();
        back = button(10, 29, 60, "all", () -> {
            detail = null;
            companion = null;
            grade = null;
            filter();
        });
        traces = button(74, 29, 106, "traces", () -> {
            companion = cycle(companions, companion);
            filter();
        });
        steel = button(184, 29, 98, "steel", () -> {
            grade = cycle(grades, grade);
            filter();
        });
        for (int n = 0; n < ROWS; n++) {
            int line = n, y = 54 + n * 22;
            controls[n][0] = button(168, y, 24, "one", () -> act(line, BagMenu.ONE));
            controls[n][1] = button(194, y, 42, "stack", () -> act(line, BagMenu.STACK));
            controls[n][2] = button(238, y, 44, "lock", () -> act(line, BagMenu.LOCK));
            controls[n][3] = button(213, y, 69, "details", () -> {
                detail = row(line).lot.stack().getItem();
                filter();
            });
        }
        auto = button(10, 193, 76, "on", () -> send(menu.command(BagMenu.AUTO)));
        button(89, 193, 52, "store", () -> send(menu.command(BagMenu.STORE)));
        button(144, 193, 58, "unload", () -> send(menu.command(BagMenu.UNLOAD)));
        prev = button(208, 193, 18, "prev", () -> page--);
        next = button(264, 193, 18, "next", () -> page++);
    }

    private static <T> T cycle(List<T> options, T selected) {
        int index = options.indexOf(selected) + 1;
        return index == options.size() ? null : options.get(index);
    }

    private Row row(int line) { return rows.get(page * ROWS + line); }
    private int pages() { return Math.max(1, (rows.size() + ROWS - 1) / ROWS); }
    private void filter() { page = 0; rebuild(); }

    private static Map<ResourceLocation, Integer> traces(ItemStack stack) {
        return stack.is(CreateFaults.CHARGE.get()) ? Map.of(Minerals.DIAMOND, 15) : MaterialPurity.impurities(stack);
    }

    private static int assay(ItemStack stack) {
        return stack.is(CreateFaults.CHARGE.get()) ? 85 : MaterialPurity.has(stack) ? MaterialPurity.get(stack) : -1;
    }

    private void refresh() {
        revision = menu.getStateId();
        lots = Bags.lots(menu.bag());
        var byproducts = new TreeSet<ResourceLocation>();
        var steels = EnumSet.noneOf(Metallurgy.Grade.class);
        boolean available = false;
        for (var lot : lots) {
            byproducts.addAll(traces(lot.stack()).keySet());
            steels.add(Metallurgy.grade(lot.stack()));
            if (lot.stack().is(detail)) available = true;
        }
        if (!available) detail = null;
        companions.clear();
        companions.addAll(byproducts);
        grades.clear();
        grades.addAll(steels);
        if (!companions.contains(companion)) companion = null;
        if (!grades.contains(grade)) grade = null;
        rebuild();
    }

    private void rebuild() {
        rows.clear();
        var groups = new LinkedHashMap<Item, List<Bags.Lot>>();
        for (var lot : lots) {
            var stack = lot.stack();
            if (companion != null && !traces(stack).containsKey(companion)) continue;
            if (grade != null && Metallurgy.grade(stack) != grade) continue;
            if (detail == null) groups.computeIfAbsent(stack.getItem(), k -> new ArrayList<>()).add(lot);
            else if (stack.is(detail)) {
                int assay = assay(stack);
                var text = assay < 0 ? ui("unknown").copy() : Component.literal(assay + "%");
                traces(stack).forEach((id, points) -> text.append(" · ").append(Minerals.name(id)).append(points + "%"));
                rows.add(new Row(lot, lot.count(), text));
            }
        }
        groups.forEach((item, list) -> {
            int low = 101, high = -1, count = 0;
            for (var lot : list) {
                int assay = assay(lot.stack());
                if (assay >= 0) low = Math.min(low, assay);
                high = Math.max(high, assay);
                count += lot.count();
            }
            Component range = high < 0 ? ui("unknown") :
                Component.literal((high == low ? "" : low + "–") + high + "%");
            rows.add(new Row(list.getFirst(), count, ui("summary", list.size(), range)));
        });
        page = Math.clamp(page, 0, pages() - 1);
    }

    private void act(int line, int op) {
        send(menu.rowCommand(row(line).lot.index(), op));
    }

    private void send(int command) {
        if (menu.getStateId() == revision && minecraft != null && minecraft.gameMode != null
            && minecraft.player != null && minecraft.player.containerMenu == menu)
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, command);
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (dy == 0) return false;
        page = Math.clamp(page + (dy > 0 ? -1 : 1), 0, pages() - 1);
        return true;
    }

    @Override public void render(GuiGraphics g, int x, int y, float partial) {
        if (revision != menu.getStateId()) refresh();
        page = Math.clamp(page, 0, pages() - 1);
        auto.setMessage(ui(Bags.automatic(menu.bag()) ? "on" : "off"));
        auto.toggle(Bags.automatic(menu.bag()));
        traces.toggle(companion != null);
        steel.toggle(grade != null);
        back.active = detail != null || companion != null || grade != null;
        traces.active = !companions.isEmpty();
        traces.setMessage(companion == null ? ui("traces") : ui("trace", Minerals.name(companion)));
        steel.active = !grades.isEmpty() && (grades.size() != 1 || !grades.contains(Metallurgy.Grade.NONE));
        steel.setMessage(grade == null ? ui("steel") : grade.label());
        prev.active = page > 0;
        next.active = page + 1 < pages();
        for (int i = 0; i < ROWS; i++) {
            boolean valid = page * ROWS + i < rows.size();
            boolean locked = valid && row(i).lot.locked();
            for (int j = 0; j < 4; j++)
                controls[i][j].visible = valid && (detail == null ? j == 3 : j != 3);
            controls[i][0].active = controls[i][1].active = !locked;
            controls[i][2].setMessage(ui(locked ? "unlock" : "lock"));
            controls[i][2].toggle(locked);
        }
        super.render(g, x, y, partial);
        if (detail != null) for (int i = 0; i < ROWS && page * ROWS + i < rows.size(); i++)
            if (isHovering(10, 53 + 22 * i, 20, 20, x, y)) g.renderTooltip(font, row(i).lot.stack(), x, y);
    }

    @Override protected void renderBg(GuiGraphics g, float partial, int mx, int my) {
        WorkshopPanel.ASSAY.draw(g, leftPos, topPos);
        var bag = menu.bag();
        if (!(bag.getItem() instanceof BagItem kind)) return;
        int used = Math.max(Bags.total(bag) * 270 / kind.capacity, lots.size() * 270 / kind.limit);
        if (used > 0) g.fill(leftPos + 11, topPos + 23, leftPos + 11 + used, topPos + 26,
            used == 270 ? WARNING : AQUA);
    }

    private void text(GuiGraphics g, Component text, int x, int y, int width, int color) {
        g.drawString(font, font.plainSubstrByWidth(text.getString(), width), x, y, color, false);
    }

    @Override protected void renderLabels(GuiGraphics g, int mx, int my) {
        var bag = menu.bag();
        if (!(bag.getItem() instanceof BagItem kind)) return;
        Component capacity = ui("capacity", Bags.total(bag), kind.capacity, lots.size(), kind.limit);
        int right = imageWidth - 11 - font.width(capacity);
        text(g, detail == null ? title : detail.getDescription(), 24, 10, right - 28, PAPER);
        g.drawString(font, capacity, right, 10, GOLD, false);
        if (rows.isEmpty()) g.drawCenteredString(font, ui(lots.isEmpty() ? "empty" : "none"), 146, 103, DIM);
        for (int i = 0; i < ROWS && page * ROWS + i < rows.size(); i++) {
            var r = row(i);
            var stack = r.lot.stack();
            int y = 53 + i * 22;
            g.renderItem(stack, 12, y + 2);
            text(g, Component.literal("×" + r.amount), 32, y + 6, 31, GOLD);
            if (detail == null) {
                text(g, stack.getItem().getDescription(), 63, y + 6, 69, PAPER);
                text(g, r.text, 134, y + 6, 77, AQUA);
            } else {
                text(g, r.text, 63, y + 6, 103, r.lot.locked() ? DIM : AQUA);
            }
        }
        g.drawCenteredString(font, (page + 1) + "/" + pages(), 245, 198, PAPER);
    }
}
