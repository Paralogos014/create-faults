package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.mixer.MechanicalMixerBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.content.processing.basin.BasinRecipe;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.RoughMixingRecipe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemHandlerHelper;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class RoughMixingGameTests {
    private static final BlockPos POS = new BlockPos(2, 2, 2);
    private static final BlockPos ALT = new BlockPos(5, 2, 2);

    private static BasinBlockEntity setup(GameTestHelper h, BlockPos pos) {
        h.setBlock(pos, AllBlocks.BASIN.get());
        h.setBlock(pos.above(2), AllBlocks.MECHANICAL_MIXER.get());
        var gear = pos.above(2).south();
        h.setBlock(gear, AllBlocks.COGWHEEL.getDefaultState()
            .setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        h.setBlock(gear.above(), AllBlocks.CREATIVE_MOTOR.getDefaultState()
            .setValue(BlockStateProperties.FACING, Direction.DOWN));
        CreativeMotorBlockEntity motor = h.getBlockEntity(gear.above());
        motor.generatedSpeed.setValue(128);
        return h.getBlockEntity(pos);
    }

    private static void calibrate(GameTestHelper h, BlockPos pos, int precision) {
        var fault = FaultGameTests.behaviour(h, pos.above(2));
        var tag = fault.snapshot();
        tag.putInt("version", 2);
        tag.putInt("precision", precision);
        fault.restoreSnapshot(tag);
    }

    private static ItemStack sample(Item item, int purity, String label) {
        var input = MaterialPurity.set(new ItemStack(item), purity);
        input.set(DataComponents.CUSTOM_NAME, Component.literal(label));
        return input;
    }

    private static void add(GameTestHelper h, BasinBlockEntity basin, ItemStack... stacks) {
        for (var stack : stacks) {
            var remainder = ItemHandlerHelper.insertItemStacked(basin.getInputInventory(), stack.copy(), false);
            h.assertTrue(remainder.isEmpty(), "Basin rejected test input " + stack);
        }
        basin.notifyChangeOfContents();
    }

    private static void verify(GameTestHelper h, BasinBlockEntity basin, Item item, int a, int b) {
        var output = basin.getOutputInventory();
        h.assertTrue(basin.getInputInventory().isEmpty(), "Rough mixer failed to consume the pair");
        h.assertTrue(ItemStack.matches(output.extractItem(0, 64, false), sample(item, a, "first"))
            && ItemStack.matches(output.extractItem(1, 64, false), sample(item, b, "second"))
            && output.isEmpty(), "Mixing lost purity, quantity, order or components");
    }

    @GameTest(template = "empty", timeoutTicks = 135)
    public static void roughMixUsesRealMixerAndPreservesBothComponents(GameTestHelper h) {
        var basin = setup(h, POS);
        var other = setup(h, ALT);
        h.runAtTickTime(10, () -> {
            calibrate(h, POS, 50);
            calibrate(h, ALT, 100);
            var first = sample(Items.OAK_LOG, 60, "first");
            var second = sample(Items.OAK_LOG, 80, "second");
            add(h, basin, first, second);
            MechanicalMixerBlockEntity mixer = h.getBlockEntity(POS.above(2));
            var recipe = RoughMixingRecipe.candidate(mixer);
            h.assertTrue(recipe != null && BasinRecipe.match(basin, recipe) && BasinRecipe.match(basin, recipe),
                "Valid pair did not match twice");
            h.assertTrue(ItemStack.matches(first, basin.getInputInventory().getStackInSlot(0))
                && ItemStack.matches(second, basin.getInputInventory().getStackInSlot(1))
                && basin.getOutputInventory().isEmpty(), "Mixing simulation consumed material");
            var brass = AllItems.BRASS_INGOT.asItem();
            add(h, other, sample(brass, 81, "first"), sample(brass, 60, "second"));
        });
        h.runAtTickTime(120, () -> {
            verify(h, basin, Items.OAK_LOG, 66, 74);
            verify(h, other, AllItems.BRASS_INGOT.asItem(), 74, 67);
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 135)
    public static void roughMixRejectsInvalidInputsAndDoesNotStealKnownRecipes(GameTestHelper h) {
        var basin = setup(h, POS);
        var known = setup(h, ALT);
        h.runAtTickTime(10, () -> {
            MechanicalMixerBlockEntity mixer = h.getBlockEntity(POS.above(2));
            var first = sample(Items.OAK_PLANKS, 60, "first");
            var second = sample(Items.OAK_PLANKS, 80, "second");
            var input = basin.getInputInventory();
            add(h, basin, first, second);
            h.assertTrue(RoughMixingRecipe.candidate(mixer) != null, "Planks should qualify");
            for (var wrong : new ItemStack[] { sample(Items.OAK_PLANKS, 60, "second"),
                sample(Items.OAK_PLANKS, 62, "second"), sample(Items.BIRCH_PLANKS, 80, "second"),
                second.copyWithCount(2), ItemStack.EMPTY }) {
                input.setStackInSlot(1, wrong.copy());
                h.assertTrue(RoughMixingRecipe.candidate(mixer) == null, "Accepted invalid second material " + wrong);
            }
            input.setStackInSlot(1, second.copy());
            input.setStackInSlot(2, new ItemStack(Items.PAPER));
            h.assertTrue(RoughMixingRecipe.candidate(mixer) == null, "Ignored third input");
            input.setStackInSlot(2, ItemStack.EMPTY);
            basin.getFilter().setFilter(new ItemStack(Items.IRON_INGOT));
            h.assertTrue(RoughMixingRecipe.candidate(mixer) == null, "Ignored basin output filter");
            basin.getFilter().setFilter(ItemStack.EMPTY);
            basin.inputTank.getCapability().fill(new FluidStack(Fluids.WATER, 250), IFluidHandler.FluidAction.EXECUTE);
            h.assertTrue(RoughMixingRecipe.candidate(mixer) == null, "Ignored fluid input");
            add(h, known, sample(Items.LAPIS_LAZULI, 60, "first"), sample(Items.LAPIS_LAZULI, 80, "second"));
        });
        h.runAtTickTime(120, () -> {
            h.assertTrue(!basin.getInputInventory().isEmpty() && basin.getOutputInventory().isEmpty()
                && !basin.inputTank.isEmpty(), "Invalid inputs were processed");
            h.assertTrue(ItemStack.matches(known.getOutputInventory().getStackInSlot(0),
                new ItemStack(Items.BLUE_DYE, 2)), "Fallback stole a normal mixing recipe");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 195)
    public static void blockedMixAndChangedBatchNeverLoseItems(GameTestHelper h) {
        var basin = setup(h, POS);
        var first = sample(Items.OAK_PLANKS, 60, "first");
        var second = sample(Items.OAK_PLANKS, 80, "second");
        var output = basin.getOutputInventory();
        h.runAtTickTime(10, () -> {
            calibrate(h, POS, 50);
            add(h, basin, first, second);
            MechanicalMixerBlockEntity mixer = h.getBlockEntity(POS.above(2));
            var recipe = RoughMixingRecipe.candidate(mixer);
            h.assertTrue(recipe != null, "Initial pair cannot mix");
            basin.getInputInventory().setStackInSlot(1, sample(Items.OAK_PLANKS, 81, "changed"));
            h.assertTrue(!BasinRecipe.apply(basin, recipe) && output.isEmpty(),
                "Running recipe overwrote a replacement ingredient");
            basin.getInputInventory().setStackInSlot(1, second.copy());
            for (int i = 0; i < output.getSlots() - 1; i++)
                output.setStackInSlot(i, new ItemStack(Items.PAPER, 64));
            h.assertTrue(!BasinRecipe.match(basin, recipe) && !BasinRecipe.apply(basin, recipe),
                "Two results reserved the same output slot");
        });
        h.runAtTickTime(75, () -> {
            h.assertTrue(ItemStack.matches(first, basin.getInputInventory().getStackInSlot(0))
                && ItemStack.matches(second, basin.getInputInventory().getStackInSlot(1))
                && output.getStackInSlot(output.getSlots() - 1).isEmpty(), "Blocked recipe changed a batch");
            for (int i = 0; i < output.getSlots() - 1; i++)
                h.assertTrue(output.extractItem(i, 64, false).getCount() == 64, "Blocked recipe displaced stock");
        });
        h.runAtTickTime(180, () -> {
            verify(h, basin, Items.OAK_PLANKS, 66, 74);
            h.succeed();
        });
    }
}
