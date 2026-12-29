package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Locale;

/** Recipes opt in via the finished machine's item tags. Apply once, after substitute resolution. */
public enum MaterialPreferences {
    LOW(Metallurgy.Grade.LOW, 40, 100),
    MEDIUM(Metallurgy.Grade.MEDIUM, 80, 60),
    HIGH(Metallurgy.Grade.HIGH, 140, 20),
    COPPER(Minerals.COPPER, 60, 30),
    REDSTONE(Minerals.REDSTONE, 20, 70),
    GOLD(Minerals.GOLD, 40, 50);

    private final ResourceLocation family;
    private final Metallurgy.Grade steel;
    private final int life, robust;
    private final TagKey<Item> machines = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(
        CreateFaults.ID, "prefers/" + name().toLowerCase(Locale.ROOT)));
    private static final MaterialPreferences[] RULES = values();

    MaterialPreferences(Metallurgy.Grade steel, int life, int robust) {
        this(Minerals.IRON, steel, life, robust);
    }
    MaterialPreferences(ResourceLocation family, int life, int robust) {
        this(family, null, life, robust);
    }
    MaterialPreferences(ResourceLocation family, Metallurgy.Grade steel, int life, int robust) {
        this.family = family;
        this.steel = steel;
        this.life = life;
        this.robust = robust;
    }

    private static MaterialPreferences rule(ItemStack machine) {
        for (var rule : RULES) if (machine.is(rule.machines)) return rule;
        return null;
    }

    public static void describe(ItemStack machine, List<Component> lines) {
        describe(machine, lines, false);
    }

    public static void describe(ItemStack machine, List<Component> lines, boolean advanced) {
        var rule = rule(machine);
        if (rule == null) return;
        lines.add(Component.translatable(rule.steel != null ? "create_faults.pref.steel" : "create_faults.pref.metal",
            rule.steel == null ? Minerals.name(rule.family) : rule.steel.label())
            .withStyle(ChatFormatting.DARK_AQUA));
        if (advanced) lines.add(Component.translatable("create_faults.pref.bonus", rule.life / 10, rule.robust / 10)
            .withStyle(ChatFormatting.GRAY));
    }

    public static StockEffects apply(ItemStack machine, List<ItemStack> inputs) {
        var base = StockEffects.combine(machine, inputs);
        if (base.role() != null) return base;
        var rule = rule(machine);
        long iron = 0, excess = 0, all = 0, matched = 0;
        for (var part : inputs) {
            if (part.isEmpty()) continue;
            var family = Minerals.family(part.getItem());
            if (family == null) continue;
            long n = (long)part.getCount() * (part.is(Items.IRON_NUGGET) || part.is(Items.GOLD_NUGGET)
                ? 1 : part.is(Items.IRON_BLOCK) || part.is(Items.COPPER_BLOCK) || part.is(Items.GOLD_BLOCK)
                    || part.is(Items.REDSTONE_BLOCK) ? 81 : 9);
            var grade = Metallurgy.Grade.NONE;
            if (family.equals(Minerals.IRON)) {
                if (Minerals.form(part) == Minerals.Form.ORE || Minerals.form(part) == Minerals.Form.RAW) continue;
                iron += n;
                grade = Metallurgy.grade(part);
                if (grade == Metallurgy.Grade.EXCESS) excess += n;
            }
            if (rule == null || !rule.family.equals(family)) continue;
            all += n;
            if (rule.steel != null ? grade == rule.steel : MaterialPurity.share(part, family) >= 85) matched += n;
        }
        if (matched == 0 && excess == 0) return base;
        int life = base.life(), robust = base.toughness();
        if (matched > 0) {
            life += Math.round((double)rule.life * matched / all);
            robust += Math.round((double)rule.robust * matched / all);
        }
        if (excess > 0) robust -= Math.round(80d * excess / iron);
        return new StockEffects(Math.clamp(life, -500, 500), Math.clamp(robust, -500, 500), null, 100);
    }
}
