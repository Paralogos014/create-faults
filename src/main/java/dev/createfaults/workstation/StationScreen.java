package dev.createfaults.workstation;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.precision.BlendComposition;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import dev.createfaults.client.WorkshopPanel;
import dev.createfaults.client.WorkshopPanel.Key;
import static dev.createfaults.client.WorkshopPanel.*;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/** All displayed machine values come from the synchronized menu, even on a moving plot. */
@EventBusSubscriber(modid = CreateFaults.ID, value = Dist.CLIENT)
public final class StationScreen extends AbstractContainerScreen<StationMenu> {
    private static final int[] STEPS = {0, 1, 4, 5};
    private final int accent;
    private final Key[] buttons = new Key[6];

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) {
        event.register(Workstations.MENU.get(), StationScreen::new);
    }

    public StationScreen(StationMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 212;
        imageHeight = 228;
        accent = menu.blender() ? GOLD : AQUA;
    }

    private static Component ui(String key, Object... args) {
        return Component.translatable("create_faults.station.ui." + key, args);
    }

    @Override protected void init() {
        super.init();
        adjust(0, 55, -1);
        adjust(1, 157, 1);
        if (!menu.blender()) {
            adjust(4, 26, -10);
            adjust(5, 186, 10);
        }
        button(2, 14, 106, 88, signalLabel(), ui("signal_hint"));
        button(3, 146, 106, 52, ui("reset"), ui("reset_hint"));
    }

    private void adjust(int id, int center, int delta) {
        int change = menu.blender() ? delta * 10 : delta;
        String label = (change > 0 ? "+" : "") + change;
        button(id, center - 13, 24, 26, Component.literal(label), ui(menu.blender() ? "blend_hint" : "purify_hint", label));
    }

    private void button(int id, int x, int y, int width, Component text, Component hint) {
        buttons[id] = addRenderableWidget(new Key(leftPos + x, topPos + y, width, 19, text, ignored -> send(id)));
        buttons[id].setTooltip(Tooltip.create(hint));
    }

    private Component signalLabel() { return ui(menu.redstoneControl() ? "signal_on" : "signal_off"); }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        for (int id : STEPS) {
            if (buttons[id] == null) continue;
            if (charging()) { buttons[id].active = false; continue; }
            buttons[id].active = id == 0 || id == 4 ? menu.setting() > 1 : menu.setting() < (menu.blender() ? 9 : 100);
        }
        buttons[2].setMessage(signalLabel());
        buttons[2].redstone(menu.redstoneControl());
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
        if (!menu.getCarried().isEmpty()) return;
        Component hint = null;
        if (isHovering(76, 46, 60, 44, mouseX, mouseY)) hint = ui("progress_hint");
        else if (isHovering(106, 92, 95, 12, mouseX, mouseY)) hint = prediction();
        else if (isHovering(70, 24, 72, 19, mouseX, mouseY)) hint = ui(charging() ? "charge_hint" : "manual");
        else if (menu.blender() && isHovering(11, 46, 63, 12, mouseX, mouseY))
            hint = ui(diluting() ? "dilute_hint" : "need");
        if (hint != null) graphics.renderTooltip(font, font.split(hint, Math.min(202, width - 18)), mouseX, mouseY);
    }

    @Override protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        (menu.blender() ? WorkshopPanel.BLENDER : WorkshopPanel.PURIFIER).draw(g, leftPos, topPos);
        if (menu.blender()) {
            // A diamond charge always uses 5:1. Ordinary blends retain their manual setting under signal control.
            int split = leftPos + 76 + (charging() ? 50 : 6 * Math.clamp(menu.setting(), 1, 9));
            g.fill(leftPos + 76, topPos + 39, split, topPos + 41, GOLD);
            g.fill(split, topPos + 39, leftPos + 136, topPos + 41, AQUA);
        }
        int done = 43 * Math.clamp(menu.progressPercent(), 0, 100) / 100;
        if (done != 0) g.fill(leftPos + 81, topPos + 67, leftPos + 81 + done, topPos + 71, accent);
        if (menu.signal() > 0) drawSignal(g);
    }

    @SuppressWarnings("deprecation") // In 1.21.1 this avoids a GPU flush per segment.
    private void drawSignal(GuiGraphics g) {
        g.drawManaged(() -> {
            for (int i = 0; i < Math.min(15, menu.signal()); i++) {
                int x = leftPos + 109 + 2 * i;
                g.fill(x, topPos + 120, x + 1, topPos + 123, 0xfff4564c);
            }
        });
    }

    private static String setting(int value, boolean blend) {
        return blend ? value * 10 + "% / " + (10 - value) * 10 + "%" : value + "%";
    }

    private boolean diluting() {
        return menu.blender() && BlendComposition.powder(menu.getSlot(1).getItem());
    }
    private boolean charging() {
        return menu.blender() && BlendComposition.charge(menu.getSlot(0).getItem(), menu.getSlot(1).getItem());
    }

    private Component prediction() {
        var a = menu.getSlot(0).getItem();
        var b = menu.blender() ? menu.getSlot(1).getItem() : ItemStack.EMPTY;
        if (a.isEmpty() || menu.blender() && b.isEmpty()) return ui(diluting() ? "dilute_hint" : "estimate_hint");
        // Slot synchronization and the effective ratio travel in distinct menu updates. Never
        // apportion traces against a stale total while a changed slot is still in transit.
        if (!BlendComposition.compatible(a, b)) return ui("estimate_hint");
        if (charging()) return ui("charge_hint");
        if (menu.targetPurity() < 0) return ui(diluting() ? "too_dilute" : "estimate_hint");
        var batch = menu.blender() ? StationBatch.blend(menu.effectiveSetting()) : StationBatch.REFINE;
        if (menu.blender() && !diluting() && batch.average(MaterialPurity.get(a), MaterialPurity.get(b))
            != menu.targetPurity()) return ui("estimate_hint");
        var products = StationProducts.preview(a, b, batch, menu.targetPurity());
        if (products.left().isEmpty()) return ui("unsafe");
        var text = ui(diluting() ? "dilute_hint" : "estimate_hint").copy();
        for (var lot : java.util.List.of(products.left(), products.right(), products.overflow())) {
            if (lot.isEmpty()) continue;
            int grade = MaterialPurity.get(lot);
            text.append("\n").append(ui("lot", lot.getCount(), grade).copy().withStyle(ChatFormatting.GOLD));
            int remaining = 100 - grade;
            for (var entry : new java.util.TreeMap<>(MaterialPurity.impurities(lot)).entrySet()) {
                text.append("  ").append(ui("trace", Minerals.name(entry.getKey()), entry.getValue()));
                remaining -= entry.getValue();
            }
            if (remaining > 0) text.append("  ").append(ui("trace", ui("inert"), remaining).copy().withStyle(ChatFormatting.GRAY));
        }
        return text;
    }

    private String estimate(StationBatch batch) {
        int result = menu.targetPurity();
        if (result < 0) return "--";
        if (batch != null && !diluting()) {
            var a = menu.getSlot(0).getItem();
            var b = menu.getSlot(1).getItem();
            if (a.isEmpty() || b.isEmpty()) return "--";
            if (batch.remainder(MaterialPurity.get(a), MaterialPurity.get(b)) != 0)
                return result + "–" + (result + 1) + "%";
        }
        return result + "%";
    }

    private void centered(GuiGraphics g, Component text, int x, int y, int color) {
        g.drawString(font, text, x - font.width(text) / 2, y, color, false);
    }

    @Override protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        boolean blend = menu.blender();
        int effective = Math.clamp(menu.effectiveSetting(), 1, blend ? 9 : 100);
        g.drawString(font, title, 24, 10, PAPER, false);
        Component mode = ui(charging() ? "charge" : diluting() ? "diluting" : blend ? "ratio" : "target");
        g.drawString(font, mode, 197 - font.width(mode), 10, accent, false);
        centered(g, Component.literal(charging() ? "5 / 1" : setting(Math.clamp(menu.setting(), 1, blend ? 9 : 100), blend)), 106, blend ? 28 : 30, PAPER);
        if (blend) {
            centered(g, Component.literal("A"), 27, 30, GOLD);
            centered(g, Component.literal("B"), 185, 30, AQUA);
        }
        centered(g, ui("input"), 44, 49, DIM);
        centered(g, ui("progress"), 106, 49, DIM);
        centered(g, ui("output"), 168, 49, DIM);
        centered(g, Component.literal(menu.progressPercent() + "%"), 106, 79, accent);
        StationBatch batch = charging() ? StationBatch.CHARGE : blend ? StationBatch.blend(effective) : null;
        for (int i = 0; i < (blend ? 4 : 2); i++) {
            var slot = menu.getSlot(i);
            var stack = slot.getItem();
            if (batch != null && i < 2) {
                int needed = i == 0 ? batch.left() : batch.right();
                int color = !stack.isEmpty() && stack.getCount() < needed ? WARNING : i == 0 ? GOLD : AQUA;
                centered(g, Component.literal((i == 0 ? "A" : "B") + "×" + needed), slot.x + 8, 81, color);
            } else if (!stack.isEmpty()) {
                centered(g, Component.literal((stack.is(CreateFaults.CHARGE.get()) ? 85 : MaterialPurity.get(stack)) + "%"), slot.x + 8, 81, DIM);
            }
        }
        centered(g, ui("effective", charging() ? "5 / 1" : setting(effective, blend)), 57, 95, accent);
        centered(g, ui("preview", charging() ? "85%" : estimate(batch)), 154, 95, PAPER);
        centered(g, Component.literal(menu.signal() + "/15"), 124, 109, menu.signal() > 0 ? WARNING : DIM);
        g.drawString(font, playerInventoryTitle, 26, 133, INK, false);
    }

    private void send(int id) {
        if (minecraft != null && minecraft.gameMode != null && minecraft.player != null && minecraft.player.containerMenu == menu)
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
    }
}
