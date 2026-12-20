package dev.createfaults.persistencetest;

import com.google.gson.JsonObject;
import dev.createfaults.CreateFaults;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Development-only failpoint: stop inside the actual region writer, after payload bytes were written. */
public final class SaveInterruptionProbe {
    public static volatile boolean armed;
    private static final AtomicBoolean reached = new AtomicBoolean();

    public static void hit(String storage, String point, Path path, FileChannel channel) throws Exception {
        String phase = System.getProperty("faults.persistencePhase", "");
        if (!armed || !phase.equals("save_" + storage + "_" + point)) return;
        Path target = Path.of("world", storage.equals("region") ? "region/r.2.2.mca" : "sublevels/r.2.2.0.slvls");
        if (!path.toAbsolutePath().normalize().equals(target.toAbsolutePath().normalize())) return;
        if (!reached.compareAndSet(false, true)) return;
        channel.force(true);
        var ready = new JsonObject();
        ready.addProperty("phase", phase);
        ready.addProperty("pid", ProcessHandle.current().pid());
        ready.addProperty("startedAt", ProcessHandle.current().info().startInstant().orElseThrow().toEpochMilli());
        ready.addProperty("path", path.toAbsolutePath().normalize().toString());
        ready.addProperty("storage", storage);
        ready.addProperty("point", point);
        ready.addProperty("size", channel.size());
        ready.addProperty("thread", Thread.currentThread().getName());
        var trace = new com.google.gson.JsonArray();
        for (var frame : Thread.currentThread().getStackTrace()) trace.add(frame.toString());
        ready.add("stack", trace);
        Path output = Path.of("faults-save-ready-" + phase + ".json");
        Path temporary = output.resolveSibling(output.getFileName() + ".tmp");
        CreateFaults.LOGGER.info("FAULTS_SAVE_INTERRUPTED phase={} storage={} point={} path={}", phase, storage, point, path);
        Files.writeString(temporary, ready.toString());
        try (var file = FileChannel.open(temporary, StandardOpenOption.WRITE)) { file.force(true); }
        Files.move(temporary, output, StandardCopyOption.ATOMIC_MOVE);
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(3);
        while (System.nanoTime() < deadline) java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L);
        throw new AssertionError("External controller did not terminate this test JVM");
    }
}
