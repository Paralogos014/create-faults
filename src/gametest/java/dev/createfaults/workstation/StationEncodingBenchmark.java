package dev.createfaults.workstation;

import com.google.gson.Gson;
import com.sun.management.ThreadMXBean;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.precision.MaterialPurity;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

/** Opt in with -GameTestNamespaces create_faults_benchmark. This isolates one broadcast, not a server tick. */
@GameTestHolder("create_faults_benchmark")
@PrefixGameTestTemplate(false)
public final class StationEncodingBenchmark {
    private static final int RECIPIENTS = 96;
    private static final int BROADCASTS = 8; // alternating purifier, blender
    private static final int WARMUP = 8;
    private static final int ROUNDS = 32;
    private static final String[] ORDER = {"ABBA", "BAAB"};
    private record Sample(String path, long nanos, long allocatedBytes, int encodedBytes) {}

    private static MaterialStationEntity station(GameTestHelper h, boolean blend) {
        var pos = new BlockPos(blend ? 3 : 1, 2, 2);
        h.setBlock(pos, blend ? Workstations.BLENDER.get() : Workstations.PURIFIER.get());
        MaterialStationEntity station = h.getBlockEntity(pos);
        h.assertTrue(station.getBehaviour(FaultBehaviour.TYPE).ensureState(), "Missing fault state");
        station.setSetting(blend ? 3 : 100);
        var first = MaterialPurity.set(new ItemStack(Items.RAW_IRON, blend ? 3 : 1), 61,
            Map.of(Minerals.REDSTONE, 24, Minerals.COPPER, 15));
        first.set(DataComponents.CUSTOM_NAME, Component.literal("A / 铁"));
        h.assertTrue(station.inventory().insertItem(0, first, false).isEmpty(), "Rejected mixed stock");
        if (blend) {
            var second = MaterialPurity.set(new ItemStack(Items.RAW_IRON, 7), 80, Map.of(Minerals.COPPER, 20));
            second.set(DataComponents.CUSTOM_NAME, Component.literal("B / 铁"));
            h.assertTrue(station.inventory().insertItem(1, second, false).isEmpty(), "Rejected second batch");
        }
        h.assertTrue(station.getUpdatePacket().getTag() instanceof StationUpdateTag, "Inactive optimization");
        return station;
    }

    private static Sample batch(String path, ThreadMXBean thread, MaterialStationEntity[] stations,
                                RegistryFriendlyByteBuf[] buffers, byte[][] reference) {
        boolean optimized = path.equals("B");
        int total = 0;
        long allocated = thread.getCurrentThreadAllocatedBytes();
        long start = System.nanoTime();
        for (int i = 0; i < BROADCASTS; i++) {
            var station = stations[i % stations.length];
            var packet = optimized ? station.getUpdatePacket() : ClientboundBlockEntityDataPacket.create(station);
            for (int j = 0; j < RECIPIENTS; j++) {
                var output = buffers[i * RECIPIENTS + j];
                output.clear();
                ClientboundBlockEntityDataPacket.STREAM_CODEC.encode(output, packet);
                total += output.readableBytes();
            }
        }
        long elapsed = System.nanoTime() - start;
        long delta = thread.getCurrentThreadAllocatedBytes() - allocated;
        // Check every buffer after both measurements. Never include comparison or logging in the timer.
        for (int i = 0; i < buffers.length; i++) {
            var output = buffers[i];
            var expected = reference[i / RECIPIENTS % stations.length];
            if (output.readableBytes() != expected.length
                || !Arrays.equals(output.array(), output.arrayOffset(), output.arrayOffset() + expected.length,
                    expected, 0, expected.length))
                throw new AssertionError("Changed packet bytes at output " + i + " on path " + path);
        }
        return new Sample(path, elapsed, delta, total);
    }

    private static double median(List<Sample> samples, String path, ToLongFunction<Sample> metric) {
        long[] sorted = samples.stream().filter(s -> s.path().equals(path)).mapToLong(metric).sorted().toArray();
        return (sorted[(sorted.length - 1) / 2] + sorted[sorted.length / 2]) / 2.0;
    }

    @GameTest(template = "empty", timeoutTicks = 600)
    public static void compareBroadcastPaths(GameTestHelper h) {
        long start = System.nanoTime();
        h.assertTrue(h.getLevel().getServer().isSameThread(), "Expected main server thread");
        var thread = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        h.assertTrue(thread.isThreadAllocatedMemorySupported() && thread.isThreadAllocatedMemoryEnabled()
            && thread.getCurrentThreadAllocatedBytes() >= 0, "Thread allocation counters unavailable");
        var stations = new MaterialStationEntity[]{station(h, false), station(h, true)};
        var buffers = new RegistryFriendlyByteBuf[BROADCASTS * RECIPIENTS];
        var reference = new byte[stations.length][];
        var samples = new ArrayList<Sample>();
        try {
            for (int i = 0; i < buffers.length; i++)
                buffers[i] = new RegistryFriendlyByteBuf(Unpooled.buffer(2048), h.getLevel().registryAccess(),
                    ConnectionType.NEOFORGE);
            for (int i = 0; i < stations.length; i++) {
                var ordinary = ClientboundBlockEntityDataPacket.create(stations[i]);
                ClientboundBlockEntityDataPacket.STREAM_CODEC.encode(buffers[i], ordinary);
                reference[i] = ByteBufUtil.getBytes(buffers[i]);
            }
            for (int round = -WARMUP; round < ROUNDS; round++) {
                if (round >= 8 && round % 2 == 0 && System.nanoTime() - start > 20_000_000_000L) break;
                for (String path : ORDER[round & 1].split("")) {
                    var sample = batch(path, thread, stations, buffers, reference);
                    if (round >= 0) samples.add(sample);
                }
            }
        } finally {
            for (var buffer : buffers) if (buffer != null) buffer.release();
        }
        var report = new LinkedHashMap<String, Object>();
        report.put("A", "vanilla");
        report.put("B", "station");
        report.put("orders", ORDER);
        report.put("warmupRounds", WARMUP);
        report.put("measuredRounds", samples.size() / 4);
        report.put("broadcastsPerBatch", BROADCASTS);
        report.put("recipients", RECIPIENTS);
        report.put("purifierBytes", reference[0].length);
        report.put("blenderBytes", reference[1].length);
        for (String path : List.of("A", "B")) {
            report.put(path + "MedianBatchNanos", median(samples, path, Sample::nanos));
            report.put(path + "MedianBatchAllocatedBytes", median(samples, path, Sample::allocatedBytes));
        }
        report.put("elapsedMs", (System.nanoTime() - start) / 1e6);
        report.put("samples", samples.stream().map(s -> Map.of("path", s.path(), "nanos", s.nanos(),
            "allocatedBytes", s.allocatedBytes(), "encodedBytes", s.encodedBytes())).toList());
        CreateFaults.LOGGER.info("FAULTS_STATION_ENCODING_BENCHMARK {}", new Gson().toJson(report));
        h.succeed();
    }
}
