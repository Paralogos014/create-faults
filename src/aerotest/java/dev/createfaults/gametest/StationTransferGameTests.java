package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.workstation.MaterialStationEntity;
import dev.createfaults.workstation.Workstations;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

import static dev.createfaults.gametest.SableLifecycleGameTests.*;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class StationTransferGameTests {
    private static final String MARK = "Sable transfer lot ";

    private static ItemStack lot(String name, int count, int purity) {
        var stack = MaterialPurity.set(new ItemStack(Items.RAW_COPPER, count), purity);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(MARK + name));
        return stack;
    }

    private static MaterialStationEntity station(GameTestHelper h, BlockPos pos) {
        var be = h.getLevel().getBlockEntity(pos);
        h.assertTrue(be instanceof MaterialStationEntity, "Missing station at " + pos);
        return (MaterialStationEntity) be;
    }

    private static CompoundTag state(GameTestHelper h, MaterialStationEntity station) {
        var tag = station.saveWithFullMetadata(h.getLevel().registryAccess());
        var saved = new CompoundTag();
        for (String key : tag.getAllKeys())
            if (key.startsWith("Material") || key.equals(FaultBehaviour.KEY)) saved.put(key, tag.get(key).copy());
        return saved;
    }

    private static void checkPair(GameTestHelper h, String phase, BlockPos a, BlockPos b, List<CompoundTag> expected) {
        var mixer = station(h, a);
        var purifier = station(h, b);
        h.assertTrue(mixer.blender() && !purifier.blender(), phase + " swapped machine types");
        for (int i = 0; i < expected.size(); i++) {
            var actual = state(h, i == 0 ? mixer : purifier);
            h.assertTrue(expected.get(i).equals(actual), phase + " changed station " + i + " from " + expected.get(i) + " to " + actual);
        }
        noDrops(h, phase);
    }

    // Sable can reproject plot drops to world coordinates. Check both spaces, including in-flight drops.
    private static void noDrops(GameTestHelper h, String phase) {
        int count = 0;
        for (var entity : h.getLevel().getAllEntities()) {
            if (entity instanceof ItemEntity item && !item.isRemoved()
                && item.getItem().getHoverName().getString().startsWith(MARK)) count += item.getItem().getCount();
        }
        h.assertTrue(count == 0, phase + " duplicated " + count + " station items as drops");
    }

    private record Stored(Object container, Object map, UUID id) {}

    private static Stored unload(GameTestHelper h, BlockPos origin, Assembly assembly) throws ReflectiveOperationException {
        var containerType = type("api.sublevel.ServerSubLevelContainer");
        var commonType = type("api.sublevel.SubLevelContainer");
        var mapType = type("sublevel.storage.holding.SubLevelHoldingChunkMap");
        var serverBody = type("sublevel.ServerSubLevel");
        var bodyType = type("sublevel.SubLevel");
        var ticketType = type("api.sublevel.ticket.SubLevelLoadingTicketType");
        var container = call(null, commonType, "getContainer", containerType, new Class<?>[]{ServerLevel.class}, h.getLevel());
        var map = call(container, containerType, "getHoldingChunkMap", mapType, new Class<?>[0]);
        var id = (UUID) call(assembly.subLevel(), bodyType, "getUniqueId", UUID.class, new Class<?>[0]);
        h.assertTrue((boolean) call(container, containerType, "removeForceLoadTicket", boolean.class,
            new Class<?>[]{serverBody, ticketType, Object.class}, assembly.subLevel(),
            ticketType.getField("COMMAND_FORCED").get(null), Unit.INSTANCE), "Could not release Sable ticket");
        call(map, mapType, "moveToUnloaded", void.class,
            new Class<?>[]{serverBody, ChunkPos.class}, assembly.subLevel(), new ChunkPos(origin));
        call(container, containerType, "processSubLevelRemovals", void.class, new Class<?>[0]);
        levelTicket(h, origin, false);
        call(map, mapType, "updateChunkStatus", void.class, new Class<?>[]{ChunkPos.class, boolean.class},
            new ChunkPos(origin), false);
        h.assertTrue(call(container, commonType, "getSubLevel", bodyType, new Class<?>[]{UUID.class}, id) == null,
            "Original Sable body remained active");
        return new Stored(container, map, id);
    }

    private static Assembly reload(GameTestHelper h, Assembly assembly, Stored stored) throws ClassNotFoundException {
        var commonType = type("api.sublevel.SubLevelContainer");
        var mapType = type("sublevel.storage.holding.SubLevelHoldingChunkMap");
        var holdingType = type("sublevel.storage.HoldingSubLevel");
        var bodyType = type("sublevel.SubLevel");
        var holding = call(stored.map(), mapType, "getHoldingSubLevel", holdingType, new Class<?>[]{UUID.class}, stored.id());
        h.assertTrue(holding != null, "Sable did not store the stations");
        call(stored.map(), mapType, "loadHoldingSubLevel", void.class, new Class<?>[]{holdingType}, holding);
        var body = call(stored.container(), commonType, "getSubLevel", bodyType, new Class<?>[]{UUID.class}, stored.id());
        h.assertTrue(body != null && body != assembly.subLevel(), "Sable did not rebuild the station body");
        var plotType = type("sublevel.plot.LevelPlot");
        var plot = call(body, bodyType, "getPlot", plotType, new Class<?>[0]);
        return new Assembly(body, (BlockPos) call(plot, plotType, "getCenterBlock", BlockPos.class, new Class<?>[0]));
    }

    private static void levelTicket(GameTestHelper h, BlockPos pos, boolean forced) {
        h.getLevel().setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, forced);
    }

    @GameTest(template = "empty", timeoutTicks = 245, batch = "sable_station_transfer")
    public static void poweredStationsMoveReloadAndDisassembleWithoutEjectingInventory(GameTestHelper h) {
        var level = h.getLevel();
        var origin = new BlockPos(610005, 80, 610005);
        levelTicket(h, origin, true);
        Assembly[] assembled = new Assembly[1];
        MaterialStationEntity[] old = new MaterialStationEntity[1];
        Stored[] stored = new Stored[1];
        var saved = new java.util.ArrayList<CompoundTag>();
        var parts = List.of(origin, origin.east());
        for (var pos : parts) {
            level.setBlockAndUpdate(pos, (pos.equals(origin) ? Workstations.BLENDER : Workstations.PURIFIER).get().defaultBlockState());
            level.setBlockAndUpdate(pos.below(), AllBlocks.CREATIVE_MOTOR.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            ((CreativeMotorBlockEntity) level.getBlockEntity(pos.below())).generatedSpeed.setValue(128);
        }
        var mixer = station(h, origin);
        var purifier = station(h, origin.east());
        mixer.setSetting(3);
        mixer.setRedstoneControl(true);
        purifier.setSetting(77);
        mixer.inventory().insertItem(0, lot("A", 6, 61), false);
        mixer.inventory().insertItem(1, lot("B", 14, 80), false);
        // Once the motor is stable a pass takes 26 ticks. Sample well inside the second pass.
        h.runAtTickTime(90, () -> purifier.inventory().insertItem(0, lot("C", 16, 61), false));
        h.runAtTickTime(130, () -> {
            // Three B items at 75 are queued behind four at 74. The second batch is still untouched.
            h.assertTrue(!state(h, mixer).getCompound("MaterialSlot4").isEmpty()
                && ItemStack.matches(mixer.inventory().getStackInSlot(3), lot("B", 4, 74)),
                "Blender did not finish the split batch");
            h.assertTrue(purifier.progress() > 0 && ItemStack.matches(purifier.inventory().getStackInSlot(0), lot("C", 15, 61))
                && ItemStack.matches(purifier.inventory().getStackInSlot(1), lot("C", 1, 77)),
                "Purifier must have both progress and finished product");
            ChunkLifecycleGameTests.sample(mixer.getBehaviour(FaultBehaviour.TYPE), 1);
            ChunkLifecycleGameTests.sample(purifier.getBehaviour(FaultBehaviour.TYPE), 2);
            var expected = List.of(state(h, mixer), state(h, purifier));
            assembled[0] = assemble(h, origin, parts);
            var pos = assembled[0].plotPos();
            checkPair(h, "Assembly", pos, pos.east(), expected);
            h.assertTrue(level.getBlockState(origin).isAir() && level.getBlockState(origin.east()).isAir(),
                "Assembly left a duplicate station in the world");
        });
        h.runAtTickTime(135, () -> {
            var pos = assembled[0].plotPos();
            old[0] = station(h, pos);
            saved.add(state(h, old[0]));
            saved.add(state(h, station(h, pos.east())));
            var grace = saved.get(1).getCompound(FaultBehaviour.KEY).getInt("grace");
            h.assertTrue(saved.get(0).getCompound(FaultBehaviour.KEY).getBoolean("jammed")
                && grace > 0 && grace < 200 && saved.get(1).getFloat("MaterialProgress") > 0,
                "Missing jam, partial repair grace or work in progress before Sable unload");
            try { stored[0] = unload(h, origin, assembled[0]); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            noDrops(h, "Unload");
        });
        h.runAtTickTime(200, () -> {
            try {
                var restored = reload(h, assembled[0], stored[0]);
                var pos = restored.plotPos();
                h.assertTrue(station(h, pos) != old[0], "Sable reused the old blender");
                checkPair(h, "Reload", pos, pos.east(), saved);
                levelTicket(h, origin, true);
                call(null, Class.forName("dev.simulated_team.simulated.util.SimAssemblyHelper"), "disassembleSubLevel",
                    void.class, new Class<?>[]{Level.class, type("sublevel.SubLevel"), BlockPos.class,
                        BlockPos.class, Rotation.class, boolean.class},
                    level, restored.subLevel(), pos, origin, Rotation.CLOCKWISE_90, false);
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            checkPair(h, "Disassembly", origin, origin.south(), saved);
            var output = station(h, origin);
            h.assertTrue(ItemStack.matches(output.take(), lot("B", 4, 74))
                && ItemStack.matches(output.take(), lot("A", 3, 74))
                && ItemStack.matches(output.take(), lot("B", 3, 75))
                && ItemStack.matches(output.take(), lot("B", 7, 80))
                && ItemStack.matches(output.take(), lot("A", 3, 61)) && output.take().isEmpty(),
                "Lost or duplicated a named batch or its deferred remainder");
            var refined = station(h, origin.south());
            h.assertTrue(ItemStack.matches(refined.take(), lot("C", 1, 77))
                && ItemStack.matches(refined.take(), lot("C", 15, 61)) && refined.take().isEmpty(),
                "Lost or duplicated the purifier's input or output");
        });
        h.runAtTickTime(206, () -> {
            noDrops(h, "Delayed cleanup");
            levelTicket(h, origin, false);
            CreateFaults.LOGGER.info("FAULTS_SABLE_STATION_TRANSFER_EXACT stations=2 batch=3:7 queued=3 drops=0");
            h.succeed();
        });
    }
}
