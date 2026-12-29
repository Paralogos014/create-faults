package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import dev.createfaults.api.Minerals;
import static dev.createfaults.api.Minerals.*;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

import java.util.*;
import net.minecraft.nbt.CompoundTag;

/** Per-stack material composition. Untagged legacy stock behaves like the middle natural grade. */
@EventBusSubscriber(modid = CreateFaults.ID)
public final class MaterialPurity {
    public static final String KEY = "CreateFaultsPurity";
    public static final int DEFAULT = 60;

    private MaterialPurity() {}

    private static final String TRACES = "CreateFaultsImpurities";

    // CustomData is a value component. Read scalars in place, never mutate or expose its NBT.
    @SuppressWarnings("deprecation")
    private static CompoundTag view(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).getUnsafe();
    }

    public static ResourceLocation family(Item item) { return Minerals.family(item); }
    private static ResourceLocation family(ItemStack stack) { return stack.isEmpty() ? null : family(stack.getItem()); }
    private static boolean accepts(ResourceLocation output, ResourceLocation source) {
        return output.equals(source)
            || output.equals(BRASS) && (source.equals(COPPER) || source.equals(ZINC))
            || output.equals(NETHERITE) && source.equals(GOLD)
            || output.equals(ANDESITE_ALLOY) && (source.equals(ANDESITE) || source.equals(IRON) || source.equals(ZINC));
    }

    public static boolean supports(ItemStack stack) { return family(stack) != null; }
    public static boolean has(ItemStack stack) {
        return !stack.isEmpty() && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(KEY);
    }
    public static boolean hasTraces(ItemStack stack) {
        return has(stack) && view(stack).contains(TRACES, Tag.TAG_COMPOUND);
    }
    public static int get(ItemStack stack) {
        if (!has(stack)) return DEFAULT;
        var tag = view(stack);
        return tag.contains(KEY, Tag.TAG_INT) ? Mth.clamp(tag.getInt(KEY), 0, 100) : 0;
    }
    public static int target(ItemStack stack) {
        var material = family(stack);
        return material == null ? 100 : Minerals.profile(material).target();
    }

    /** 0..1, with a separate descending branch for materials harmed by excess concentration. */
    public static double score(ItemStack stack) {
        var material = family(stack);
        if (material == null) return 1;
        int purity = get(stack), target = Minerals.profile(material).target();
        return purity <= target ? (double) purity / target : (double) (100 - purity) / (100 - target);
    }

    /** Unknown IDs remain in saves if a companion mod is absent. Malformed shares cannot be used. */
    public static Map<ResourceLocation, Integer> impurities(ItemStack stack) {
        if (!has(stack) || !view(stack).contains(TRACES)) return Map.of();
        var map = new TreeMap<ResourceLocation,Integer>();
        if (parse(stack, null, map) < 0) return Map.of();
        return Collections.unmodifiableMap(map);
    }

    public static int share(ItemStack stack, ResourceLocation mineral) {
        if (!has(stack) || mineral == null) return 0;
        return Math.max(0, parse(stack, mineral, null));
    }

    private static int parse(ItemStack stack, ResourceLocation wanted, Map<ResourceLocation,Integer> map) {
        var tag = view(stack);
        if (!tag.contains(KEY, Tag.TAG_INT) || tag.getInt(KEY) < 0 || tag.getInt(KEY) > 100) return -1;
        var primary = family(stack);
        if (primary == null) return -1;
        int found = primary.equals(wanted) ? tag.getInt(KEY) : 0;
        if (!tag.contains(TRACES)) return found;
        if (!tag.contains(TRACES, Tag.TAG_COMPOUND)) return -1;
        var raw = tag.getCompound(TRACES);
        if (raw.isEmpty() || raw.size() > 100) return -1;
        int left = 100 - tag.getInt(KEY);
        for (String key : raw.getAllKeys()) {
            var id = ResourceLocation.tryParse(key);
            int points = raw.getInt(key);
            if (id == null || !key.equals(id.toString()) || primary.equals(id) || !raw.contains(key, Tag.TAG_INT)
                || points < 1 || points > left) return -1;
            if (map != null) map.put(id, points);
            if (id.equals(wanted)) found = points;
            left -= points;
        }
        return found;
    }

    /** Raising the grade removes the same fraction of each companion. Lowering alone adds inert matter. */
    public static ItemStack set(ItemStack stack, int purity) {
        if (!supports(stack)) return stack;
        int grade = Mth.clamp(purity, 0, 100);
        var traces = impurities(stack);
        int old = get(stack);
        if (traces.isEmpty() || grade <= old) return set(stack, grade, traces);
        var refined = new HashMap<ResourceLocation,Integer>();
        traces.forEach((id, amount) -> refined.put(id, amount * (100 - grade) / (100 - old)));
        return set(stack, grade, refined);
    }

    /** Write an exact assay without replacing names, quality, precision or foreign components. */
    public static ItemStack set(ItemStack stack, int purity, Map<ResourceLocation,Integer> traces) {
        var primary = family(stack);
        if (primary == null) return stack;
        if (purity < 0 || purity > 100) throw new IllegalArgumentException("Invalid purity");
        var ingredients = new CompoundTag();
        int available = 100 - purity;
        for (var entry : traces.entrySet()) {
            int points = entry.getValue();
            if (points == 0) continue;
            if (points < 0 || points > available || primary.equals(entry.getKey()))
                throw new IllegalArgumentException("Invalid mineral composition");
            available -= points;
            ingredients.putInt(entry.getKey().toString(), points);
        }
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putInt(KEY, purity);
            if (ingredients.isEmpty()) tag.remove(TRACES);
            else tag.put(TRACES, ingredients);
        });
        return stack;
    }

    /** Inputs carry actual consumed counts, not the size of the supplying inventory stacks. */
    public static ItemStack transfer(ItemStack result, List<ItemStack> inputs) {
        if (result == null || result.isEmpty() || inputs.isEmpty()) return result;
        var output = family(result);
        if (output == null) return result;
        var batches = new HashMap<ResourceLocation, long[]>();
        var totals = new HashMap<ResourceLocation,Long>();
        long count = 0;
        boolean marked = false;
        for (ItemStack input : inputs) {
            var source = family(input);
            if (source == null || !accepts(output, source)) continue;
            marked |= has(input);
            long[] batch = batches.computeIfAbsent(source, ignored -> new long[2]);
            batch[0] += (long) get(input) * input.getCount();
            batch[1] += input.getCount();
            count += input.getCount();
            impurities(input).forEach((id, value) -> {
                if (!output.equals(id)) totals.merge(id, (long) value * input.getCount(), Long::sum);
            });
        }
        if (!marked) return MixtureSmelting.transfer(result, inputs);
        int purity = 100;
        for (long[] batch : batches.values()) purity = Math.min(purity, (int) (batch[0] / batch[1]));
        // The weakest family sets the grade. Its free capacity is at least the mean impurity share.
        var traces = new HashMap<ResourceLocation,Integer>();
        for (var entry : totals.entrySet()) traces.put(entry.getKey(), (int) (entry.getValue() / count));
        return set(result.copy(), purity, traces);
    }

    @SubscribeEvent
    public static void tooltip(ItemTooltipEvent event) {
        var stack = event.getItemStack();
        var lines = event.getToolTip();
        Metallurgy.describe(stack, lines);
        if (stack.is(CreateFaults.POWDER.get())) {
            lines.add(Component.translatable("create_faults.powder.hint").withStyle(ChatFormatting.GRAY));
            return;
        }
        if (!supports(stack)) return;
        int purity = get(stack), goal = target(stack);
        var grade = Component.translatable("create_faults.purity.value", purity)
            .withStyle(purity == goal ? ChatFormatting.GREEN : ChatFormatting.AQUA);
        if (purity != goal) grade.append(" · ").append(Component.translatable("create_faults.purity.target", goal)
            .withStyle(ChatFormatting.GRAY));
        lines.add(grade);
        var traces = impurities(stack);
        int inert = 100 - purity;
        for (var entry : traces.entrySet()) {
            inert -= entry.getValue();
            lines.add(Component.translatable("create_faults.assay.trace", Minerals.name(entry.getKey()), entry.getValue())
                .withStyle(ChatFormatting.YELLOW));
        }
        if (inert > 0) lines.add(Component.translatable("create_faults.assay.inert", inert).withStyle(ChatFormatting.DARK_GRAY));
        if (!traces.isEmpty()) StockEffects.of(stack).describe(lines);
        int burn = MixtureFuel.ticks(stack);
        if (burn > 0) lines.add(Component.translatable("create_faults.assay.burn", burn).withStyle(ChatFormatting.GOLD));
        if (burn > 0) dev.createfaults.furnace.FuelEffect.describe(stack, burn, lines);
        if (MixtureSmelting.canSmeltIron(stack))
            lines.add(Component.translatable("create_faults.assay.smelt").withStyle(ChatFormatting.DARK_AQUA));
        if ((Minerals.isUnit(stack) || Minerals.form(stack) == Minerals.Form.PLATE) && purity > 0
            && traces.values().stream().anyMatch(n -> n >= dev.createfaults.api.Mixtures.MIN_SHARE))
            lines.add(Component.translatable("create_faults.assay.crafting").withStyle(ChatFormatting.DARK_AQUA));
        if (!event.getFlags().isAdvanced()) return;
        for (var id : traces.keySet()) {
            if (ByproductIngredient.accepts(id, stack))
                lines.add(Component.translatable(IRON.equals(id) ? "create_faults.assay.use_iron" : "create_faults.assay.use_redstone")
                    .withStyle(ChatFormatting.DARK_AQUA));
            else if (ByproductIngredient.plate(id).test(stack))
                lines.add(Component.translatable("create_faults.assay.use_plate", Minerals.name(id))
                    .withStyle(ChatFormatting.DARK_AQUA));
        }
    }
}
