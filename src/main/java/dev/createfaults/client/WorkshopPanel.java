package dev.createfaults.client;

import dev.createfaults.CreateFaults;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** Static painted panels shared by the workbench, assay bag and workshop controls.
 * Each panel is a single unscaled blit. Keep fixed atlas dimensions in sync with scripts/WorkshopArt.java. */
public enum WorkshopPanel {
    ASSAY("assay", 292, 222),
    RECIPES("recipes", 302, 220),
    PREVIEW("recipe_preview", 134, 99),
    PURIFIER("purifier", 212, 228),
    BLENDER("blender", 212, 228);

    public static final int INK = 0xff211b21, PAPER = 0xffffefd4, DIM = 0xffd0cbc3;
    public static final int GOLD = 0xffffca70, AQUA = 0xff82ebc5, WARNING = 0xffff957e;
    private final ResourceLocation texture;
    private final int width, height;

    WorkshopPanel(String sprite, int width, int height) {
        this.texture = asset(sprite);
        this.width = width;
        this.height = height;
    }

    private static ResourceLocation asset(String name) {
        return ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "textures/gui/" + name + ".png");
    }

    public void draw(GuiGraphics graphics, int left, int top) {
        graphics.blit(texture, left, top, 0f, 0f, width, height, width, height);
    }

    /** Each metal key has a top bevel, an enamel face and an unscaled dark drop edge. */
    public static class Key extends Button {
        private static final ResourceLocation KEYS = asset("keys");
        private static final int OFF = 0, HOVER = 1, BRASS = 2, COPPER = 3, LIT = 4, RED = 5,
            ENTRY = 6, SELECTED = 7, FOCUS = 8;
        private int finish = BRASS;

        public Key(int x, int y, int width, int height, Component label, OnPress press) {
            super(x, y, width, height, label, press, DEFAULT_NARRATION);
        }

        public void toggle(boolean on) { finish = on ? LIT : COPPER; }
        public void redstone(boolean on) { finish = on ? RED : COPPER; }
        public void row(boolean selected) { finish = selected ? SELECTED : ENTRY; }

        @Override protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            int material = !active ? OFF : isHoveredOrFocused()
                ? (finish == ENTRY ? FOCUS : finish == SELECTED ? SELECTED : HOVER) : finish;
            // Two slices keep both vertical edges crisp at every key width.
            int half = w / 2, v = material * 20;
            g.blit(KEYS, x, y, half, h, 0f, v, half, 19, 160, 180);
            g.blit(KEYS, x + half, y, w - half, h, 160 - (w - half), v, w - half, 19, 160, 180);
            if (material >= ENTRY) return;
            var font = Minecraft.getInstance().font;
            int color = !active ? DIM : material == RED ? PAPER : INK;
            var label = font.substrByWidth(getMessage(), w - 4);
            g.drawString(font, label.getString(), x + (w - font.width(label)) / 2, y + (h - 8) / 2, color, false);
        }
    }
}
