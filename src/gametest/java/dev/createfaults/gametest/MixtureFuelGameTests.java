package dev.createfaults.gametest;

import com.simibubi.create.AllItems;
import dev.createfaults.api.Mixtures;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.MixtureFuel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static dev.createfaults.api.Minerals.COAL;
import static dev.createfaults.api.Minerals.IRON;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class MixtureFuelGameTests {
    private static final BlockPos POS = new BlockPos(2, 2, 2);

    private static ItemStack mixed(Item item, int coal) {
        return MaterialPurity.set(new ItemStack(item), 100 - coal, Map.of(COAL, coal));
    }

    private static ItemStack halfIron() { return mixed(Items.RAW_IRON, 50); }

    @GameTest(template = "empty")
    public static void sameOreCanBeSmeltedOrConsumedAsFuel(GameTestHelper h) {
        checkFurnace(h, POS, Blocks.FURNACE, halfIron(), Items.IRON_INGOT, 400);
        checkFurnace(h, POS.east(), Blocks.BLAST_FURNACE, halfIron(), Items.IRON_INGOT, 200);
        checkFurnace(h, POS.west(), Blocks.SMOKER, new ItemStack(Items.POTATO), Items.BAKED_POTATO, 200);
        h.succeed();
    }

    private static void checkFurnace(GameTestHelper h, BlockPos pos, Block block, ItemStack input,
                                     Item product, int ticks) {
        h.setBlock(pos, block);
        AbstractFurnaceBlockEntity furnace = h.getBlockEntity(pos);
        furnace.setItem(0, input.copyWithCount(3));
        furnace.setItem(1, halfIron());
        var level = h.getLevel();
        AbstractFurnaceBlockEntity.serverTick(level, furnace.getBlockPos(), furnace.getBlockState(), furnace);
        h.assertTrue(furnace.getItem(1).isEmpty()
            && furnace.saveWithoutMetadata(level.registryAccess()).getInt("BurnTime") == ticks,
            block + " consumed the wrong number of items or applied the fuel penalty twice");
        // Half-coal iron receives 20% metal heat. Its coal-bearing feed also processes
        // in 75% of the normal time. Smokers receive neither benefit.
        boolean metal = product == Items.IRON_INGOT;
        int heat = metal ? ticks + ticks / 5 : ticks;
        for (int i = 0; i < heat; i++)
            AbstractFurnaceBlockEntity.serverTick(level, furnace.getBlockPos(), furnace.getBlockState(), furnace);
        var out = furnace.getItem(2);
        h.assertTrue(out.is(product) && out.getCount() == (metal ? 3 : 2)
            && (metal ? furnace.getItem(0).isEmpty() : ItemStack.matches(input, furnace.getItem(0)))
            && furnace.saveWithoutMetadata(level.registryAccess()).getInt("BurnTime") == 0,
            block + " finished an incorrect number of recipes per half-coal fuel");
        if (metal)
            h.assertTrue(Math.abs(Mixtures.share(out, IRON) - 75) <= 1
                    && Mixtures.share(out, COAL) + Mixtures.share(out, IRON) == 100,
                "Fuel contaminated or erased the input composition");
    }

    @GameTest(template = "empty", timeoutTicks = 50)
    public static void sideHopperAndCapabilityRespectCoalShare(GameTestHelper h) {
        h.setBlock(POS, Blocks.FURNACE);
        AbstractFurnaceBlockEntity furnace = h.getBlockEntity(POS);
        var side = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, h.absolutePos(POS), Direction.WEST);
        var accepted = halfIron();
        var rejected = mixed(Items.RAW_IRON, 9);
        h.assertTrue(side != null && side.getSlots() == 1 && side.isItemValid(0, accepted)
            && !side.isItemValid(0, rejected) && side.insertItem(0, accepted, true).isEmpty()
            && ItemStack.matches(rejected, side.insertItem(0, rejected, true))
            && furnace.isEmpty() && ItemStack.matches(accepted, halfIron()),
            "Simulated fuel insertion disagreed with slot rules or changed inventory");
        h.setBlock(POS.west(), Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST));
        HopperBlockEntity hopper = h.getBlockEntity(POS.west());
        hopper.setItem(0, rejected.copy());
        hopper.setItem(1, accepted.copy());
        h.startSequence().thenExecuteAfter(18, () -> {
            h.assertTrue(ItemStack.matches(rejected, hopper.getItem(0)) && hopper.getItem(1).isEmpty()
                && furnace.getItem(0).isEmpty() && ItemStack.matches(accepted, furnace.getItem(1)),
                "Side hopper lost or misrouted mixed ore");
        }).thenSucceed();
    }

    @GameTest(template = "empty")
    public static void fuelSlotAcceptsManualChoiceAndQuickMovePrefersSmelting(GameTestHelper h) {
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var menu = new FurnaceMenu(1, player.getInventory());
        h.assertTrue(menu.getSlot(1).mayPlace(halfIron()) && !menu.getSlot(1).mayPlace(mixed(Items.RAW_IRON, 9)),
            "Menu fuel slot rejected a valid mixture or accepted trace coal");
        menu.getSlot(3).set(halfIron());
        menu.quickMoveStack(player, 3);
        h.assertTrue(ItemStack.matches(halfIron(), menu.getSlot(0).getItem()) && !menu.getSlot(1).hasItem()
            && !menu.getSlot(3).hasItem(), "Quick move should prioritize smelting a dual-purpose ore");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void fuelRespectsItemFormThresholdAndRecipeType(GameTestHelper h) {
        for (var item : List.of(Items.RAW_IRON, Items.IRON_INGOT, Items.DEEPSLATE_IRON_ORE,
            Items.DIAMOND, AllItems.CRUSHED_IRON.asItem())) {
            var stack = mixed(item, 50);
            h.assertTrue(MixtureFuel.ticks(stack) == 400 && stack.getBurnTime(RecipeType.SMELTING) == 400
                && stack.getBurnTime(RecipeType.BLASTING) == 400 && stack.getBurnTime(RecipeType.SMOKING) == 400
                && stack.getBurnTime(null) == 0 && stack.getBurnTime(RecipeType.CAMPFIRE_COOKING) == 0,
                "Fuel leaked into automatic cargo scans or missed a furnace type for " + item);
        }
        for (var item : List.of(Items.IRON_NUGGET, Items.IRON_BLOCK, Items.RAW_IRON_BLOCK, AllItems.IRON_SHEET.asItem()))
            h.assertTrue(mixed(item, 50).getBurnTime(RecipeType.SMELTING) == 0, "Unsafe fuel form " + item);
        h.assertTrue(mixed(Items.RAW_IRON, 9).getBurnTime(RecipeType.SMELTING) == 0
            && mixed(Items.RAW_IRON, 100).getBurnTime(RecipeType.SMELTING) == 0
            && mixed(Items.RAW_IRON, 10).getBurnTime(RecipeType.SMELTING) == 16,
            "Coal share threshold or quadratic penalty changed");
        var invalid = halfIron();
        CustomData.update(DataComponents.CUSTOM_DATA, invalid, tag -> tag.putInt(MaterialPurity.KEY, 51));
        var invalidCoal = MaterialPurity.set(new ItemStack(Items.COAL), 50, Map.of(IRON, 50));
        CustomData.update(DataComponents.CUSTOM_DATA, invalidCoal, tag -> tag.putInt(MaterialPurity.KEY, 51));
        h.assertTrue(invalid.getBurnTime(RecipeType.SMELTING) == 0
            && invalidCoal.getBurnTime(RecipeType.SMELTING) == 0, "Impossible shares created fuel");
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void coalCompressionPreservesTheFuelPenalty(GameTestHelper h) {
        var coal = MaterialPurity.set(new ItemStack(Items.COAL), 50, Map.of(IRON, 50));
        var type = RecipeType.SMELTING;
        h.assertTrue(coal.getBurnTime(type) == 400 && coal.getBurnTime(null) == 1600
            && new ItemStack(Items.COAL).getBurnTime(type) == 1600
            && new ItemStack(Items.COAL_BLOCK).getBurnTime(type) == 16000
            && MaterialPurity.set(new ItemStack(Items.COAL), 9).getBurnTime(type) == 0,
            "Native coal did not respect the assay or changed behavior outside furnace recipes");
        var level = h.getLevel();
        var pack = CraftingInput.of(3, 3, Collections.nCopies(9, coal));
        var block = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, pack, level)
            .orElseThrow().value().assemble(pack, level.registryAccess());
        h.assertTrue(block.is(Items.COAL_BLOCK) && block.getBurnTime(type) == 4000,
            "Compression bypassed the coal share penalty");
        var unpack = CraftingInput.of(1, 1, List.of(block));
        var loose = level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING, unpack, level)
            .orElseThrow().value().assemble(unpack, level.registryAccess());
        h.assertTrue(loose.is(Items.COAL) && loose.getCount() == 9 && loose.getBurnTime(type) == 400
            && Mixtures.share(loose, IRON) == 50, "Unpacking reset fuel quality or lost the iron component");
        h.succeed();
    }
}
