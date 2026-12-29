package dev.createfaults.persistencetest;

import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/** Same instrumentation in both arms. No explicit collection or disk writes in measured ticks. */
final class LoadHealth {
    private final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
    private final java.lang.management.RuntimeMXBean vm = ManagementFactory.getRuntimeMXBean();
    private final BufferPoolMXBean direct = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
        .filter(pool -> pool.getName().equals("direct")).findFirst().orElseThrow();
    private final boolean cpu = threads.isCurrentThreadCpuTimeSupported() && threads.isThreadCpuTimeEnabled();
    private final com.sun.management.ThreadMXBean allocated = threads instanceof com.sun.management.ThreadMXBean t
        && t.isThreadAllocatedMemorySupported() && t.isThreadAllocatedMemoryEnabled() ? t : null;
    private final StringBuilder ticks;
    private final StringBuilder memory;
    private final ArrayList<WeakReference<Object>> probes = new ArrayList<>();
    private final AtomicLong heartbeat = new AtomicLong();
    private final Thread witness;
    private long started, startCpu, startBytes;
    private int lastSave = -1;

    LoadHealth(int window) {
        ticks = new StringBuilder(window * 200 + 512);
        memory = new StringBuilder(window * 24 + 512);
        ticks.append("phase,tick,serverTick,uptimeMs,elapsedNanos,cpuNanos,allocatedBytes,pulseGapNanos,saved\n");
        memory.append("phase,tick,uptimeMs,chunks,heapBytes,nonHeapBytes,directBytes,buffers,threads,lots,packed,probes,alive,oldAlive\n");
        // Independent scheduling witness. Gaps can overlap a GC pause or extend outside a busy tick.
        witness = Thread.ofPlatform().daemon().name("Load schedule witness").start(() -> {
            long then = System.nanoTime();
            while (!Thread.currentThread().isInterrupted()) {
                LockSupport.parkNanos(10_000_000L);
                long now = System.nanoTime();
                heartbeat.accumulateAndGet(now - then, Math::max);
                then = now;
            }
        });
    }

    void begin() {
        started = System.nanoTime();
        if (cpu) startCpu = threads.getCurrentThreadCpuTime();
        if (allocated != null) startBytes = allocated.getCurrentThreadAllocatedBytes();
    }

    void probe(Object ephemeral) {
        // Never keep the recipe alive for the test.
        probes.add(new WeakReference<>(ephemeral));
    }

    void saved(int tick) { lastSave = tick; }

    void end(String phase, int tick, ServerLevel level, FactoryLoad factory) {
        long elapsed = System.nanoTime() - started;
        long nanos = cpu ? threads.getCurrentThreadCpuTime() - startCpu : -1;
        long bytes = allocated == null ? -1 : allocated.getCurrentThreadAllocatedBytes() - startBytes;
        int serverTick = level.getServer().getTickCount();
        long uptime = vm.getUptime();
        ticks.append(phase).append(',').append(tick).append(',').append(serverTick).append(',').append(uptime)
            .append(',').append(elapsed).append(',').append(nanos).append(',').append(bytes)
            .append(',').append(heartbeat.getAndSet(0)).append(',').append(serverTick == lastSave ? 1 : 0).append('\n');
        if (tick % 20 != 0) return;
        int alive = 0, old = 0;
        for (int i = 0; i < probes.size(); i++) {
            if (probes.get(i).refersTo(null)) continue;
            alive++;
            if (i + 60 < probes.size()) old++;
        }
        var heap = ManagementFactory.getMemoryMXBean();
        memory.append(phase).append(',').append(tick).append(',').append(uptime)
            .append(',').append(level.getChunkSource().getLoadedChunksCount())
            .append(',').append(heap.getHeapMemoryUsage().getUsed()).append(',').append(heap.getNonHeapMemoryUsage().getUsed())
            .append(',').append(direct.getMemoryUsed()).append(',').append(direct.getCount())
            .append(',').append(threads.getThreadCount()).append(',').append(factory.distinctCount())
            .append(',').append(factory.pendingCount()).append(',').append(probes.size())
            .append(',').append(alive).append(',').append(old).append('\n');
    }

    void finish() throws IOException {
        witness.interrupt();
        Files.writeString(Path.of("evidence/timing.csv"), ticks);
        Files.writeString(Path.of("evidence/memory.csv"), memory);
    }
}
