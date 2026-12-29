package dev.createfaults.precision;

import com.mojang.serialization.MapCodec;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.api.Mixtures;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;
import net.neoforged.neoforge.common.crafting.IngredientType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

public final class MixtureSmelting {
    private MixtureSmelting() {}

    private static final DeferredRegister<IngredientType<?>> TYPES =
        DeferredRegister.create(NeoForgeRegistries.Keys.INGREDIENT_TYPES, CreateFaults.ID);
    private static final Supplier<IngredientType<IronInCoal>> TYPE = TYPES.register("iron_in_coal",
        () -> new IngredientType<>(MapCodec.unit(IronInCoal.INSTANCE), StreamCodec.unit(IronInCoal.INSTANCE)));

    public static void register(IEventBus bus) { TYPES.register(bus); }

    private enum IronInCoal implements ICustomIngredient {
        INSTANCE;

        @Override public boolean test(ItemStack stack) { return canSmeltIron(stack); }
        @Override public boolean isSimple() { return false; }
        @Override public IngredientType<?> getType() { return TYPE.get(); }
        @Override public Stream<ItemStack> getItems() {
            return Stream.of(MaterialPurity.set(new ItemStack(Items.COAL), 50, Map.of(Minerals.IRON, 50)));
        }
    }

    /** Coal ore already smelts into coal. Only loose coal gets a new route, never its ingot output. */
    public static boolean canSmeltIron(ItemStack stack) {
        return stack.is(Items.COAL) && MaterialPurity.has(stack) && Mixtures.isFeed(stack) && MaterialPurity.get(stack) > 0
            && Mixtures.share(stack, Minerals.IRON) >= Mixtures.MIN_SHARE;
    }

    /** Gate extraction of the ore's own mineral, leaving unrelated processing recipes alone. */
    public static boolean permitsExtraction(ItemStack input, ItemStack output) {
        if (!MaterialPurity.has(input)) return true;
        var form = Minerals.form(input);
        if (form != Minerals.Form.ORE && form != Minerals.Form.RAW) return true;
        var source = Minerals.family(input.getItem());
        return !source.equals(Minerals.family(output.getItem())) || Mixtures.share(input, source) >= Mixtures.MIN_SHARE;
    }

    /** Create fans apply the static result to whole stacks, furnaces assemble one item at a time. */
    public static ItemStack transfer(ItemStack result, List<ItemStack> inputs) {
        if (!result.is(Items.IRON_INGOT) || inputs.size() != 1) return result;
        var feed = inputs.getFirst();
        if (!canSmeltIron(feed)) return result;
        var traces = new HashMap<>(MaterialPurity.impurities(feed));
        int iron = traces.remove(Minerals.IRON);
        traces.put(Minerals.COAL, MaterialPurity.get(feed));
        return MaterialPurity.set(result.copy(), iron, traces);
    }
}
