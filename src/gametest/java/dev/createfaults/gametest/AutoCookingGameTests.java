package dev.createfaults.gametest;

import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.MixtureIndex;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeCache;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;

import static dev.createfaults.api.Minerals.COAL;
import static dev.createfaults.api.Minerals.EMERALD;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class AutoCookingGameTests {
    // These recipes use a mineral with no other smelting or blasting input in the installed packs.
    private static ItemStack marked(Item item, int share) {
        return MaterialPurity.set(new ItemStack(item), 100 - share, Map.of(EMERALD, share));
    }

    private static SingleRecipeInput feed(int share) {
        return new SingleRecipeInput(marked(Items.REDSTONE, share));
    }

    private static <T extends AbstractCookingRecipe> void verify(GameTestHelper h, RecipeType<T> type, String id,
                                                                Item output, int count, int time) {
        var level = h.getLevel();
        var manager = level.getRecipeManager();
        var registries = level.registryAccess();
        var primary = new SingleRecipeInput(new ItemStack(Items.EMERALD));
        var nativeRecipe = manager.getRecipeFor(type, primary, level).orElseThrow();
        h.assertTrue(nativeRecipe.id().equals(ResourceLocation.parse("mixture_fixture:" + id))
            && nativeRecipe.value().getExperience() == 1 && nativeRecipe.value().getCookingTime() == time
            && ItemStack.matches(nativeRecipe.value().assemble(primary, registries), new ItemStack(output, count)),
            "Missing or changed base cooking recipe " + id);

        var input = feed(50);
        var selected = manager.getRecipeFor(type, input, level).orElseThrow();
        var converted = selected.value();
        var expected = new ItemStack(output, count / 2);
        h.assertTrue(converted.matches(input, level) && converted.getExperience() == 0
            && converted.getCookingTime() == time && ItemStack.matches(converted.assemble(input, registries), expected)
            && ItemStack.matches(nativeRecipe.value().assemble(primary, registries), new ItemStack(output, count)),
            "Wrong cooking time, experience or substitute yield for " + id);

        var smaller = feed(10);
        h.assertTrue(!converted.matches(smaller, level) && converted.assemble(smaller, registries).isEmpty(),
            "Cached cooking recipe still accepted the same item with a different grade");
        var low = manager.getRecipeFor(type, smaller, level, selected).orElseThrow();
        h.assertTrue(ItemStack.matches(low.value().assemble(smaller, registries), new ItemStack(output)),
            "A replacement lot reused the previous yield");
        h.assertTrue(manager.getRecipeFor(type, feed(9), level, low).isEmpty()
            && manager.getRecipeFor(type, feed(100), level).isEmpty()
            && manager.getRecipeFor(type, new SingleRecipeInput(new ItemStack(Items.REDSTONE)), level).isEmpty(),
            "Trace, empty primary or unmarked feed granted a recipe");

        var raw = new SingleRecipeInput(marked(Items.RAW_IRON, 50));
        var ordinary = manager.getRecipeFor(type, raw, level, selected).orElseThrow();
        h.assertTrue(ordinary.id().getNamespace().equals("minecraft")
            && ordinary.value().assemble(raw, registries).is(Items.IRON_INGOT),
            "Ordinary raw iron cooking lost priority");
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void automaticCookingRechecksTheRecipeTypeAndTheActualLot(GameTestHelper h) {
        verify(h, RecipeType.SMELTING, "smelt_emerald", Items.HEART_POTTERY_SHERD, 4, 24);
        verify(h, RecipeType.BLASTING, "blast_emerald", Items.FLOW_POTTERY_SHERD, 6, 13);
        var level = h.getLevel();
        var recipes = level.getRecipeManager();
        var nativeSmoke = recipes.getRecipeFor(RecipeType.SMOKING,
            new SingleRecipeInput(new ItemStack(Items.EMERALD)), level).orElseThrow();
        h.assertTrue(nativeSmoke.id().equals(ResourceLocation.parse("mixture_fixture:smoke_emerald"))
            && recipes.getRecipeFor(RecipeType.SMOKING, feed(50), level).isEmpty(),
            "A valid smoking recipe also accepted mineral substitutes");
        h.succeed();
    }

    private static void tick(GameTestHelper h, AbstractFurnaceBlockEntity furnace, int ticks) {
        for (int i = 0; i < ticks; i++)
            AbstractFurnaceBlockEntity.serverTick(h.getLevel(), furnace.getBlockPos(), furnace.getBlockState(), furnace);
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void bothFurnacesRespectAvailableSpaceAndConsumeOneWholeUnitAtATime(GameTestHelper h) {
        for (boolean blast : List.of(false, true)) {
            var pos = new BlockPos(blast ? 2 : 4, 2, 2);
            h.setBlock(pos, blast ? Blocks.BLAST_FURNACE : Blocks.FURNACE);
            AbstractFurnaceBlockEntity furnace = h.getBlockEntity(pos);
            int duration = blast ? 13 : 24;
            var product = new ItemStack(blast ? Items.FLOW_POTTERY_SHERD : Items.HEART_POTTERY_SHERD, blast ? 3 : 2);
            var lot = feed(50).item();
            furnace.setItem(1, new ItemStack(Items.COAL, 2));
            furnace.setItem(0, feed(9).item());
            tick(h, furnace, duration);
            h.assertTrue(furnace.getItem(1).getCount() == 2 && furnace.getItem(2).isEmpty()
                && ItemStack.matches(furnace.getItem(0), feed(9).item()), "Sub-threshold cooking spent fuel or ore");
            furnace.setItem(0, lot.copyWithCount(2));
            furnace.setItem(2, product.copyWithCount(63));
            tick(h, furnace, duration);
            h.assertTrue(furnace.getItem(0).getCount() == 2 && furnace.getItem(1).getCount() == 2
                && furnace.getItem(2).getCount() == 63, "Furnace split a batch without enough room");
            furnace.removeItemNoUpdate(2);
            tick(h, furnace, duration - 1);
            h.assertTrue(furnace.getItem(0).getCount() == 2 && furnace.getItem(2).isEmpty(),
                "Cooking finished before the base duration");
            tick(h, furnace, 1);
            h.assertTrue(ItemStack.matches(furnace.getItem(0), lot)
                && ItemStack.matches(furnace.getItem(1), new ItemStack(Items.COAL))
                && ItemStack.matches(furnace.getItem(2), product), "First batch changed its cost, duration or yield");
            tick(h, furnace, duration);
            h.assertTrue(furnace.getItem(0).isEmpty() && furnace.getItem(1).getCount() == 1
                && ItemStack.matches(furnace.getItem(2), product.copyWithCount(product.getCount() * 2)),
                "Second batch did not stack its complete reduced yield");
            h.assertTrue(furnace.getRecipesToAwardAndPopExperience(h.getLevel(), furnace.getBlockPos().getCenter())
                .stream().noneMatch(r -> r.value() instanceof AbstractCookingRecipe recipe && recipe.getExperience() > 0),
                "Furnace credited the original recipe's experience for a substitute");
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 35, batch = "stonecutter_reload")
    public static void oneReloadInvalidatesBothCrafterAndCookingResults(GameTestHelper h) {
        var level = h.getLevel();
        var manager = level.getRecipeManager();
        var cache = new RecipeCache(4);
        var fuel = MaterialPurity.set(new ItemStack(Items.IRON_INGOT), 50, Map.of(COAL, 50));
        var grid = CraftingInput.of(1, 2, List.of(fuel, new ItemStack(Items.STICK)));
        var old = cache.get(level, grid).orElseThrow();
        var expected = new ItemStack(Items.TORCH, 2);
        h.assertTrue(cache.get(level, grid).orElseThrow() == old
            && ItemStack.matches(old.value().assemble(grid, level.registryAccess()), expected),
            "Recipe cache did not retain the initial hit");
        var input = feed(50);
        var cooked = manager.getRecipeFor(RecipeType.SMELTING, input, level).orElseThrow().value();
        MixtureIndex.invalidate(manager);
        h.assertTrue(old.value().assemble(grid, level.registryAccess()).isEmpty() && !cooked.matches(input, level)
            && cooked.assemble(input, level.registryAccess()).isEmpty(), "Old result executable after invalidation");
        var rebuilt = cache.get(level, grid).orElseThrow();
        h.assertTrue(rebuilt != old && rebuilt.value().matches(grid, level)
            && ItemStack.matches(rebuilt.value().assemble(grid, level.registryAccess()), expected),
            "Vanilla RecipeCache reused a stale transient recipe on the same manager");
        var newCook = manager.getRecipeFor(RecipeType.SMELTING, input, level).orElseThrow().value();
        h.assertTrue(newCook != cooked && ItemStack.matches(newCook.assemble(input, level.registryAccess()),
            new ItemStack(Items.HEART_POTTERY_SHERD, 2)), "Reload suppressed a valid replacement cooking recipe");
        h.succeed();
    }
}
