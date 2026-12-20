package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.ContraptionWear;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.*;

@GameTestHolder("create_faults")
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = CreateFaults.ID)
public final class ChunkLifecycleGameTests {
    private static final List<Watch> watches = new ArrayList<>();
    private static class Watch {
        GameTestHelper helper;
        ChunkPos chunk;
        BlockPos origin;
        UUID entity;
        Map<BlockPos, BlockEntity> old = new HashMap<>();
        Map<BlockPos, CompoundTag> saved = new HashMap<>();
        Map<BlockPos, CompoundTag> nativeSaved = new HashMap<>();
        long unloaded = -1;
        boolean entityReloaded;
        String error;
    }
    private static FaultBehaviour fault(ServerLevel level, BlockPos pos) {
        return ((SmartBlockEntity) level.getBlockEntity(pos)).getBehaviour(FaultBehaviour.TYPE);
    }
    public static CompoundTag sample(FaultBehaviour fault, int index) {
        if (fault.state() == null) fault.ensureState();
        var data = fault.snapshot();
        data.putDouble("durability", data.getDouble("maximum") * (.27 + .06 * index));
        data.putBoolean("jammed", index != 0);
        data.putInt("grace", 0);
        fault.restoreSnapshot(data);
        if (index == 2) {
            if (!fault.repairPortable()) throw new AssertionError("Repair fixture failed");
            for (int i = 0; i < 23; i++) fault.tickPortable(false, 0);
        }
        return fault.snapshot();
    }

    @SubscribeEvent public static void unloaded(ChunkEvent.Unload event) {
        for (var w : watches) if (event.getLevel() == w.helper.getLevel() && event.getChunk().getPos().equals(w.chunk)) {
            for (var entry : w.old.entrySet()) {
                var f = ((SmartBlockEntity) entry.getValue()).getBehaviour(FaultBehaviour.TYPE);
                w.saved.put(entry.getKey(), f.snapshot());
            }
            w.unloaded = w.helper.getTick();
        }
    }
    @SubscribeEvent public static void entityLeft(EntityLeaveLevelEvent event) {
        for (var w : watches) if (event.getEntity().getUUID().equals(w.entity) && event.getEntity() instanceof AbstractContraptionEntity entity) {
            for (int i = 0; i < 3; i++) {
                var pos = new BlockPos(i, 0, 0);
                w.nativeSaved.put(pos, ContraptionWear.of(entity).get(pos).snapshot());
            }
        }
    }
    @SubscribeEvent public static void entityJoined(EntityJoinLevelEvent event) {
        for (var w : watches) if (event.getEntity().getUUID().equals(w.entity) && event.getEntity() instanceof AbstractContraptionEntity entity && !w.nativeSaved.isEmpty()) {
            if (!event.loadedFromDisk()) { w.error = "Native entity did not come from disk"; return; }
            for (var entry : w.nativeSaved.entrySet()) {
                if (!entry.getValue().equals(entity.getContraption().getBlocks().get(entry.getKey()).nbt().getCompound(FaultBehaviour.KEY))) {
                    w.error = "Native unload/reload changed " + entry.getKey(); return;
                }
            }
            var assays = entity.getContraption().writeNBT(event.getLevel().registryAccess(), false).getCompound("CreateFaultsMaterialGrades");
            if (assays.getByte(Long.toString(new BlockPos(1, 2, 0).asLong())) != 93) {
                w.error = "Native entity reloaded without its assayed log"; return;
            }
            w.entityReloaded = true;
        }
    }

    @GameTest(template = "empty", timeoutTicks = 450, batch = "chunk_lifecycle")
    public static void actualChunkUnloadReloadPreservesMachinesAndNativeActors(GameTestHelper h) {
        var w = new Watch(); w.helper = h;
        // Fixed, isolated chunk: GameTest random positions can overlap physics loading regions.
        w.origin = new BlockPos(500003, 80, 500003);
        w.chunk = new ChunkPos(w.origin);
        var level = h.getLevel();
        level.setChunkForced(w.chunk.x, w.chunk.z, true);
        for (int i = 0; i < 3; i++) level.setBlockAndUpdate(w.origin.south(i * 2), AllBlocks.MECHANICAL_PRESS.getDefaultState());
        var bearingPos = w.origin.east(5);
        level.setBlockAndUpdate(bearingPos, AllBlocks.MECHANICAL_BEARING.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        for (int i = 0; i < 3; i++) {
            level.setBlockAndUpdate(bearingPos.above().east(i), AllBlocks.MECHANICAL_CRAFTER.getDefaultState());
            level.setBlockAndUpdate(bearingPos.above(2).east(i), Blocks.SLIME_BLOCK.defaultBlockState());
        }
        PurityGameTests.installLog(h, w.origin.south(6), 25);
        PurityGameTests.installLog(h, bearingPos.above(3).east(), 93);
        h.runAtTickTime(30, () -> {
            var bearing = (MechanicalBearingBlockEntity) level.getBlockEntity(bearingPos);
            if (bearing.getMovedContraption() == null) bearing.assemble();
            var entity = bearing.getMovedContraption();
            h.assertTrue(entity != null, "Remote bearing fixture did not assemble");
            w.entity = entity.getUUID();
            for (int i = 0; i < 3; i++) {
                var pos = w.origin.south(i * 2);
                sample(fault(level, pos), i);
                w.old.put(pos, level.getBlockEntity(pos));
                sample(ContraptionWear.of(entity).get(new BlockPos(i, 0, 0)), i);
            }
            watches.add(w);
            level.setChunkForced(w.chunk.x, w.chunk.z, false);
        });
        boolean[] reloaded = {false};
        for (int tick = 31; tick < 430; tick++) h.runAtTickTime(tick, () -> {
            if (reloaded[0] || w.unloaded < 0 || w.nativeSaved.isEmpty() || h.getTick() - w.unloaded < 60) return;
            h.assertTrue(level.getChunkSource().getChunkNow(w.chunk.x, w.chunk.z) == null, "Chunk never actually left memory");
            h.assertTrue(level.getEntity(w.entity) == null, "Contraption never actually unloaded");
            h.assertTrue(w.saved.get(w.origin.south(4)).getInt("grace") > 0, "Protection expired before unload; fixture is invalid");
            level.setChunkForced(w.chunk.x, w.chunk.z, true);
            level.getChunk(w.chunk.x, w.chunk.z);
            PurityGameTests.checkLog(h, w.origin.south(6), 25);
            for (var entry : w.saved.entrySet()) {
                h.assertTrue(w.old.get(entry.getKey()).isRemoved() && level.getBlockEntity(entry.getKey()) != w.old.get(entry.getKey()), "Old BE reused instead of deserialized");
                h.assertTrue(entry.getValue().equals(fault(level, entry.getKey()).snapshot()), "Chunk reload changed full state at " + entry.getKey());
            }
            reloaded[0] = true;
            CreateFaults.LOGGER.info("FAULTS_CHUNK_BLOCKS_EXACT states={} unloadedTicks={}", w.saved.size(), h.getTick() - w.unloaded);
        });
        h.succeedWhen(() -> {
            h.assertTrue(w.error == null, w.error == null ? "" : w.error);
            h.assertTrue(reloaded[0] && w.entityReloaded, "Waiting for on-disk reload: unloaded=" + w.unloaded + " nativeSaved=" + w.nativeSaved.size() + " blocksReloaded=" + reloaded[0] + " entityReloaded=" + w.entityReloaded);
            CreateFaults.LOGGER.info("FAULTS_CHUNK_ENTITY_EXACT states={} uuid={}", w.nativeSaved.size(), w.entity);
            watches.remove(w);
            level.setChunkForced(w.chunk.x, w.chunk.z, false);
        });
    }
}
