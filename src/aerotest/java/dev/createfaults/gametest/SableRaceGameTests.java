package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.*;
import static dev.createfaults.gametest.SableLifecycleGameTests.*;

@GameTestHolder("create_faults_race")
@PrefixGameTestTemplate(false)
public final class SableRaceGameTests {
    private static FaultBehaviour fault(GameTestHelper h, BlockPos p) {
        var f = ((SmartBlockEntity) h.getLevel().getBlockEntity(p)).getBehaviour(FaultBehaviour.TYPE);
        h.assertTrue(f != null && f.ensureState(), "Missing state at " + p);
        return f;
    }
    private static Object container(GameTestHelper h) throws ClassNotFoundException {
        return call(null, type("api.sublevel.SubLevelContainer"), "getContainer", type("api.sublevel.ServerSubLevelContainer"),
            new Class<?>[]{net.minecraft.server.level.ServerLevel.class}, h.getLevel());
    }
    private static List<BlockPos> place(GameTestHelper h, BlockPos origin) {
        var parts = List.of(origin, origin.east(3), origin.east(6));
        for (var pos : parts) {
            h.getLevel().setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
            h.getLevel().setBlockAndUpdate(pos, AllBlocks.MECHANICAL_PRESS.getDefaultState());
        }
        for (int i = 0; i < 3; i++) ChunkLifecycleGameTests.sample(fault(h, parts.get(i)), i);
        return parts;
    }
    @GameTest(template = "empty", timeoutTicks = 80, batch = "removed_sublevel")
    public static void disconnectedSameTickAssemblyDisassemblyKeepsStates(GameTestHelper h) {
        var origin = new BlockPos(700003, 80, 700003);
        var parts = place(h, origin);
        var expected = new ArrayList<CompoundTag>();
        var retired = new ArrayList<Object>();
        h.runAtTickTime(5, () -> {
            for (int round = 0; round < 4; round++) {
                expected.clear();
                for (var pos : parts) expected.add(fault(h, pos).snapshot());
                var assembly = assemble(h, origin, parts);
                retired.add(assembly.subLevel());
                try {
                    call(null, Class.forName("dev.simulated_team.simulated.util.SimAssemblyHelper"), "disassembleSubLevel", void.class,
                        new Class<?>[]{Level.class, type("sublevel.SubLevel"), BlockPos.class, BlockPos.class, Rotation.class, boolean.class},
                        h.getLevel(), assembly.subLevel(), assembly.plotPos(), origin, Rotation.NONE, false);
                    h.assertTrue((boolean) call(assembly.subLevel(), type("sublevel.SubLevel"), "isRemoved", boolean.class, new Class<?>[0]), "Disassembly did not retire body");
                    for (int i = 0; i < 3; i++) h.assertTrue(expected.get(i).equals(fault(h, parts.get(i)).snapshot()), "Same-tick disassembly changed state " + i);
                    // Reproduce the queued ServerSubLevel tick deterministically, while its plot is still registered.
                    call(assembly.subLevel(), type("sublevel.ServerSubLevel"), "tick", void.class, new Class<?>[0]);
                } catch (ClassNotFoundException e) { throw new AssertionError(e); }
            }
        });
        h.runAtTickTime(20, () -> {
            try {
                var container = container(h);
                for (var body : retired) {
                    var id = call(body, type("sublevel.SubLevel"), "getUniqueId", UUID.class, new Class<?>[0]);
                    h.assertTrue(call(container, type("api.sublevel.SubLevelContainer"), "getSubLevel", type("sublevel.SubLevel"), new Class<?>[]{UUID.class}, id) == null, "Retired body resurrected");
                }
                for (int i = 0; i < 3; i++) {
                    var current = fault(h, parts.get(i)).snapshot();
                    var saved = expected.get(i);
                    h.assertTrue(current.getDouble("durability") <= saved.getDouble("durability") && current.getDouble("durability") > saved.getDouble("durability") - .02, "Unexpected life change after stale tick");
                    h.assertTrue(current.getBoolean("jammed") == saved.getBoolean("jammed"), "Fault changed after stale tick");
                    h.assertTrue(current.getInt("grace") <= saved.getInt("grace") && current.getInt("grace") >= saved.getInt("grace") - 16, "Protection lost or renewed");
                }
                CreateFaults.LOGGER.info("FAULTS_SABLE_SAME_TICK_PASSED rounds=4 parts=3");
                h.succeed();
            } catch (ClassNotFoundException e) { throw new AssertionError(e); }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "live_sublevel_split")
    public static void liveDisconnectedStructureStillSplitsAndPreservesStates(GameTestHelper h) {
        var origin = new BlockPos(710003, 80, 710003);
        var parts = place(h, origin);
        var expected = new ArrayList<CompoundTag>();
        Set<Object> before = new HashSet<>();
        h.runAtTickTime(5, () -> {
            try {
                before.addAll((List<?>) call(container(h), type("api.sublevel.ServerSubLevelContainer"), "getAllSubLevels", List.class, new Class<?>[0]));
                for (var pos : parts) expected.add(fault(h, pos).snapshot());
                assemble(h, origin, parts);
            } catch (ClassNotFoundException e) { throw new AssertionError(e); }
        });
        h.runAtTickTime(35, () -> {
            try {
                var bodies = new ArrayList<>((List<?>) call(container(h), type("api.sublevel.ServerSubLevelContainer"), "getAllSubLevels", List.class, new Class<?>[0]));
                bodies.removeAll(before);
                h.assertTrue(bodies.size() == 3, "Live disconnected assembly stopped splitting: " + bodies.size());
                Set<Integer> matched = new HashSet<>();
                for (var body : bodies) {
                    var plot = call(body, type("sublevel.ServerSubLevel"), "getPlot", type("sublevel.plot.ServerLevelPlot"), new Class<?>[0]);
                    var box = call(plot, type("sublevel.plot.LevelPlot"), "getBoundingBox", type("companion.math.BoundingBox3ic"), new Class<?>[0]);
                    int[] bounds = new int[6];
                    String[] names = {"minX", "minY", "minZ", "maxX", "maxY", "maxZ"};
                    for (int i = 0; i < 6; i++) bounds[i] = (int) call(box, type("companion.math.BoundingBox3ic"), names[i], int.class, new Class<?>[0]);
                    for (var pos : BlockPos.betweenClosed(bounds[0], bounds[1], bounds[2], bounds[3], bounds[4], bounds[5])) if (h.getLevel().getBlockEntity(pos) instanceof SmartBlockEntity machine) {
                        var f = machine.getBehaviour(FaultBehaviour.TYPE);
                        if (f == null || f.state() == null) continue;
                        for (int i = 0; i < 3; i++) {
                            var saved = expected.get(i);
                            double loss = saved.getDouble("durability") - f.state().durability();
                            if (loss < 0 || loss > .05) continue;
                            h.assertTrue(matched.add(i), "Split duplicated a machine");
                            h.assertTrue(f.state().jammed() == saved.getBoolean("jammed"), "Split cleared fault");
                            h.assertTrue(f.state().graceTicks() <= saved.getInt("grace") && f.state().graceTicks() >= saved.getInt("grace") - 31, "Split reset grace");
                        }
                    }
                }
                h.assertTrue(matched.size() == 3, "Split lost machine states");
                CreateFaults.LOGGER.info("FAULTS_SABLE_LIVE_SPLIT_PASSED parts=3 bodies=3");
                h.succeed();
            } catch (ClassNotFoundException e) { throw new AssertionError(e); }
        });
    }
}
