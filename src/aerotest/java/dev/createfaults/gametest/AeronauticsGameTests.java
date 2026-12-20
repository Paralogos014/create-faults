package dev.createfaults.gametest;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.api.FaultApi;
import dev.createfaults.api.FaultLinkedKinetics;
import dev.createfaults.api.FaultWorkProvider;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.createfaults.gametest.FaultGameTests.*;

/** Only compiled with -PgameTests -Paeronautics; runs against the real optional mods. */
@GameTestHolder("create_faults")
@PrefixGameTestTemplate(false)
public final class AeronauticsGameTests {
    private static SmartBlockEntity place(GameTestHelper helper, String id) {
        var key = ResourceLocation.parse(id);
        helper.assertTrue(BuiltInRegistries.BLOCK.containsKey(key), "Missing suite block: " + id);
        helper.setBlock(MACHINE, BuiltInRegistries.BLOCK.get(key));
        return helper.getBlockEntity(MACHINE);
    }

    private static Object invoke(Object object, String name) {
        try { return object.getClass().getMethod(name).invoke(object); }
        catch (ReflectiveOperationException e) { throw new AssertionError(name, e); }
    }

    private static void field(Object object, String name, Object value) {
        for (Class<?> type = object.getClass(); type != null; type = type.getSuperclass()) {
            try {
                var field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(object, value);
                return;
            } catch (NoSuchFieldException ignored) {
            } catch (ReflectiveOperationException e) { throw new AssertionError(name, e); }
        }
        throw new AssertionError("Missing field " + name);
    }

    @GameTest(template = "empty")
    public static void hotAirBurnerOutputFollowsWearAndRepair(GameTestHelper helper) {
        place(helper, "aeronautics:adjustable_burner");
        helper.setBlock(2, 1, 2, Blocks.REDSTONE_BLOCK);
        helper.runAtTickTime(5, () -> checkGas(helper, false));
    }

    @GameTest(template = "empty")
    public static void steamVentOutputFollowsWearAndRepair(GameTestHelper helper) {
        helper.setBlock(2, 1, 2, com.simibubi.create.AllBlocks.FLUID_TANK.get());
        place(helper, "aeronautics:steam_vent");
        helper.runAtTickTime(5, () -> checkGas(helper, true));
    }

    private static void checkGas(GameTestHelper helper, boolean steam) {
        SmartBlockEntity machine = helper.getBlockEntity(MACHINE);
        if (steam) {
            // Isolate fault scaling from the boiler's independently tested supply calculation.
            field(machine, "efficiency", 1d);
            field(machine, "signalStrength", 15);
        }
        helper.assertTrue(machine instanceof FaultWorkProvider, "Gas emitter adapter was not applied");
        var fault = behaviour(helper, MACHINE);
        setCondition(helper, fault, 1, false);
        double full = (double) invoke(machine, "getGasOutput");
        helper.assertTrue(full > 0, "Gas fixture has no supply");
        setCondition(helper, fault, .35, false);
        helper.assertTrue(Math.abs((double) invoke(machine, "getGasOutput") / full - .8) < 1e-6, "Worn gas output is not 80%");
        setCondition(helper, fault, .1, true);
        helper.assertTrue((double) invoke(machine, "getGasOutput") == 0, "Faulty emitter still produces gas");
        helper.assertFalse((boolean) invoke(machine, "canOutputGas"), "Faulty gas provider remains active");
        helper.assertTrue(fault.repair(), "Emitter cannot be repaired");
        helper.assertTrue((double) invoke(machine, "getGasOutput") > 0, "Repaired emitter did not resume");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void propellerFaultOverridesCachedThrust(GameTestHelper helper) {
        SmartBlockEntity propeller = place(helper, "aeronautics:andesite_propeller");
        helper.runAtTickTime(5, () -> {
            field(propeller, "rotationSpeed", 20f);
            var fault = behaviour(helper, MACHINE);
            helper.assertTrue(Math.abs((double) invoke(propeller, "getThrust")) > 0, "Propeller fixture has no thrust");
            setCondition(helper, fault, .1, true);
            helper.assertTrue((double) invoke(propeller, "getThrust") == 0, "Cached rotation still generates thrust");
            helper.assertTrue((double) invoke(propeller, "getAirflow") == 0, "Cached rotation still generates airflow");
            helper.assertFalse((boolean) invoke(propeller, "isActive"), "Faulty propeller actor is active");
            helper.assertTrue(fault.repair(), "Propeller repair failed");
            helper.assertTrue(Math.abs((double) invoke(propeller, "getThrust")) > 0, "Repaired propeller did not resume");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void auxiliaryAxleSharesOneMachineLifetime(GameTestHelper helper) {
        KineticBlockEntity machine = (KineticBlockEntity) place(helper, "simulated:analog_transmission");
        helper.runAtTickTime(5, () -> {
            helper.assertTrue(machine instanceof FaultLinkedKinetics, "Auxiliary axle bridge missing");
            var extra = ((FaultLinkedKinetics) machine).createFaults$linkedKinetics();
            helper.assertTrue(extra != null && FaultApi.owner(extra) == machine, "Auxiliary axle has wrong state owner");
            var fault = behaviour(helper, MACHINE);
            var extraFault = extra.getBehaviour(FaultBehaviour.TYPE);
            helper.assertTrue(extraFault != null && !extraFault.ensureState() && extraFault.state() == null, "Auxiliary axle has a second lifetime");
            extra.setSpeed(64);
            setCondition(helper, fault, .35, false);
            helper.assertTrue(Math.abs(extra.getSpeed() - 51.2) < .001, "Auxiliary axle did not inherit wear efficiency");
            setCondition(helper, fault, .1, true);
            helper.assertTrue(extra.getSpeed() == 0, "Auxiliary axle bypassed parent fault");
            helper.assertTrue(fault.repair(), "Transmission repair failed");
            helper.assertTrue(extra.getSpeed() > 0, "Auxiliary axle did not resume");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void offroadWheelDriveSpeedStopsOnFault(GameTestHelper helper) {
        KineticBlockEntity wheel = (KineticBlockEntity) place(helper, "offroad:wheel_mount");
        helper.runAtTickTime(5, () -> {
            var fault = behaviour(helper, MACHINE);
            wheel.setSpeed(64);
            helper.assertTrue(wheel.getSpeed() != 0, "Wheel fixture has no drive speed");
            setCondition(helper, fault, .1, true);
            helper.assertTrue(wheel.getSpeed() == 0, "Wheel physics drive input remains powered");
            helper.assertTrue(fault.repair(), "Wheel repair failed");
            helper.assertTrue(wheel.getSpeed() > 0, "Wheel drive did not resume");
            helper.succeed();
        });
    }
}
