package dev.createfaults.precision;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.createfaults.CreateFaults;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;
import net.neoforged.neoforge.common.crafting.IngredientType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.function.Supplier;
import java.util.stream.Stream;

/** The same non-simple ingredient is checked by crafting tables, crafters and their client previews. */
public record GradedIngredient(Item item, int minPrecision, int minPurity) implements ICustomIngredient {
    private static final DeferredRegister<IngredientType<?>> TYPES =
        DeferredRegister.create(NeoForgeRegistries.Keys.INGREDIENT_TYPES, CreateFaults.ID);
    private static final Supplier<IngredientType<GradedIngredient>> TYPE = TYPES.register("graded", () ->
        new IngredientType<>(RecordCodecBuilder.mapCodec(instance -> instance.group(
            BuiltInRegistries.ITEM.byNameCodec().fieldOf("item").forGetter(GradedIngredient::item),
            Codec.intRange(0,100).optionalFieldOf("min_precision",0).forGetter(GradedIngredient::minPrecision),
            Codec.intRange(0,100).optionalFieldOf("min_purity",0).forGetter(GradedIngredient::minPurity)
        ).apply(instance,GradedIngredient::new))));

    public static void register(IEventBus bus) { TYPES.register(bus); }
    @Override public boolean test(ItemStack stack) {
        return stack.is(item) && (minPrecision == 0 || Precision.of(stack) >= minPrecision)
            && (minPurity == 0 || MaterialPurity.supports(stack) && MaterialPurity.get(stack) >= minPurity);
    }
    @Override public boolean isSimple() { return false; }
    @Override public IngredientType<?> getType() { return TYPE.get(); }
    @Override public Stream<ItemStack> getItems() {
        var example = new ItemStack(item);
        if (minPrecision > 0) CustomData.update(DataComponents.CUSTOM_DATA,example,
            tag -> tag.putInt("CreateFaultsPrecision", minPrecision));
        if (minPurity > 0) MaterialPurity.set(example, minPurity);
        return Stream.of(example);
    }
}
