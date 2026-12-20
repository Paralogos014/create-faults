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
        Params(ItemStack first, ItemStack second) {
            ingredients.add(Ingredient.of(first.getItem()));
            ingredients.add(Ingredient.of(second.getItem()));
            results.add(new ProcessingOutput(first.copy(), 1));
            results.add(new ProcessingOutput(second.copy(), 1));
        }
    }

    private RoughMixingRecipe(ItemStack first, ItemStack second, int precision, int shift) {
        this(first, second, precision,
            MaterialPurity.set(first.copy(), MaterialPurity.get(first) + shift),
            MaterialPurity.set(second.copy(), MaterialPurity.get(second) - shift));
    }

    private RoughMixingRecipe(ItemStack first, ItemStack second, int precision, ItemStack a, ItemStack b) {
        super(new Params(a, b));
        this.first = first.copy();
        this.second = second.copy();
        this.precision = precision;
        firstResult = a;
        secondResult = b;
    }

    public static RoughMixingRecipe candidate(MechanicalMixerBlockEntity mixer) {
        var level = mixer.getLevel();
        if (level == null || level.isClientSide || mixer.isVirtual()
            || !(level.getBlockEntity(mixer.getBlockPos().below(2)) instanceof BasinBlockEntity basin)) return null;
        var pair = pair(basin);
        if (pair == null) return null;
        int p = Precision.of(mixer);
        int difference = MaterialPurity.get(pair[1]) - MaterialPurity.get(pair[0]);
        if (Math.abs(difference) < 3) return null;
        // Move 25–35% of the gap. Preserve the sum and a nonzero residual gap, including odd totals.
        int shift = Integer.signum(difference) * Math.max(1, Math.abs(difference) * (250 + p) / 1000);
        var recipe = new RoughMixingRecipe(pair[0], pair[1], p, shift);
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
        if (n != 2 || !ItemStack.isSameItem(pair[0], pair[1]) || !MaterialPurity.supports(pair[0])) return null;
        return pair;
    }

    /** Revalidate on every capacity probe and immediately before Create consumes either item. */
    public boolean stillMatches(BasinBlockEntity basin) {
        var pair = pair(basin);
        var level = basin.getLevel();
        return pair != null && ItemStack.matches(pair[0], first) && ItemStack.matches(pair[1], second)
            && level != null && level.getBlockEntity(basin.getBlockPos().above(2)) instanceof MechanicalMixerBlockEntity mixer
            && Precision.of(mixer) == precision && basin.getFilter() != null
            && basin.getFilter().test(firstResult) && basin.getFilter().test(secondResult);
    }

    // These are the same two parts returned after blending, not newly manufactured parts.
    // Running the generic manufacturing decorator would average both and overwrite their precision.
    @Override public List<ItemStack> rollResults(RandomSource random) {
        return List.of(firstResult.copy(), secondResult.copy());
    }
}
