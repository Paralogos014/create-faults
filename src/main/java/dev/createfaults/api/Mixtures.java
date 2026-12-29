package dev.createfaults.api;

import dev.createfaults.precision.MaterialPurity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Common-side API. Register identical definitions on both sides before recipes are loaded. */
public final class Mixtures {
    public static final int MIN_SHARE = 10;
    private static final Map<ResourceLocation, ResourceLocation> EXTRA = new ConcurrentHashMap<>();
    private Mixtures() {}

    /** Read either primary or secondary percentage. Absent and malformed assays cannot grant a use. */
    public static int share(ItemStack stack, ResourceLocation mineral) {
        return MaterialPurity.share(stack, mineral);
    }

    /** Whole pieces only. Never let nuggets, storage blocks, wood or fabricated parts stand for ore. */
    public static boolean isFeed(ItemStack stack) {
        if (stack.isEmpty() || stack.hasCraftingRemainingItem()) return false;
        var form = Minerals.form(stack);
        return form == Minerals.Form.UNIT || form == Minerals.Form.RAW ||
            form == Minerals.Form.ORE && !stack.is(Items.RAW_IRON_BLOCK) && !stack.is(Items.RAW_GOLD_BLOCK)
                && !stack.is(Items.RAW_COPPER_BLOCK);
    }

    /** Recipe-level opt-in for a conventional shaped recipe. The output is pinned to prevent
     * a data pack overriding the recipe ID from accidentally enabling a different conversion. */
    public static void allowCraft(ResourceLocation recipe, ResourceLocation expectedOutput) {
        if (recipe.getNamespace().equals("minecraft")) throw new IllegalArgumentException("Vanilla recipes use the audited list");
        var old = EXTRA.putIfAbsent(recipe, expectedOutput);
        if (old != null && !old.equals(expectedOutput)) throw new IllegalArgumentException("Different mixture recipe target");
    }

    public static Map<ResourceLocation, ResourceLocation> extensions() { return Map.copyOf(EXTRA); }
}
