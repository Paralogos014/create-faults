package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.api.Mixtures;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.registries.datamaps.builtin.NeoForgeDataMaps;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;

import static dev.createfaults.api.Minerals.*;

/** An assay is the only source of truth. Steel names are views of metal stock, never saved flags. */
public final class Metallurgy {
    private Metallurgy() {}
    public enum Grade {
        NONE, LOW, MEDIUM, HIGH, EXCESS;
        public Component label() {
            return Component.translatable("create_faults.steel." + name().toLowerCase(Locale.ROOT));
        }
    }

    public static Grade grade(ItemStack stack) {
        if (!MaterialPurity.hasTraces(stack) || !IRON.equals(family(stack.getItem()))) return Grade.NONE;
        if (!isUnit(stack) && form(stack) != Form.PLATE && !stack.is(Items.IRON_NUGGET)
            && !stack.is(Items.IRON_BLOCK)) return Grade.NONE;
        int coal = MaterialPurity.share(stack, COAL);
        int diamond = MaterialPurity.share(stack, DIAMOND);
        if (coal > 0 && diamond > 0) return Grade.NONE;
        int effective = coal + 2 * diamond;
        if (effective >= 20) return Grade.EXCESS;
        if (effective == 0 || MaterialPurity.get(stack) < 70) return Grade.NONE;
        return effective < 8 ? Grade.LOW : effective < 13 ? Grade.MEDIUM : Grade.HIGH;
    }

    public static boolean isSteel(ItemStack stack) { return grade(stack) != Grade.NONE; }

    public static boolean matches(ItemStack input, ItemStack result) {
        if (input.isEmpty() || result.isEmpty() || !isUnit(result)) return false;
        if (input.is(CreateFaults.CHARGE.get())) return result.is(Items.IRON_INGOT);
        if (input.is(Items.COAL)) return result.is(Items.IRON_INGOT) && MixtureSmelting.canSmeltIron(input);
        var type = form(input);
        if (type != Form.RAW && type != Form.ORE) return false;
        var metal = family(result.getItem());
        return (IRON.equals(metal) || GOLD.equals(metal) || COPPER.equals(metal) || ZINC.equals(metal))
            && metal.equals(family(input.getItem())) && MixtureSmelting.permitsExtraction(input, result);
    }

    private static int remaining(int points, int variation) {
        return Math.clamp((points + 1) / 2 + Math.clamp(variation, -1, 1), 0, points - 1);
    }

    /** Input is always the unheated feed. Idempotent even when the result already carries a preview. */
    public static ItemStack smelt(ItemStack input, ItemStack result, int variation) {
        if (!matches(input, result)) return result;
        if (input.is(CreateFaults.CHARGE.get())) {
            int diamond = remaining(15, variation);
            return MaterialPurity.set(result.copy(), 100 - diamond, java.util.Map.of(DIAMOND, diamond));
        }
        if (!MaterialPurity.has(input)) return result;
        var base = MaterialPurity.transfer(result, List.of(input.copyWithCount(1)));
        var traces = new HashMap<>(MaterialPurity.impurities(base));
        boolean coal = traces.containsKey(COAL);
        boolean diamond = result.is(Items.IRON_INGOT) && traces.containsKey(DIAMOND);
        if (coal == diamond) return base;
        var source = coal ? COAL : DIAMOND;
        int before = traces.get(source);
        int after = remaining(before, variation);
        traces.put(source, after);
        return MaterialPurity.set(base, MaterialPurity.get(base) + before - after, traces);
    }

    /** Cap the discount at the minimum heat actually lost across the three possible assays. */
    public static int cookTime(ItemStack input, ItemStack result, int original) {
        if (original < 2 || !MaterialPurity.has(input) || !matches(input, result)) return original;
        int coal = MaterialPurity.share(input, COAL);
        if (coal < Mixtures.MIN_SHARE || result.is(Items.IRON_INGOT) && MaterialPurity.share(input, DIAMOND) > 0)
            return original;
        var data = Items.COAL.builtInRegistryHolder().getData(NeoForgeDataMaps.FURNACE_FUELS);
        if (data == null) return original;
        int keep = remaining(coal, 1);
        long heat = (long) data.burnTime() * (coal * coal - keep * keep) / 10000;
        return original - (int)Math.min(heat, Math.min(original / 4, (long) original * coal / 200));
    }

    public static void describe(ItemStack stack, List<Component> lines) {
        var grade = grade(stack);
        if (grade != Grade.NONE)
            lines.add(Component.translatable("create_faults.steel.grade", grade.label())
                .withStyle(grade == Grade.EXCESS ? ChatFormatting.RED : ChatFormatting.AQUA));
        if (stack.is(CreateFaults.CHARGE.get())) {
            lines.add(Component.translatable("create_faults.steel.charge").withStyle(ChatFormatting.AQUA));
        } else if (MaterialPurity.hasTraces(stack) && matches(stack, new ItemStack(Items.IRON_INGOT))) {
            int coal = MaterialPurity.share(stack, COAL), gem = MaterialPurity.share(stack, DIAMOND);
            if ((coal > 0) != (gem > 0)) {
                int p = coal + gem;
                lines.add(Component.translatable("create_faults.steel.preview", Minerals.name(coal > 0 ? COAL : DIAMOND),
                    remaining(p, -1), remaining(p, 1)).withStyle(ChatFormatting.GRAY));
            }
        }
    }
}
