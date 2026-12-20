package dev.createfaults.gametest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Unit;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.joml.Vector3d;
import java.util.List;
import static dev.createfaults.gametest.FaultGameTests.*;
import static dev.createfaults.gametest.SableLifecycleGameTests.*;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("create_faults")
@PrefixGameTestTemplate(false)
public final class FlightGameTests {
    public record Aircraft(Object body, BlockPos motor, BlockPos propeller) {}
    public static Aircraft assembleAircraft(GameTestHelper h, BlockPos origin) {
        try {
            var top = origin.above();
            Object bounds = type("companion.math.BoundingBox3i").getConstructor(int.class, int.class, int.class, int.class, int.class, int.class)
                .newInstance(origin.getX(), origin.getY(), origin.getZ(), top.getX(), top.getY(), top.getZ());
            Object body = call(null, type("api.SubLevelAssemblyHelper"), "assembleBlocks", type("sublevel.ServerSubLevel"),
                new Class<?>[]{net.minecraft.server.level.ServerLevel.class, BlockPos.class, Iterable.class, type("companion.math.BoundingBox3ic")},
                h.getLevel(), origin, List.of(origin, top), bounds);
            Object plot = call(body, type("sublevel.SubLevel"), "getPlot", type("sublevel.plot.LevelPlot"), new Class<?>[0]);
            BlockPos center = (BlockPos) call(plot, type("sublevel.plot.LevelPlot"), "getCenterBlock", BlockPos.class, new Class<?>[0]);
            Object container = call(null, type("api.sublevel.SubLevelContainer"), "getContainer", type("api.sublevel.ServerSubLevelContainer"), new Class<?>[]{net.minecraft.server.level.ServerLevel.class}, h.getLevel());
            Object ticket = type("api.sublevel.ticket.SubLevelLoadingTicketType").getField("COMMAND_FORCED").get(null);
            call(container, type("api.sublevel.ServerSubLevelContainer"), "addForceLoadTicket", boolean.class,
                new Class<?>[]{type("sublevel.ServerSubLevel"), type("api.sublevel.ticket.SubLevelLoadingTicketType"), Object.class}, body, ticket, Unit.INSTANCE);
            return new Aircraft(body, center, center.above());
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private static Vector3d position(Aircraft craft) {
        try {
            Object pose = call(craft.body(), type("sublevel.SubLevel"), "logicalPose", type("companion.math.Pose3d"), new Class<?>[0]);
            return new Vector3d((Vector3d) call(pose, type("companion.math.Pose3d"), "position", Vector3d.class, new Class<?>[0]));
        } catch (ClassNotFoundException e) { throw new AssertionError(e); }
    }
    private static double verticalVelocity(Aircraft craft) {
        try { return ((Vector3d) type("sublevel.ServerSubLevel").getField("latestLinearVelocity").get(craft.body())).y; }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private static FaultBehaviour fault(GameTestHelper h, Aircraft craft) {
        return ((SmartBlockEntity) h.getLevel().getBlockEntity(craft.propeller())).getBehaviour(FaultBehaviour.TYPE);
    }
    private static double thrust(GameTestHelper h, Aircraft craft) {
        var prop = h.getLevel().getBlockEntity(craft.propeller());
        try { return Math.abs((double) prop.getClass().getMethod("getThrust").invoke(prop)); }
        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private static void speed(GameTestHelper h, Aircraft craft, int rpm) {
        ((CreativeMotorBlockEntity) h.getLevel().getBlockEntity(craft.motor())).generatedSpeed.setValue(rpm);
    }
    @GameTest(template = "empty", timeoutTicks = 800, batch = "flight")
    public static void flightTakeoffWearFaultRepairLanding(GameTestHelper h) {
        BlockPos origin = h.absolutePos(new BlockPos(3, 12, 3));
        h.getLevel().setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, true);
        h.getLevel().setBlockAndUpdate(origin, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, Direction.UP));
        var propeller = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("aeronautics:andesite_propeller")).defaultBlockState().setValue(BlockStateProperties.FACING, Direction.UP);
        h.getLevel().setBlockAndUpdate(origin.above(), propeller);
        Aircraft[] craft = new Aircraft[1];
        double[] heights = new double[3];
        h.runAtTickTime(5, () -> {
            craft[0] = assembleAircraft(h, origin); speed(h, craft[0], -128); heights[0] = position(craft[0]).y;
            h.assertTrue(h.getLevel().getBlockState(origin).isAir() && h.getLevel().getBlockState(origin.above()).isAir(), "Assembly left original blocks in flight path");
        });
        for (int tick = 20; tick <= 600; tick += 20) {
            int sample = tick;
            h.runAtTickTime(tick, () -> CreateFaults.LOGGER.info("FLIGHT_SAMPLE tick={} y={} vy={} thrust={} wear={}", sample, position(craft[0]).y, verticalVelocity(craft[0]), thrust(h, craft[0]), fault(h, craft[0]).state().durability()));
        }
        h.runAtTickTime(80, () -> {
            h.assertTrue(position(craft[0]).y > heights[0] + 1, "Aircraft did not take off under real propeller thrust");
            heights[1] = thrust(h, craft[0]);
            setCondition(h, fault(h, craft[0]), .35, false);
        });
        h.runAtTickTime(130, () -> {
            h.assertTrue(thrust(h, craft[0]) > 0 && thrust(h, craft[0]) < heights[1] * .85, "Wear did not reduce flight thrust");
            setCondition(h, fault(h, craft[0]), .1, true);
            heights[2] = verticalVelocity(craft[0]);
        });
        h.runAtTickTime(160, () -> {
            h.assertTrue(thrust(h, craft[0]) == 0, "Fault retained lift");
            h.assertTrue(verticalVelocity(craft[0]) < heights[2], "Fault did not change physical flight motion");
            double before = fault(h, craft[0]).state().durability();
            h.assertTrue(fault(h, craft[0]).repair(), "In-flight repair failed");
            h.assertTrue(fault(h, craft[0]).state().durability() == before, "Flight repair renewed lifetime");
        });
        h.runAtTickTime(200, () -> {
            h.assertTrue(thrust(h, craft[0]) > 0, "Repaired aircraft did not regain lift");
            speed(h, craft[0], 0);
        });
        h.runAtTickTime(620, () -> {
            CreateFaults.LOGGER.info("FLIGHT_FINAL position={} velocity={}", position(craft[0]), verticalVelocity(craft[0]));
            h.assertTrue(Math.abs(verticalVelocity(craft[0])) < .1, "Aircraft has not landed");
            double remaining = fault(h, craft[0]).state().durability();
            try {
                call(null, Class.forName("dev.simulated_team.simulated.util.SimAssemblyHelper"), "disassembleSubLevel", void.class,
                    new Class<?>[]{net.minecraft.world.level.Level.class, type("sublevel.SubLevel"), BlockPos.class, BlockPos.class, Rotation.class, boolean.class},
                    h.getLevel(), craft[0].body(), craft[0].motor(), origin, Rotation.NONE, false);
            } catch (ClassNotFoundException e) { throw new AssertionError(e); }
            FaultBehaviour restored = ((SmartBlockEntity) h.getLevel().getBlockEntity(origin.above())).getBehaviour(FaultBehaviour.TYPE);
            h.assertTrue(Math.abs(restored.state().durability() - remaining) < .001, "Landing/disassembly renewed lifetime");
            CreateFaults.LOGGER.info("CREATE_FAULTS_FLIGHT_PASSED");
            h.succeed();
        });
    }
}
