package dev.createfaults.persistencetest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.FaultWorkProvider;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static dev.createfaults.persistencetest.PersistenceAcceptance.check;

/** Fixed test stands. Only ordinary world tickers drive movement, gas output and wear. */
final class AviationLoad {
    private static final int RPM = -128;
    // The factory occupies at most chunks 64..71 in each axis.
    private static final int CX = 72, CZ = 64, Y = 300;
    private final ServerLevel level;
    private final int devices;
    private final List<Stand> stands = new ArrayList<>();
    private int ticks;

    AviationLoad(ServerLevel level, int devices) {
        check(ModList.get().isLoaded("aeronautics") && devices >= 2 && devices <= 128 && devices % 2 == 0,
            "Expected Aeronautics and 2..128 devices in pairs");
        this.level = level;
        this.devices = devices;
        // Prepare terrain before measurement. Place actual devices with the factory, after the player-only stage.
        for (int z = CZ; z < CZ + (devices + 15) / 16; z++) {
            level.setChunkForced(CX, z, true);
            level.getChunk(CX, z);
        }
    }

    private void place(BlockPos pos, BlockState state) {
        check(level.isEmptyBlock(pos) && level.setBlockAndUpdate(pos, state), "Occupied aviation fixture at " + pos);
    }

    void setup() throws ReflectiveOperationException {
        check(stands.isEmpty(), "Repeated aviation setup");
        var facing = BlockStateProperties.FACING;
        var prop = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("aeronautics:andesite_propeller"))
            .defaultBlockState().setValue(facing, Direction.UP);
        var heat = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("aeronautics:adjustable_burner")).defaultBlockState();
        for (int i = 0; i < devices; i++) {
            var pos = new BlockPos(CX * 16 + 2 + 4 * (i % 4), Y, CZ * 16 + 2 + 4 * (i / 4));
            boolean rotary = (i & 1) == 0;
            if (rotary) {
                place(pos.below(), AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(facing, Direction.UP));
                ((CreativeMotorBlockEntity)level.getBlockEntity(pos.below())).generatedSpeed.setValue(RPM);
            } else {
                place(pos.below(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            }
            var state = rotary ? prop : heat;
            place(pos, state);
            var machine = (SmartBlockEntity)level.getBlockEntity(pos);
            check(rotary ? machine instanceof KineticBlockEntity : machine instanceof FaultWorkProvider,
                "Missing aviation adapter at " + pos);
            stands.add(new Stand(machine, machine.getClass().getMethod(rotary ? "getThrust" : "getGasOutput")));
        }
        CreateFaults.LOGGER.info("FAULTS_AVIATION_START devices={} propellers={} burners={} rpm={}",
            devices, devices / 2, devices / 2, RPM);
    }

    void afterTick() throws ReflectiveOperationException {
        if (++ticks % 20 == 0)
            for (var stand : stands) stand.sample();
    }

    JsonObject finish(int factoryTicks) throws ReflectiveOperationException {
        check(stands.size() == devices && ticks == factoryTicks && ticks >= 40, "Incomplete aviation run");
        var rows = new JsonArray();
        for (var stand : stands) {
            if (ticks % 20 != 0) stand.sample();
            rows.add(stand.result());
        }
        var out = new JsonObject();
        out.addProperty("devices", devices);
        out.addProperty("propellers", devices/2);
        out.addProperty("burners", devices/2);
        out.addProperty("ticks", ticks);
        out.addProperty("rpm", RPM);
        out.addProperty("samplesPerDevice", (ticks + 19) / 20);
        out.add("stands", rows);
        CreateFaults.LOGGER.info("FAULTS_AVIATION_PASSED devices={} ticks={} samplesPerDevice={}",
            devices, ticks, (ticks + 19) / 20);
        return out;
    }

    private final class Stand {
        private final SmartBlockEntity device;
        private final Method output;
        private final FaultBehaviour wear;
        private double lastDurability = Double.POSITIVE_INFINITY;
        private double minimum = Double.POSITIVE_INFINITY, maximum;
        private int samples;

        Stand(SmartBlockEntity device, Method output) {
            this.device = device;
            this.output = output;
            wear = device.getBehaviour(FaultBehaviour.TYPE);
            check(wear != null, "Aviation fault behaviour missing at " + device.getBlockPos());
        }

        void sample() throws ReflectiveOperationException {
            var condition = wear.state();
            if (device.isRemoved() || level.getBlockEntity(device.getBlockPos()) != device ||
                condition == null || condition.jammed() || condition.graceTicks() != 0 ||
                !(condition.durability() > 0 && condition.durability() < lastDurability))
                throw new AssertionError("Missing aviation tick or reset at " + device.getBlockPos() + " tick " + ticks);
            if (device instanceof KineticBlockEntity kinetic)
                check(kinetic.getSpeed() == RPM, "Propeller lost its drive");
            else check(((FaultWorkProvider)device).createFaults$isWorking(), "Burner lost its supply");
            double value = Math.abs((double)output.invoke(device));
            check(value > 0 && Double.isFinite(value), "Invalid thrust or hot air output");
            minimum = Math.min(minimum, value);
            maximum = Math.max(maximum, value);
            lastDurability = condition.durability();
            samples++;
        }

        JsonObject result() {
            var pos = device.getBlockPos();
            var out = new JsonObject();
            out.addProperty("x", pos.getX());
            out.addProperty("y", pos.getY());
            out.addProperty("z", pos.getZ());
            out.addProperty("block", BuiltInRegistries.BLOCK.getKey(device.getBlockState().getBlock()).toString());
            out.addProperty("samples", samples);
            out.addProperty("minimumOutput", minimum);
            out.addProperty("maximumOutput", maximum);
            out.addProperty("durability", lastDurability);
            return out;
        }
    }
}
