package dev.createfaults.gametest;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import dev.createfaults.CreateFaults;
import dev.createfaults.core.PrecisionRules;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.ByproductIngredient;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.StockEffects;
import io.netty.buffer.Unpooled;
import net.createmod.catnip.math.Pointing;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.createfaults.api.Minerals.IRON;
import static dev.createfaults.api.Minerals.REDSTONE;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class ByproductGameTests {
    private static final String SECONDARY = "create_faults:byproduct/";
    private static final String ORIGINAL = "create:crafting/kinetics/";

    private static ItemStack ironWithRedstone(int percent) {
        return MaterialPurity.set(new ItemStack(Items.IRON_INGOT), 100 - percent, Map.of(REDSTONE, percent));
    }

    private static CraftingInput clutch(ItemStack feed) {
        return CraftingInput.of(3, 1, List.of(AllBlocks.SHAFT.asStack(), feed, AllBlocks.ANDESITE_CASING.asStack()));
    }

    private static CraftingInput tool(boolean saw, boolean calibrated, ItemStack feed) {
        var edge = saw ? AllItems.IRON_SHEET.asStack() : AllItems.ANDESITE_ALLOY.asStack();
        var empty = ItemStack.EMPTY;
        var seat = calibrated ? CreateFaults.BUSHING.toStack() : empty;
        if (calibrated) CustomData.update(DataComponents.CUSTOM_DATA, seat, t -> t.putInt("CreateFaultsPrecision", 90));
        return CraftingInput.of(3, 3, List.of(empty, edge, empty, edge.copy(), feed, edge.copy(),
            seat, AllBlocks.ANDESITE_CASING.asStack(), empty));
    }

    private static ItemStack craft(GameTestHelper h, String recipeId, CraftingInput grid) {
        var level = h.getLevel();
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level).orElseThrow();
        h.assertTrue(recipe.id().equals(ResourceLocation.parse(recipeId)), "Expected " + recipeId + " got " + recipe.id());
        var output = recipe.value().assemble(grid, level.registryAccess());
        h.assertTrue(FaultBehaviour.validSnapshot(MachineItems.snapshot(output)), "Not a working machine: " + output);
        h.assertTrue(recipe.value().getRemainingItems(grid).stream().allMatch(ItemStack::isEmpty),
            "Secondary feed returned a reusable ingredient");
        return output;
    }

    private static void weaker(GameTestHelper h, ItemStack low, ItemStack ordinary, ResourceLocation role) {
        var actual = MachineItems.snapshot(low);
        var baseline = MachineItems.snapshot(ordinary);
        var stock = StockEffects.read(actual);
        int precision = actual.getInt("precision"), reference = baseline.getInt("precision");
        double maximum = baseline.getDouble("maximum") / PrecisionRules.lifetime(reference)
            * PrecisionRules.lifetime(precision) * .30;
        double toughness = baseline.getDouble("robustness") / PrecisionRules.robustness(reference)
            * PrecisionRules.robustness(precision) * .30;
        h.assertTrue(low.is(ordinary.getItem()) && low.getCount() == ordinary.getCount()
            && role.equals(stock.role()) && stock.fraction() == 30 && precision <= 30
            && StockEffects.read(baseline).equals(StockEffects.NONE) && actual.getInt("scrap_count") == 0
            && Math.abs(actual.getDouble("maximum") - maximum) < 1e-8
            && Math.abs(actual.getDouble("robustness") - toughness) < 1e-10,
            "Secondary mineral did not lower both properties or allowed scrap: " + actual + " vs " + baseline);
        var registries = h.getLevel().registryAccess();
        var restored = ItemStack.parse(registries, low.save(registries)).orElseThrow();
        MachineItems.initialize(restored);
        h.assertTrue(ItemStack.matches(restored, low), "Reload discarded the selected material or recomputed its quality");
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void oneIronLotWorksInTwoRolesWithoutRewritingIt(GameTestHelper h) {
        var lot = ironWithRedstone(30);
        var untouched = lot.copy();
        var primary = craft(h, ORIGINAL + "mechanical_drill", tool(false, false, lot));
        var secondary = craft(h, SECONDARY + "clutch", clutch(lot));
        weaker(h, secondary, craft(h, ORIGINAL + "clutch", clutch(MaterialPurity.set(new ItemStack(Items.REDSTONE), 70))), REDSTONE);
        h.assertTrue(ByproductIngredient.role(primary, lot) == null && REDSTONE.equals(ByproductIngredient.role(secondary, lot)),
            "The same lot must change roles only in a declared recipe slot");
        var gear = AllBlocks.COGWHEEL.asStack();
        var casing = AllBlocks.ANDESITE_CASING.asStack();
        var shift = craft(h, SECONDARY + "gearshift", CraftingInput.of(3, 1, List.of(lot, gear, casing)));
        h.assertTrue(shift.is(AllBlocks.GEARSHIFT.asItem()) && MachineItems.snapshot(shift).getInt("scrap_count") == 0,
            "Gearshift can be scrapped into new minerals");
        var alloy = MaterialPurity.set(AllItems.ANDESITE_ALLOY.asStack(), 70, Map.of(REDSTONE, 30));
        var rods = craft(h, SECONDARY + "gantry_shaft", CraftingInput.of(1, 3, List.of(alloy, lot, alloy.copy())));
        h.assertTrue(rods.is(AllBlocks.GANTRY_SHAFT.asItem()) && rods.getCount() == 8
            && MachineItems.snapshot(rods).getInt("scrap_count") == 0 && ByproductIngredient.role(rods, alloy) == null,
            "A gantry shaft batch duplicated minerals or counted an alloy slot as redstone");
        h.assertTrue(ItemStack.matches(lot, untouched), "Matching or preview mutated the source lot");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void secondaryIronFeedsOnlyTheIngotSlotInFourToolRecipes(GameTestHelper h) {
        var feed = MaterialPurity.set(new ItemStack(Items.COPPER_INGOT), 70, Map.of(IRON, 30));
        for (var saw : List.of(false, true)) for (var calibrated : List.of(false, true)) {
            var name = (calibrated ? "calibrated_" : "") + (saw ? "mechanical_saw" : "mechanical_drill");
            var low = craft(h, SECONDARY + name, tool(saw, calibrated, feed));
            var ordinary = craft(h, (calibrated ? "create_faults:" : ORIGINAL) + name,
                tool(saw, calibrated, MaterialPurity.set(new ItemStack(Items.IRON_INGOT), 70)));
            h.assertTrue(IRON.equals(ByproductIngredient.role(low, feed)), "Wrong iron role for " + name);
            weaker(h, low, ordinary, IRON);
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void byproductIngredientSurvivesSyncAndRejectsTracesBlocksAndParts(GameTestHelper h) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        try {
            var ingredient = new ByproductIngredient(REDSTONE).toVanilla();
            Ingredient.CONTENTS_STREAM_CODEC.encode(buffer, ingredient);
            var synced = Ingredient.CONTENTS_STREAM_CODEC.decode(buffer);
            h.assertTrue(!synced.isSimple() && synced.getItems().length > 0 && synced.test(ironWithRedstone(10))
                && !synced.test(ironWithRedstone(9)) && !synced.test(new ItemStack(Items.IRON_INGOT))
                && !synced.test(new ItemStack(Items.REDSTONE)), "Secondary threshold or original recipe priority failed");
            for (var invalid : List.of(new ItemStack(Items.IRON_NUGGET), new ItemStack(Items.RAW_IRON),
                    new ItemStack(Items.IRON_ORE), new ItemStack(Items.IRON_BLOCK), AllItems.IRON_SHEET.asStack(),
                    CreateFaults.BUSHING.toStack(), AllItems.ANDESITE_ALLOY.asStack())) {
                MaterialPurity.set(invalid, 70, Map.of(REDSTONE, 30));
                h.assertTrue(!synced.test(invalid), "Wrong form accepted for secondary use: " + invalid);
            }
        } finally { buffer.release(); }
        // The same input still compresses as nine iron ingots, never as a redstone block.
        var lot = ironWithRedstone(30);
        var grid = CraftingInput.of(3, 3, java.util.stream.Stream.generate(lot::copy).limit(9).toList());
        var level = h.getLevel();
        var recipe = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, grid, level).orElseThrow();
        h.assertTrue(recipe.value().assemble(grid, level.registryAccess()).is(Items.IRON_BLOCK)
            && !Ingredient.of(Items.REDSTONE).test(lot), "Secondary mineral leaked into vanilla crafting");
        var torch = CraftingInput.of(1, 2, List.of(lot, new ItemStack(Items.STICK)));
        var light = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, torch, level).orElseThrow();
        h.assertTrue(light.value().assemble(torch, level.registryAccess()).is(Items.REDSTONE_TORCH)
            && !Ingredient.of(Items.REDSTONE).test(lot), "Targeted recipe should not change global ingredients");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 35)
    public static void basinRechecksCompositionAndPrefersAvailableRedstoneDust(GameTestHelper h) {
        var pos = new BlockPos(2, 1, 2);
        h.setBlock(pos, AllBlocks.BASIN.get());
        h.runAtTickTime(5, () -> {
            BasinBlockEntity basin = h.getBlockEntity(pos);
            var inv = basin.getInputInventory();
            var manager = h.getLevel().getRecipeManager();
            var sub = manager.byKey(ResourceLocation.parse(SECONDARY + "clutch")).orElseThrow().value();
            var normal = manager.byKey(ResourceLocation.parse(ORIGINAL + "clutch")).orElseThrow().value();
            var feed = ironWithRedstone(30);
            inv.setStackInSlot(0, AllBlocks.SHAFT.asStack());
            inv.setStackInSlot(1, AllBlocks.ANDESITE_CASING.asStack());
            inv.setStackInSlot(2, feed.copy());
            h.assertTrue(BasinRecipe.match(basin, sub), "Secondary recipe missing from basin");
            inv.setStackInSlot(2, new ItemStack(Items.IRON_INGOT));
            h.assertTrue(!BasinRecipe.apply(basin, sub) && !inv.getStackInSlot(0).isEmpty()
                && !inv.getStackInSlot(1).isEmpty(), "Pure iron used after a stale recipe match");
            inv.setStackInSlot(2, feed.copy());
            inv.setStackInSlot(3, new ItemStack(Items.REDSTONE));
            h.assertTrue(BasinRecipe.match(basin, normal) && !BasinRecipe.match(basin, sub)
                && !BasinRecipe.apply(basin, sub) && ItemStack.matches(inv.getStackInSlot(2), feed),
                "Substitution preempted actual redstone");
            inv.setStackInSlot(3, ItemStack.EMPTY);
            h.assertTrue(BasinRecipe.apply(basin, sub) && inv.isEmpty(), "Basin did not consume one lot");
            var expected = craft(h, SECONDARY + "clutch", clutch(feed));
            h.assertTrue(ItemStack.matches(basin.getOutputInventory().getStackInSlot(0), expected),
                "Basin bypassed material penalty");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 35)
    public static void mechanicalAndShiftClickCraftsConsumeExactlyOneWholeLot(GameTestHelper h) {
        var level = h.getLevel();
        var lot = ironWithRedstone(30);
        var expected = craft(h, SECONDARY + "clutch", clutch(lot));
        var grid = new RecipeGridHandler.GroupedItems(lot.copy());
        new RecipeGridHandler.GroupedItems(AllBlocks.ANDESITE_CASING.asStack()).mergeOnto(grid, Pointing.RIGHT);
        new RecipeGridHandler.GroupedItems(AllBlocks.SHAFT.asStack()).mergeOnto(grid, Pointing.UP);
        var auto = RecipeGridHandler.tryToApplyRecipe(level, grid);
        h.assertTrue(auto != null && ItemStack.matches(auto, expected), "Mechanical recipe lost its secondary role");

        var pos = new BlockPos(2, 1, 2);
        h.setBlock(pos, Blocks.CRAFTING_TABLE);
        var player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "MineralTest"));
        var menu = new CraftingMenu(1, player.getInventory(), ContainerLevelAccess.create(level, h.absolutePos(pos)));
        menu.getSlot(1).set(AllBlocks.SHAFT.asStack().copyWithCount(2));
        menu.getSlot(2).set(lot.copyWithCount(3));
        menu.getSlot(3).set(AllBlocks.ANDESITE_CASING.asStack().copyWithCount(2));
        h.assertTrue(ItemStack.matches(menu.getSlot(0).getItem(), expected), "Preview applied secondary costs twice");
        menu.clicked(0, 0, ClickType.QUICK_MOVE, player);
        int crafted = 0;
        for (var item : player.getInventory().items) {
            if (item.isEmpty()) continue;
            h.assertTrue(ItemStack.isSameItemSameComponents(item, expected), "Unexpected refund or changed clutch");
            crafted += item.getCount();
        }
        h.assertTrue(crafted == 2 && menu.getSlot(1).getItem().isEmpty() && menu.getSlot(3).getItem().isEmpty()
            && ItemStack.matches(menu.getSlot(2).getItem(), lot), "One whole ingredient per clutch was not consumed");
        h.succeed();
    }
}
