package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.Unit;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import static dev.createfaults.gametest.FaultGameTests.*;

@GameTestHolder("create_faults")
@PrefixGameTestTemplate(false)
public final class SableLifecycleGameTests {
    record Assembly(Object subLevel, BlockPos plotPos) {}

    static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName("dev.ryanhcode.sable." + name);
    }

    static Object call(Object receiver, Class<?> owner, String name, Class<?> result, Class<?>[] parameters, Object... args) {
        try {
            var signature = MethodType.methodType(result, parameters);
            var lookup = MethodHandles.publicLookup();
            var handle = receiver == null ? lookup.findStatic(owner, name, signature) : lookup.findVirtual(owner, name, signature).bindTo(receiver);
            return handle.invokeWithArguments(args);
        } catch (Throwable e) { throw new AssertionError(name, e); }
    }

    private static Assembly assemble(GameTestHelper helper) {
        BlockPos original = helper.absolutePos(MACHINE);
        return assemble(helper, original, List.of(original));
    }

    static Assembly assemble(GameTestHelper helper, BlockPos original, List<BlockPos> positions) {
        try {
            var box = net.minecraft.world.level.levelgen.structure.BoundingBox.encapsulatingPositions(positions).orElseThrow();
            Object bounds = Class.forName("dev.ryanhcode.sable.companion.math.BoundingBox3i")
                .getConstructor(int.class, int.class, int.class, int.class, int.class, int.class)
                .newInstance(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
            Object sub = call(null, type("api.SubLevelAssemblyHelper"), "assembleBlocks", type("sublevel.ServerSubLevel"),
                new Class<?>[]{net.minecraft.server.level.ServerLevel.class, BlockPos.class, Iterable.class, type("companion.math.BoundingBox3ic")},
                helper.getLevel(), original, positions, bounds);
            Object plot = call(sub, type("sublevel.SubLevel"), "getPlot", type("sublevel.plot.LevelPlot"), new Class<?>[0]);
            BlockPos center = (BlockPos) call(plot, type("sublevel.plot.LevelPlot"), "getCenterBlock", BlockPos.class, new Class<?>[0]);
            // Exact descriptors avoid resolving client-only overloads on a dedicated server.
            Object container = call(null, type("api.sublevel.SubLevelContainer"), "getContainer", type("api.sublevel.ServerSubLevelContainer"),
                new Class<?>[]{net.minecraft.server.level.ServerLevel.class}, helper.getLevel());
            Object ticket = Class.forName("dev.ryanhcode.sable.api.sublevel.ticket.SubLevelLoadingTicketType").getField("COMMAND_FORCED").get(null);
            call(container, type("api.sublevel.ServerSubLevelContainer"), "addForceLoadTicket", boolean.class,
                new Class<?>[]{type("sublevel.ServerSubLevel"), type("api.sublevel.ticket.SubLevelLoadingTicketType"), Object.class}, sub, ticket, Unit.INSTANCE);
            return new Assembly(sub, center);
        } catch (ReflectiveOperationException e) { throw new AssertionError("Sable assembly API", e); }
    }

    @GameTest(template = "empty", timeoutTicks = 150, batch = "sable_multiblock")
    public static void rotatedTankAndMachineAssemblyRetainsContentsAndSeparateStates(GameTestHelper h) {
        var origin = h.absolutePos(MACHINE).east(1024);
        var level = h.getLevel();
        var machines = new java.util.ArrayList<BlockPos>(List.of(origin, origin.east(), origin.east(2)));
        var tanks = new java.util.ArrayList<BlockPos>();
        var braces = new java.util.ArrayList<BlockPos>();
        for (int x = 0; x < 2; x++) for (int z = 2; z < 4; z++) tanks.add(origin.offset(x, 0, z));
        for (int x = 0; x < 3; x++) braces.add(origin.offset(x, 0, 1));
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) level.setChunkForced((origin.getX() >> 4) + x, (origin.getZ() >> 4) + z, true);
        String[] ids = {"aeronautics:andesite_propeller", "aeronautics:steam_vent", "offroad:wheel_mount"};
        for (int i = 0; i < 3; i++) {
            var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse(ids[i]));
            h.assertTrue(block != net.minecraft.world.level.block.Blocks.AIR, "Unknown machine fixture " + ids[i]);
            level.setBlockAndUpdate(machines.get(i), block.defaultBlockState());
        }
        for (var pos : tanks) level.setBlockAndUpdate(pos, AllBlocks.FLUID_TANK.getDefaultState());
        for (var pos : braces) level.setBlockAndUpdate(pos, AllBlocks.ANDESITE_CASING.getDefaultState());
        Assembly[] moving = new Assembly[1];
        h.runAtTickTime(20, () -> {
            var tank = (com.simibubi.create.content.fluids.tank.FluidTankBlockEntity) level.getBlockEntity(tanks.getFirst());
            h.assertTrue(tank.getControllerBE().getWidth() == 2, "2x2 tank did not form");
            tank.getControllerBE().getTankInventory().setFluid(new net.neoforged.neoforge.fluids.FluidStack(net.minecraft.world.level.material.Fluids.WATER, 7000));
            for (int i = 0; i < 3; i++) {
                var f = ((SmartBlockEntity) level.getBlockEntity(machines.get(i))).getBehaviour(FaultBehaviour.TYPE);
                ChunkLifecycleGameTests.sample(f, i);
            }
        });
        for (int round = 0; round < 4; round++) {
            int step = round;
            h.runAtTickTime(25 + round * 20, () -> {
                var expected = new java.util.ArrayList<net.minecraft.nbt.CompoundTag>();
                for (var pos : machines) expected.add(((SmartBlockEntity) level.getBlockEntity(pos)).getBehaviour(FaultBehaviour.TYPE).snapshot());
                var parts = new java.util.ArrayList<BlockPos>(machines); parts.addAll(tanks); parts.addAll(braces);
                var assembly = assemble(h, origin, parts);
                moving[0] = assembly;
                for (int i = 0; i < 3; i++) {
                    var moved = assembly.plotPos().offset(machines.get(i).subtract(origin));
                    h.assertTrue(expected.get(i).equals(((SmartBlockEntity) level.getBlockEntity(moved)).getBehaviour(FaultBehaviour.TYPE).snapshot()), "Assembly changed machine " + i);
                }
            });
            h.runAtTickTime(30 + round * 20, () -> {
                var assembly = moving[0];
                var expected = new java.util.ArrayList<net.minecraft.nbt.CompoundTag>();
                for (var pos : machines) expected.add(((SmartBlockEntity) level.getBlockEntity(assembly.plotPos().offset(pos.subtract(origin)))).getBehaviour(FaultBehaviour.TYPE).snapshot());
                try {
                    call(null, Class.forName("dev.simulated_team.simulated.util.SimAssemblyHelper"), "disassembleSubLevel", void.class,
                        new Class<?>[]{net.minecraft.world.level.Level.class, type("sublevel.SubLevel"), BlockPos.class, BlockPos.class, Rotation.class, boolean.class},
                        level, assembly.subLevel(), assembly.plotPos(), origin, Rotation.CLOCKWISE_90, false);
                } catch (ClassNotFoundException e) { throw new AssertionError(e); }
                for (int i = 0; i < machines.size(); i++) {
                    machines.set(i, origin.offset(machines.get(i).subtract(origin).rotate(Rotation.CLOCKWISE_90)));
                    h.assertTrue(expected.get(i).equals(((SmartBlockEntity) level.getBlockEntity(machines.get(i))).getBehaviour(FaultBehaviour.TYPE).snapshot()), "Rotated disassembly swapped or reset machine " + i + " round " + step);
                }
                for (int i = 0; i < tanks.size(); i++) tanks.set(i, origin.offset(tanks.get(i).subtract(origin).rotate(Rotation.CLOCKWISE_90)));
                for (int i = 0; i < braces.size(); i++) braces.set(i, origin.offset(braces.get(i).subtract(origin).rotate(Rotation.CLOCKWISE_90)));
            });
            h.runAtTickTime(40 + round * 20, () -> {
                var controller = ((com.simibubi.create.content.fluids.tank.FluidTankBlockEntity) level.getBlockEntity(tanks.getFirst())).getControllerBE();
                h.assertTrue(controller != null && controller.getWidth() == 2, "Tank controller failed to reform round " + step);
                h.assertTrue(controller.getTankInventory().getFluidAmount() == 7000, "Tank contents changed round " + step);
                for (var pos : tanks) h.assertTrue(((com.simibubi.create.content.fluids.tank.FluidTankBlockEntity) level.getBlockEntity(pos)).getControllerBE() == controller, "Tank parts disagree about controller");
            });
        }
        h.runAtTickTime(105, () -> {
            var repaired = ((SmartBlockEntity) level.getBlockEntity(machines.get(2))).getBehaviour(FaultBehaviour.TYPE);
            h.assertTrue(repaired.state().graceTicks() > 0 && repaired.state().graceTicks() < 177, "Repeated assembly lost or renewed protection");
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) level.setChunkForced((origin.getX() >> 4) + x, (origin.getZ() >> 4) + z, false);
            h.succeed();
        });
    }

    private static FaultBehaviour movedFault(GameTestHelper helper, Assembly assembly) {
        var blockEntity = helper.getLevel().getBlockEntity(assembly.plotPos());
        helper.assertTrue(blockEntity instanceof SmartBlockEntity, "Machine was not moved into Sable plot");
        var fault = ((SmartBlockEntity) blockEntity).getBehaviour(FaultBehaviour.TYPE);
        helper.assertTrue(fault != null && fault.ensureState(), "Moving machine lost fault state");
        return fault;
    }

    static void checkStoredMachines(GameTestHelper h, Object holding, BlockPos center,
                                            List<net.minecraft.nbt.CompoundTag> expected) throws ClassNotFoundException {
        var type = type("sublevel.storage.serialization.SubLevelData");
        Object data = call(holding, type("sublevel.storage.HoldingSubLevel"), "data", type, new Class<?>[0]);
        var tag = (net.minecraft.nbt.CompoundTag) call(data, type, "fullTag", net.minecraft.nbt.CompoundTag.class, new Class<?>[0]);
        var chunks = tag.getCompound("plot").getCompound("chunks");
        int found = 0;
        for (var key : chunks.getAllKeys()) {
            var entities = chunks.getCompound(key).getList("block_entities", net.minecraft.nbt.Tag.TAG_COMPOUND);
            for (int i = 0; i < entities.size(); i++) {
                var saved = entities.getCompound(i);
                var pos = net.minecraft.world.level.block.entity.BlockEntity.getPosFromTag(saved);
                int index = pos.getY() - center.getY();
                if (index < 0 || index >= expected.size() || !pos.equals(center.above(index))) continue;
                var actual = saved.getCompound(FaultBehaviour.KEY);
                h.assertTrue(actual.equals(expected.get(index)), "Sable stored unexpected machine at tick "
                    + h.getTick() + ", before=" + expected.get(index) + ", stored=" + actual);
                found++;
            }
        }
        h.assertTrue(found == expected.size(), "Sable stored an incomplete machine set");
    }

    @GameTest(template = "empty", timeoutTicks = 130, batch = "sable_unload")
    public static void sableHoldingUnloadReloadKeepsExactWearFaultAndProtection(GameTestHelper h) {
        var origin = new BlockPos(600003, 80, 600003);
        h.getLevel().setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, true);
        for (int i = 0; i < 3; i++) h.getLevel().setBlockAndUpdate(origin.above(i), AllBlocks.MECHANICAL_PRESS.getDefaultState());
        Assembly[] assembly = new Assembly[1];
        Object[] container = new Object[1], holdingMap = new Object[1];
        java.util.UUID[] id = new java.util.UUID[1];
        var expected = new java.util.ArrayList<net.minecraft.nbt.CompoundTag>();
        var old = new java.util.ArrayList<SmartBlockEntity>();
        var parts = new java.util.ArrayList<>(List.of(origin, origin.above(), origin.above(2)));
        // World origin is x=3 within its holding chunk, plot anchor is x=8. A ten-block row
        // crosses two plot chunks, while all tested blocks share the one released world ticket.
        for (int x = 0; x <= 9; x++) {
            var log = origin.above(3).east(x);
            PurityGameTests.installLog(h, log, 94 - 7 * x);
            parts.add(log);
        }
        h.runAtTickTime(5, () -> assembly[0] = assemble(h, origin, parts));
        h.runAtTickTime(10, () -> {
            var at = assembly[0].plotPos();
            h.assertTrue((at.getX() >> 4) != (at.east(9).getX() >> 4), "Material fixture must span two plot chunks");
            for (int i = 0; i < 3; i++) {
                var machine = (SmartBlockEntity) h.getLevel().getBlockEntity(assembly[0].plotPos().above(i));
                old.add(machine);
                expected.add(ChunkLifecycleGameTests.sample(machine.getBehaviour(FaultBehaviour.TYPE), i));
            }
            try {
                container[0] = call(null, type("api.sublevel.SubLevelContainer"), "getContainer", type("api.sublevel.ServerSubLevelContainer"), new Class<?>[]{net.minecraft.server.level.ServerLevel.class}, h.getLevel());
                holdingMap[0] = call(container[0], type("api.sublevel.ServerSubLevelContainer"), "getHoldingChunkMap", type("sublevel.storage.holding.SubLevelHoldingChunkMap"), new Class<?>[0]);
                id[0] = (java.util.UUID) call(assembly[0].subLevel(), type("sublevel.SubLevel"), "getUniqueId", java.util.UUID.class, new Class<?>[0]);
                Object ticket = type("api.sublevel.ticket.SubLevelLoadingTicketType").getField("COMMAND_FORCED").get(null);
                h.assertTrue((boolean) call(container[0], type("api.sublevel.ServerSubLevelContainer"), "removeForceLoadTicket", boolean.class,
                    new Class<?>[]{type("sublevel.ServerSubLevel"), type("api.sublevel.ticket.SubLevelLoadingTicketType"), Object.class}, assembly[0].subLevel(), ticket, Unit.INSTANCE), "Sable force ticket was not removed");
                // Exercise Sable's real serializer, holding store and body removal, not an NBT read on the same BE.
                call(holdingMap[0], type("sublevel.storage.holding.SubLevelHoldingChunkMap"), "moveToUnloaded", void.class,
                    new Class<?>[]{type("sublevel.ServerSubLevel"), net.minecraft.world.level.ChunkPos.class}, assembly[0].subLevel(), new net.minecraft.world.level.ChunkPos(origin));
                var holding = call(holdingMap[0], type("sublevel.storage.holding.SubLevelHoldingChunkMap"), "getHoldingSubLevel", type("sublevel.storage.HoldingSubLevel"), new Class<?>[]{java.util.UUID.class}, id[0]);
                checkStoredMachines(h, holding, at, expected);
                call(container[0], type("api.sublevel.SubLevelContainer"), "processSubLevelRemovals", void.class, new Class<?>[0]);
                h.getLevel().setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, false);
                call(holdingMap[0], type("sublevel.storage.holding.SubLevelHoldingChunkMap"), "updateChunkStatus", void.class,
                    new Class<?>[]{net.minecraft.world.level.ChunkPos.class, boolean.class}, new net.minecraft.world.level.ChunkPos(origin), false);
                h.assertTrue(call(container[0], type("api.sublevel.SubLevelContainer"), "getSubLevel", type("sublevel.SubLevel"), new Class<?>[]{java.util.UUID.class}, id[0]) == null, "Sable unload API retained active body");
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
        h.onEachTick(() -> {
            if (h.getTick() <= 10 || h.getTick() >= 75) return;
            try {
                h.assertTrue(call(container[0], type("api.sublevel.SubLevelContainer"), "getSubLevel", type("sublevel.SubLevel"),
                    new Class<?>[]{java.util.UUID.class}, id[0]) == null, "Sable body reactivated at tick " + h.getTick());
            } catch (ClassNotFoundException e) { throw new AssertionError(e); }
        });
        h.runAtTickTime(75, () -> {
            try {
                h.assertTrue(call(container[0], type("api.sublevel.SubLevelContainer"), "getSubLevel", type("sublevel.SubLevel"), new Class<?>[]{java.util.UUID.class}, id[0]) == null, "Sable body stayed active while unloaded");
                var holding = call(holdingMap[0], type("sublevel.storage.holding.SubLevelHoldingChunkMap"), "getHoldingSubLevel", type("sublevel.storage.HoldingSubLevel"), new Class<?>[]{java.util.UUID.class}, id[0]);
                h.assertTrue(holding != null, "Unloaded Sable state missing");
                checkStoredMachines(h, holding, assembly[0].plotPos(), expected);
                call(holdingMap[0], type("sublevel.storage.holding.SubLevelHoldingChunkMap"), "loadHoldingSubLevel", void.class, new Class<?>[]{type("sublevel.storage.HoldingSubLevel")}, holding);
                var body = call(container[0], type("api.sublevel.SubLevelContainer"), "getSubLevel", type("sublevel.SubLevel"), new Class<?>[]{java.util.UUID.class}, id[0]);
                h.assertTrue(body != null && body != assembly[0].subLevel(), "Sable body was not reconstructed");
                var plot = call(body, type("sublevel.SubLevel"), "getPlot", type("sublevel.plot.LevelPlot"), new Class<?>[0]);
                var center = (BlockPos) call(plot, type("sublevel.plot.LevelPlot"), "getCenterBlock", BlockPos.class, new Class<?>[0]);
                for (int x = 0; x <= 9; x++) PurityGameTests.checkLog(h, center.above(3).east(x), 94 - 7 * x);
                for (int i = 0; i < 3; i++) {
                    var machine = (SmartBlockEntity) h.getLevel().getBlockEntity(center.above(i));
                    h.assertTrue(machine != old.get(i), "Sable reused old BE");
                    var actual = machine.getBehaviour(FaultBehaviour.TYPE).snapshot();
                    h.assertTrue(expected.get(i).equals(actual), "Sable reload changed state " + i + ", before=" + expected.get(i) + ", after=" + actual);
                }
                dev.createfaults.CreateFaults.LOGGER.info("FAULTS_SABLE_UNLOAD_EXACT states=3 unloadedTicks=65 uuid={}", id[0]);
                h.succeed();
            } catch (ClassNotFoundException e) { throw new AssertionError(e); }
        });
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void movingMachineAgesOnceRepairsAndSurvivesDisassembly(GameTestHelper helper) {
        helper.setBlock(MACHINE, AllBlocks.MECHANICAL_PRESS.get());
        Assembly[] assembled = new Assembly[1];
        double[] before = new double[1];
        helper.runAtTickTime(5, () -> {
            var fault = behaviour(helper, MACHINE);
            setCondition(helper, fault, .35, false);
            before[0] = fault.state().durability();
            assembled[0] = assemble(helper);
            helper.assertTrue(Math.abs(movedFault(helper, assembled[0]).state().durability() - before[0]) < .001, "Assembly reset wear");
        });
        helper.runAtTickTime(15, () -> {
            var fault = movedFault(helper, assembled[0]);
            double loss = before[0] - fault.state().durability();
            helper.assertTrue(loss >= .004 && loss <= .006, "Moving machine did not age exactly once per tick: " + loss);
            setCondition(helper, fault, .1, true);
            var player = helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
            player.getAbilities().mayBuild = true;
            player.setItemInHand(InteractionHand.MAIN_HAND, AllItems.WRENCH.asStack());
            var pos = assembled[0].plotPos();
            var event = new PlayerInteractEvent.RightClickBlock(player, InteractionHand.MAIN_HAND, pos,
                new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
            NeoForge.EVENT_BUS.post(event);
            helper.assertTrue(event.isCanceled() && !fault.state().jammed(), "Wrench interaction did not repair moving machine");
            before[0] = fault.state().durability();
            try {
                call(null, Class.forName("dev.simulated_team.simulated.util.SimAssemblyHelper"), "disassembleSubLevel", void.class,
                    new Class<?>[]{net.minecraft.world.level.Level.class, type("sublevel.SubLevel"), BlockPos.class, BlockPos.class, Rotation.class, boolean.class},
                    helper.getLevel(), assembled[0].subLevel(), pos, helper.absolutePos(MACHINE), Rotation.NONE, false);
            } catch (ClassNotFoundException e) { throw new AssertionError(e); }
            var restored = behaviour(helper, MACHINE);
            helper.assertTrue(Math.abs(restored.state().durability() - before[0]) < .001, "Disassembly reset service life");
            helper.assertTrue(restored.state().graceTicks() > 0, "Disassembly lost repair grace");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void movingMachineScrapsAtItsPhysicalPosition(GameTestHelper helper) {
        helper.setBlock(MACHINE, AllBlocks.MECHANICAL_PRESS.get());
        Assembly[] assembled = new Assembly[1];
        helper.runAtTickTime(5, () -> {
            behaviour(helper, MACHINE);
            assembled[0] = assemble(helper);
            setCondition(helper, movedFault(helper, assembled[0]), 0, false);
        });
        helper.runAtTickTime(10, () -> {
            helper.assertTrue(helper.getLevel().getBlockState(assembled[0].plotPos()).isAir(), "Destroyed moving machine remains in plot");
            helper.assertItemEntityNotPresent(AllBlocks.MECHANICAL_PRESS.asItem());
            helper.assertItemEntityCountIs(Items.IRON_NUGGET, MACHINE, 6, 4);
            helper.succeed();
        });
    }
}
