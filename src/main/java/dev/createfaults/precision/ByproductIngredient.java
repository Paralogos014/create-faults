package dev.createfaults.precision;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.BuiltInRegistries;
import com.simibubi.create.AllItems;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;
import net.neoforged.neoforge.common.crafting.IngredientType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static dev.createfaults.api.Minerals.*;

/** A non-simple ingredient: recipe displays are examples, matching checks the actual stack. */
public record ByproductIngredient(ResourceLocation mineral, boolean isPlate) implements ICustomIngredient {
    public static final int MIN_SHARE = dev.createfaults.api.Mixtures.MIN_SHARE;
    private static final TagKey<Item> IRON_PLATES = plates("iron"), COPPER_PLATES = plates("copper"), GOLD_PLATES = plates("gold");
    private static TagKey<Item> plates(String metal) {
        return TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c","plates/" + metal));
    }

    private static final Codec<Boolean> FORM = Codec.STRING.comapFlatMap(value -> switch (value) {
        case "unit" -> DataResult.success(false);
        case "plate" -> DataResult.success(true);
        default -> DataResult.error(() -> "Unknown byproduct ingredient form " + value);
    }, plate -> plate ? "plate" : "unit");
    private static final DeferredRegister<IngredientType<?>> TYPES =
        DeferredRegister.create(NeoForgeRegistries.Keys.INGREDIENT_TYPES, CreateFaults.ID);
    private static final Supplier<IngredientType<ByproductIngredient>> TYPE = TYPES.register("byproduct", () ->
        new IngredientType<>(RecordCodecBuilder.mapCodec(instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("mineral").forGetter(ByproductIngredient::mineral),
            FORM.optionalFieldOf("form", false).forGetter(ByproductIngredient::isPlate)
        ).apply(instance, ByproductIngredient::new))));

    public static void register(IEventBus bus) { TYPES.register(bus); }
    public ByproductIngredient(ResourceLocation mineral) { this(mineral, false); }
    public static ByproductIngredient plate(ResourceLocation mineral) { return new ByproductIngredient(mineral, true); }

    private static final ByproductIngredient DUST = new ByproductIngredient(REDSTONE), INGOT = new ByproductIngredient(IRON);
    private static final ByproductIngredient FERROUS = plate(IRON), CUPRIC = plate(COPPER), GOLDEN = plate(GOLD);
    // Distinct shapes keep ordinary plates in the redstone variants and ordinary ingots in
    // the saw's plate variant out of the substitution calculation. Optional mods need no imports.
    private static final Map<ResourceLocation, ByproductIngredient> UNIT_RECIPES = routes(
        Map.of(DUST, "create:clutch create:gearshift create:gantry_shaft aeronautics:adjustable_burner aeronautics:mounted_potato_cannon",
               INGOT, "create:mechanical_drill create:mechanical_saw"));
    private static final Map<ResourceLocation, ByproductIngredient> PLATE_RECIPES = routes(Map.of(
        FERROUS, "create:mechanical_plough create:mechanical_saw create:rope_pulley "
            + "create:elevator_pulley create:fluid_valve aeronautics:adjustable_burner aeronautics:propeller_bearing "
            + "simulated:altitude_sensor simulated:auger_shaft simulated:red_portable_engine simulated:rope_winch "
            + "offroad:wheel_mount offroad:rockcutting_wheel",
        CUPRIC, "create:copper_valve_handle create:hose_pulley aeronautics:mounted_potato_cannon",
        GOLDEN, "create:steam_engine create:weighted_ejector aeronautics:steam_vent"));

    private static Map<ResourceLocation, ByproductIngredient> routes(Map<ByproductIngredient, String> groups) {
        var result = new HashMap<ResourceLocation, ByproductIngredient>();
        groups.forEach((ingredient, ids) -> {
            for (String id : ids.split(" ")) if (result.put(ResourceLocation.parse(id), ingredient) != null)
                throw new IllegalArgumentException("Ambiguous substitution for " + id);
        });
        return Map.copyOf(result);
    }

    public boolean isOriginal(ItemStack stack) {
        if (isPlate) return stack.is(IRON.equals(mineral) ? IRON_PLATES : COPPER.equals(mineral) ? COPPER_PLATES : GOLD_PLATES);
        return stack.is(REDSTONE.equals(mineral) ? Tags.Items.DUSTS_REDSTONE : Tags.Items.INGOTS_IRON);
    }

    public static boolean accepts(ResourceLocation mineral, ItemStack stack) {
        return REDSTONE.equals(mineral) ? DUST.test(stack) : IRON.equals(mineral) && INGOT.test(stack);
    }

    @Nullable
    public static ResourceLocation role(ItemStack result, ItemStack actual) {
        if (!MaterialPurity.has(actual) || result.isEmpty()) return null;
        var form = Minerals.form(actual);
        if (form != Form.PLATE && form != Form.UNIT) return null;
        var recipes = form == Form.PLATE ? PLATE_RECIPES : UNIT_RECIPES;
        var target = recipes.get(BuiltInRegistries.ITEM.getKey(result.getItem()));
        return target != null && target.test(actual) ? target.mineral : null;
    }

    @Override public boolean test(ItemStack stack) {
        if (Minerals.form(stack) != (isPlate ? Form.PLATE : Form.UNIT) || !MaterialPurity.has(stack)
            || stack.hasCraftingRemainingItem() || mineral.equals(Minerals.family(stack.getItem()))) return false;
        if (isPlate ? !(IRON.equals(mineral) || COPPER.equals(mineral) || GOLD.equals(mineral))
                    : !(IRON.equals(mineral) || REDSTONE.equals(mineral))) return false;
        return !isOriginal(stack) && MaterialPurity.get(stack) > 0
            && MaterialPurity.share(stack, mineral) >= MIN_SHARE;
    }
    @Override public boolean isSimple() { return false; }
    @Override public IngredientType<?> getType() { return TYPE.get(); }
    @Override public Stream<ItemStack> getItems() {
        Stream<Item> examples = isPlate
            ? Stream.of(AllItems.IRON_SHEET.asItem(), AllItems.COPPER_SHEET.asItem(), AllItems.GOLDEN_SHEET.asItem())
            : Stream.of(Items.IRON_INGOT, Items.COPPER_INGOT, Items.GOLD_INGOT, AllItems.ZINC_INGOT.asItem(),
                Items.REDSTONE, Items.COAL, Items.LAPIS_LAZULI, Items.QUARTZ, Items.DIAMOND, Items.EMERALD);
        return examples.filter(item -> Minerals.profile(Minerals.family(item)).companions().contains(mineral))
            .map(item -> MaterialPurity.set(new ItemStack(item), 70, Map.of(mineral, 30)))
            .filter(this::test);
    }
}
