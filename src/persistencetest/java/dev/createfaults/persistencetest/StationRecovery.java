package dev.createfaults.persistencetest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.core.WearEngine;
import dev.createfaults.data.FaultProfiles;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.workstation.MaterialStationEntity;
import dev.createfaults.workstation.Workstations;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.List;

import static dev.createfaults.persistencetest.PersistenceAcceptance.check;

/** Real station inventories and powered batches in the same region and plot as the restart fixtures. */
final class StationRecovery {
    private static final String PHASE = System.getProperty("faults.persistencePhase");
    private static final List<Fixture> fixtures = new ArrayList<>();
    private static boolean dirty;

    private enum Role { PURIFIER, BLENDER, SPLIT }

    private record Fixture(BlockPos pos, boolean aero, Role role) {
        String name() { return (aero ? "sable_" : "ground_") + role.name().toLowerCase(java.util.Locale.ROOT); }
        int precision() { return (aero ? 87 : 72) + 5 * role.ordinal(); }
        int setting() {
            return switch (role) {
                case PURIFIER -> aero ? 83 : 68;
                case BLENDER -> aero ? 7 : 3;
                case SPLIT -> aero ? 6 : 4;
            };
        }
        boolean redstone() { return aero ? role == Role.BLENDER : role == Role.PURIFIER; }
        boolean jammed() { return aero ? role != Role.PURIFIER : role == Role.PURIFIER; }
        int inputs() { return role == Role.PURIFIER ? 1 : 2; }

        MaterialStationEntity station(ServerLevel level) {
            check(level.getBlockEntity(pos) instanceof MaterialStationEntity, "Missing " + name() + " at " + pos);
            var station = (MaterialStationEntity) level.getBlockEntity(pos);
            check(station.blender() == (role != Role.PURIFIER), "Wrong station at " + pos);
            return station;
        }

        ItemStack lot(int lane, int count, int grade) {
            var stack = MaterialPurity.set(new ItemStack(Items.RAW_COPPER, count), grade);
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(name() + (lane == 0 ? "-A" : "-B")));
            return stack;
        }

        void fill(MaterialStationEntity station) {
            for (int lane = 0; lane < inputs(); lane++) {
                int grade = (lane == 0 ? 61 : 80) + (aero ? 2 : 0) - (dirty ? 11 : 0);
                int count = (dirty ? 17 : 11) + lane + role.ordinal();
                check(station.inventory().insertItem(lane, lot(lane, count, grade), false).isEmpty(),
                    "Failed to load " + name() + " lane " + lane);
            }
        }
    }

    private static List<Fixture> group(BlockPos origin, boolean aero) {
        return List.of(new Fixture(origin.east(), aero, Role.PURIFIER),
            new Fixture(origin.east(2), aero, Role.BLENDER),
            new Fixture(origin.east(2).south(), aero, Role.SPLIT));
    }

    static void seed(ServerLevel level, BlockPos origin, boolean aero) {
        for (var f : group(origin, aero)) {
            fixtures.add(f);
            var block = f.role == Role.PURIFIER ? Workstations.PURIFIER.get() : Workstations.BLENDER.get();
            level.setBlockAndUpdate(f.pos, block.defaultBlockState());
            var station = f.station(level);
            // Use the same fixed-precision manufacturing path as a data-pack recipe.
            var machine = new ItemStack(block);
            var quality = new CompoundTag();
            quality.putInt("precision", f.precision());
            var data = new CompoundTag();
            data.put(FaultBehaviour.QUALITY, quality);
            machine.set(DataComponents.BLOCK_ENTITY_DATA, CustomData.of(data));
            MachineItems.initialize(machine);
            PersistenceAcceptance.fault(level, f.pos).restoreSnapshot(MachineItems.snapshot(machine));

            if (f.role != Role.SPLIT) level.setBlockAndUpdate(f.pos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            station.setSetting(f.setting());
            station.setRedstoneControl(f.redstone());
            f.fill(station);
            level.setBlockAndUpdate(f.pos.below(), AllBlocks.CREATIVE_MOTOR.getDefaultState()
                .setValue(BlockStateProperties.FACING, Direction.UP));
            var motor = (CreativeMotorBlockEntity) level.getBlockEntity(f.pos.below());
            motor.generatedSpeed.setValue(switch (f.role) {
                case PURIFIER -> 24;
                case BLENDER -> 32;
                case SPLIT -> 256;
            });
        }
    }

    /** Trigger a failure via the wear engine with a deterministic roll, then exercise real repair. */
    private static void condition(MaterialStationEntity station, Fixture f) {
        var fault = station.getBehaviour(FaultBehaviour.TYPE);
        var policy = FaultProfiles.machine(station.getBlockState().getBlock()).policy();
        var state = fault.snapshot();
        double worn = state.getDouble("maximum") * policy.criticalRatio() * (0.45 + f.role.ordinal() * 0.1);
        state.putDouble("durability", Math.min(worn, state.getDouble("durability") - (dirty ? 123 : 17)));
        state.putBoolean("jammed", false);
        state.putInt("grace", 0);
        fault.restoreSnapshot(state);
        WearEngine.tick(fault.state(), policy, true, 1, () -> 0);
        check(fault.state().jammed(), "Wear did not trigger a real fault on " + f.name());
        fault.restoreSnapshot(fault.snapshot()); // Publish the new efficiency to the kinetic adapter.
        if (f.jammed() == dirty) {
            double before = fault.state().durability();
            check(fault.repair() && fault.state().durability() == before, "Repair failed on " + f.name());
            for (int i = 0; i < 13 + f.role.ordinal() * 7; i++) fault.tickPortable(false, 0);
        }
        station.setChanged();
    }

    static void arm(ServerLevel level) {
        for (var f : fixtures) {
            var station = f.station(level);
            // Freeze work after real processing. Subsequent arms keep the loaded progress, even if
            // Sable rebuilds the kinetic network. Top up through automation without replacing the lot.
            var motor = (CreativeMotorBlockEntity) level.getBlockEntity(f.pos.below());
            motor.generatedSpeed.setValue(0);
            if (PHASE.startsWith("arm_")) {
                var io = station.inventory();
                for (int i = 0; i < f.inputs(); i++) {
                    var item = io.getStackInSlot(i);
                    check(!item.isEmpty() && io.insertItem(i, item.copyWithCount(1), false).isEmpty(),
                        "Could not top up " + f.name());
                }
            }
            condition(station, f);
        }
    }

    static void changeUncommitted(ServerLevel level) {
        dirty = true;
        for (var f : fixtures) {
            var station = f.station(level);
            // Empty visible and queued products using the player path. A panel change clears progress.
            for (int i = 0; i < 5 && !station.take().isEmpty(); i++) {}
            check(station.take().isEmpty(), "Failed to empty " + f.name());
            station.setSetting(f.role == Role.PURIFIER ? 91 : 2);
            station.setRedstoneControl(!f.redstone());
            f.fill(station);
            condition(station, f);
        }
    }

    private static void checkSplit(ServerLevel level, Fixture f, MaterialStationEntity station, CompoundTag panel) {
        var io = station.inventory();
        var high = ItemStack.parseOptional(level.registryAccess(), panel.getCompound("MaterialSlot4"));
        // Ground: 2*61 + 3*80 = 362. Sable: 3*63 + 2*82 = 353.
        int low = f.aero ? 70 : 72;
        check(station.progress() == 0 && panel.getInt("MaterialQueuedSlot") == (f.aero ? 2 : 3)
            && ItemStack.matches(io.getStackInSlot(2), f.lot(0, 2, low))
            && ItemStack.matches(io.getStackInSlot(3), f.lot(1, f.aero ? 2 : 1, f.aero ? low + 1 : low))
            && ItemStack.matches(high, f.lot(f.aero ? 0 : 1, f.aero ? 1 : 2, low + 1)),
            "Lost split grade or output metadata on " + f.name() + ": " + panel);
    }

    /** Observe only. In particular, never call ensureState() while verifying a loaded station. */
    private static CompoundTag observe(ServerLevel level, Fixture f) {
        var station = f.station(level);
        var saved = station.saveWithFullMetadata(level.registryAccess());
        var panel = new CompoundTag();
        for (String key : saved.getAllKeys()) if (key.startsWith("Material")) panel.put(key, saved.get(key).copy());
        var wear = saved.getCompound(FaultBehaviour.KEY);
        var fault = station.getBehaviour(FaultBehaviour.TYPE);
        check(FaultBehaviour.validSnapshot(wear) && fault != null && fault.state() != null && wear.equals(fault.snapshot())
            && fault.precision() == f.precision() && fault.state().ratio() < .5 && fault.state().durability() > 0,
            "Missing or reset machine quality on " + f.name());
        check(fault.state().jammed() == (f.jammed() != dirty)
            && (fault.state().jammed() ? fault.state().graceTicks() == 0 : fault.state().graceTicks() > 0
                && fault.state().graceTicks() < wear.getCompound("policy").getInt("grace")),
            "Missing jam or partially spent grace on " + f.name());
        check(station.redstoneControl() == (f.redstone() != dirty) && station.targetPurity() >= 0
            && station.effectiveSetting() == panel.getInt("MaterialActiveSetting"),
            "Control state changed on " + f.name());
        var io = station.inventory();
        for (int i = 0; i < f.inputs(); i++) {
            var item = io.getStackInSlot(i);
            check(!item.isEmpty() && item.has(DataComponents.CUSTOM_NAME) && MaterialPurity.has(item),
                "Unmarked or missing feed on " + f.name() + " lane " + i);
        }
        if (dirty) {
            check(station.progress() == 0 && panel.getCompound("MaterialSlot4").isEmpty()
                && station.setting() != f.setting(), "Uncommitted batch did not change on " + f.name());
        } else {
            check(station.setting() == f.setting(), "Manual setting reset on " + f.name());
            if (f.role == Role.SPLIT) checkSplit(level, f, station, panel);
            else check(station.progress() > 0 && station.progressPercent() < 100 && station.signal() == 15,
                "Expected partially processed, powered batch on " + f.name() + ": " + panel);
        }

        var record = new CompoundTag();
        record.putLong("pos", f.pos.asLong());
        record.put("panel", panel);
        record.put("wear", wear.copy());
        record.putInt("signal", station.signal());
        record.putInt("preview", station.targetPurity());
        CreateFaults.LOGGER.info("FAULTS_STATION_STATE phase={} name={} pos={} dirty={} precision={} durability={} jammed={} grace={} setting={} redstone={} signal={} active={} progress={} preview={} queuedSlot={}",
            PHASE, f.name(), f.pos, dirty, fault.precision(), fault.state().durability(), fault.state().jammed(),
            fault.state().graceTicks(), station.setting(), station.redstoneControl(), station.signal(),
            station.effectiveSetting(), station.progress(), station.targetPurity(), panel.getInt("MaterialQueuedSlot"));
        return record;
    }

    static void capture(ServerLevel level, CompoundTag manifest) {
        var stations = new CompoundTag();
        for (var f : fixtures) stations.put(f.name(), observe(level, f));
        check(stations.size() == (manifest.getBoolean("aeronautics") ? 6 : 3), "Incomplete workstations");
        manifest.put("stations", stations);
    }

    static void verify(ServerLevel level, CompoundTag manifest) {
        var blocks = manifest.getCompound("blocks");
        fixtures.addAll(group(BlockPos.of(blocks.getCompound("static_0").getLong("pos")), false));
        if (manifest.getBoolean("aeronautics"))
            fixtures.addAll(group(BlockPos.of(blocks.getCompound("sable_0").getLong("pos")), true));
        var stations = manifest.getCompound("stations");
        check(stations.size() == fixtures.size(), "Missing station baseline");
        for (var f : fixtures) {
            var expected = stations.getCompound(f.name());
            var actual = observe(level, f);
            check(actual.equals(expected), "Restart changed " + f.name() + " from " + expected + " to " + actual);
        }
        CreateFaults.LOGGER.info("FAULTS_STATIONS_RESTART_EXACT phase={} stations={}", PHASE, fixtures.size());
    }

    // Run only in an isolated copy, after the ordinary restart has already been audited.
    private static final java.util.Set<Fixture> finished = new java.util.HashSet<>();
    private static final java.util.Map<Fixture, Float> lastProgress = new java.util.HashMap<>();
    private static int extracted;

    static boolean continueWork(ServerLevel level, CompoundTag manifest, int ticks) {
        check(ticks < 155, "Restored production stalled: " + lastProgress);
        for (var f : fixtures) {
            if (finished.contains(f)) continue;
            var station = f.station(level);
            var expected = manifest.getCompound("stations").getCompound(f.name());
            var fault = station.getBehaviour(FaultBehaviour.TYPE);
            var motor = (CreativeMotorBlockEntity) level.getBlockEntity(f.pos.below());
            if (!lastProgress.containsKey(f)) {
                check(observe(level, f).getCompound("panel").equals(expected.getCompound("panel")),
                    "Batch changed before starting the motor on " + f.name());
                if (f.role != Role.SPLIT) {
                    double before = fault.state().durability();
                    if (f.jammed()) check(fault.repair(), "Restored fault could not be repaired on " + f.name());
                    check(fault.state().durability() == before && fault.state().graceTicks() > 0,
                        "Invalid post-repair lifetime on " + f.name());
                    lastProgress.put(f, station.progress());
                    motor.generatedSpeed.setValue(256);
                    continue;
                }
            }
            if (f.role != Role.SPLIT) {
                check(!fault.state().jammed() && fault.state().graceTicks() > 0, "Lost protection on " + f.name());
                if (station.inventory().getStackInSlot(f.inputs()).isEmpty()) {
                    check(station.progress() >= lastProgress.get(f), "Restarted batch from zero on " + f.name());
                    lastProgress.put(f, station.progress());
                    continue;
                }
                check(lastProgress.get(f) > expected.getCompound("panel").getFloat("MaterialProgress")
                    && station.progress() == 0, "No continuation of prior work on " + f.name());
                motor.generatedSpeed.setValue(0);
            }
            extractOnce(f, station);
            finished.add(f);
            CreateFaults.LOGGER.info("FAULTS_RECOVERED_BATCH name={} ticks={} extractedOnce=true", f.name(), ticks);
        }
        if (finished.size() != fixtures.size()) return false;
        check(extracted == 63 * finished.size() / 3, "Wrong total count after recovery");
        CreateFaults.LOGGER.info("FAULTS_PRODUCTION_PASSED stations={} items={}", finished.size(), extracted);
        return true;
    }

    private static void extractOnce(Fixture f, MaterialStationEntity station) {
        // Player extraction order: right product, left product, overflow, right feed, left feed.
        var lots = switch (f.role) {
            case PURIFIER -> List.of(f.lot(0, 1, f.aero ? 83 : 76), f.lot(0, 10, f.aero ? 63 : 61));
            case BLENDER -> f.aero
                ? List.of(f.lot(1, 1, 65), f.lot(0, 1, 64), f.lot(0, 8, 65), f.lot(1, 12, 82), f.lot(0, 3, 63))
                : List.of(f.lot(1, 4, 74), f.lot(0, 3, 74), f.lot(1, 3, 75), f.lot(1, 6, 80), f.lot(0, 9, 61));
            case SPLIT -> f.aero
                ? List.of(f.lot(1, 2, 71), f.lot(0, 2, 70), f.lot(0, 1, 71), f.lot(1, 12, 82), f.lot(0, 10, 63))
                : List.of(f.lot(1, 1, 72), f.lot(0, 2, 72), f.lot(1, 2, 73), f.lot(1, 11, 80), f.lot(0, 11, 61));
        };
        for (var lot : lots) {
            var taken = station.take();
            extracted += taken.getCount();
            check(ItemStack.matches(lot, taken), "Wrong lot on " + f.name() + ": expected " + lot + ", got " + taken);
        }
        check(station.take().isEmpty(), "Extra output after recovery on " + f.name());
    }
}
