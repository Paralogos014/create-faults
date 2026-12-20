package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllDataComponents;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.belt.behaviour.BeltProcessingBehaviour;
import com.simibubi.create.content.kinetics.belt.behaviour.TransportedItemStackHandlerBehaviour;
import com.simibubi.create.content.kinetics.belt.transport.TransportedItemStack;
import com.simibubi.create.content.kinetics.crafter.MechanicalCrafterBlockEntity;
import com.simibubi.create.content.kinetics.crusher.CrushingWheelControllerBlock;
import com.simibubi.create.content.kinetics.crusher.CrushingWheelControllerBlockEntity;
import com.simibubi.create.content.kinetics.deployer.BeltDeployerCallbacks;
import com.simibubi.create.content.kinetics.deployer.DeployerBlockEntity;
import com.simibubi.create.content.kinetics.millstone.MillstoneBlockEntity;
import com.simibubi.create.content.kinetics.mixer.MechanicalMixerBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.kinetics.press.MechanicalPressBlockEntity;
import com.simibubi.create.content.kinetics.saw.SawBlockEntity;
import com.simibubi.create.content.logistics.depot.DepotBehaviour;
import com.simibubi.create.content.logistics.depot.DepotBlockEntity;
import com.simibubi.create.content.processing.basin.BasinBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.filtering.FilteringBehaviour;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Precision;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class ProcessingPrecisionGameTests {
    private static final BlockPos LOW = new BlockPos(2, 2, 2);
    private static final BlockPos HIGH = new BlockPos(5, 2, 2);

    private static void calibrate(GameTestHelper h, BlockPos pos, int precision) {
        var fault = FaultGameTests.behaviour(h, pos);
        var state = fault.snapshot();
        state.putInt("version", 2);
        state.putInt("precision", precision);
        fault.restoreSnapshot(state);
        h.assertTrue(fault.snapshot().getInt("precision") == precision, "Machine precision fixture lost");
    }

    private static ItemStack ingot() {
        return MaterialPurity.set(new ItemStack(Items.IRON_INGOT), 100);
    }

    private static void motor(GameTestHelper h, BlockPos pos, Direction facing, int speed) {
        h.setBlock(pos, AllBlocks.CREATIVE_MOTOR.getDefaultState()
            .setValue(BlockStateProperties.FACING, facing));
        CreativeMotorBlockEntity motor = h.getBlockEntity(pos);
        motor.generatedSpeed.setValue(speed);
    }

    private static ItemStack pressSheet(GameTestHelper h, BlockPos pos, int precision) {
        calibrate(h, pos, precision);
        MechanicalPressBlockEntity press = h.getBlockEntity(pos);
        var input = new TransportedItemStack(ingot());
        var output = new ArrayList<ItemStack>();
        h.assertTrue(press.tryProcessOnBelt(input, output, true) && output.isEmpty()
            && ItemStack.matches(input.stack, ingot()), "Press simulation changed its inputs or produced items");
        h.assertTrue(press.tryProcessOnBelt(input, output, false) && !output.isEmpty(), "Press did not process iron");
        var sheet = output.getFirst();
        h.assertTrue(sheet.is(AllItems.IRON_SHEET.asItem()) && MaterialPurity.get(sheet) == 100
            && Precision.of(sheet) >= 0, "Iron sheet lost material purity or precision");
        return sheet.copyWithCount(1);
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void pressUsesActualMachineOnBeltsAndLooseItems(GameTestHelper h) {
        h.setBlock(LOW, AllBlocks.MECHANICAL_PRESS.get());
        h.setBlock(HIGH, AllBlocks.MECHANICAL_PRESS.get());
        h.runAtTickTime(5, () -> {
            int low = Precision.of(pressSheet(h, LOW, 5));
            int high = Precision.of(pressSheet(h, HIGH, 90));
            h.assertTrue(high > low, "Both presses returned the same or reversed precision: " + low + ", " + high);
            MechanicalPressBlockEntity press = h.getBlockEntity(HIGH);
            h.assertTrue(press.getPressingBehaviour().getRunningTickSpeed() == 0,
                "High precision caused an unpowered press to advance");
            var pos = h.absolutePos(HIGH.below()).getCenter();
            var entity = new ItemEntity(h.getLevel(), pos.x, pos.y, pos.z, ingot());
            h.assertTrue(press.tryProcessInWorld(entity, false) && entity.getItem().is(AllItems.IRON_SHEET.asItem())
                && Precision.of(entity.getItem()) == high, "Loose and belted iron used different machine precision");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void basinPressAtEqualRpmCompactsFasterWithHigherPrecision(GameTestHelper h) {
        for (var pos : List.of(LOW, HIGH)) {
            h.setBlock(pos, AllBlocks.BASIN.get());
            h.setBlock(pos.above(2), AllBlocks.MECHANICAL_PRESS.getDefaultState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
            motor(h, pos.above(2).west(), Direction.EAST, 128);
        }
        h.runAtTickTime(10, () -> {
            for (var pos : List.of(LOW, HIGH)) {
                calibrate(h, pos.above(2), pos.equals(LOW) ? 5 : 90);
                BasinBlockEntity basin = h.getBlockEntity(pos);
                basin.getInputInventory().setStackInSlot(0, ingot());
                basin.notifyChangeOfContents();
            }
            MechanicalPressBlockEntity low = h.getBlockEntity(LOW.above(2));
            MechanicalPressBlockEntity high = h.getBlockEntity(HIGH.above(2));
            h.assertTrue(low.getSpeed() == high.getSpeed() && Math.abs(low.getSpeed()) == 128
                && low.getPressingBehaviour().getRunningTickSpeed() < high.getPressingBehaviour().getRunningTickSpeed(),
                "Precision must alter the press timer while keeping shaft RPM");
        });
        h.runAtTickTime(90, () -> {
            var a = basinProduct(h, LOW);
            var b = basinProduct(h, HIGH);
            h.assertTrue(a.is(AllItems.IRON_SHEET.asItem()) && b.is(AllItems.IRON_SHEET.asItem())
                && Precision.of(a) >= 0 && Precision.of(a) < Precision.of(b)
                && a.getCount() == 1 && b.getCount() == 1,
                "Basin compacting lost operator precision or rolled a pressing bonus");
            h.succeed();
        });
    }

    private static ItemStack basinProduct(GameTestHelper h, BlockPos pos) {
        BasinBlockEntity basin = h.getBlockEntity(pos);
        return basin.getOutputInventory().getStackInSlot(0);
    }

    @GameTest(template = "empty", timeoutTicks = 150)
    public static void twoPoweredMixersUseOperatorPrecisionAndConsumedMaterials(GameTestHelper h) {
        for (var pos : List.of(LOW, HIGH)) {
            var gear = pos.above(2).south();
            h.setBlock(pos, AllBlocks.BASIN.get());
            h.setBlock(pos.above(2), AllBlocks.MECHANICAL_MIXER.get());
            h.setBlock(gear, AllBlocks.COGWHEEL.getDefaultState()
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
            motor(h, gear.above(), Direction.DOWN, 128);
        }
        var finished = new long[2];
        h.onEachTick(() -> {
            if (h.getTick() <= 10) return;
            if (finished[0] == 0 && !basinProduct(h, LOW).isEmpty()) finished[0] = h.getTick();
            if (finished[1] == 0 && !basinProduct(h, HIGH).isEmpty()) finished[1] = h.getTick();
        });
        h.runAtTickTime(10, () -> {
            for (var pos : List.of(LOW, HIGH)) {
                MechanicalMixerBlockEntity mixer = h.getBlockEntity(pos.above(2));
                h.assertTrue(mixer.getSpeed() != 0, "Mixer at " + pos + " has no drive");
                calibrate(h, pos.above(2), pos.equals(LOW) ? 5 : 90);
                BasinBlockEntity basin = h.getBlockEntity(pos);
                var inventory = basin.getInputInventory();
                inventory.setStackInSlot(0, MaterialPurity.set(new ItemStack(Items.ANDESITE), 90));
                inventory.setStackInSlot(1, MaterialPurity.set(new ItemStack(Items.IRON_NUGGET), 100));
                inventory.setStackInSlot(2, MaterialPurity.set(new ItemStack(Items.IRON_INGOT), 10));
                basin.notifyChangeOfContents();
            }
        });
        h.runAtTickTime(130, () -> {
            var low = alloy(h, LOW);
            var high = alloy(h, HIGH);
            h.assertTrue(Precision.of(low) >= 0 && Precision.of(high) > Precision.of(low),
                "Basin output ignored the actual mixer above it");
            h.assertTrue(finished[1] > 0 && finished[1] < finished[0],
                "Advanced mixer did not finish first: " + finished[0] + ", " + finished[1]);
            h.succeed();
        });
    }

    private static ItemStack alloy(GameTestHelper h, BlockPos pos) {
        BasinBlockEntity basin = h.getBlockEntity(pos);
        var item = basin.getOutputInventory().getStackInSlot(0);
        h.assertTrue(item.is(AllItems.ANDESITE_ALLOY.asItem()) && item.getCount() == 1,
            "Expected exactly one andesite alloy, found " + item);
        h.assertTrue(MaterialPurity.get(item) == 90 && basin.getInputInventory().getStackInSlot(2).is(Items.IRON_INGOT),
            "Mixing counted or consumed unrelated stock");
        return item;
    }

    @GameTest(template = "empty", timeoutTicks = 50)
    public static void poweredMillstonesProcessOneUnitAtMachinePrecision(GameTestHelper h) {
        for (var pos : List.of(LOW, HIGH)) {
            h.setBlock(pos, AllBlocks.MILLSTONE.get());
            motor(h, pos.below(), Direction.UP, 128);
        }
        h.runAtTickTime(10, () -> {
            for (var pos : List.of(LOW, HIGH)) {
                calibrate(h, pos, pos.equals(LOW) ? 5 : 90);
                MillstoneBlockEntity mill = h.getBlockEntity(pos);
                mill.inputInv.setStackInSlot(0, ingot());
            }
        });
        h.runAtTickTime(40, () -> {
            MillstoneBlockEntity low = h.getBlockEntity(LOW);
            MillstoneBlockEntity high = h.getBlockEntity(HIGH);
            h.assertTrue(Math.abs(low.getSpeed()) == 128 && low.getSpeed() == high.getSpeed()
                && high.getProcessingSpeed() > low.getProcessingSpeed(), "Millstone timer or RPM incorrect");
            var a = low.outputInv.getStackInSlot(0);
            var b = high.outputInv.getStackInSlot(0);
            h.assertTrue(a.is(AllItems.IRON_SHEET.asItem()) && b.is(AllItems.IRON_SHEET.asItem())
                && Precision.of(a) >= 0 && Precision.of(b) > Precision.of(a)
                && MaterialPurity.get(a) == 100 && MaterialPurity.get(b) == 100,
                "Milling lost the consumed material or the machine precision");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 50)
    public static void crushingUsesTheLessPreciseWheelOnEitherSide(GameTestHelper h) {
        var center = new BlockPos(3, 3, 3);
        for (var side : List.of(Direction.WEST, Direction.EAST)) {
            var wheel = center.relative(side);
            h.setBlock(wheel, AllBlocks.CRUSHING_WHEEL.getDefaultState()
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
            motor(h, wheel.north(), Direction.SOUTH, side == Direction.WEST ? -64 : 64);
        }
        h.runAtTickTime(20, () -> {
            var state = h.getBlockState(center);
            h.assertTrue(AllBlocks.CRUSHING_WHEEL_CONTROLLER.has(state)
                && state.getValue(CrushingWheelControllerBlock.VALID), "Wheel pair did not create a controller");
            int low = crush(h, center, 5, 5);
            int high = crush(h, center, 90, 90);
            h.assertTrue(low >= 0 && high > low && crush(h, center, 5, 90) == low
                && crush(h, center, 90, 5) == low, "Crushing ignored the lower precision wheel");
            float mixed = remainingCrushingTime(h, center);
            calibrate(h, center.east(), 90);
            h.assertTrue(remainingCrushingTime(h, center) < mixed,
                "Crushing timer ignored the lower precision wheel");
            h.succeed();
        });
    }

    private static float remainingCrushingTime(GameTestHelper h, BlockPos center) {
        CrushingWheelControllerBlockEntity controller = h.getBlockEntity(center);
        controller.inventory.clear();
        controller.inventory.setStackInSlot(0, ingot().copyWithCount(2));
        controller.inventory.remainingTime = 200;
        controller.tick();
        return controller.inventory.remainingTime;
    }

    private static int crush(GameTestHelper h, BlockPos center, int west, int east) {
        calibrate(h, center.west(), west);
        calibrate(h, center.east(), east);
        CrushingWheelControllerBlockEntity controller = h.getBlockEntity(center);
        controller.inventory.clear();
        controller.inventory.setStackInSlot(0, ingot());
        controller.inventory.remainingTime = 1;
        controller.tick();
        var result = controller.inventory.getStackInSlot(1);
        h.assertTrue(result.is(AllItems.IRON_SHEET.asItem()) && MaterialPurity.get(result) == 100,
            "Wheel pair failed to process the milling recipe");
        return Precision.of(result);
    }

    @GameTest(template = "empty", timeoutTicks = 70)
    public static void filledPartsInheritTheSpoutAboveTheirDepot(GameTestHelper h) {
        for (var pos : List.of(LOW, HIGH)) {
            h.setBlock(pos, AllBlocks.DEPOT.get());
            h.setBlock(pos.above(2), AllBlocks.SPOUT.get());
        }
        h.runAtTickTime(5, () -> {
            for (var pos : List.of(LOW, HIGH)) {
                var spout = pos.above(2);
                calibrate(h, spout, pos.equals(LOW) ? 5 : 90);
                var tank = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, h.absolutePos(spout), Direction.UP);
                h.assertTrue(tank != null && tank.fill(new FluidStack(Fluids.WATER, 250),
                    IFluidHandler.FluidAction.EXECUTE) == 250, "Spout did not accept water");
                DepotBlockEntity depot = h.getBlockEntity(pos);
                depot.setHeldItem(ingot());
            }
        });
        h.runAtTickTime(60, () -> {
            DepotBlockEntity low = h.getBlockEntity(LOW);
            DepotBlockEntity high = h.getBlockEntity(HIGH);
            var a = low.getHeldItem();
            var b = high.getHeldItem();
            h.assertTrue(a.is(AllItems.IRON_SHEET.asItem()) && b.is(AllItems.IRON_SHEET.asItem())
                && MaterialPurity.get(a) == 100 && MaterialPurity.get(b) == 100
                && Precision.of(a) >= 0 && Precision.of(b) > Precision.of(a), "Filling lost spout precision or purity");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 45)
    public static void sawUsesItsPrecisionToCutSixShafts(GameTestHelper h) {
        for (var pos : List.of(LOW, HIGH)) {
            var saw = AllBlocks.MECHANICAL_SAW.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP);
            var axis = AllBlocks.MECHANICAL_SAW.get().getRotationAxis(saw);
            var facing = Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE);
            h.setBlock(pos, saw);
            motor(h, pos.relative(facing.getOpposite()), facing, 128);
        }
        h.runAtTickTime(15, () -> {
            int a = cut(h, LOW, 5);
            int b = cut(h, HIGH, 90);
            h.assertTrue(a >= 0 && b > a, "Saw ignored precision when making shafts");
            h.assertTrue(remainingCutTime(h, HIGH) < remainingCutTime(h, LOW), "Saw timer ignored precision");
            h.succeed();
        });
    }

    private static float remainingCutTime(GameTestHelper h, BlockPos pos) {
        SawBlockEntity saw = h.getBlockEntity(pos);
        saw.inventory.clear();
        saw.inventory.setStackInSlot(0, AllItems.ANDESITE_ALLOY.asStack());
        saw.inventory.remainingTime = 200;
        saw.tick();
        return saw.inventory.remainingTime;
    }

    private static int cut(GameTestHelper h, BlockPos pos, int precision) {
        calibrate(h, pos, precision);
        SawBlockEntity saw = h.getBlockEntity(pos);
        // Andesite alloy also has stonecutting recipes. Select the exact output before starting the saw.
        h.assertTrue(saw.getBehaviour(FilteringBehaviour.TYPE).setFilter(AllBlocks.SHAFT.asStack()),
            "Saw refused the shaft output filter");
        saw.inventory.setStackInSlot(0, MaterialPurity.set(AllItems.ANDESITE_ALLOY.asStack(), 100));
        saw.start(saw.inventory.getStackInSlot(0));
        saw.inventory.remainingTime = 1;
        saw.tick();
        var result = saw.inventory.getStackInSlot(1);
        h.assertTrue(result.is(AllBlocks.SHAFT.asItem()) && result.getCount() == 6 && result.isBarVisible(),
            "Cutting recipe changed quantity or lost shaft wear data: " + result);
        return Precision.of(result);
    }

    private static ItemStack pressOnce(GameTestHelper h, BlockPos pos, ItemStack input) {
        MechanicalPressBlockEntity press = h.getBlockEntity(pos);
        var output = new ArrayList<ItemStack>();
        h.assertTrue(press.tryProcessOnBelt(new TransportedItemStack(input), output, false)
            && output.size() == 1 && output.getFirst().getCount() == 1,
            "Sequence press dropped or duplicated an assembly");
        return output.getFirst();
    }

    private static ItemStack reloadPart(GameTestHelper h, ItemStack item, int step) {
        var progress = item.get(AllDataComponents.SEQUENCED_ASSEMBLY);
        h.assertTrue(progress != null && progress.step() == step
            && progress.id().equals(ResourceLocation.parse("create_faults:precision_mechanical_press")),
            "Wrong assembly or step " + step);
        var registries = h.getLevel().registryAccess();
        var restored = ItemStack.parse(registries, item.save(registries)).orElseThrow();
        h.assertTrue(Precision.of(item) >= 0 && Precision.of(restored) == Precision.of(item)
            && ItemStack.matches(restored, item), "Saving lost precision on unfinished assembly step " + step);
        return restored;
    }

    private static ItemStack deploy(GameTestHelper h, BlockPos pos, ItemStack part, ItemStack held) {
        DepotBlockEntity depot = h.getBlockEntity(pos);
        DeployerBlockEntity deployer = h.getBlockEntity(pos.above(2));
        var transported = new TransportedItemStack(part);
        var behaviour = depot.getBehaviour(DepotBehaviour.TYPE);
        behaviour.setCenteredHeldItem(transported);
        deployer.getPlayer().setItemInHand(InteractionHand.MAIN_HAND, held);
        var recipe = deployer.getRecipe(part);
        h.assertTrue(recipe != null, "Deployer did not select sequence recipe for " + held);
        BeltDeployerCallbacks.activate(transported, depot.getBehaviour(TransportedItemStackHandlerBehaviour.TYPE),
            deployer, recipe.value());
        h.assertTrue(deployer.getPlayer().getMainHandItem().isEmpty(), "Deployer kept consumed part");
        var items = behaviour.itemHandler;
        for (int slot = 0; slot < items.getSlots(); slot++) {
            if (items.getStackInSlot(slot).has(AllDataComponents.SEQUENCED_ASSEMBLY)) {
                return items.extractItem(slot, 1, false);
            }
        }
        throw new AssertionError("Deployer did not pass on unfinished assembly");
    }

    @GameTest(template = "empty", timeoutTicks = 110)
    public static void poweredDeployersAdvanceOneStepAtDifferentSpeeds(GameTestHelper h) {
        var press = new BlockPos(3, 2, 5);
        h.setBlock(press, AllBlocks.MECHANICAL_PRESS.get());
        var state = AllBlocks.DEPLOYER.getDefaultState().setValue(BlockStateProperties.FACING, Direction.DOWN);
        var axis = AllBlocks.DEPLOYER.get().getRotationAxis(state);
        var facing = Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE);
        for (var pos : List.of(LOW, HIGH)) {
            h.setBlock(pos, AllBlocks.DEPOT.get());
            // Lock before powering so neither deployer can begin an empty stroke before receiving the part.
            h.setBlock(pos.above(3), Blocks.REDSTONE_BLOCK);
            h.setBlock(pos.above(2), state);
            DeployerBlockEntity deployer = h.getBlockEntity(pos.above(2));
            deployer.redstoneUpdate();
            motor(h, pos.above(2).relative(facing.getOpposite()), facing, 32);
        }
        var finished = new long[2];
        h.runAtTickTime(10, () -> {
            var blank = pressOnce(h, press, new ItemStack(Items.IRON_BLOCK));
            for (var pos : List.of(LOW, HIGH)) {
                calibrate(h, pos.above(2), pos.equals(LOW) ? 5 : 90);
                DeployerBlockEntity deployer = h.getBlockEntity(pos.above(2));
                deployer.getPlayer().setItemInHand(InteractionHand.MAIN_HAND, AllBlocks.ANDESITE_CASING.asStack());
                DepotBlockEntity depot = h.getBlockEntity(pos);
                var part = new TransportedItemStack(blank.copy());
                depot.getBehaviour(DepotBehaviour.TYPE).setCenteredHeldItem(part);
                h.setBlock(pos.above(3), Blocks.AIR);
                deployer.redstoneUpdate();
                var handler = depot.getBehaviour(TransportedItemStackHandlerBehaviour.TYPE);
                part.locked = BeltDeployerCallbacks.onItemReceived(part, handler, deployer)
                    == BeltProcessingBehaviour.ProcessingResult.HOLD;
                var start = deployer.saveWithoutMetadata(h.getLevel().registryAccess());
                h.assertTrue(part.locked && start.getInt("Timer") == 1000 && Math.abs(deployer.getSpeed()) == 32,
                    "Deployer did not start at the same phase and RPM: " + start.getInt("Timer") + ", " + deployer.getSpeed());
            }
        });
        h.onEachTick(() -> {
            if (h.getTick() <= 10) return;
            for (int i = 0; i < finished.length; i++) {
                if (finished[i] != 0) continue;
                DepotBlockEntity depot = h.getBlockEntity(i == 0 ? LOW : HIGH);
                var step = depot.getHeldItem().get(AllDataComponents.SEQUENCED_ASSEMBLY);
                if (step != null && step.step() == 2) finished[i] = h.getTick();
            }
        });
        h.runAtTickTime(95, () -> {
            h.assertTrue(finished[1] > 0 && finished[1] < finished[0],
                "Advanced deployer did not finish first: " + finished[0] + ", " + finished[1]);
            for (var pos : List.of(LOW, HIGH)) {
                DeployerBlockEntity deployer = h.getBlockEntity(pos.above(2));
                DepotBlockEntity depot = h.getBlockEntity(pos);
                h.assertTrue(Math.abs(deployer.getSpeed()) == 32, "Deployer changed shaft RPM");
                h.assertTrue(deployer.getPlayer().getMainHandItem().isEmpty()
                    && depot.getHeldItem().getCount() == 1, "Deployer consumed or produced the wrong quantity");
                reloadPart(h, depot.getHeldItem(), 2);
            }
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void precisionPressSequenceSurvivesMachineChangesAndItemSaves(GameTestHelper h) {
        var first = new BlockPos(2, 2, 5);
        var last = new BlockPos(5, 2, 5);
        h.setBlock(first, AllBlocks.MECHANICAL_PRESS.get());
        h.setBlock(last, AllBlocks.MECHANICAL_PRESS.get());
        for (var pos : List.of(LOW, HIGH)) {
            h.setBlock(pos, AllBlocks.DEPOT.get());
            h.setBlock(pos.above(2), AllBlocks.DEPLOYER.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.DOWN));
        }
        h.runAtTickTime(10, () -> {
            calibrate(h, first, 5);
            calibrate(h, last, 90);
            calibrate(h, LOW.above(2), 5);
            calibrate(h, HIGH.above(2), 90);
            var metal = MaterialPurity.set(new ItemStack(Items.IRON_BLOCK), 100);
            var rough = reloadPart(h, pressOnce(h, first, metal), 1);
            var basic = reloadPart(h, deploy(h, LOW, rough.copy(), AllBlocks.ANDESITE_CASING.asStack()), 2);
            var fine = reloadPart(h, deploy(h, HIGH, rough, AllBlocks.ANDESITE_CASING.asStack()), 2);
            h.assertTrue(Precision.of(fine) > Precision.of(basic), "Sequence ignored deployer precision");
            var control = reloadPart(h, deploy(h, LOW, basic, AllItems.PRECISION_MECHANISM.asStack()), 3);
            var assembled = reloadPart(h, deploy(h, LOW, fine, AllItems.PRECISION_MECHANISM.asStack()), 3);
            h.assertTrue(Precision.of(assembled) > Precision.of(control),
                "Moving both parts to the same deployer erased the precision of the previous step");
            var result = pressOnce(h, last, assembled);
            var state = MachineItems.snapshot(result);
            h.assertTrue(result.is(AllBlocks.MECHANICAL_PRESS.asItem()) && FaultBehaviour.validSnapshot(state)
                && state.getString("process").equals("create_faults:precision")
                && state.getInt("precision") == Precision.of(result) && Precision.of(result) > Precision.of(control),
                "Final press did not use its precision and manufacturing profile: " + state);
            var custom = result.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY);
            h.assertTrue(!result.has(AllDataComponents.SEQUENCED_ASSEMBLY)
                && !custom.contains(MachineItems.INHERITANCE) && !custom.contains("CreateFaultsPrecision"),
                "Finished press retained temporary assembly data");
            h.succeed();
        });
    }

    private static void buildCrafter(GameTestHelper h, BlockPos pos) {
        h.setBlock(pos.above(), Blocks.BARREL);
        h.setBlock(pos, AllBlocks.MECHANICAL_CRAFTER.getDefaultState()
            .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
        var gear = pos.south();
        h.setBlock(gear, AllBlocks.COGWHEEL.getDefaultState()
            .setValue(BlockStateProperties.AXIS, Direction.Axis.X));
        motor(h, gear.west(), Direction.EAST, 128);
    }

    private static void feed(GameTestHelper h, BlockPos pos, int precision, ItemStack part) {
        calibrate(h, pos, precision);
        MechanicalCrafterBlockEntity crafter = h.getBlockEntity(pos);
        h.assertTrue(crafter.getSpeed() != 0 && crafter.getTargetDirection() == Direction.UP,
            "Mechanical crafter is unpowered or misaligned");
        h.assertTrue(crafter.getInventory().insertItem(0, part.copy(), false).isEmpty(),
            "Mechanical crafter refused its part");
    }

    private static ItemStack product(GameTestHelper h, BlockPos pos) {
        BarrelBlockEntity barrel = h.getBlockEntity(pos.above());
        var item = barrel.getItem(0);
        h.assertTrue(item.is(AllBlocks.MECHANICAL_PRESS.asItem()) && item.getCount() == 1,
            "Expected one finished machine in barrel above " + pos + ", found " + item);
        return item;
    }

    @GameTest(template = "empty", timeoutTicks = 120)
    public static void poweredCraftersImproveSameRecipeWithoutAffectingHandCrafting(GameTestHelper h) {
        buildCrafter(h, LOW);
        buildCrafter(h, HIGH);
        var press = new BlockPos(3, 2, 5);
        h.setBlock(press, AllBlocks.MECHANICAL_PRESS.get());
        h.runAtTickTime(10, () -> {
            var sheet = pressSheet(h, press, 90);
            var id = ResourceLocation.parse("create_faults_crafting:precision_terminal");
            var recipe = (CraftingRecipe) h.getLevel().getRecipeManager().byKey(id).orElseThrow().value();
            var input = CraftingInput.of(1, 1, List.of(sheet));
            int hand = Precision.of(recipe.assemble(input, h.getLevel().registryAccess()));
            feed(h, LOW, 5, sheet);
            feed(h, HIGH, 90, sheet);
            MechanicalCrafterBlockEntity slow = h.getBlockEntity(LOW);
            MechanicalCrafterBlockEntity fast = h.getBlockEntity(HIGH);
            h.assertTrue(Math.abs(slow.getSpeed()) == 128 && slow.getSpeed() == fast.getSpeed()
                && slow.getCountDownSpeed() < fast.getCountDownSpeed(), "Crafter timer or RPM incorrect");
            h.runAtTickTime(90, () -> {
                var low = product(h, LOW);
                var high = product(h, HIGH);
                int a = Precision.of(low), b = Precision.of(high);
                h.assertTrue(hand >= 0 && a > hand && b > a,
                    "Expected increasing precision for hand, basic and advanced crafters: " + hand + ", " + a + ", " + b);
                var basic = MachineItems.snapshot(low);
                var advanced = MachineItems.snapshot(high);
                h.assertTrue(advanced.getDouble("maximum") > basic.getDouble("maximum")
                    && advanced.getDouble("robustness") > basic.getDouble("robustness"),
                    "A more precise machine did not gain service life and robustness");
                h.assertTrue(Precision.of(recipe.assemble(input, h.getLevel().registryAccess())) == hand,
                    "Crafter context leaked into a later hand craft");
                h.succeed();
            });
        });
    }
}
