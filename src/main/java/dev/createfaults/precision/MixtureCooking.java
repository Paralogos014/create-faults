package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.crafting.DataComponentIngredient;

/** A short-lived, exact-stack cooking result. The original furnace owns fuel, timing and consumption. */
public final class MixtureCooking {
    private MixtureCooking() {}

    public static RecipeHolder<?> fallback(Level level, RecipeType<?> type, SingleRecipeInput input) {
        if (!MaterialPurity.hasTraces(input.item())) return null;
        var index = MixtureIndex.get(level);
        var route = index.process(type, input.item());
        if (route == null) return null;
        boolean blast = type == RecipeType.BLASTING;
        var key = ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, (blast ? "auto/blast/" : "auto/smelt/")
            + route.id().getNamespace() + "/" + route.id().getPath());
        // Never credit the original recipe's experience or advancements, or shadow an actual recipe.
        if (level.getRecipeManager().byKey(key).isPresent()) return null;
        var ingredient = DataComponentIngredient.of(true, input.item().copyWithCount(1));
        var out = MixtureCraft.reduced(route.output(), route.share());
        return blast ? new RecipeHolder<>(key, new Blast(index, ingredient, out, route.duration()))
            : new RecipeHolder<>(key, new Smelt(index, ingredient, out, route.duration()));
    }

    private static final class Smelt extends SmeltingRecipe {
        private final MixtureIndex index;
        Smelt(MixtureIndex index, Ingredient feed, ItemStack out, int time) {
            super("", CookingBookCategory.MISC, feed, out, 0, time);
            this.index = index;
        }
        @Override public boolean matches(SingleRecipeInput input, Level level) {
            return index.valid() && MixtureIndex.get(level) == index && ingredient.test(input.item());
        }
        @Override public ItemStack assemble(SingleRecipeInput input, HolderLookup.Provider lookup) {
            return index.valid() && ingredient.test(input.item()) ? result.copy() : ItemStack.EMPTY;
        }
        @Override public ItemStack getResultItem(HolderLookup.Provider lookup) { return result.copy(); }
        @Override public boolean isSpecial() { return true; }
    }

    private static final class Blast extends BlastingRecipe {
        private final MixtureIndex index;
        Blast(MixtureIndex index, Ingredient feed, ItemStack out, int time) {
            super("", CookingBookCategory.MISC, feed, out, 0, time);
            this.index = index;
        }
        @Override public boolean matches(SingleRecipeInput input, Level level) {
            return index.valid() && MixtureIndex.get(level) == index && ingredient.test(input.item());
        }
        @Override public ItemStack assemble(SingleRecipeInput input, HolderLookup.Provider lookup) {
            return index.valid() && ingredient.test(input.item()) ? result.copy() : ItemStack.EMPTY;
        }
        @Override public ItemStack getResultItem(HolderLookup.Provider lookup) { return result.copy(); }
        @Override public boolean isSpecial() { return true; }
    }
}
