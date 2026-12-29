package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.AllRecipeTypes;
import com.simibubi.create.content.kinetics.crusher.CrushingWheelControllerBlockEntity;
import com.simibubi.create.content.kinetics.millstone.MillingRecipe;
import com.simibubi.create.content.kinetics.millstone.MillstoneBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.kinetics.press.PressingRecipe;
import com.simibubi.create.content.logistics.depot.DepotBehaviour;
import com.simibubi.create.content.logistics.depot.DepotBlockEntity;
import dev.createfaults.core.PrecisionRules;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.MixtureProcessing;
import dev.createfaults.precision.Precision;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;

import static dev.createfaults.api.Minerals.*;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class MixtureProcessingGameTests {
    private static final BlockPos POS = new BlockPos(3, 2, 3);

    private static ItemStack ironCoal(int iron) {
        return MaterialPurity.set(new ItemStack(Items.COAL), 100 - iron, Map.of(IRON, iron));
    }

    private static ItemStack dustyCoal(int coal) {
        return MaterialPurity.set(new ItemStack(Items.REDSTONE), 100 - coal, Map.of(COAL, coal));
    }

    private static void motor(GameTestHelper h, BlockPos pos, Direction facing, int speed) {
        h.setBlock(pos, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, facing));
        CreativeMotorBlockEntity motor = h.getBlockEntity(pos);
        motor.generatedSpeed.setValue(speed);
    }

    @GameTest(template = "empty")
    public static void pressFallbackChecksTheExactBatchAndKeepsNativePriority(GameTestHelper h) {
        var level = h.getLevel();
        var input = ironCoal(30);
        var recipe = AllRecipeTypes.PRESSING.<SingleRecipeInput, PressingRecipe>find(new SingleRecipeInput(input), level)
            .orElseThrow().value();
        var named = input.copy();
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Batch C"));
        h.assertTrue(MixtureProcessing.isSubstitute(recipe)
            && recipe.matches(new SingleRecipeInput(input.copyWithCount(12)), level)
            && !recipe.matches(new SingleRecipeInput(ironCoal(31)), level)
            && !recipe.matches(new SingleRecipeInput(named), level)
            && !recipe.getIngredients().getFirst().test(ironCoal(29)),
            "A cached pressing recipe matched a different stack or composition");
        var preview = recipe.getResultItem(level.registryAccess());
        MaterialPurity.set(preview, 100);
        h.assertTrue(ItemStack.matches(input, ironCoal(30))
            && MaterialPurity.get(recipe.getResultItem(level.registryAccess())) == 30,
            "Editing a preview mutated the source batch or result template");

        var original = MaterialPurity.set(new ItemStack(Items.COPPER_INGOT), 50, Map.of(IRON, 50));
        var copper = AllRecipeTypes.PRESSING.find(new SingleRecipeInput(original), level).orElseThrow().value();
        h.assertTrue(!MixtureProcessing.isSubstitute(copper)
            && copper.getResultItem(level.registryAccess()).is(AllItems.COPPER_SHEET.asItem()),
            "A carrier's native pressing recipe lost priority");
        var ambiguous = MaterialPurity.set(new ItemStack(Items.COAL), 40, Map.of(IRON, 30, COPPER, 30));
        for (var invalid : List.of(ambiguous, ironCoal(9), new ItemStack(Items.COAL)))
            h.assertTrue(AllRecipeTypes.PRESSING.find(new SingleRecipeInput(invalid), level).isEmpty(),
                "Press accepted an ambiguous, trace or unmarked mixture");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 95)
    public static void poweredDepotPressScoresTheSelectedMetalAndKeepsOtherShares(GameTestHelper h) {
        var press = POS.above(2);
        h.setBlock(POS, AllBlocks.DEPOT.get());
        h.setBlock(press, AllBlocks.MECHANICAL_PRESS.getDefaultState()
            .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        motor(h, press.west(), Direction.EAST, 128);
        h.runAtTickTime(10, () -> {
            var machine = FaultGameTests.behaviour(h, press);
            var state = machine.snapshot();
            state.putInt("version", 2);
            state.putInt("precision", 90);
            machine.restoreSnapshot(state);
            DepotBlockEntity depot = h.getBlockEntity(POS);
            var feed = MaterialPurity.set(new ItemStack(Items.COAL), 62, Map.of(IRON, 20, REDSTONE, 8));
            var inventory = depot.getBehaviour(DepotBehaviour.TYPE).itemHandler;
            h.assertTrue(inventory.insertItem(0, feed.copy(), true).isEmpty()
                && inventory.insertItem(0, feed.copy(), false).isEmpty(), "Depot rejected mixed feed");
        });
        h.runAtTickTime(75, () -> {
            DepotBlockEntity depot = h.getBlockEntity(POS);
            var inventory = depot.getBehaviour(DepotBehaviour.TYPE).itemHandler;
            int count = 0;
            for (int i = 0; i < inventory.getSlots(); i++) {
                var output = inventory.getStackInSlot(i);
                if (output.isEmpty()) continue;
                count += output.getCount();
                h.assertTrue(output.is(AllItems.IRON_SHEET.asItem()) && MaterialPurity.get(output) == 20
                    && MaterialPurity.impurities(output).equals(Map.of(COAL, 62, REDSTONE, 8))
                    && Precision.of(output) == PrecisionRules.manufacture(90, -1, -1, .20, false),
                    "Press changed the composition or scored the carrier instead of its iron");
            }
            h.assertTrue(count == 1, "A single press cycle lost or duplicated feed");
            h.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void millingFallbackRechecksTheBatchAndDropsChanceOutputs(GameTestHelper h) {
        var level = h.getLevel();
        var input = new SingleRecipeInput(dustyCoal(50));
        var mill = AllRecipeTypes.MILLING.<RecipeInput, MillingRecipe>find(input, level).orElseThrow().value();
        h.assertTrue(MixtureProcessing.isSubstitute(mill) && mill.getProcessingDuration() == 100
            && mill.getRollableResults().size() == 1 && mill.matches(input, level)
            && !mill.matches(new SingleRecipeInput(dustyCoal(25)), level),
            "Milling changed the recipe duration, included a byproduct or reused a stale lot");
        var dye = mill.getResultItem(level.registryAccess());
        h.assertTrue(dye.is(Items.BLACK_DYE) && dye.getCount() == 1, "Milling did not scale the primary result");
        // The test pack installs iron ingot -> iron sheet. An original recipe always wins here.
        var iron = MaterialPurity.set(new ItemStack(Items.IRON_INGOT), 50, Map.of(COAL, 50));
        var existing = AllRecipeTypes.MILLING.find(new SingleRecipeInput(iron), level).orElseThrow().value();
        h.assertTrue(!MixtureProcessing.isSubstitute(existing)
            && existing.getResultItem(level.registryAccess()).is(AllItems.IRON_SHEET.asItem()),
            "A substitute overrode the test pack's original milling recipe");
        var coal = AllRecipeTypes.MILLING.find(new SingleRecipeInput(ironCoal(50)), level).orElseThrow().value();
        h.assertTrue(!MixtureProcessing.isSubstitute(coal)
            && coal.getResultItem(level.registryAccess()).getCount() == 2,
            "A fallback changed Create's original coal output");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 110)
    public static void poweredMillstoneRechecksTheSecondLotBeforeConsumption(GameTestHelper h) {
        h.setBlock(POS, AllBlocks.MILLSTONE.get());
        motor(h, POS.below(), Direction.UP, 128);
        h.runAtTickTime(10, () -> {
            var port = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, h.absolutePos(POS), Direction.UP);
            h.assertTrue(port != null && port.insertItem(0, dustyCoal(50), true).isEmpty()
                && port.insertItem(0, dustyCoal(50), false).isEmpty(), "Millstone rejected the coal companion");
        });
        h.runAtTickTime(45, () -> {
            MillstoneBlockEntity mill = h.getBlockEntity(POS);
            h.assertTrue(mill.inputInv.getStackInSlot(0).isEmpty()
                && ItemStack.matches(new ItemStack(Items.BLACK_DYE), mill.outputInv.extractItem(0, 64, false)),
                "Millstone did not produce exactly one black dye");
            var port = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, h.absolutePos(POS), Direction.UP);
            h.assertTrue(port != null && !port.insertItem(0, dustyCoal(9), true).isEmpty(),
                "Cached milling recipe accepted a trace amount of coal");
            var lapis = MaterialPurity.set(new ItemStack(Items.REDSTONE), 50, Map.of(LAPIS, 50));
            h.assertTrue(port.insertItem(0, lapis, false).isEmpty(), "Millstone rejected the next lot");
        });
        h.runAtTickTime(90, () -> {
            MillstoneBlockEntity mill = h.getBlockEntity(POS);
            h.assertTrue(mill.inputInv.getStackInSlot(0).isEmpty()
                && ItemStack.matches(new ItemStack(Items.BLUE_DYE), mill.outputInv.extractItem(0, 64, false)),
                "Millstone reused the previous lot's dye");
            for (int i = 0; i < mill.outputInv.getSlots(); i++)
                h.assertTrue(mill.outputInv.getStackInSlot(i).isEmpty(), "A chance output escaped into milling");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 50)
    public static void crushingWheelsUseTheMillingFallbackForEachUnit(GameTestHelper h) {
        for (var side : List.of(Direction.WEST, Direction.EAST)) {
            var wheel = POS.relative(side);
            h.setBlock(wheel, AllBlocks.CRUSHING_WHEEL.getDefaultState()
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
            motor(h, wheel.north(), Direction.SOUTH, side == Direction.WEST ? -64 : 64);
        }
        h.runAtTickTime(20, () -> {
            CrushingWheelControllerBlockEntity controller = h.getBlockEntity(POS);
            controller.inventory.setStackInSlot(0, dustyCoal(50).copyWithCount(8));
            controller.inventory.remainingTime = 1;
            controller.tick();
            h.assertTrue(controller.inventory.getStackInSlot(0).isEmpty()
                && ItemStack.matches(controller.inventory.getStackInSlot(1), new ItemStack(Items.BLACK_DYE, 8)),
                "Wheels did not process the whole batch through Create's milling fallback");
            for (int i = 2; i < controller.inventory.getSlots(); i++)
                h.assertTrue(controller.inventory.getStackInSlot(i).isEmpty(), "Unexpected crushing byproduct");
            h.succeed();
        });
    }
}
