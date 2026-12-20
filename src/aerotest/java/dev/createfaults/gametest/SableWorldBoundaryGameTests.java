package dev.createfaults.gametest;

import com.simibubi.create.AllBlockEntityTypes;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.event.BlockEntityBehaviourEvent;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BehaviourType;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Unit;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.*;
import static dev.createfaults.gametest.SableLifecycleGameTests.*;

/** Isolated, opt-in diagnostic. Count actual Create ticks independently of saved durability. */
@GameTestHolder("create_faults_purity_debug")
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid = CreateFaults.ID)
public final class SableWorldBoundaryGameTests {
    private static final BehaviourType<Probe> CLOCK = new BehaviourType<>();
    private static final Map<BlockPos, Probe> WATCHED = new HashMap<>();
    private static final class Probe extends BlockEntityBehaviour {
        final CompoundTag expected;
        int ticks;
        long last = Long.MIN_VALUE;
        Probe(SmartBlockEntity machine, CompoundTag expected) {
            super(machine);
            this.expected = expected;
        }
        @Override public BehaviourType<?> getType() { return CLOCK; }
        @Override public void tick() {
            if (blockEntity.isRemoved() || blockEntity.isVirtual()) return;
            long time = getWorld().getGameTime();
            if (last == time) throw new IllegalStateException("Duplicate Create tick at " + getPos());
            last = time;
            expected.putDouble("durability", expected.getDouble("durability") - expected.getCompound("policy").getDouble("passive") / 20);
            if (expected.getInt("grace") > 0) expected.putInt("grace", expected.getInt("grace") - 1);
            ticks++;
        }
    }

    @SubscribeEvent public static void monitorRestoredPress(BlockEntityBehaviourEvent event) {
        if (WATCHED.isEmpty()) return;
        event.forType(AllBlockEntityTypes.MECHANICAL_PRESS.get(), press -> {
            var old = WATCHED.get(press.getBlockPos());
            if (old == null) return;
            var probe = new Probe(press, old.expected);
            probe.ticks = old.ticks;
            probe.last = old.last;
            WATCHED.put(press.getBlockPos(), probe);
            event.attach(probe);
        });
    }

    @GameTest(template = "empty", timeoutTicks = 125, batch = "release_both")
    public static void twoWorldChunksReleasedInTheSameTick(GameTestHelper h) {
        exercise(h, new BlockPos(620003, 80, 620003), true);
    }

    @GameTest(template = "empty", timeoutTicks = 125, batch = "release_one")
    public static void neighboringWorldChunkWithoutExplicitRelease(GameTestHelper h) {
        exercise(h, new BlockPos(630003, 80, 630003), false);
    }

    private static void exercise(GameTestHelper h, BlockPos origin, boolean both) {
        WATCHED.clear();
        var level = h.getLevel();
        var worldChunks = List.of(new ChunkPos(origin), new ChunkPos(origin.east(16)));
        var released = worldChunks.subList(0, both ? 2 : 1);
        for (var chunk : released) level.setChunkForced(chunk.x, chunk.z, true);
        var parts = new ArrayList<BlockPos>();
        for (int i = 0; i < 3; i++) {
            level.setBlockAndUpdate(origin.above(i), AllBlocks.MECHANICAL_PRESS.getDefaultState());
            parts.add(origin.above(i));
        }
        for (int i = 0; i <= 16; i++) {
            var log = origin.above(3).east(i);
            PurityGameTests.installLog(h, log, 94 - 4 * i);
            parts.add(log);
        }
        // Register every callback up front, without mutating GameTest's task map mid-iteration.
        var fixture = new Assembly[1];
        var observer = new Runnable[1];
        h.runAtTickTime(5, () -> fixture[0] = assemble(h, origin, parts));
        h.runAtTickTime(10, () -> {
            var assembly = fixture[0];
            try {
                var container = call(null, type("api.sublevel.SubLevelContainer"), "getContainer", type("api.sublevel.ServerSubLevelContainer"),
                    new Class<?>[]{net.minecraft.server.level.ServerLevel.class}, level);
                var mapType = type("sublevel.storage.holding.SubLevelHoldingChunkMap");
                var map = call(container, type("api.sublevel.ServerSubLevelContainer"), "getHoldingChunkMap", mapType, new Class<?>[0]);
                var id = (UUID) call(assembly.subLevel(), type("sublevel.SubLevel"), "getUniqueId", UUID.class, new Class<?>[0]);
                var expected = new ArrayList<CompoundTag>();
                var center = assembly.plotPos();
                for (int i = 0; i < 3; i++) {
                    var press = (SmartBlockEntity) level.getBlockEntity(center.above(i));
                    var state = ChunkLifecycleGameTests.sample(press.getBehaviour(FaultBehaviour.TYPE), i);
                    var probe = new Probe(press, state);
                    expected.add(state);
                    WATCHED.put(press.getBlockPos(), probe);
                    press.attachBehaviourLate(probe);
                }
                var ticketType = type("api.sublevel.ticket.SubLevelLoadingTicketType");
                Object ticket = ticketType.getField("COMMAND_FORCED").get(null);
                h.assertTrue((boolean) call(container, type("api.sublevel.ServerSubLevelContainer"), "removeForceLoadTicket", boolean.class,
                    new Class<?>[]{type("sublevel.ServerSubLevel"), ticketType, Object.class}, assembly.subLevel(), ticket, Unit.INSTANCE), "Sable force ticket was not removed");
                call(map, mapType, "moveToUnloaded", void.class, new Class<?>[]{type("sublevel.ServerSubLevel"), ChunkPos.class}, assembly.subLevel(), worldChunks.getFirst());
                var holdingType = type("sublevel.storage.HoldingSubLevel");
                var holding = call(map, mapType, "getHoldingSubLevel", holdingType, new Class<?>[]{UUID.class}, id);
                checkStoredMachines(h, holding, center, expected);
                call(container, type("api.sublevel.SubLevelContainer"), "processSubLevelRemovals", void.class, new Class<?>[0]);
                for (var chunk : released) {
                    level.setChunkForced(chunk.x, chunk.z, false);
                    call(map, mapType, "updateChunkStatus", void.class, new Class<?>[]{ChunkPos.class, boolean.class}, chunk, false);
                }
                var containerType = type("api.sublevel.SubLevelContainer");
                var bodyType = type("sublevel.SubLevel");
                int[] live = {0};
                observer[0] = () -> {
                    var body = call(container, containerType, "getSubLevel", bodyType, new Class<?>[]{UUID.class}, id);
                    var stored = call(map, mapType, "getHoldingSubLevel", holdingType, new Class<?>[]{UUID.class}, id);
                    if (body != null) live[0]++;
                    if (body != null || h.getTick() == 11 || h.getTick() == 75) {
                        CreateFaults.LOGGER.info("PURITY_BOUNDARY tickets={} tick={} body={} holding={} liveChunks={} countedTicks={}",
                            released.size(), h.getTick(), body != null, stored != null,
                            worldChunks.stream().filter(c -> level.getChunkSource().getChunkNow(c.x, c.z) != null).count(), WATCHED.get(center).ticks);
                    }
                    if (h.getTick() != 75) return;
                    h.assertTrue(body == null && stored != null, "Sable did not settle in storage");
                    for (var probe : WATCHED.values())
                        h.assertTrue(probe.ticks <= live[0], "Machine ran while its body was in storage");
                    try { checkStoredMachines(h, stored, center, expected); }
                    catch (ClassNotFoundException e) { throw new AssertionError(e); }
                    call(map, mapType, "loadHoldingSubLevel", void.class, new Class<?>[]{holdingType}, stored);
                    var reloaded = call(container, containerType, "getSubLevel", bodyType, new Class<?>[]{UUID.class}, id);
                    h.assertTrue(reloaded != null && reloaded != assembly.subLevel(), "No fresh body");
                    for (int i = 0; i < 3; i++) {
                        var press = (SmartBlockEntity) level.getBlockEntity(center.above(i));
                        var actual = press.getBehaviour(FaultBehaviour.TYPE).snapshot();
                        h.assertTrue(expected.get(i).equals(actual), "Unexplained machine change at " + i + ", expected=" + expected.get(i) + ", loaded=" + actual);
                    }
                    for (int i = 0; i <= 16; i++) PurityGameTests.checkLog(h, center.above(3).east(i), 94 - 4 * i);
                    CreateFaults.LOGGER.info("PURITY_BOUNDARY_PASS released={} activeSamples={} realPressTicks={} logs=17", released.size(), live[0], WATCHED.get(center).ticks);
                    WATCHED.clear();
                    h.succeed();
                };
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
        h.onEachTick(() -> {
            if (h.getTick() > 10 && h.getTick() <= 75) observer[0].run();
        });
    }
}
