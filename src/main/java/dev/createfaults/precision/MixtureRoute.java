package dev.createfaults.precision;

import com.simibubi.create.AllDataComponents;
import dev.createfaults.api.Minerals;
import dev.createfaults.api.Mixtures;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.*;

/** One template per accepted recipe. Roles describe slots, never override a stack's real item. */
record MixtureRoute(ResourceLocation id, int width, Cell[] cells, ItemStack result, boolean reviewed) {
    record Role(Minerals.Form form, ResourceLocation mineral) {
        private static final Set<String> UNIT_TAGS = Set.of("ingots", "gems", "dusts");

        private static boolean sharesCommonForm(ItemStack exemplar, ItemStack alternative, Role role) {
            String material = role.mineral.getPath();
            boolean agrees = false;
            for (var tag : alternative.getTags().toList()) {
                var id = tag.location();
                if (!id.getNamespace().equals("c")) continue;
                String path = id.getPath();
                int slash = path.indexOf('/');
                if (slash < 0) continue;
                String group = path.substring(0, slash);
                if (!group.equals("plates") && !UNIT_TAGS.contains(group)) continue;
                if ((role.form == Minerals.Form.PLATE) != group.equals("plates")
                    || !material.equals(path.substring(slash + 1)) || !exemplar.is(tag)) return false;
                agrees = true;
            }
            return agrees;
        }

        // Ingredient tags arrive flattened on clients. All alternatives must agree, including modded items.
        static Role of(Ingredient ingredient, boolean vanilla) {
            if (!ingredient.isSimple() || ingredient.isEmpty()) return null;
            Role found = null;
            ItemStack exemplar = null;
            boolean aliases = false;
            for (var stack : ingredient.getItems()) {
                if (vanilla && stack.is(Items.CHARCOAL)) continue;
                if (stack.hasCraftingRemainingItem() || MixtureSafety.denied(stack)) return null;
                var form = Minerals.form(stack);
                if (form == null) { aliases = true; continue; }
                if (form != Minerals.Form.UNIT && (vanilla || form != Minerals.Form.PLATE)) return null;
                var role = new Role(form, Minerals.family(stack.getItem()));
                if (found != null && !found.equals(role)) return null;
                found = role;
                exemplar = stack;
            }
            // A named proprietary ingredient never qualifies merely because someone tagged it.
            if (aliases && found != null) for (var stack : ingredient.getItems()) {
                if (vanilla && stack.is(Items.CHARCOAL)) continue;
                if (Minerals.form(stack) == null && !sharesCommonForm(exemplar, stack, found)) return null;
            }
            return found;
        }
    }

    record Feed(ItemStack stack, Map<ResourceLocation, Integer> traces, Minerals.Form form) {
        static Feed of(ItemStack stack) {
            if (stack.isEmpty()) return new Feed(stack, Map.of(), null);
            if (stack.hasCraftingRemainingItem() || stack.has(AllDataComponents.SEQUENCED_ASSEMBLY)
                || MixtureSafety.denied(stack)) return null;
            var shape = Minerals.form(stack);
            if ((shape == Minerals.Form.UNIT || shape == Minerals.Form.PLATE) && MaterialPurity.hasTraces(stack)) {
                var traces = MaterialPurity.impurities(stack);
                if (traces.isEmpty() || MaterialPurity.get(stack) < 1) return null;
                return new Feed(stack, traces, shape);
            }
            return new Feed(stack, Map.of(), shape);
        }
    }

    record Cell(Ingredient ingredient, Role role) {
        int points(Feed feed) {
            if (ingredient.test(feed.stack)) return 100;
            if (role == null || role.form != feed.form) return 0;
            int points = feed.traces.getOrDefault(role.mineral, 0);
            return points >= Mixtures.MIN_SHARE ? points : 0;
        }
    }

    int match(CraftingInput grid, Feed[] feeds) {
        int share;
        if (width == 0) share = unordered(feeds);
        else {
            if (width != grid.width() || cells.length != grid.size()) return 0;
            share = shaped(feeds, false);
            if (width != 1) {
                int other = shaped(feeds, true);
                if (other > 0 && share > 0 && other != share) return 0;
                share = Math.max(share, other);
            }
        }
        // One shovel smelts back to a nugget. The single substituted unit must cover 1/9 ingot.
        if (share < 12 && (result.is(Items.IRON_SHOVEL) || result.is(Items.GOLDEN_SHOVEL))) return 0;
        return share;
    }

    private int shaped(Feed[] feeds, boolean mirror) {
        int share = 100;
        for (int i = 0; i < cells.length; i++) {
            int slot = mirror ? i + width - 1 - 2 * (i % width) : i;
            share = Math.min(share, cells[i].points(feeds[slot]));
            if (share == 0) break;
        }
        return share;
    }

    // Maximum bottleneck assignment. A bit represents a consumed input slot. At most 512 states,
    // independent of how many ways identical ingredients could be permuted.
    private int unordered(Feed[] feeds) {
        int n = cells.length;
        int[] scores = new int[n * n];
        for (int i = 0; i < n; i++) {
            int j = 0, best = 0;
            for (var feed : feeds) {
                if (feed.stack.isEmpty()) continue;
                int score = cells[i].points(feed);
                scores[i*n+j++] = score;
                best = Math.max(best, score);
            }
            if (best == 0 || j != n) return 0;
        }
        int[] dp = new int[1 << n];
        dp[0] = 100;
        for (int used = 0; used < dp.length - 1; used++) {
            if (dp[used] == 0) continue;
            int start = Integer.bitCount(used) * n;
            for (int choices = (dp.length - 1) ^ used; choices != 0; choices &= choices - 1) {
                int slot = Integer.numberOfTrailingZeros(choices);
                int next = used | (1 << slot);
                dp[next] = Math.max(dp[next], Math.min(dp[used], scores[start + slot]));
            }
        }
        return dp[dp.length - 1];
    }
}
