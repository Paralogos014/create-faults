package dev.createfaults.workstation;

import dev.createfaults.CreateFaults;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/** All displayed machine values come from the synchronized menu, even on a moving plot. */
@EventBusSubscriber(modid = CreateFaults.ID, value = Dist.CLIENT)
public final class StationScreen extends AbstractContainerScreen<StationMenu> {
    private static final int INK = 0xff221e21, SHADOW = 0xff45332d, COPPER = 0xffb47145, RIM = 0xffeeb67b;
    private static final int SLATE = 0xff39444d, DARK = 0xff1b252d, LIGHT = 0xff697580;
    private static final int PAPER = 0xffffefd4, DIM = 0xffc2ced2, AQUA = 0xff76e7d9, GOLD = 0xffffca70;
    private static final int WARNING = 0xffff927a;
    private static final int[] STEPS = {0, 1, 4, 5};
    private final int accent;
    private final DialButton[] buttons = new DialButton[6];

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
        buttons[id] = addRenderableWidget(new DialButton(leftPos + x, topPos + y, width, text, hint, id));
    }

    private Component signalLabel() { return ui(menu.redstoneControl() ? "signal_on" : "signal_off"); }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        for (int id : STEPS) {
            if (buttons[id] == null) continue;
            buttons[id].active = id == 0 || id == 4 ? menu.setting() > 1 : menu.setting() < (menu.blender() ? 9 : 100);
        }
        buttons[2].setMessage(signalLabel());
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
        if (!menu.getCarried().isEmpty()) return;
        Component hint = null;
        if (isHovering(76, 46, 60, 44, mouseX, mouseY)) hint = ui("progress_hint");
        else if (isHovering(106, 92, 95, 12, mouseX, mouseY)) hint = ui("estimate_hint");
        else if (isHovering(70, 24, 72, 19, mouseX, mouseY)) hint = ui("manual");
        else if (menu.blender() && isHovering(11, 46, 63, 12, mouseX, mouseY)) hint = ui("need");
        if (hint != null) graphics.renderTooltip(font, font.split(hint, Math.min(202, width - 18)), mouseX, mouseY);
    }

    private static void bevel(GuiGraphics g, int x, int y, int w, int h, int upper, int face, int lower) {
        g.fill(x, y, x + w, y + h, lower);
        g.fill(x, y, x + w - 1, y + h - 1, upper);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, face);
    }

    private static void rivet(GuiGraphics g, int x, int y) {
        bevel(g, x - 2, y - 2, 5, 5, RIM, COPPER, SHADOW);
        g.fill(x - 1, y, x + 2, y + 1, SHADOW);
    }

    @SuppressWarnings("deprecation") // 1.21.1 otherwise flushes the GPU buffer for each bevel edge.
    @Override protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        g.pose().pushPose();
        g.pose().translate(leftPos, topPos, 0);
        g.drawManaged(() -> panel(g));
        g.pose().popPose();
    }

    private void panel(GuiGraphics g) {
        // Rolled copper edges, dark enamel instrument plate and inset inventory tray.
        g.fill(3, 0, 209, 228, INK);
        g.fill(0, 3, 212, 225, INK);
        bevel(g, 2, 2, 208, 224, RIM, COPPER, SHADOW);
        bevel(g, 5, 4, 202, 123, LIGHT, SLATE, INK);
        bevel(g, 5, 129, 202, 95, 0xffe1dccb, 0xffafa99b, SHADOW);
        bevel(g, 10, 7, 192, 14, INK, DARK, LIGHT);
        g.fill(13, 10, 15, 18, accent);
        if (menu.blender()) g.fill(16, 10, 18, 18, AQUA);
        bevel(g, 70, 24, 72, 19, INK, DARK, LIGHT);
        // The blend scale always shows the saved manual setting, including under signal control.
        if (menu.blender()) {
            int split = 76 + 6 * Math.clamp(menu.setting(), 1, 9);
            g.fill(76, 39, split, 41, GOLD);
            g.fill(split, 39, 136, 41, AQUA);
        }
        bevel(g, 10, 46, 192, 46, INK, DARK, LIGHT);
        g.fill(75, 49, 76, 89, SLATE);
        g.fill(136, 49, 137, 89, SLATE);
        for (var slot : menu.slots) {
            if (slot.y == 61) {
                int trim = slot.x > 106 ? RIM : slot.x == 55 ? AQUA : accent;
                bevel(g, slot.x - 2, slot.y - 2, 20, 20, trim, SHADOW, COPPER);
                bevel(g, slot.x - 1, slot.y - 1, 18, 18, INK, SLATE, LIGHT);
            } else {
                bevel(g, slot.x - 1, slot.y - 1, 18, 18, 0xff534c49, 0xff817b73, 0xffebe1cd);
            }
        }
        // Graduation marks and an arrow point from feed to output.
        bevel(g, 79, 65, 47, 8, INK, SLATE, LIGHT);
        g.fill(81, 67, 81 + 43 * Math.clamp(menu.progressPercent(), 0, 100) / 100, 71, accent);
        for (int i = 0; i <= 4; i++) {
            int x = 81 + 42 * i / 4;
            g.fill(x, i % 2 == 0 ? 61 : 62, x + 1, 64, LIGHT);
        }
        for (int i = 0; i < 5; i++) g.fill(128 + i, 64 + i, 129 + i, 74 - i, accent);
        g.fill(105, 94, 106, 103, LIGHT);
        // A small input meter keeps signal strength visible even with redstone control off.
        bevel(g, 105, 106, 38, 19, INK, DARK, LIGHT);
        for (int i = 0; i < 15; i++)
            g.fill(109 + 2 * i, 120, 110 + 2 * i, 123, i < menu.signal() ? 0xfff4564c : SLATE);
        rivet(g, 14, 135);
        rivet(g, 197, 135);
        rivet(g, 14, 216);
        rivet(g, 197, 216);
        g.fill(26, 201, 186, 202, 0xff736555);
        g.fill(26, 202, 186, 203, 0xffd3c9b6);
    }

    private static String setting(int value, boolean blend) {
        return blend ? value * 10 + "% / " + (10 - value) * 10 + "%" : value + "%";
    }

    private String estimate(StationBatch batch) {
        int result = menu.targetPurity();
        if (result < 0) return "--";
        if (batch != null) {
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
        g.drawString(font, title, 22, 10, PAPER, false);
        Component mode = ui(blend ? "ratio" : "target");
        g.drawString(font, mode, 197 - font.width(mode), 10, accent, false);
        centered(g, Component.literal(setting(Math.clamp(menu.setting(), 1, blend ? 9 : 100), blend)), 106, blend ? 28 : 30, PAPER);
        if (blend) {
            centered(g, Component.literal("A"), 27, 30, GOLD);
            centered(g, Component.literal("B"), 185, 30, AQUA);
        }
        centered(g, ui("input"), 44, 49, DIM);
        centered(g, ui("progress"), 106, 49, DIM);
        centered(g, ui("output"), 168, 49, DIM);
        centered(g, Component.literal(menu.progressPercent() + "%"), 106, 79, accent);
        StationBatch batch = blend ? StationBatch.blend(effective) : null;
        for (int i = 0; i < (blend ? 4 : 2); i++) {
            var slot = menu.getSlot(i);
            var stack = slot.getItem();
            if (batch != null && i < 2) {
                int needed = i == 0 ? batch.left() : batch.right();
                int color = !stack.isEmpty() && stack.getCount() < needed ? WARNING : i == 0 ? GOLD : AQUA;
                centered(g, Component.literal((i == 0 ? "A" : "B") + "×" + needed), slot.x + 8, 81, color);
            } else if (!stack.isEmpty()) {
                centered(g, Component.literal(MaterialPurity.get(stack) + "%"), slot.x + 8, 81, DIM);
            }
        }
        centered(g, ui("effective", setting(effective, blend)), 57, 95, accent);
        centered(g, ui("preview", estimate(batch)), 154, 95, PAPER);
        centered(g, Component.literal(menu.signal() + "/15"), 124, 109, menu.signal() > 0 ? WARNING : DIM);
        g.drawString(font, playerInventoryTitle, 26, 133, INK, false);
    }

    private final class DialButton extends Button {
        private final int id;
        DialButton(int x, int y, int width, Component text, Component hint, int id) {
            super(x, y, width, 19, text, button -> StationScreen.this.send(id), DEFAULT_NARRATION);
            this.id = id;
            setTooltip(Tooltip.create(hint));
        }

        @Override protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY(), w = getWidth();
            boolean hover = active && isHoveredOrFocused();
            boolean signal = id == 2 && menu.redstoneControl();
            int face = !active ? SLATE : hover ? 0xffffdea1 : signal ? 0xffbc5341 : 0xffd9955d;
            g.fill(x, y, x + w, y + 19, hover ? PAPER : INK);
            bevel(g, x + 1, y + 1, w - 2, 17, active ? RIM : LIGHT, face, SHADOW);
            centered(g, getMessage(), x + w / 2, y + 6, !active ? DIM : signal && !hover ? PAPER : INK);
        }
    }

    private void send(int id) {
        if (minecraft != null && minecraft.gameMode != null && minecraft.player != null && minecraft.player.containerMenu == menu)
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
    }
}
