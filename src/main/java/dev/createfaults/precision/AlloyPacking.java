package dev.createfaults.precision;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.List;

/** A reversible packing recipe is storage. It must not grant another manufacturing step. */
final class AlloyPacking {
    private AlloyPacking() {}

    static boolean applies(ItemStack output, List<ItemStack> inputs) {
        var source = output.is(AllBlocks.ANDESITE_ALLOY_BLOCK.asItem()) ? AllItems.ANDESITE_ALLOY.asItem()
            : output.is(AllItems.ANDESITE_ALLOY.asItem()) ? AllBlocks.ANDESITE_ALLOY_BLOCK.asItem() : null;
        if (source == null) return false;
        boolean found = false;
        for (var stack : inputs) {
            if (stack.isEmpty()) continue;
            if (!stack.is(source)) return false;
            found = true;
        }
        return found;
    }

    static ItemStack preserve(ItemStack output, List<ItemStack> inputs) {
        int lowest = 100;
        boolean marked = false;
        for (var stack : inputs) {
            if (stack.isEmpty()) continue;
            int precision = Precision.of(stack);
            marked |= precision >= 0;
            lowest = Math.min(lowest, Math.max(0, precision));
        }
        // Unmarked old stock remains stackable. It cannot multiply the precision of a single
        // marked ingot when used as filler in an otherwise high-precision batch.
        if (!marked) return output;
        var copy = output.copy();
        write(copy, lowest);
        return copy;
    }

    static void write(ItemStack stack, int precision) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt("CreateFaultsPrecision", precision));
    }
}
