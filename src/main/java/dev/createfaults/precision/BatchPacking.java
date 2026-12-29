package dev.createfaults.precision;

import dev.createfaults.api.Minerals;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import java.util.List;

/** Only homogeneous reversible storage recipes. A press, a shaped grid and a basin use the same check. */
public final class BatchPacking {
    private BatchPacking() {}
    public static boolean conflicts(ItemStack output, List<ItemStack> inputs) {
        if (output.isEmpty() || output.getCount() != 1 || inputs.size() < 2) return false;
        var id = BuiltInRegistries.ITEM.getKey(output.getItem());
        String name = id.getPath();
        if (!name.endsWith("_block") && !name.endsWith("_ingot")) return false;
        var family = Minerals.family(output.getItem());
        if (family == null) return false;
        ItemStack first = ItemStack.EMPTY;
        int units = 0;
        boolean conflict = false;
        for (var part : inputs) {
            if (part.isEmpty()) continue;
            if (first.isEmpty()) {
                first = part;
                if (!family.equals(Minerals.family(first.getItem()))) return false;
                if (name.endsWith("_ingot")
                    && !BuiltInRegistries.ITEM.getKey(first.getItem()).getPath().endsWith("_nugget")) return false;
            } else if (!ItemStack.isSameItem(first, part)) return false;
            else if (!ItemStack.isSameItemSameComponents(first, part)) conflict = true;
            units += part.getCount();
        }
        return units == 9 && conflict;
    }
}
