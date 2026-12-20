package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.contraptions.ControlledContraptionEntity;
import com.simibubi.create.content.contraptions.Contraption;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.simibubi.create.content.kinetics.belt.BeltBlock;
import com.simibubi.create.content.kinetics.belt.item.BeltConnectorItem;
import dev.createfaults.integration.ContraptionWear;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.createfaults.gametest.FaultGameTests.*;

@GameTestHolder("create_faults")
@PrefixGameTestTemplate(false)
public final class MovementLifecycleGameTests {
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void beltMergeRetainsExistingProtectionWithoutMintingAnotherRepair(GameTestHelper h) {
        h.setBlock(MACHINE, AllBlocks.SHAFT.getDefaultState());
        var f = behaviour(h, MACHINE);
        setCondition(h, f, .3, true);
        h.assertTrue(f.repair(), "Repair fixture failed");
        for (int i = 0; i < 63; i++) f.tickPortable(false, 0);
        var repaired = f.snapshot();
        var peer = repaired.copy(); peer.putInt("grace", 0);
        var merged = dev.createfaults.integration.BeltWear.weaker(repaired, peer);
        h.assertTrue(merged.getInt("grace") == 137 && !merged.getBoolean("jammed"), "Equal lifetime merge erased protection");
        for (int i = 0; i < 10; i++) merged = dev.createfaults.integration.BeltWear.weaker(merged, peer);
        h.assertTrue(merged.getInt("grace") == 137, "Repeated rebuild refreshed protection");
        peer.putBoolean("jammed", true);
        h.assertTrue(dev.createfaults.integration.BeltWear.weaker(merged, peer).getBoolean("jammed"), "Merging cleared an existing fault");
        h.succeed();
    }
    private static void bearing(GameTestHelper h, net.minecraft.world.level.block.state.BlockState actor) {
        h.setBlock(MACHINE.below(), AllBlocks.MECHANICAL_BEARING.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        h.setBlock(MACHINE, actor);
        behaviour(h, MACHINE);
    }
    private static ControlledContraptionEntity assemble(GameTestHelper h) {
        MechanicalBearingBlockEntity bearing = h.getBlockEntity(MACHINE.below());
        bearing.assemble();
        h.assertTrue(bearing.getMovedContraption() != null, "Native assembly failed: " + bearing.getLastAssemblyException());
        return bearing.getMovedContraption();
    }
    @GameTest(template = "empty", timeoutTicks = 120, batch = "native_movement")
    public static void nativeDrillWearsRepairsSavesAndDisassembles(GameTestHelper h) {
        var chunk = h.absolutePos(MACHINE);
        h.getLevel().setChunkForced(chunk.getX() >> 4, chunk.getZ() >> 4, true);
        h.setBlock(MACHINE.below(), AllBlocks.MECHANICAL_BEARING.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        h.setBlock(MACHINE, net.minecraft.world.level.block.Blocks.SLIME_BLOCK);
        h.setBlock(MACHINE.east(), AllBlocks.MECHANICAL_DRILL.getDefaultState().setValue(BlockStateProperties.FACING, Direction.EAST));
        setCondition(h, behaviour(h, MACHINE.east()), .35, false);
        BlockPos local = new BlockPos(1, 0, 0);
        h.setBlock(MACHINE.below(2), AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        ControlledContraptionEntity[] entity = new ControlledContraptionEntity[1];
        double[] before = new double[1];
        h.runAtTickTime(10, () -> {
            MechanicalBearingBlockEntity driver = h.getBlockEntity(MACHINE.below());
            entity[0] = driver.getMovedContraption();
            h.assertTrue(entity[0] != null, "Powered bearing did not assemble");
            var fault = ContraptionWear.of(entity[0]).get(local);
            h.assertTrue(fault != null && fault.state().ratio() < .36, "Native assembly renewed lifetime");
            before[0] = fault.state().durability();
        });
        h.runAtTickTime(22, () -> {
            var fault = ContraptionWear.of(entity[0]).get(local);
            var context0 = entity[0].getContraption().getActors().getFirst().right;
            MechanicalBearingBlockEntity driver = h.getBlockEntity(MACHINE.below());
            h.assertTrue(before[0] - fault.state().durability() > .05, "Rotating drill did not incur working wear: loss=" + (before[0] - fault.state().durability()) + " entityTicks=" + entity[0].tickCount + " alive=" + entity[0].isAlive() + " motion=" + context0.motion + " driver=" + driver.getSpeed() + " attached=" + driver.isAttachedTo(entity[0]));
            setCondition(h, fault, .1, true);
            ContraptionWear.of(entity[0]).tick();
            var context = entity[0].getContraption().getActors().getFirst().right;
            h.assertFalse(ContraptionWear.of(entity[0]).allow(context), "Jammed native actor can work");
            var player = h.makeMockPlayer(GameType.SURVIVAL);
            player.getAbilities().mayBuild = true;
            player.setPos(entity[0].position());
            player.setItemInHand(InteractionHand.MAIN_HAND, AllItems.WRENCH.asStack());
            before[0] = fault.state().durability();
            h.assertTrue(entity[0].handlePlayerInteraction(player, local, Direction.UP, InteractionHand.MAIN_HAND), "Moving wrench repair rejected");
            h.assertTrue(!fault.state().jammed() && fault.state().durability() == before[0], "Repair renewed lifetime");
            var saved = Contraption.fromNBT(h.getLevel(), entity[0].getContraption().writeNBT(h.getLevel().registryAccess(), false), false);
            var state = saved.getBlocks().get(local).nbt().getCompound(FaultBehaviour.KEY);
            h.assertTrue(Math.abs(state.getDouble("durability") - before[0]) < .001 && state.getInt("grace") > 0, "Save lost native wear/grace");
            var spawn = Contraption.fromNBT(h.getLevel(), entity[0].getContraption().writeNBT(h.getLevel().registryAccess(), true), true);
            h.assertTrue(Math.abs(spawn.getBlocks().get(local).nbt().getCompound(FaultBehaviour.KEY).getDouble("durability") - before[0]) < .001, "Late join receives stale wear");
            MechanicalBearingBlockEntity bearing = h.getBlockEntity(MACHINE.below());
            entity[0].setAngle(0);
            bearing.disassemble();
            h.assertTrue(Math.abs(behaviour(h, MACHINE.east()).state().durability() - before[0]) < .001, "Disassembly renewed lifetime");
            h.succeed();
        });
    }
    @GameTest(template = "empty", timeoutTicks = 50)
    public static void nativePloughPersistsAndScrapsWithoutResurrection(GameTestHelper h) {
        bearing(h, AllBlocks.MECHANICAL_PLOUGH.getDefaultState());
        setCondition(h, behaviour(h, MACHINE), .35, false);
        var entity = assemble(h);
        var fault = ContraptionWear.of(entity).get(BlockPos.ZERO);
        h.assertTrue(fault != null && fault.state().ratio() < .36, "Plough lost its state on assembly");
        setCondition(h, fault, 0, false);
        h.runAtTickTime(5, () -> {
            h.assertTrue(entity.getContraption().getBlocks().get(BlockPos.ZERO).state().isAir(), "Scrapped plough remains in contraption");
            h.assertTrue(entity.getContraption().getActors().isEmpty(), "Dead plough actor remains active");
            MechanicalBearingBlockEntity bearing = h.getBlockEntity(MACHINE.below());
            bearing.disassemble();
            h.assertTrue(h.getLevel().getBlockState(h.absolutePos(MACHINE)).isAir(), "Disassembly resurrected plough");
            h.assertItemEntityNotPresent(AllBlocks.MECHANICAL_PLOUGH.asItem());
            h.assertItemEntityCountIs(net.minecraft.world.item.Items.IRON_NUGGET, MACHINE, 3, 4);
            h.succeed();
        });
    }
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void beltMiningAndLongerRelayPreserveWeakestWear(GameTestHelper h) { beltRoundTrip(h, false); }
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void verticalBeltRelayPreservesWear(GameTestHelper h) { beltRoundTrip(h, true); }
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void beltExtensionAndShorteningKeepWear(GameTestHelper h) {
        var start = MACHINE; var end = start.south(2);
        var shaft = AllBlocks.SHAFT.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.X);
        h.setBlock(start, shaft); h.setBlock(end, shaft);
        BeltConnectorItem.createBelts(h.getLevel(), h.absolutePos(start), h.absolutePos(end));
        BeltBlock.initBelt(h.getLevel(), h.absolutePos(start));
        setCondition(h, behaviour(h, start), .28, false);
        double before = behaviour(h, start).state().durability();
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, AllItems.BELT_CONNECTOR.asStack());
        var pos = h.absolutePos(end);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0, .45), Direction.UP, pos, false);
        var result = com.simibubi.create.content.kinetics.belt.BeltSlicer.useConnector(h.getLevel().getBlockState(pos), h.getLevel(), pos, player, InteractionHand.MAIN_HAND, hit, new com.simibubi.create.content.kinetics.belt.BeltSlicer.Feedback());
        h.assertTrue(result == net.minecraft.world.ItemInteractionResult.SUCCESS, "Belt extension fixture failed");
        h.assertTrue(Math.abs(behaviour(h, end.south()).state().durability() - before) < .001, "Extension created fresh segment");
        BeltBlock.initBelt(h.getLevel(), h.absolutePos(start));
        player.setItemInHand(InteractionHand.MAIN_HAND, AllItems.WRENCH.asStack());
        pos = h.absolutePos(end.south());
        hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0, .45), Direction.UP, pos, false);
        result = com.simibubi.create.content.kinetics.belt.BeltSlicer.useWrench(h.getLevel().getBlockState(pos), h.getLevel(), pos, player, InteractionHand.MAIN_HAND, hit, new com.simibubi.create.content.kinetics.belt.BeltSlicer.Feedback());
        h.assertTrue(result == net.minecraft.world.ItemInteractionResult.SUCCESS, "Belt shortening fixture failed");
        h.assertTrue(Math.abs(behaviour(h, end).state().durability() - before) < .001, "Shortening renewed endpoint");
        h.succeed();
    }
    private static void beltRoundTrip(GameTestHelper h, boolean vertical) {
        var start = MACHINE;
        var end = vertical ? start.above(2) : start.south(2);
        var shaft = AllBlocks.SHAFT.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.X);
        h.setBlock(start, shaft); h.setBlock(end, shaft);
        setCondition(h, behaviour(h, start), .7, false);
        BeltConnectorItem.createBelts(h.getLevel(), h.absolutePos(start), h.absolutePos(end));
        BeltBlock.initBelt(h.getLevel(), h.absolutePos(start));
        var middle = vertical ? start.above() : start.south();
        setCondition(h, behaviour(h, middle), .3, true);
        h.assertTrue(behaviour(h, middle).repair(), "Belt repair fixture failed");
        for (int i = 0; i < 41; i++) behaviour(h, middle).tickPortable(false, 0);
        double life = behaviour(h, middle).state().durability();
        int grace = behaviour(h, middle).state().graceTicks();
        var drops = Block.getDrops(h.getLevel().getBlockState(h.absolutePos(middle)), h.getLevel(), h.absolutePos(middle), h.getBlockEntity(middle));
        ItemStack connector = drops.stream().filter(AllItems.BELT_CONNECTOR::isIn).findFirst().orElseThrow();
        h.getLevel().destroyBlock(h.absolutePos(middle), false);
        h.assertTrue(behaviour(h, start).state().ratio() <= .7, "Belt teardown renewed pulley shaft");
        var longer = vertical ? start.above(3) : start.south(3);
        h.setBlock(longer, shaft);
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, connector);
        for (var pos : new BlockPos[]{start, longer}) {
            var absolute = h.absolutePos(pos);
            var context = new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(absolute), Direction.UP, absolute, false));
            connector.getItem().useOn(context);
        }
        for (var pos : new BlockPos[]{start, middle, end, longer}) {
            h.assertTrue(Math.abs(behaviour(h, pos).state().durability() - life) < .001, "Relaying changed belt lifetime at " + pos);
            h.assertTrue(behaviour(h, pos).state().graceTicks() == grace, "Relaying lost or refreshed protection at " + pos);
        }
        h.succeed();
    }
}
