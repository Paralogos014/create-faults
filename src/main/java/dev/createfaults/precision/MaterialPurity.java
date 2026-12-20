package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

import java.util.EnumMap;
import java.util.List;

/** Per-stack material composition. Untagged legacy stock behaves like the middle natural grade. */
@EventBusSubscriber(modid = CreateFaults.ID)
public final class MaterialPurity {
    public static final String KEY = "CreateFaultsPurity";
    public static final int DEFAULT = 60;

    private MaterialPurity() {}

    enum Family {
        IRON, GOLD, COPPER, ZINC, ANDESITE, ANDESITE_ALLOY, BRASS, WOOD,
        DIAMOND, EMERALD, LAPIS, REDSTONE, COAL, QUARTZ, NETHERITE;

        int target() { return this == WOOD || this == BRASS ? 70 : 100; }

        boolean accepts(Family source) {
            return this == source
                || this == BRASS && (source == COPPER || source == ZINC)
                || this == NETHERITE && source == GOLD
                || this == ANDESITE_ALLOY && (source == ANDESITE || source == IRON || source == ZINC);
        }
    }

    static Family family(Item item) {
        var id = BuiltInRegistries.ITEM.getKey(item);
        if (id == null) return null;
        if (id.getNamespace().equals(CreateFaults.ID)) {
            return switch (id.getPath()) {
                case "bearing_blank", "precision_bushing" -> Family.COPPER;
                default -> null;
            };
        }
        if (id.getNamespace().equals("create")) {
            return switch (id.getPath()) {
                case "crushed_raw_iron", "iron_sheet" -> Family.IRON;
                case "crushed_raw_gold", "golden_sheet" -> Family.GOLD;
                case "crushed_raw_copper", "copper_nugget", "copper_sheet" -> Family.COPPER;
                case "zinc_ore", "deepslate_zinc_ore", "raw_zinc", "raw_zinc_block", "crushed_raw_zinc",
                     "zinc_ingot", "zinc_nugget", "zinc_block" -> Family.ZINC;
                case "andesite_alloy", "andesite_alloy_block" -> Family.ANDESITE_ALLOY;
                case "brass_ingot", "brass_nugget", "brass_sheet", "brass_block" -> Family.BRASS;
                default -> null;
            };
        }
        // Resolve wood tags at use time so data-pack reloads and other wood sets are respected.
        var holder = BuiltInRegistries.ITEM.wrapAsHolder(item);
        if (holder.is(ItemTags.LOGS) || holder.is(ItemTags.PLANKS)) return Family.WOOD;
        if (!id.getNamespace().equals("minecraft")) return null;
        return switch (id.getPath()) {
            case "iron_ore", "deepslate_iron_ore", "raw_iron", "raw_iron_block", "iron_ingot",
                 "iron_nugget", "iron_block" -> Family.IRON;
            case "gold_ore", "deepslate_gold_ore", "nether_gold_ore", "raw_gold", "raw_gold_block",
                 "gold_ingot", "gold_nugget", "gold_block" -> Family.GOLD;
            case "copper_ore", "deepslate_copper_ore", "raw_copper", "raw_copper_block",
                 "copper_ingot", "copper_block", "exposed_copper", "weathered_copper", "oxidized_copper",
                 "waxed_copper_block", "waxed_exposed_copper", "waxed_weathered_copper", "waxed_oxidized_copper" -> Family.COPPER;
            case "andesite", "polished_andesite" -> Family.ANDESITE;
            case "diamond_ore", "deepslate_diamond_ore", "diamond", "diamond_block" -> Family.DIAMOND;
            case "emerald_ore", "deepslate_emerald_ore", "emerald", "emerald_block" -> Family.EMERALD;
            case "lapis_ore", "deepslate_lapis_ore", "lapis_lazuli", "lapis_block" -> Family.LAPIS;
            case "redstone_ore", "deepslate_redstone_ore", "redstone", "redstone_block" -> Family.REDSTONE;
            case "coal_ore", "deepslate_coal_ore", "coal", "coal_block" -> Family.COAL;
            case "nether_quartz_ore", "quartz", "quartz_block" -> Family.QUARTZ;
            case "ancient_debris", "netherite_scrap", "netherite_ingot", "netherite_block" -> Family.NETHERITE;
            default -> null;
        };
    }

    private static Family family(ItemStack stack) { return stack.isEmpty() ? null : family(stack.getItem()); }
    public static boolean supports(ItemStack stack) { return family(stack) != null; }
    public static boolean has(ItemStack stack) {
        return !stack.isEmpty() && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).contains(KEY);
    }
    public static int get(ItemStack stack) {
        if (!has(stack)) return DEFAULT;
        var tag = stack.get(DataComponents.CUSTOM_DATA).copyTag();
        return tag.contains(KEY, Tag.TAG_INT) ? Mth.clamp(tag.getInt(KEY), 0, 100) : 0;
    }
    public static int target(ItemStack stack) {
        Family material = family(stack);
        return material == null ? 100 : material.target();
    }

    /** 0..1, with a separate descending branch for materials harmed by excess concentration. */
    public static double score(ItemStack stack) {
        Family material = family(stack);
        if (material == null) return 1;
        int purity = get(stack), target = material.target();
        return purity <= target ? (double) purity / target : (double) (100 - purity) / (100 - target);
    }

    /** Applies only to supported material stacks. Other components and mod data are retained. */
    public static ItemStack set(ItemStack stack, int purity) {
        if (supports(stack))
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt(KEY, Mth.clamp(purity, 0, 100)));
        return stack;
    }

    /** Inputs carry actual consumed counts, not the size of the supplying inventory stacks. */
    public static ItemStack transfer(ItemStack result, List<ItemStack> inputs) {
        if (result == null || result.isEmpty() || inputs.isEmpty()) return result;
        Family output = family(result);
        if (output == null) return result;
        var batches = new EnumMap<Family, long[]>(Family.class);
        boolean marked = false;
        for (ItemStack input : inputs) {
            Family source = family(input);
            if (source == null || !output.accepts(source)) continue;
            marked |= has(input);
            long[] batch = batches.computeIfAbsent(source, ignored -> new long[2]);
            batch[0] += (long) get(input) * input.getCount();
            batch[1] += input.getCount();
        }
        // Untagged inputs still count as 60 when mixed with assayed stock. Purely legacy stacks
        // stay stackable with existing inventory. Alloy quality is limited by its weakest feed.
        if (!marked) return result;
        int purity = 100;
        for (long[] batch : batches.values()) purity = Math.min(purity, (int) (batch[0] / batch[1]));
        return set(result.copy(), purity);
    }

    @SubscribeEvent
    public static void tooltip(ItemTooltipEvent event) {
        var stack = event.getItemStack();
        if (!supports(stack)) return;
        event.getToolTip().add(Component.translatable("create_faults.purity.value", get(stack))
            .withStyle(get(stack) == target(stack) ? ChatFormatting.GREEN : ChatFormatting.AQUA));
        event.getToolTip().add(Component.translatable("create_faults.purity.target", target(stack))
            .withStyle(ChatFormatting.GRAY));
    }
}
