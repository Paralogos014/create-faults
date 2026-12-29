package dev.createfaults.gametest;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.integration.MachineItems;
import dev.createfaults.precision.StockEffects;
import dev.createfaults.workstation.MaterialStationEntity;
import dev.createfaults.workstation.Workstations;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("create_faults")
@PrefixGameTestTemplate(false)
public final class FaultSyncGameTests {
    private static final String SYNC = "CreateFaultsSync";
    private static final BlockPos POS = new BlockPos(2, 2, 2);

    private static MaterialStationEntity install(GameTestHelper h) {
        h.setBlock(POS, Workstations.PURIFIER.get());
        FaultGameTests.behaviour(h, POS);
        return h.getBlockEntity(POS);
    }

    private static MaterialStationEntity mirror(MaterialStationEntity source) {
        return new MaterialStationEntity(source.getBlockPos(), source.getBlockState());
    }

    private static CompoundTag sample(FaultBehaviour fault, int version, StockEffects stock) {
        var snapshot = fault.snapshot();
        snapshot.putInt("version", version);
        if (version == 1) snapshot.remove("precision");
        else snapshot.putInt("precision", Math.min(83, stock.fraction()));
        snapshot.putDouble("maximum", Math.nextUp(2478.0));
        snapshot.putDouble("durability", Math.nextDown(150.2));
        snapshot.putDouble("robustness", Math.nextUp(2.0));
        snapshot.putString("material", "fixture:alloy/grade_3");
        snapshot.putString("process", "fixture:hot_rolling");
        snapshot.putString("scrap", "minecraft:copper_ingot");
        snapshot.putInt("scrap_count", stock.role() == null ? 64 : 0);
        snapshot.putBoolean("jammed", true);
        snapshot.putInt("grace", 0);
        stock.write(snapshot);
        var policy = snapshot.getCompound("policy");
        policy.putDouble("passive", Math.nextUp(.012));
        policy.putDouble("working", Math.nextDown(6.75));
        policy.putDouble("critical", Math.nextDown(.24));
        policy.putDouble("efficiency", Math.nextUp(.67));
        policy.putDouble("failure_min", Math.nextDown(.014));
        policy.putDouble("failure_max", Math.nextUp(.173));
        policy.putInt("grace", 98_765);
        fault.restoreSnapshot(snapshot);
        return snapshot;
    }

    private static CompoundTag networkCopy(CompoundTag input) {
        var buffer = Unpooled.buffer();
        try {
            ByteBufCodecs.COMPOUND_TAG.encode(buffer, input);
            return ByteBufCodecs.COMPOUND_TAG.decode(buffer);
        } finally { buffer.release(); }
    }

    private static int size(CompoundTag input) {
        var buffer = Unpooled.buffer();
        try {
            ByteBufCodecs.COMPOUND_TAG.encode(buffer, input);
            return buffer.readableBytes();
        } finally { buffer.release(); }
    }

    @GameTest(template = "empty")
    public static void compactUpdatesRoundTripBothVersionsAndRepairWithoutDeltas(GameTestHelper h) {
        var station = install(h);
        var source = station.getBehaviour(FaultBehaviour.TYPE);
        var registry = h.getLevel().registryAccess();
        var target = mirror(station);
        int full = 0, compact = 0;
        for (int i = 0; i < 3; i++) {
            var effects = switch (i) {
                case 0 -> StockEffects.NONE;
                case 1 -> new StockEffects(-413, 376, null, 100);
                default -> new StockEffects(0, 0, Minerals.IRON, 24);
            };
            var jammed = sample(source, i == 0 ? 1 : 2, effects);
            var packet = station.getUpdateTag(registry);
            h.assertTrue(!packet.contains(FaultBehaviour.KEY) && packet.contains(SYNC, Tag.TAG_BYTE_ARRAY)
                && source.periodicSyncActive(), "Expected compact station sync while jammed");
            var old = new CompoundTag();
            old.put(FaultBehaviour.KEY, jammed);
            var now = new CompoundTag();
            source.write(now, registry, true);
            full += size(old);
            compact += size(now);
            h.assertTrue(size(now) < size(old), "Compact update exceeded legacy network size");
            h.assertTrue(source.repairPortable(), "Failed to repair fixture");
            source.tickPortable(true, 2);
            var repaired = source.snapshot();
            var fresh = networkCopy(station.getUpdatePacket().getTag());
            target.handleUpdateTag(networkCopy(packet), registry);
            var sink = target.getBehaviour(FaultBehaviour.TYPE);
            h.assertTrue(sink.snapshot().equals(jammed) && sink.efficiency() == 0,
                "An in-flight jammed packet was changed by repair or lost precision");
            target.readClient(fresh, registry);
            h.assertTrue(sink.snapshot().equals(repaired) && sink.state().graceTicks() == 98_764
                && sink.efficiency() == source.efficiency(), "Client lost repair grace, wear or policy");
            var late = mirror(station);
            late.readClient(fresh, registry);
            h.assertTrue(late.getBehaviour(FaultBehaviour.TYPE).snapshot().equals(repaired),
                "The latest packet needed a prior snapshot");
            sink.read(old, registry, true);
            h.assertTrue(sink.snapshot().equals(jammed), "Legacy client packet was rejected");
        }
        CreateFaults.LOGGER.info("FAULTS_COMPACT_SYNC_PASSED variants=3 legacyBytes={} compactBytes={}", full, compact);
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void diskDropsSafeNbtAndMovingProxiesKeepFullSnapshots(GameTestHelper h) {
        var station = install(h);
        var registry = h.getLevel().registryAccess();
        var source = station.getBehaviour(FaultBehaviour.TYPE);
        var expected = sample(source, 2, new StockEffects(0, 0, Minerals.REDSTONE, 35));
        var safe = new CompoundTag();
        station.writeSafe(safe, registry);
        var disk = station.saveWithFullMetadata(registry);
        var item = Workstations.PURIFIER.toStack();
        source.preserveOnDrop(item);
        h.assertTrue(expected.equals(MachineItems.snapshot(item)) && expected.equals(safe.get(FaultBehaviour.KEY))
            && expected.equals(disk.get(FaultBehaviour.KEY)) && !disk.contains(SYNC) && !safe.contains(SYNC),
            "Network encoding leaked into disk, drop or schematic state");
        for (boolean moving : new boolean[]{true, false}) {
            var detached = mirror(station);
            detached.setLevel(h.getLevel());
            var proxy = detached.getBehaviour(FaultBehaviour.TYPE);
            proxy.read(disk, registry, false);
            if (moving) proxy.initializePortable();
            else detached.markVirtual();
            var reused = station.getUpdateTag(registry);
            proxy.write(reused, registry, true);
            h.assertTrue(!reused.contains(SYNC) && expected.equals(reused.get(FaultBehaviour.KEY))
                && !proxy.periodicSyncActive(), "Virtual or moving block kept a stale compact update");
        }
        h.succeed();
    }

    @GameTest(template = "empty")
    public static void malformedCompactPacketsRemainQuarantinedUntilValidReplacement(GameTestHelper h) {
        var station = install(h);
        var registry = h.getLevel().registryAccess();
        var state = sample(station.getBehaviour(FaultBehaviour.TYPE), 2, StockEffects.NONE);
        var good = station.getUpdateTag(registry);
        var copy = mirror(station);
        copy.setLevel(h.getLevel());
        var target = copy.getBehaviour(FaultBehaviour.TYPE);
        for (int kind = 0; kind < 3; kind++) {
            var bad = networkCopy(good);
            if (kind == 0) bad.putString(SYNC, "broken");
            else if (kind == 1) bad.putByteArray(SYNC, new byte[]{1});
            else bad.getByteArray(SYNC)[7] ^= 1;
            target.read(bad, registry, true);
            var stored = new CompoundTag();
            target.write(stored, registry, true);
            h.assertTrue(!stored.contains(SYNC) && !target.periodicSyncActive() && target.efficiency() == 0
                && !target.repairPortable() && bad.get(SYNC).equals(stored.getCompound(FaultBehaviour.KEY).get(SYNC)),
                "Malformed client state was reset or forwarded as healthy");
            target.read(good, registry, true);
            h.assertTrue(state.equals(target.snapshot()), "Complete update failed to replace bad client state");
        }
        h.succeed();
    }
}
