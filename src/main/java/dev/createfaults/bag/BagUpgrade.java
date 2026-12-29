package dev.createfaults.bag;

import com.simibubi.create.AllItems;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;

/** A vanilla result template would silently delete the old bag's lots. Preserve the complete patch. */
final class BagUpgrade extends CustomRecipe {
    BagUpgrade(CraftingBookCategory category) { super(category); }

    private static ItemStack source(CraftingInput input) {
        if (input.ingredientCount() != 3) return ItemStack.EMPTY;
        ItemStack bag = ItemStack.EMPTY;
        boolean copper = false, alloy = false;
        for (int i = 0; i < input.size(); i++) {
            var stack = input.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.is(Bags.SAMPLE.get()) && Bags.isBag(stack) && bag.isEmpty()) bag = stack;
            else if (AllItems.COPPER_SHEET.isIn(stack) && !copper) copper = true;
            else if (AllItems.ANDESITE_ALLOY.isIn(stack) && !alloy) alloy = true;
            else return ItemStack.EMPTY;
        }
        return copper && alloy ? bag : ItemStack.EMPTY;
    }

    @Override public boolean matches(CraftingInput input, Level level) { return !source(input).isEmpty(); }
    @Override public boolean canCraftInDimensions(int width, int height) { return width * height >= 3; }
    @Override public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        return source(input).transmuteCopy(Bags.REINFORCED.get());
    }
    @Override public RecipeSerializer<?> getSerializer() { return Bags.UPGRADE.get(); }
}
