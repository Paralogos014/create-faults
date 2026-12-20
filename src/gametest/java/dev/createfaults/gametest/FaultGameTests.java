package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.fluids.spout.SpoutBlockEntity;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlock;
import com.simibubi.create.content.processing.burner.BlazeBurnerBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("create_faults")
@PrefixGameTestTemplate(false)
public final class FaultGameTests {
    public static final BlockPos MACHINE = new BlockPos(2, 2, 2);

    public static FaultBehaviour behaviour(GameTestHelper helper, BlockPos pos) {
        SmartBlockEntity machine = helper.getBlockEntity(pos);
        FaultBehaviour behaviour = machine.getBehaviour(FaultBehaviour.TYPE);
        helper.assertTrue(behaviour != null && behaviour.ensureState(), "Machine has no fault state");
        return behaviour;
    }

    public static void setCondition(GameTestHelper helper, FaultBehaviour behaviour, double ratio, boolean jammed) {
        CompoundTag tag = new CompoundTag();
        behaviour.write(tag, helper.getLevel().registryAccess(), false);
        CompoundTag state = tag.getCompound(FaultBehaviour.KEY);
        state.putDouble("durability", state.getDouble("maximum") * ratio);
        state.putBoolean("jammed", jammed);
        state.putInt("grace", 0);
        behaviour.read(tag, helper.getLevel().registryAccess(), false);
    }

    private static void drivetrain(GameTestHelper helper) {
        helper.setBlock(1, 2, 2, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, Direction.EAST));
        helper.setBlock(MACHINE, AllBlocks.SHAFT.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.X));
        helper.setBlock(3, 2, 2, AllBlocks.SHAFT.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.X));
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void shaftFaultDisconnectsAndRepairReconnects(GameTestHelper helper) {
        drivetrain(helper);
        helper.runAtTickTime(15, () -> {
            KineticBlockEntity downstream = helper.getBlockEntity(new BlockPos(3, 2, 2));
            helper.assertTrue(downstream.getSpeed() != 0, "Fixture did not rotate");
            setCondition(helper, behaviour(helper, MACHINE), .1, true);
        });
        helper.runAtTickTime(18, () -> {
            KineticBlockEntity downstream = helper.getBlockEntity(new BlockPos(3, 2, 2));
            helper.assertTrue(downstream.getTheoreticalSpeed() == 0, "Fault left downstream powered");
            FaultBehaviour fault = behaviour(helper, MACHINE);
            double remaining = fault.state().durability();
            helper.assertTrue(fault.repair(), "Wrench-equivalent repair failed");
            helper.assertTrue(fault.state().durability() == remaining, "Repair restored service life");
        });
        helper.runAtTickTime(25, () -> {
            KineticBlockEntity downstream = helper.getBlockEntity(new BlockPos(3, 2, 2));
            helper.assertTrue(downstream.getSpeed() != 0, "Repair did not reconnect drivetrain");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void generatorCannotRestartDuringFault(GameTestHelper helper) {
        drivetrain(helper);
        BlockPos motor = new BlockPos(1, 2, 2);
        helper.runAtTickTime(15, () -> setCondition(helper, behaviour(helper, motor), .1, true));
        helper.runAtTickTime(20, () -> {
            KineticBlockEntity generator = helper.getBlockEntity(motor);
            helper.assertTrue(generator.getTheoreticalSpeed() == 0, "Faulty generator restarted");
            helper.assertTrue(behaviour(helper, motor).repair(), "Generator repair failed");
        });
        helper.runAtTickTime(28, () -> {
            KineticBlockEntity downstream = helper.getBlockEntity(MACHINE);
            helper.assertTrue(downstream.getSpeed() != 0, "Repaired generator did not resume output");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void dropsPreserveWearAndDoNotCopyInventory(GameTestHelper helper) {
        helper.setBlock(MACHINE, AllBlocks.MECHANICAL_PRESS.get());
        helper.runAtTickTime(5, () -> {
            FaultBehaviour fault = behaviour(helper, MACHINE);
            setCondition(helper, fault, .35, false);
            var be = helper.getBlockEntity(MACHINE);
            var drops = Block.getDrops(be.getBlockState(), helper.getLevel(), helper.absolutePos(MACHINE), be);
            helper.assertTrue(drops.size() == 1, "Expected one machine drop");
            var data = drops.getFirst().get(DataComponents.BLOCK_ENTITY_DATA);
            helper.assertTrue(data != null && data.copyTag().contains(FaultBehaviour.KEY), "Loot lost wear state");
            helper.assertFalse(data.copyTag().contains("Network"), "Loot copied network state");
            helper.setBlock(MACHINE, Blocks.AIR);
            helper.setBlock(MACHINE, AllBlocks.MECHANICAL_PRESS.get());
            helper.getBlockEntity(MACHINE).loadWithComponents(data.copyTag(), helper.getLevel().registryAccess());
            helper.assertTrue(Math.abs(behaviour(helper, MACHINE).state().ratio() - .35) < 1e-8, "Placement reset wear");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void exhaustedMachineDropsOnlyScrap(GameTestHelper helper) {
        helper.setBlock(2, 1, 2, Blocks.STONE);
        helper.setBlock(MACHINE, AllBlocks.MECHANICAL_PRESS.get());
        helper.runAtTickTime(5, () -> setCondition(helper, behaviour(helper, MACHINE), 0, false));
        helper.runAtTickTime(9, () -> {
            helper.assertBlockPresent(Blocks.AIR, MACHINE);
            helper.assertItemEntityNotPresent(AllBlocks.MECHANICAL_PRESS.asItem());
            helper.assertItemEntityCountIs(Items.IRON_NUGGET, MACHINE, 3, 4);
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void spoutStopsWithoutSkippingFaultAging(GameTestHelper helper) {
        helper.setBlock(MACHINE, AllBlocks.SPOUT.get());
        helper.runAtTickTime(5, () -> {
            SpoutBlockEntity spout = helper.getBlockEntity(MACHINE);
            spout.processingTicks = 15;
            setCondition(helper, behaviour(helper, MACHINE), .1, true);
        });
        helper.runAtTickTime(10, () -> {
            SpoutBlockEntity spout = helper.getBlockEntity(MACHINE);
            helper.assertTrue(spout.processingTicks == 15, "Faulty spout kept processing");
            var fault = behaviour(helper, MACHINE);
            helper.assertTrue(fault.state().ratio() < .1, "Faulty spout stopped natural aging");
            helper.assertTrue(fault.repair(), "Spout repair failed");
        });
        helper.runAtTickTime(16, () -> {
            SpoutBlockEntity spout = helper.getBlockEntity(MACHINE);
            helper.assertTrue(spout.processingTicks < 15, "Repaired spout did not resume");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void burnerFaultStopsHeatAndPreservesFuel(GameTestHelper helper) {
        helper.setBlock(MACHINE, AllBlocks.BLAZE_BURNER.getDefaultState().setValue(BlazeBurnerBlock.HEAT_LEVEL, BlazeBurnerBlock.HeatLevel.KINDLED));
        helper.runAtTickTime(5, () -> {
            BlazeBurnerBlockEntity burner = helper.getBlockEntity(MACHINE);
            var data = burner.saveWithoutMetadata(helper.getLevel().registryAccess());
            data.putInt("fuelLevel", 1);
            data.putInt("burnTimeRemaining", 1000);
            burner.loadWithComponents(data, helper.getLevel().registryAccess());
            setCondition(helper, behaviour(helper, MACHINE), .1, true);
        });
        helper.runAtTickTime(10, () -> {
            BlazeBurnerBlockEntity burner = helper.getBlockEntity(MACHINE);
            helper.assertTrue(burner.getHeatLevelFromBlock() == BlazeBurnerBlock.HeatLevel.SMOULDERING, "Fault did not put burner into idle heat state");
            helper.assertTrue(com.simibubi.create.api.boiler.BoilerHeater.findHeat(helper.getLevel(), helper.absolutePos(MACHINE), burner.getBlockState()) < 0, "Faulty burner still heats boiler");
            var drops = Block.getDrops(burner.getBlockState(), helper.getLevel(), helper.absolutePos(MACHINE), burner);
            helper.assertTrue(drops.size() == 1 && drops.getFirst().is(AllBlocks.BLAZE_BURNER.asItem()), "Fault lost the captured blaze on mining");
            helper.assertTrue(drops.getFirst().get(DataComponents.BLOCK_ENTITY_DATA) != null, "Faulty burner lost wear in its drop");
            helper.assertTrue(burner.getRemainingBurnTime() == 1000, "Faulty burner consumed fuel");
            helper.assertTrue(behaviour(helper, MACHINE).repair(), "Burner repair failed");
            helper.assertTrue(burner.getHeatLevelFromBlock().ordinal() > BlazeBurnerBlock.HeatLevel.SMOULDERING.ordinal(), "Burner heat did not recover");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void precisionRecipeLoadsAndQualityReachesMachine(GameTestHelper helper) {
        var recipe = helper.getLevel().getRecipeManager().byKey(ResourceLocation.fromNamespaceAndPath("create_faults", "precision_mechanical_press"));
        helper.assertTrue(recipe.isPresent(), "Precision assembly recipe did not load");
        var output = recipe.orElseThrow().value().getResultItem(helper.getLevel().registryAccess());
        var data = output.get(DataComponents.BLOCK_ENTITY_DATA);
        helper.assertTrue(data != null, "Precision result lacks manufacturing component");
        helper.setBlock(MACHINE, AllBlocks.MECHANICAL_PRESS.get());
        helper.getBlockEntity(MACHINE).loadWithComponents(data.copyTag(), helper.getLevel().registryAccess());
        var fault = behaviour(helper, MACHINE);
        helper.assertTrue(fault.state().maximum() == 90000 && fault.state().robustness() == 1.5, "Manufacturing quality was not applied");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void encasedShaftDropKeepsWearOnUnderlyingShaft(GameTestHelper helper) {
        helper.setBlock(MACHINE, AllBlocks.ANDESITE_ENCASED_SHAFT.get());
        var fault = behaviour(helper, MACHINE);
        setCondition(helper, fault, .35, false);
        var be = helper.getBlockEntity(MACHINE);
        var drops = Block.getDrops(be.getBlockState(), helper.getLevel(), helper.absolutePos(MACHINE), be);
        var shaft = drops.stream().filter(s -> s.is(AllBlocks.SHAFT.asItem())).findFirst().orElseThrow();
        var data = shaft.get(DataComponents.BLOCK_ENTITY_DATA);
        helper.assertTrue(data != null && data.copyTag().contains(FaultBehaviour.KEY), "Encased shaft lost wear on mining");
        helper.setBlock(MACHINE, Blocks.AIR);
        helper.setBlock(MACHINE, AllBlocks.SHAFT.get());
        var placed = helper.getBlockEntity(MACHINE);
        helper.assertTrue(data.copyTag().getString("id").equals(net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(placed.getType()).toString()), "Drop has the casing's block entity ID");
        placed.loadWithComponents(data.copyTag(), helper.getLevel().registryAccess());
        helper.assertTrue(Math.abs(behaviour(helper, MACHINE).state().ratio() - .35) < 1e-8, "Uncasing refreshed life");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void poweredShaftCapacityReflectsItsOwnWear(GameTestHelper helper) {
        helper.setBlock(MACHINE, AllBlocks.POWERED_SHAFT.get());
        com.simibubi.create.content.kinetics.steamEngine.PoweredShaftBlockEntity shaft = helper.getBlockEntity(MACHINE);
        var fault = behaviour(helper, MACHINE);
        shaft.capacityKey = AllBlocks.STEAM_ENGINE.get();
        shaft.engineEfficiency = 1;
        double full = shaft.calculateAddedStressCapacity();
        helper.assertTrue(full > 0, "Powered shaft fixture has no capacity");
        setCondition(helper, fault, .35, false);
        helper.assertTrue(Math.abs(shaft.calculateAddedStressCapacity() / full - .8) < 1e-6, "Powered shaft override bypassed wear");
        setCondition(helper, fault, .1, true);
        helper.assertTrue(shaft.calculateAddedStressCapacity() == 0, "Faulty powered shaft retains capacity");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void burnerGainsGogglesInformationInterface(GameTestHelper helper) {
        helper.setBlock(MACHINE, AllBlocks.BLAZE_BURNER.getDefaultState().setValue(BlazeBurnerBlock.HEAT_LEVEL, BlazeBurnerBlock.HeatLevel.SMOULDERING));
        behaviour(helper, MACHINE);
        var be = helper.getBlockEntity(MACHINE);
        helper.assertTrue(be instanceof com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation, "Missing added goggles interface");
        var tooltip = new java.util.ArrayList<net.minecraft.network.chat.Component>();
        ((com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation) be).addToGoggleTooltip(tooltip, false);
        helper.assertTrue(tooltip.stream().anyMatch(c -> c.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text && text.getKey().equals("create_faults.goggles.durability")), "Missing durability tooltip");
        helper.succeed();
    }
}
