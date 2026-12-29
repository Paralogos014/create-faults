package dev.createfaults.furnace;

import dev.createfaults.api.Minerals;
import dev.createfaults.api.Mixtures;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.MixtureFuel;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import static dev.createfaults.api.Minerals.*;

/** One effect for one consumed item. Never inspect the next item to reconstruct a fire. */
public record FuelEffect(Kind kind, int strength) {
    public enum Kind {
        NONE(1), IRON(180), REDSTONE(300), ZINC(60), DIAMOND(1), INSULATION(120);
        final int period;
        Kind(int period) { this.period = period; }
    }

    static final boolean ENABLED = !Boolean.getBoolean("create_faults.disableFuelEffects");
    private static final Set<ResourceLocation> OTHER = Set.of(GOLD, COPPER, QUARTZ, LAPIS, EMERALD, NETHERITE);
    static final FuelEffect NONE = new FuelEffect(Kind.NONE, 0);

    private static Kind kindOf(ResourceLocation mineral) {
        if (IRON.equals(mineral)) return Kind.IRON;
        if (REDSTONE.equals(mineral)) return Kind.REDSTONE;
        if (ZINC.equals(mineral)) return Kind.ZINC;
        if (DIAMOND.equals(mineral)) return Kind.DIAMOND;
        return mineral != null && OTHER.contains(mineral) ? Kind.INSULATION : Kind.NONE;
    }

    public static FuelEffect select(ItemStack stack) {
        if (!ENABLED || !MaterialPurity.hasTraces(stack) || MixtureFuel.ticks(stack) <= 0) return NONE;
        var best = Minerals.family(stack.getItem());
        int points = kindOf(best) == Kind.NONE ? 0 : MaterialPurity.get(stack);
        for (var entry : MaterialPurity.impurities(stack).entrySet()) {
            int n = entry.getValue();
            var id = entry.getKey();
            if (kindOf(id) != Kind.NONE && (n > points || n == points && id.compareTo(best) < 0)) {
                best = id;
                points = n;
            }
        }
        return points < Mixtures.MIN_SHARE ? NONE : new FuelEffect(kindOf(best), Math.min(30, points));
    }

    int budget(int base) {
        return switch (kind) {
            case IRON -> base / 5;
            case ZINC, DIAMOND -> base / 2;
            case INSULATION -> base / 10;
            case REDSTONE -> (int) ((long) base * strength / kind.period);
            case NONE -> 0;
        };
    }

    int finishLimit(int base, int total) {
        return (int) (Math.min(budget(base), (long) total * 3 / 10) * strength / 30);
    }

    public static void describe(ItemStack stack, int ticks, List<Component> lines) {
        var effect = select(stack);
        if (effect.kind != Kind.NONE) {
            lines.add(Component.translatable("create_faults.fire." + effect.kind.name().toLowerCase(Locale.ROOT),
                effect.strength, effect.kind.period).withStyle(ChatFormatting.GOLD));
        }
        if (ticks > 0 && MaterialPurity.share(stack, DIAMOND) > 0)
            lines.add(Component.translatable("create_faults.fire.precious").withStyle(ChatFormatting.RED));
    }
}
