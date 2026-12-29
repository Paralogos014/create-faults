package dev.createfaults.feeding;

import dev.createfaults.CreateFaults;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.Precision;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import dev.createfaults.client.WorkshopPanel;
import dev.createfaults.client.WorkshopPanel.Key;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.*;
import static dev.createfaults.client.WorkshopPanel.*;

/** A modal layer over the existing workbench. No container is closed or re-created. */
@EventBusSubscriber(modid = CreateFaults.ID, value = Dist.CLIENT)
public final class FeedScreen extends Screen {
    private static final int ROWS = 6;
    private static int serial;
    private final CraftingMenu menu;
    private final List<Entry> entries = new ArrayList<>();
    private final List<Entry> visible = new ArrayList<>();
    private int left, top, page, pendingId, wait, cooldown, age;
    private boolean substitutes, steel, queued;
    private String query = "";
    private Entry selected;
    private Feeding.Preview proposal;
    private Key confirm, previous, next, allowSubstitute, allowSteel;
    private final Key[] rows = new Key[ROWS];

    private record Entry(String id, ItemStack result, String name, String key, boolean byproduct) {}

    private static Component label(String key, Object... args) {
        return Component.translatable("create_faults.feed." + key, args);
    }

    @SubscribeEvent
    public static void showButton(ScreenEvent.Init.Post event) {
        var client = Minecraft.getInstance();
        if (event.getScreen() instanceof CraftingScreen table && client.player != null
            && table.getMenu().getClass() == CraftingMenu.class && FeedPlan.hasBag(client.player.getInventory())) {
            event.addListener(new OpenButton(table));
        }
    }

    private static final class OpenButton extends Key {
        private final CraftingScreen table;

        OpenButton(CraftingScreen table) {
            super(table.getGuiLeft() + 119, table.getGuiTop() + 7, 50, 17, label("open"),
                b -> Minecraft.getInstance().pushGuiLayer(new FeedScreen(table.getMenu())));
            this.table = table;
            setTooltip(Tooltip.create(label("hint")));
        }

        @Override protected void renderWidget(GuiGraphics graphics, int x, int y, float partial) {
            setX(table.getGuiLeft() + 119); // recipe book moves the workbench
            active = Feeding.empty(table.getMenu());
            super.renderWidget(graphics, x, y, partial);
        }
    }

    private FeedScreen(CraftingMenu menu) {
        super(label("title"));
        this.menu = menu;
        var level = Minecraft.getInstance().level;
        for (var holder : level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
            var recipe = holder.value();
            if (!FeedPlan.eligible(recipe)) continue;
            String id = holder.id().toString();
            var result = recipe.getResultItem(level.registryAccess());
            if (id.length() > 256 || result.isEmpty() || !result.isItemEnabled(level.enabledFeatures())) continue;
            String name = result.getHoverName().getString();
            entries.add(new Entry(id, result, name, name.toLowerCase(Locale.ROOT) + " " + id, FeedPlan.byproduct(recipe)));
        }
        entries.sort(Comparator.comparing(Entry::name).thenComparing(Entry::byproduct).thenComparing(Entry::id));
    }

    @Override protected void init() {
        left = (width - 302) / 2;
        top = (height - 220) / 2;
        EditBox search = addRenderableWidget(new EditBox(font, left + 10, top + 24, 139, 16, label("search")));
        search.setHint(label("search"));
        search.setMaxLength(100);
        search.setValue(query);
        search.setResponder(value -> { query = value; filter(); });
        setInitialFocus(search);
        for (int i = 0; i < ROWS; i++) {
            int row = i;
            rows[i] = button(8, 45 + i * 22, 143, Component.empty(), b -> {
                selected = visible.get(page * ROWS + row);
                queue();
            });
        }
        previous = button(8, 187, 34, Component.literal("<"), b -> changePage(-1));
        next = button(117, 187, 34, Component.literal(">"), b -> changePage(1));
        allowSubstitute = button(160, 23, 134, toggle("substitute", substitutes), b -> {
            substitutes = !substitutes;
            b.setMessage(toggle("substitute", substitutes));
            filter();
        });
        allowSubstitute.setTooltip(Tooltip.create(label("substitute_hint")));
        allowSteel = button(160, 45, 134, toggle("steel", steel), b -> {
            steel = !steel;
            b.setMessage(toggle("steel", steel));
            queue();
        });
        allowSteel.setTooltip(Tooltip.create(label("steel_hint")));
        confirm = button(160, 187, 85, label("confirm"), b -> {
            if (proposal == null || proposal.token() == 0 || minecraft.player.containerMenu != menu) return;
            PacketDistributor.sendToServer(new Feeding.Confirm(menu.containerId, proposal.token()));
            onClose();
        });
        button(248, 187, 46, label("back"), b -> onClose());
        filter();
    }

    private Component toggle(String key, boolean on) {
        return label(key, label(on ? "on" : "off"));
    }

    private Key button(int x, int y, int w, Component text, Key.OnPress click) {
        return addRenderableWidget(new Key(left + x, top + y, w, 19, text, click));
    }

    private void filter() {
        visible.clear();
        String term = query.strip().toLowerCase(Locale.ROOT);
        for (var entry : entries)
            if ((substitutes || !entry.byproduct) && entry.key.contains(term)) visible.add(entry);
        page = 0;
        if (!visible.contains(selected)) selected = null;
        changePage(0);
        queue();
    }

    private void changePage(int delta) {
        page += delta;
        previous.active = page > 0;
        next.active = (page + 1) * ROWS < visible.size();
        for (int i = 0; i < ROWS; i++) {
            int index = page * ROWS + i;
            rows[i].visible = index < visible.size();
            if (rows[i].visible) rows[i].setTooltip(Tooltip.create(Component.literal(visible.get(index).id)));
        }
    }

    private void queue() {
        proposal = null;
        confirm.active = false;
        pendingId = 0;
        queued = selected != null;
    }

    static void receive(Feeding.Preview preview) {
        if (Minecraft.getInstance().screen instanceof FeedScreen screen && screen.pendingId == preview.serial()
            && screen.menu.containerId == preview.menuId() && !screen.queued) {
            screen.proposal = preview;
            screen.age = 0;
            screen.confirm.active = preview.token() != 0 && preview.grid().size() == 9 && !preview.output().isEmpty();
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void tick() {
        if (minecraft.player == null || !minecraft.player.isAlive() || minecraft.player.containerMenu != menu) {
            onClose();
            return;
        }
        if (cooldown > 0) cooldown--;
        if (queued && cooldown == 0) {
            queued = false;
            pendingId = ++serial;
            wait = Feeding.MAX_WAIT + 20;
            cooldown = Feeding.INTERVAL + 1;
            PacketDistributor.sendToServer(new Feeding.Request(menu.containerId, pendingId, selected.id, substitutes, steel));
        } else if (proposal != null && ++age >= 560 || proposal == null && wait > 0 && --wait == 0) {
            pendingId = 0;
            proposal = null;
            confirm.active = false;
        }
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        renderTransparentBackground(g);
        WorkshopPanel.RECIPES.draw(g, left, top);
        if (confirm.active) WorkshopPanel.PREVIEW.draw(g, left + 160, top + 82);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        allowSubstitute.toggle(substitutes);
        allowSteel.toggle(steel);
        for (int i = 0; i < ROWS && rows[i].visible; i++)
            rows[i].row(visible.get(page * ROWS + i) == selected);
        super.render(g, mx, my, partial);
        g.drawString(font, title, left + 24, top + 10, GOLD, false);
        g.drawCenteredString(font, (page + 1) + " / " + Math.max(1, (visible.size() + ROWS - 1) / ROWS), left + 79, top + 192, DIM);
        for (int i = 0; i < ROWS && rows[i].visible; i++) {
            var entry = visible.get(page * ROWS + i);
            int y = top + 46 + i * 22;
            g.renderItem(entry.result, left + 13, y);
            g.drawString(font, font.plainSubstrByWidth(entry.name, 112), left + 33, y + 4, entry.byproduct ? GOLD : PAPER, false);
        }
        if (visible.isEmpty()) g.drawString(font, label("none"), left + 12, top + 49, DIM);
        if (selected != null) g.drawString(font, font.plainSubstrByWidth(selected.name, 130), left + 162, top + 72, PAPER);
        if (!confirm.active) {
            var message = selected == null ? label("choose") : proposal != null ? label("missing")
                : queued || pendingId != 0 ? label("waiting") : label("retry");
            g.drawWordWrap(font, message, left + 163, top + 93, 125, DIM);
            return;
        }
        ItemStack hover = ItemStack.EMPTY;
        for (int i = 0; i <= 9; i++) {
            int x = left + (i == 9 ? 262 : 164 + 19 * (i % 3));
            int y = top + (i == 9 ? 105 : 86 + 19 * (i / 3));
            var item = i == 9 ? proposal.output() : proposal.grid().get(i);
            g.renderItem(item, x, y);
            g.renderItemDecorations(font, item, x, y);
            if (mx >= x && mx < x + 16 && my >= y && my < y + 16) hover = item;
        }
        if (proposal.minimum() <= 100)
            g.drawString(font, label("minimum", proposal.minimum()), left + 162, top + 146, DIM);
        var output = proposal.output();
        int precision = Precision.of(output);
        if (precision >= 0) g.drawString(font, label("precision", precision), left + 162, top + 158, AQUA);
        var state = MachineItems.snapshot(output);
        if (!state.isEmpty()) {
            g.drawString(font, label("life", Math.round(state.getDouble("durability")), Math.round(state.getDouble("maximum"))),
                left + 162, top + 170, GOLD);
        } else if (output.isDamageableItem()) {
            g.drawString(font, label("life", output.getMaxDamage() - output.getDamageValue(), output.getMaxDamage()),
                left + 162, top + 170, GOLD);
        }
        if (!hover.isEmpty()) g.renderTooltip(font, hover, mx, my);
    }
}
