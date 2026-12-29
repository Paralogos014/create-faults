package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Composition math shared by the mixer, the ratio blender and the predicted output tooltip. */
public final class BlendComposition {
    private BlendComposition() {}

    public static boolean powder(ItemStack stack) {
        return stack.is(CreateFaults.POWDER.get());
    }

    public static boolean compatible(ItemStack a, ItemStack b) {
        if (charge(a, b)) return true;
        if (!a.isEmpty() && !MaterialPurity.supports(a)) return false;
        if (b.isEmpty() || powder(b)) return true;
        return MaterialPurity.supports(b) && (a.isEmpty() || ItemStack.isSameItem(a, b)
            && (MaterialPurity.get(a) != MaterialPurity.get(b)
                || !MaterialPurity.impurities(a).equals(MaterialPurity.impurities(b))));
    }

    /** A dedicated, irreversible batch. Neither trace diamond nor trace iron is a valid feed. */
    public static boolean charge(ItemStack a, ItemStack b) {
        return a.is(net.minecraft.world.item.Items.RAW_IRON) && b.is(net.minecraft.world.item.Items.DIAMOND)
            && MaterialPurity.share(a, dev.createfaults.api.Minerals.IRON) == 100
            && MaterialPurity.share(b, dev.createfaults.api.Minerals.DIAMOND) >= 75
            && !a.hasCraftingRemainingItem() && !b.hasCraftingRemainingItem();
    }

    /** Inert powder is spent. It never becomes a second item or a usable trace mineral. */
    public static ItemStack dilute(ItemStack stock, int numerator, int denominator) {
        int grade = MaterialPurity.get(stock) * numerator / denominator;
        if (grade < 1) return ItemStack.EMPTY;
        var trace = new HashMap<ResourceLocation, Integer>();
        MaterialPurity.impurities(stock).forEach((type, points) -> {
            int scaled = points * numerator / denominator;
            if (scaled > 0) trace.put(type, scaled);
        });
        return MaterialPurity.set(stock.copy(), grade, trace);
    }

    /** The low/high grade lots keep their respective source item's name, precision and other data. */
    public record Lot(ItemStack source, int grade, int count) {}

    private static void collect(Map<ResourceLocation,Integer> totals, ItemStack feed, int count) {
        MaterialPurity.impurities(feed).forEach((key, points) -> totals.merge(key, points * count, Integer::sum));
    }

    /** Each whole lot must stack. An empty result tells callers to leave both inputs alone. */
    public static List<ItemStack> distribute(ItemStack a, int n, ItemStack b, int m, List<Lot> lots) {
        var totals = new TreeMap<ResourceLocation, Integer>();
        collect(totals, a, n);
        collect(totals, b, m);
        int capacity = n * (100 - MaterialPurity.get(a)) + m * (100 - MaterialPurity.get(b));
        var traces = new ArrayList<Map<ResourceLocation, Integer>>();
        var spare = new int[lots.size()];
        for (int i = 0; i < lots.size(); i++) {
            traces.add(new HashMap<>());
            spare[i] = 100 - lots.get(i).grade();
        }
        // First reserve floor shares for *every* mineral. Rounding a trace up early could
        // otherwise leave another trace without room, despite its guaranteed floor share.
        var unallocated = new TreeMap<>(totals);
        for (var entry : totals.entrySet()) {
            int points = entry.getValue();
            for (int i = 0; i < lots.size(); i++) {
                var lot = lots.get(i);
                int share = points * (100 - lot.grade()) / capacity;
                if (share == 0) continue;
                traces.get(i).put(entry.getKey(), share);
                spare[i] -= share;
                unallocated.merge(entry.getKey(), -share * lot.count(), Integer::sum);
            }
        }
        // At most three output stacks. Prefer a combination of whole lots that preserves the
        // most residual points, then the largest fractional entitlement. One-item pairs are exact.
        for (var entry : unallocated.entrySet()) {
            int points = entry.getValue();
            if (points == 0) continue;
            int bestMask = 0, bestCount = 0, bestRemainder = 0;
            for (int mask = 1; mask < (1 << lots.size()); mask++) {
                int count = 0, remainder = 0;
                for (int i = 0; i < lots.size(); i++) {
                    if ((mask & (1 << i)) == 0) continue;
                    if (spare[i] == 0) { count = points + 1; break; }
                    var lot = lots.get(i);
                    count += lot.count();
                    remainder += lot.count() * (totals.get(entry.getKey()) * (100 - lot.grade()) % capacity);
                }
                if (count <= points && (count > bestCount || count == bestCount && remainder > bestRemainder)) {
                    bestMask = mask;
                    bestCount = count;
                    bestRemainder = remainder;
                }
            }
            for (int i = 0; i < lots.size(); i++) {
                if ((bestMask & (1 << i)) == 0) continue;
                traces.get(i).merge(entry.getKey(), 1, Integer::sum);
                spare[i]--;
            }
        }
        var result = new ArrayList<ItemStack>();
        for (int i = 0; i < lots.size(); i++) {
            var lot = lots.get(i);
            result.add(MaterialPurity.set(lot.source().copyWithCount(lot.count()), lot.grade(), traces.get(i)));
        }
        // A threshold is a whole-item entitlement, even when the total number of points is constant.
        // Reject before commit if a trace would disappear through rounding or gain usable units.
        for (var entry : totals.entrySet()) {
            var id = entry.getKey();
            int before = (MaterialPurity.share(a, id) >= 10 ? n : 0) + (MaterialPurity.share(b, id) >= 10 ? m : 0);
            int points = 0, after = 0;
            for (var lot : result) {
                int share = MaterialPurity.share(lot, id);
                points += share * lot.getCount();
                if (share >= 10) after += lot.getCount();
            }
            if (after > before || points != entry.getValue()) return List.of();
        }
        return result;
    }
}
