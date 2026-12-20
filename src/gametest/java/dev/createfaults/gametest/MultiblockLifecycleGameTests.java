package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import dev.createfaults.integration.ContraptionWear;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.createfaults.gametest.FaultGameTests.*;

@GameTestHolder("create_faults")
@PrefixGameTestTemplate(false)
public final class MultiblockLifecycleGameTests {
    @GameTest(template = "empty", timeoutTicks = 80, batch = "native_multiblock")
    public static void craftingGridRepeatedRotationKeepsIndividualWearFaultAndGrace(GameTestHelper h) {
        h.setBlock(MACHINE.below(), AllBlocks.MECHANICAL_BEARING.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        for (int i = 0; i < 3; i++) {
            h.setBlock(MACHINE.east(i), AllBlocks.MECHANICAL_CRAFTER.getDefaultState());
            h.setBlock(MACHINE.above().east(i), Blocks.SLIME_BLOCK);
        }
        h.runAtTickTime(5, () -> {
            for (int i = 0; i < 3; i++) ChunkLifecycleGameTests.sample(behaviour(h, MACHINE.east(i)), i);
            for (int round = 0; round < 4; round++) {
                MechanicalBearingBlockEntity bearing = h.getBlockEntity(MACHINE.below());
                bearing.assemble();
                var entity = bearing.getMovedContraption();
                h.assertTrue(entity != null && entity.getContraption().getBlocks().size() >= 6, "Crafting grid did not assemble fully");
                var expected = new java.util.LinkedHashMap<BlockPos, CompoundTag>();
                // Every round rotates the actual entity 90 degrees before disassembly.
                entity.setAngle(90);
                var transform = new com.simibubi.create.content.contraptions.StructureTransform(h.absolutePos(MACHINE), 0, 90, 0);
                for (var info : entity.getContraption().getBlocks().values()) {
                    if (!AllBlocks.MECHANICAL_CRAFTER.has(info.state())) continue;
                    var f = ContraptionWear.of(entity).get(info.pos());
                    // Also test changes between the last tick and disassembly (no explicit flush).
                    if (round == 0 && info.pos().equals(BlockPos.ZERO)) f.tickPortable(false, 0);
                    expected.put(transform.apply(info.pos()), f.snapshot());
                }
                h.assertTrue(expected.size() == 3, "Missing individual crafting parts");
                bearing.disassemble();
                for (var entry : expected.entrySet()) {
                    var machine = h.getLevel().getBlockEntity(entry.getKey());
                    h.assertTrue(machine instanceof com.simibubi.create.foundation.blockEntity.SmartBlockEntity, "Missing rotated machine at " + entry.getKey());
                    var f = ((com.simibubi.create.foundation.blockEntity.SmartBlockEntity) machine).getBehaviour(dev.createfaults.integration.FaultBehaviour.TYPE);
                    h.assertTrue(entry.getValue().equals(f.snapshot()), "Rotation swapped or reset machine state at " + entry.getKey());
                }
            }
            h.succeed();
        });
    }
}
