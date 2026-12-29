package dev.createfaults.precision;

import com.simibubi.create.AllDataComponents;
import dev.createfaults.api.Minerals;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Immutable per-mille material offsets and optional whole-unit substitution. Never rerolled on load. */
public record StockEffects(int life, int toughness, ResourceLocation role, int fraction) {
    public static final StockEffects NONE = new StockEffects(0, 0, null, 100);
    private static final String EFFECTS = "CreateFaultsStock";
    public StockEffects {
        if (Math.abs((long) life) > 500 || Math.abs((long) toughness) > 500
            || fraction < 10 || fraction > 100 || (role == null) != (fraction == 100))
            throw new IllegalArgumentException("Invalid manufacturing modifiers");
    }
    public double lifetime() { return (1 + life / 1000d) * fraction / 100d; }
    public double robustness() { return (1 + toughness / 1000d) * fraction / 100d; }

    public static StockEffects of(ItemStack input) {
        if (MaterialPurity.supports(input)) {
            var impurities = MaterialPurity.impurities(input);
            if (Metallurgy.isSteel(input)) {
                impurities = new java.util.HashMap<>(impurities);
                impurities.remove(Minerals.DIAMOND);
                impurities.remove(Minerals.COAL);
            }
            return traces(impurities);
        }
        var data = input.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
        if (!data.contains(EFFECTS)) return NONE;
        var saved = data.copyTag();
        try { return read(saved); }
        catch (IllegalArgumentException badPart) { return NONE; }
    }

    private static StockEffects traces(Map<ResourceLocation,Integer> traces) {
        if (traces.isEmpty()) return NONE;
        int a = 0, b = 0;
        for (var e : traces.entrySet()) {
            var profile = Minerals.profile(e.getKey());
            if (profile == null) continue;
            a += profile.life() * e.getValue();
            b += profile.toughness() * e.getValue();
        }
        return new StockEffects(a, b, null, 100);
    }

    public static StockEffects combine(ItemStack result, List<ItemStack> inputs) {
        long a = 0, b = 0, units = 0;
        ResourceLocation substitute = null;
        int minimum = 100;
        for (var input : inputs) {
            if (input.isEmpty()) continue;
            var role = ByproductIngredient.role(result, input);
            if (role != null) {
                int share = MaterialPurity.impurities(input).get(role);
                if (share < minimum) {
                    minimum = share;
                    substitute = role;
                }
                continue;
            }
            if (substitute != null) continue;
            var effects = of(input);
            if (!MaterialPurity.supports(input) && effects.equals(NONE) && !input.has(AllDataComponents.SEQUENCED_ASSEMBLY)) continue;
            long n = input.getCount();
            a += n * effects.life;
            b += n * effects.toughness;
            units += n;
        }
        if (substitute != null) return new StockEffects(0, 0, substitute, minimum);
        return units == 0 || a == 0 && b == 0 ? NONE :
            new StockEffects((int)Math.round((double)a / units), (int)Math.round((double)b / units), null, 100);
    }

    public void write(CompoundTag parent) {
        if (equals(NONE)) { parent.remove(EFFECTS); return; }
        var tag = new CompoundTag();
        tag.putInt("life", life);
        tag.putInt("toughness", toughness);
        if (role != null) {
            tag.putString("role", role.toString());
            tag.putInt("fraction", fraction);
        }
        parent.put(EFFECTS, tag);
    }

    public static StockEffects read(CompoundTag parent) {
        if (!parent.contains(EFFECTS)) return NONE;
        var tag = parent.getCompound(EFFECTS);
        if (!tag.contains("life", Tag.TAG_INT) || !tag.contains("toughness", Tag.TAG_INT))
            throw new IllegalArgumentException("Malformed stock modifiers");
        int life = tag.getInt("life"), toughness = tag.getInt("toughness");
        if (!tag.contains("role") && !tag.contains("fraction")) return new StockEffects(life, toughness, null, 100);
        var role = ResourceLocation.tryParse(tag.getString("role"));
        if (!tag.contains("fraction", Tag.TAG_INT) || role == null || life != 0 || toughness != 0)
            throw new IllegalArgumentException("Malformed substitute");
        return new StockEffects(0, 0, role, tag.getInt("fraction"));
    }

    private static String percent(int permille) { return String.format(Locale.ROOT, "%+.1f", permille / 10d); }
    public void describe(List<Component> lines) {
        if (role != null) lines.add(Component.translatable("create_faults.assay.substitute",
            Minerals.name(role), fraction).withStyle(ChatFormatting.GOLD));
        else if (life != 0 || toughness != 0) lines.add(Component.translatable("create_faults.assay.effects",
            percent(life), percent(toughness)).withStyle(ChatFormatting.GRAY));
    }
}
