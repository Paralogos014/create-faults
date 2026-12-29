package dev.createfaults.precision;

import com.simibubi.create.content.processing.recipe.ProcessingRecipe;
import com.simibubi.create.content.kinetics.deployer.ItemApplicationRecipe;
import com.simibubi.create.content.processing.sequenced.SequencedAssemblyRecipe;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.block.EntityBlock;

import java.util.*;

/** Conservative conversion graph built once from active recipes. Edges never call matches or assemble. */
final class MixtureSafety {
    private static final TagKey<Item> PARTS = tag("precision_parts");
    private static final TagKey<Item> DENIED = tag("no_automatic_mixtures");
    private static final Set<String> STOCK = Set.of("ingots", "ores", "plates", "dusts", "gems", "nuggets",
        "raw_materials", "storage_blocks", "rods", "wires", "gears", "crushed_ores", "coins");
    private static TagKey<Item> tag(String path) {
        return TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, path));
    }

    private final Set<Item> unsafe = new HashSet<>();
    private final Set<Item> protectedItems = new HashSet<>();
    private final Set<Item> recoverable = new HashSet<>();
    private final Map<Item, Set<Item>> conversions = new HashMap<>();
    private final Map<Item, Set<Item>> sources = new HashMap<>();

    MixtureSafety(Collection<RecipeHolder<?>> recipes, HolderLookup.Provider lookup) {
        for (var holder : recipes) {
            var r = holder.value();
            if (r instanceof SequencedAssemblyRecipe seq) {
                protectedItems.add(seq.getTransitionalItem().getItem());
                continue;
            }
            if (!(r instanceof ShapedRecipe || r instanceof ShapelessRecipe || r instanceof SingleItemRecipe
                || r instanceof AbstractCookingRecipe || r instanceof ProcessingRecipe<?, ?>)) continue;
            // Unknown custom recipes can compute arbitrary previews. Read only declared outputs.
            var ingredients = r.getIngredients();
            if (ingredients.isEmpty()) continue;
            Set<Item> outputs = new HashSet<>();
            if (r instanceof ProcessingRecipe<?, ?> p) {
                for (var result : p.getRollableResults()) {
                    var item = result.getStack();
                    if (!item.isEmpty()) outputs.add(item.getItem());
                }
            } else {
                var item = r.getResultItem(lookup);
                if (!item.isEmpty()) outputs.add(item.getItem());
            }
            if (outputs.isEmpty()) continue;
            Set<Item> inputs = new HashSet<>();
            boolean uniform = true;
            Set<Item> first = null;
            var keptTool = r instanceof ItemApplicationRecipe application && application.shouldKeepHeldItem()
                ? application.getRequiredHeldItem() : null;
            for (var slot : ingredients) {
                if (slot.isEmpty() || slot == keptTool) continue;
                if (!slot.isSimple()) { uniform = false; continue; }
                var options = new HashSet<Item>();
                for (var choice : slot.getItems()) if (!choice.isEmpty()) options.add(choice.getItem());
                inputs.addAll(options);
                if (first == null) first = options;
                else if (!first.equals(options)) uniform = false;
            }
            for (var output : outputs) {
                boolean stock = isStock(output);
                if (stock) {
                    unsafe.addAll(inputs);
                    // A new scrap route can invalidate a previously audited vanilla or pressing recipe.
                    // Do not re-enter the audited edge via nugget -> ingot packing.
                    if (auditedNugget(holder, output, lookup)) continue;
                    recoverable.addAll(inputs);
                }
                if (!uniform) continue;
                for (var input : inputs) {
                    conversions.computeIfAbsent(input, k -> new HashSet<>()).add(output);
                    sources.computeIfAbsent(output, k -> new HashSet<>()).add(input);
                }
            }
        }
        // Walk back through single-material conversions, but not through unrelated multi-input
        // crafts such as dyeing wool. This covers both direct and multi-step recovery.
        propagate(unsafe);
        propagate(recoverable);
        // Peel sinks. Remaining one-material conversions can reach a cycle, including pack/unpack.
        var leaves = new ArrayDeque<Item>();
        for (var item : sources.keySet()) if (!conversions.containsKey(item)) leaves.add(item);
        while (!leaves.isEmpty()) {
            var leaf = leaves.removeFirst();
            for (var from : sources.getOrDefault(leaf, Set.of())) {
                var next = conversions.get(from);
                if (next != null && next.remove(leaf) && next.isEmpty()) {
                    conversions.remove(from);
                    leaves.add(from);
                }
            }
        }
        unsafe.addAll(conversions.keySet());
    }

    private void propagate(Set<Item> blocked) {
        var pending = new ArrayDeque<>(blocked);
        while (!pending.isEmpty()) {
            for (var source : sources.getOrDefault(pending.removeFirst(), Set.of()))
                if (blocked.add(source)) pending.addLast(source);
        }
    }

    private static boolean auditedNugget(RecipeHolder<?> holder, Item output, HolderLookup.Provider lookup) {
        if (!(holder.value() instanceof AbstractCookingRecipe cooking)
            || !holder.id().getNamespace().equals("minecraft") || cooking.getResultItem(lookup).getCount() != 1)
            return false;
        return switch (holder.id().getPath()) {
            case "iron_nugget_from_blasting", "iron_nugget_from_smelting" -> output == Items.IRON_NUGGET;
            case "gold_nugget_from_blasting", "gold_nugget_from_smelting" -> output == Items.GOLD_NUGGET;
            default -> false;
        };
    }

    boolean recoverable(ItemStack output) { return recoverable.contains(output.getItem()); }

    static boolean denied(ItemStack item) { return item.is(DENIED); }

    private static boolean isStock(Item item) {
        var mineral = Minerals.family(item);
        if (mineral != null && !mineral.equals(Minerals.WOOD) && !mineral.equals(Minerals.ANDESITE)) return true;
        return BuiltInRegistries.ITEM.wrapAsHolder(item).tags().anyMatch(key -> {
            var id = key.location();
            if (!id.getNamespace().equals("c")) return false;
            String path = id.getPath();
            int slash = path.indexOf('/');
            return STOCK.contains(slash < 0 ? path : path.substring(0, slash));
        });
    }

    static boolean plain(ItemStack output) {
        return !output.isEmpty() && output.getCount() <= output.getMaxStackSize()
            && !output.hasCraftingRemainingItem() && output.isComponentsPatchEmpty() && !denied(output);
    }

    boolean safeOutput(ItemStack output) {
        var item = output.getItem();
        if (!plain(output) || protectedItems.contains(item) || output.is(PARTS) || MaterialPurity.supports(output)
            || item instanceof BlockItem block && block.getBlock() instanceof EntityBlock) return false;
        var id = BuiltInRegistries.ITEM.getKey(item);
        return !id.getPath().startsWith("incomplete_") && !id.getPath().endsWith("_smithing_template")
            && !isStock(item) && !unsafe.contains(item);
    }
}
