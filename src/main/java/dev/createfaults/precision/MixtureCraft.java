package dev.createfaults.precision;

import dev.createfaults.CreateFaults;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.*;
import java.util.function.Supplier;

/** A special crafting recipe, deliberately invisible to global tags and ingredient-only caches. */
public final class MixtureCraft extends CustomRecipe {
    private static final DeferredRegister<RecipeSerializer<?>> TYPES =
        DeferredRegister.create(Registries.RECIPE_SERIALIZER, CreateFaults.ID);
    private static final Supplier<RecipeSerializer<MixtureCraft>> TYPE = TYPES.register("mixture_crafting",
        Serializer::new);

    public static void register(IEventBus bus) { TYPES.register(bus); }
    static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(CreateFaults.ID, "mixture_crafting");
    // The recipe sent over the wire carries the data pack's policy, not a table of generated recipes.
    private static final class Serializer implements RecipeSerializer<MixtureCraft> {
        private static final MapCodec<MixtureCraft> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            Codec.BOOL.optionalFieldOf("automatic", true).forGetter(r -> r.automatic),
            ResourceLocation.CODEC.listOf(0, 4096).optionalFieldOf("exclude_recipes", List.of())
                .forGetter(r -> r.excluded)
        ).apply(i, MixtureCraft::new));
        private static final StreamCodec<RegistryFriendlyByteBuf, MixtureCraft> STREAM = StreamCodec.composite(
            ByteBufCodecs.BOOL, r -> r.automatic,
            ResourceLocation.STREAM_CODEC.apply(ByteBufCodecs.list(4096)), r -> r.excluded, MixtureCraft::new);
        @Override public MapCodec<MixtureCraft> codec() { return CODEC; }
        @Override public StreamCodec<RegistryFriendlyByteBuf, MixtureCraft> streamCodec() { return STREAM; }
    }

    final boolean automatic;
    final List<ResourceLocation> excluded;
    private final MixtureIndex index;
    private final List<ItemStack> inputs;
    private final int width;
    private final ItemStack result;
    private final ResourceLocation sourceRecipe;

    public boolean fromRecipe(ResourceLocation recipe) {
        return index != null && sourceRecipe.equals(recipe);
    }

    private MixtureCraft(boolean automatic, List<ResourceLocation> excluded) {
        super(CraftingBookCategory.MISC);
        this.automatic = automatic;
        this.excluded = List.copyOf(excluded);
        index = null;
        sourceRecipe = null;
        inputs = List.of();
        width = 0;
        result = ItemStack.EMPTY;
    }

    // Only a successful fallback gets an executable recipe. Never mutate or retain a live inventory.
    MixtureCraft(MixtureIndex index, MixtureCraft policy, CraftingInput grid, ResourceLocation sourceRecipe,
                 ItemStack output, int share) {
        super(CraftingBookCategory.MISC);
        this.automatic = policy.automatic;
        this.excluded = policy.excluded;
        this.index = index;
        this.sourceRecipe = sourceRecipe;
        this.width = grid.width();
        var cells = new ArrayList<ItemStack>(grid.size());
        for (int i = 0; i < grid.size(); i++) cells.add(grid.getItem(i).copyWithCount(1));
        this.inputs = List.copyOf(cells);
        this.result = reduced(output, share);
    }

    static ItemStack reduced(ItemStack output, int share) {
        var result = output.copy();
        if (result.isDamageableItem()) {
            int lifetime = (int)((long)result.getMaxDamage() * share / 100);
            result.set(DataComponents.MAX_DAMAGE, Math.max(1, lifetime));
        } else result.setCount(Math.max(1, result.getCount() * share / 100));
        return result;
    }

    private boolean same(CraftingInput grid) {
        if (index == null || !index.valid() || width != grid.width() || inputs.size() != grid.size()) return false;
        for (int i = 0; i < inputs.size(); i++) {
            if (!ItemStack.isSameItemSameComponents(inputs.get(i), grid.getItem(i))) return false;
        }
        return true;
    }

    @Override public boolean matches(CraftingInput grid, Level level) {
        return same(grid) && MixtureIndex.get(level) == index;
    }
    @Override public ItemStack assemble(CraftingInput grid, HolderLookup.Provider registries) {
        return same(grid) ? result.copy() : ItemStack.EMPTY;
    }

    @Override public RecipeSerializer<?> getSerializer() { return TYPE.get(); }
    @Override public boolean canCraftInDimensions(int width, int height) { return width * height > 0; }

    // Audited against the vanilla recipes plus NeoForge overrides. Excludes storage, unpacking,
    // smithing templates, recycling and all code-driven outputs. Recipe and result IDs must agree.
    public static final Set<String> VANILLA = Set.of("""
        activator_rail anvil blast_furnace blue_dye brush bucket campfire cauldron chain clock comparator
        compass copper_bulb copper_door copper_trapdoor crafter crossbow daylight_detector detector_rail
        diamond_axe diamond_boots diamond_chestplate diamond_helmet diamond_hoe diamond_leggings
        diamond_pickaxe diamond_shovel diamond_sword diorite dispenser dropper enchanting_table
        exposed_copper_bulb fire_charge flint_and_steel golden_apple golden_axe golden_boots
        golden_chestplate golden_helmet golden_hoe golden_leggings golden_pickaxe golden_shovel golden_sword
        granite heavy_weighted_pressure_plate hopper iron_axe iron_bars iron_boots iron_chestplate iron_door
        iron_helmet iron_hoe iron_leggings iron_pickaxe iron_shovel iron_sword iron_trapdoor jukebox
        light_weighted_pressure_plate lightning_rod lodestone minecart note_block observer oxidized_copper_bulb
        piston powered_rail rail redstone_lamp redstone_torch repeater shears shield smithing_table soul_torch
        spyglass stonecutter target torch tripwire_hook waxed_copper_bulb waxed_exposed_copper_bulb
        waxed_oxidized_copper_bulb waxed_weathered_copper_bulb weathered_copper_bulb
        """.trim().split("\\s+"));
}
