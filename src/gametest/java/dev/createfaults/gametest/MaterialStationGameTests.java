package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.CreateFaults;
import net.minecraft.world.item.component.CustomData;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Precision;
import dev.createfaults.workstation.MaterialStationEntity;
import dev.createfaults.workstation.Workstations;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import java.util.List;
import java.util.UUID;

import static dev.createfaults.gametest.FaultGameTests.*;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class MaterialStationGameTests {
    private static IItemHandler place(GameTestHelper h, boolean blend) {
        h.setBlock(MACHINE, blend ? Workstations.BLENDER.get() : Workstations.PURIFIER.get());
        var inventory = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, h.absolutePos(MACHINE), Direction.NORTH);
        h.assertTrue(inventory != null && inventory.getSlots() == (blend ? 4 : 2), "Station item ports not registered");
        return inventory;
    }

    private static void drive(GameTestHelper h) {
        h.setBlock(MACHINE.below(), AllBlocks.CREATIVE_MOTOR.getDefaultState()
            .setValue(BlockStateProperties.FACING, Direction.UP));
        CreativeMotorBlockEntity motor = h.getBlockEntity(MACHINE.below());
        motor.generatedSpeed.setValue(128);
    }

    private static ItemStack material(int purity) {
        return MaterialPurity.set(new ItemStack(Items.OAK_LOG), purity);
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void stationsHaveWorkingRecipesAndWearPreservingLoot(GameTestHelper h) {
        for (boolean blend : List.of(false, true)) {
            String id = blend ? "blender" : "purifier";
            var recipe = (CraftingRecipe) h.getLevel().getRecipeManager()
                .byKey(ResourceLocation.parse("create_faults:" + id)).orElseThrow().value();
            var metal = new ItemStack(blend ? Items.IRON_INGOT : Items.COPPER_INGOT);
            var cog = AllBlocks.COGWHEEL.asStack();
            var top = blend ? cog : metal;
            var middle = blend ? metal : cog;
            var seat = CreateFaults.BUSHING.toStack();
            var input = CraftingInput.of(3, 3, List.of(top, AllBlocks.SHAFT.asStack(), top,
                middle, AllBlocks.ANDESITE_CASING.asStack(), middle, seat,
                AllItems.ANDESITE_ALLOY.asStack(), ItemStack.EMPTY));
            h.assertTrue(!recipe.matches(input,h.getLevel()), "Ungraded stock unlocked "+id);
            CustomData.update(DataComponents.CUSTOM_DATA, seat, tag -> tag.putInt("CreateFaultsPrecision",72));
            h.assertTrue(!recipe.matches(input,h.getLevel()), "Coarse bushing unlocked "+id);
            CustomData.update(DataComponents.CUSTOM_DATA, seat, tag -> tag.putInt("CreateFaultsPrecision",73));
            MaterialPurity.set(metal,49);
            h.assertTrue(!recipe.matches(input,h.getLevel()), "Impure stock unlocked "+id);
            MaterialPurity.set(metal,50);
            h.assertTrue(recipe.matches(input, h.getLevel()), "Survival recipe doesn't match: " + id);
            var output = recipe.assemble(input, h.getLevel().registryAccess());
            h.assertTrue(Precision.of(output)==70, "Station precision requirement failed: " + Precision.of(output));
            h.assertTrue(FaultBehaviour.validSnapshot(MachineItems.snapshot(output)), "Untracked station craft: " + id);
            place(h, blend);
            var fault = behaviour(h, MACHINE);
            setCondition(h, fault, .42, true);
            var be = h.getBlockEntity(MACHINE);
            var loot = Block.getDrops(be.getBlockState(), h.getLevel(), h.absolutePos(MACHINE), be);
            h.assertTrue(loot.size() == 1 && loot.getFirst().is(output.getItem())
                && MachineItems.snapshot(loot.getFirst()).equals(fault.snapshot()), "Station loot lost state: " + id);
        }
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 150)
    public static void purifierNeedsDriveAndSurvivesJamAndSave(GameTestHelper h) {
        var io = place(h, false);
        var input = MaterialPurity.set(new ItemStack(Items.RAW_IRON), 60);
        h.assertTrue(io.insertItem(0, input, true).isEmpty() && io.getStackInSlot(0).isEmpty(), "Simulation consumed ore");
        h.assertTrue(io.insertItem(0, input, false).isEmpty() && io.extractItem(0, 1, false).isEmpty(), "Input leaked through extractor");
        h.assertTrue(!io.insertItem(1, input, false).isEmpty(), "Inserted ore through output");
        h.runAtTickTime(5, () -> {
            MaterialStationEntity station = h.getBlockEntity(MACHINE);
            h.assertTrue(station.progress() == 0 && station.calculateStressApplied() == 4, "Unpowered purifier ran or omitted load");
            drive(h);
        });
        h.runAtTickTime(12, () -> {
            MaterialStationEntity station = h.getBlockEntity(MACHINE);
            h.assertTrue(station.getSpeed() != 0 && station.progress() > 0, "Purifier did not couple to motor");
            var fault = behaviour(h, MACHINE);
            setCondition(h, fault, .1, true);
            var saved = station.saveWithFullMetadata(h.getLevel().registryAccess());
            var copy = new MaterialStationEntity(station.getBlockPos(), station.getBlockState());
            copy.loadWithComponents(saved, h.getLevel().registryAccess());
            h.assertTrue(copy.progress() == station.progress() && ItemStack.matches(copy.inventory().getStackInSlot(0), input),
                "Station save lost work or ingredients");
            var before = station.progress();
            h.runAfterDelay(8, () -> {
                h.assertTrue(station.progress() == before && station.getSpeed() == 0, "Jammed station continued processing");
                h.assertTrue(fault.repair(), "Purifier repair failed");
            });
        });
        h.succeedWhen(() -> {
            h.assertTrue(!io.getStackInSlot(1).isEmpty(), "Purifier hasn't finished");
            MaterialStationEntity station = h.getBlockEntity(MACHINE);
            int quality = Precision.of(station);
            var result = io.extractItem(1, 1, true);
            h.assertTrue(result.is(Items.RAW_IRON) && MaterialPurity.get(result) == (quality >= 80 ? 80 : quality >= 50 ? 75 : 70)
                && io.getStackInSlot(0).isEmpty(), "Purifier lost ore or applied the wrong grade");
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void oddGradeSumIsConservedByPrecisionBlender(GameTestHelper h) {
        var io = place(h,true);
        io.insertItem(0,material(61),false);
        io.insertItem(1,material(80),false);
        drive(h);
        h.succeedWhen(() -> {
            var a = io.extractItem(2,1,true);
            var b = io.extractItem(3,1,true);
            h.assertTrue(!a.isEmpty() && !b.isEmpty() && MaterialPurity.get(a)==70 && MaterialPurity.get(b)==71,
                "Precision blender lost a point on an odd batch");
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void blenderPreservesBothItemsAndNoForeignComponents(GameTestHelper h) {
        var io = place(h, true);
        var first = material(60);
        first.set(DataComponents.CUSTOM_NAME, Component.literal("first lot"));
        h.assertTrue(io.insertItem(0, first, false).isEmpty(), "First lot rejected");
        h.assertTrue(!io.insertItem(1, material(60), false).isEmpty(), "Same purity accepted");
        h.assertTrue(!io.insertItem(1, new ItemStack(Items.RAW_GOLD), false).isEmpty(), "Mixed different materials");
        h.assertTrue(io.insertItem(1, material(80), false).isEmpty(), "Second lot rejected");
        drive(h);
        h.succeedWhen(() -> {
            var a = io.extractItem(2, 1, true);
            var b = io.extractItem(3, 1, true);
            h.assertTrue(!a.isEmpty() && !b.isEmpty(), "Blender hasn't finished");
            h.assertTrue(MaterialPurity.get(a) == 70 && MaterialPurity.get(b) == 70 && a.has(DataComponents.CUSTOM_NAME)
                && !b.has(DataComponents.CUSTOM_NAME), "Wrong proportions or cloned components");
            h.assertTrue(io.getStackInSlot(0).isEmpty() && io.getStackInSlot(1).isEmpty(), "Unconsumed inputs");
        });
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void playerCanLoadAndRecoverUnprocessedLot(GameTestHelper h) {
        var io = place(h, false);
        var player = net.neoforged.neoforge.common.util.FakePlayerFactory.get(h.getLevel(),
            new com.mojang.authlib.GameProfile(UUID.randomUUID(), "StationTest"));
        var pos = h.absolutePos(MACHINE);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.SOUTH, pos, false);
        var lot = material(40);
        player.setItemInHand(InteractionHand.MAIN_HAND, lot.copy());
        h.getBlockState(MACHINE).useItemOn(player.getMainHandItem(), h.getLevel(), player, InteractionHand.MAIN_HAND, hit);
        h.assertTrue(player.getMainHandItem().isEmpty() && ItemStack.matches(io.getStackInSlot(0), lot), "Manual input lost or duplicated");
        player.setShiftKeyDown(true);
        h.getBlockState(MACHINE).useItemOn(ItemStack.EMPTY, h.getLevel(), player, InteractionHand.MAIN_HAND, hit);
        player.setShiftKeyDown(false);
        h.assertTrue(io.getStackInSlot(0).isEmpty() && player.getInventory().items.stream().anyMatch(s -> ItemStack.matches(lot, s)),
            "Cannot recover stalled input");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 180)
    public static void fullOutputCannotPartiallyConsumeSecondBlend(GameTestHelper h) {
        var io = place(h, true);
        io.insertItem(0, material(60), false);
        io.insertItem(1, material(80), false);
        drive(h);
        h.runAtTickTime(55, () -> {
            h.assertTrue(MaterialPurity.get(io.extractItem(2, 1, false)) == 70, "First blend missing");
            h.assertTrue(!io.getStackInSlot(3).isEmpty(), "Second product missing");
            io.insertItem(0, material(40), false);
            io.insertItem(1, material(60), false);
        });
        h.runAtTickTime(115, () -> {
            h.assertTrue(io.getStackInSlot(2).isEmpty() && io.getStackInSlot(0).getCount() == 1
                && io.getStackInSlot(1).getCount() == 1, "Blocked second lane consumed a partial batch");
            h.assertTrue(MaterialPurity.get(io.extractItem(3, 1, false)) == 70, "Blocked batch replaced existing output");
        });
        h.runAtTickTime(120, () -> {
            h.assertTrue(MaterialPurity.get(io.extractItem(2, 1, false)) == 50
                && MaterialPurity.get(io.extractItem(3, 1, false)) == 50, "Unblocking failed to finish the pending batch");
            for (int slot = 0; slot < io.getSlots(); slot++)
                h.assertTrue(io.getStackInSlot(slot).isEmpty(), "Duplicate material after unblocking");
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void wornOutStationReturnsContentsWithoutReturningMachine(GameTestHelper h) {
        h.setBlock(MACHINE.below(), net.minecraft.world.level.block.Blocks.STONE);
        var io = place(h, false);
        var ore = MaterialPurity.set(new ItemStack(Items.RAW_IRON, 3), 45);
        h.assertTrue(io.insertItem(0, ore, false).isEmpty(), "Cannot load scrapping fixture");
        h.runAtTickTime(4, () -> setCondition(h, behaviour(h, MACHINE), 0, false));
        h.runAtTickTime(10, () -> {
            h.assertBlockPresent(net.minecraft.world.level.block.Blocks.AIR, MACHINE);
            h.assertItemEntityNotPresent(Workstations.PURIFIER_ITEM.get());
            h.assertItemEntityCountIs(Items.RAW_IRON, MACHINE, 3, 3);
            h.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 45)
    public static void nativeStationScrapsItsInventoryExactlyOnce(GameTestHelper h) {
        h.setBlock(MACHINE.below(), AllBlocks.MECHANICAL_BEARING.getDefaultState()
            .setValue(BlockStateProperties.FACING, Direction.UP));
        var io = place(h, true);
        h.assertTrue(io.insertItem(0, material(40).copyWithCount(2), false).isEmpty()
            && io.insertItem(1, material(80), false).isEmpty(), "Could not prepare the two batches");
        behaviour(h, MACHINE);
        com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity bearing = h.getBlockEntity(MACHINE.below());
        bearing.assemble();
        var entity = bearing.getMovedContraption();
        h.assertTrue(entity != null, "Could not assemble station");
        h.assertTrue(!entity.getContraption().getStorage().getAllItemStorages().containsKey(BlockPos.ZERO),
            "Station inventory was copied into Create mounted storage");
        h.assertItemEntityNotPresent(Items.OAK_LOG);
        var wear = dev.createfaults.integration.ContraptionWear.of(entity).get(BlockPos.ZERO);
        setCondition(h, wear, 0, false);
        h.runAtTickTime(5, () -> {
            h.assertTrue(entity.getContraption().getBlocks().get(BlockPos.ZERO).state().isAir(), "Station was not removed");
            bearing.disassemble();
            h.assertItemEntityNotPresent(Workstations.BLENDER_ITEM.get());
            h.assertItemEntityCountIs(Items.OAK_LOG, MACHINE, 3, 3);
            var drops = h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(h.absolutePos(MACHINE)).inflate(3),
                item -> item.getItem().is(Items.OAK_LOG));
            h.assertTrue(drops.stream().anyMatch(e -> ItemStack.matches(e.getItem(), material(40).copyWithCount(2)))
                && drops.stream().anyMatch(e -> ItemStack.matches(e.getItem(), material(80))),
                "Moving station changed the composition of its cargo");
            h.succeed();
        });
    }
}
