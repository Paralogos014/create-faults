package dev.createfaults.precision;

import com.simibubi.create.content.kinetics.mixer.MechanicalMixerBlockEntity;
import com.simibubi.create.content.kinetics.mixer.MixingRecipe;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import com.simibubi.create.content.processing.recipe.ProcessingOutput;
import com.simibubi.create.content.processing.recipe.ProcessingRecipeParams;
import com.simibubi.create.foundation.blockEntity.behaviour.fluid.SmartFluidTankBehaviour;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.List;

/** A fallback for a single pair of assayed materials. Never placed in the global recipe cache. */
public final class RoughMixingRecipe extends MixingRecipe {
    private final ItemStack first, second, firstResult, secondResult;
    private final int precision;

    private static final class Params extends ProcessingRecipeParams {
        Params(ItemStack first, ItemStack second, List<ItemStack> products) {
            ingredients.add(Ingredient.of(first.getItem()));
            ingredients.add(Ingredient.of(second.getItem()));
            for (var result : products) results.add(new ProcessingOutput(result.copy(), 1));
        }
    }

    private RoughMixingRecipe(ItemStack first, ItemStack second, int precision, List<ItemStack> products) {
        super(new Params(first, second, products));
        this.first = first.copy();
        this.second = second.copy();
        this.precision = precision;
        firstResult = products.getFirst();
        secondResult = products.size() > 1 ? products.get(1) : ItemStack.EMPTY;
    }

    public static RoughMixingRecipe candidate(MechanicalMixerBlockEntity mixer) {
        var level = mixer.getLevel();
        if (level == null || level.isClientSide || mixer.isVirtual()
            || !(level.getBlockEntity(mixer.getBlockPos().below(2)) instanceof BasinBlockEntity basin)) return null;
        var pair = pair(basin);
        if (pair == null) return null;
        int p = Precision.of(mixer);
        List<ItemStack> products;
        if (BlendComposition.powder(pair[0]) || BlendComposition.powder(pair[1])) {
            var stock = BlendComposition.powder(pair[0]) ? pair[1] : pair[0];
            if (!MaterialPurity.supports(stock)) return null;
            var diluted = BlendComposition.dilute(stock, 750 - p, 1000);
            if (diluted.isEmpty()) return null;
            products = List.of(diluted);
        } else {
            if (!ItemStack.isSameItem(pair[0], pair[1]) || !MaterialPurity.supports(pair[0])) return null;
            int a = MaterialPurity.get(pair[0]), b = MaterialPurity.get(pair[1]);
            int difference = b - a;
            if (Math.abs(difference) < 3) return null;
            // Move 25–35% of the gap. Preserve the sum and a nonzero residual gap, including odd totals.
            int shift = Integer.signum(difference) * Math.max(1, Math.abs(difference) * (250 + p) / 1000);
            products = BlendComposition.distribute(pair[0], 1, pair[1], 1, List.of(
                new BlendComposition.Lot(pair[0], a + shift, 1),
                new BlendComposition.Lot(pair[1], b - shift, 1)));
        }
        if (products.isEmpty()) return null;
        var recipe = new RoughMixingRecipe(pair[0], pair[1], p, products);
        return BasinRecipe.match(basin, recipe) ? recipe : null;
    }

    private static ItemStack[] pair(BasinBlockEntity basin) {
        // Create simulates each output independently. Requiring a drained output inventory ensures
        // two distinct grades cannot both reserve the same final slot, or re-enter as ingredients.
        if (!basin.canContinueProcessing() || !basin.getOutputInventory().isEmpty()
            || !basin.getTanks().both(SmartFluidTankBehaviour::isEmpty) || basin.inputInventory.packagerMode) return null;
        var inventory = basin.getInputInventory();
        var pair = new ItemStack[2];
        int n = 0;
        for (int i = 0; i < inventory.getSlots(); i++) {
            var stack = inventory.getStackInSlot(i);
            if (stack.isEmpty()) continue;
            if (stack.getCount() != 1 || n == 2 || stack.hasCraftingRemainingItem()) return null;
            pair[n++] = stack;
        }
        return n == 2 ? pair : null;
    }

    /** Revalidate on every capacity probe and immediately before Create consumes either item. */
    public boolean stillMatches(BasinBlockEntity basin) {
        var pair = pair(basin);
        var level = basin.getLevel();
        return pair != null && ItemStack.matches(pair[0], first) && ItemStack.matches(pair[1], second)
            && level != null && level.getBlockEntity(basin.getBlockPos().above(2)) instanceof MechanicalMixerBlockEntity mixer
            && Precision.of(mixer) == precision && basin.getFilter() != null
            && basin.getFilter().test(firstResult) && (secondResult.isEmpty() || basin.getFilter().test(secondResult));
    }

    // These are the same two parts returned after blending, not newly manufactured parts.
    // Running the generic manufacturing decorator would average both and overwrite their precision.
    @Override public List<ItemStack> rollResults(RandomSource random) {
        return secondResult.isEmpty() ? List.of(firstResult.copy()) : List.of(firstResult.copy(), secondResult.copy());
    }
}
