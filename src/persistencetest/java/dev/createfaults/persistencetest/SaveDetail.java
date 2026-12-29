package dev.createfaults.persistencetest;

import dev.createfaults.CreateFaults;
import dev.createfaults.integration.PreparedProgress;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

/** Nested spans measured within a natural save. Test sources only. */
public final class SaveDetail {
    public static long start, write, replace, serialize, stats, progress, world, first, row;
    public static long prepTotal, maxPrep, prepStarted;
    public static int prepared, matched;
    public static int count;
    public static int stagedTick, batches, journalOldAlive;
    public static long batchStart, batchTotal, batchMax, commitStart, playerBytes, progressBytes, captureStart;
    public static final ArrayList<WeakReference<dev.createfaults.integration.PlayerJournal>> journals = new ArrayList<>();
    public static int journalAlive() {
        return (int)journals.stream().filter(r -> !r.refersTo(null)).count();
    }
    public static void beginCapture() {
        if (stagedTick != 0) throw new AssertionError("Overlapping player journal");
        captureStart = System.nanoTime();
        playerBytes = progressBytes = batchTotal = batchMax = batches = 0;
    }
    public static void committed(int tick, dev.createfaults.integration.PlayerJournal journal) {
        long now = System.nanoTime();
        stagedTick = tick;
        journalOldAlive = Math.max(journalOldAlive, journalAlive());
        journals.add(new WeakReference<>(journal));
        CreateFaults.LOGGER.info("FAULTS_JOURNAL tick={} users={} bytes={} commitNanos={}",
            tick, journal.size(), journal.bytes(), now-commitStart);
        CreateFaults.LOGGER.info("FAULTS_PLAYER_SAVE_TIMING tick={} users={} total={} player={} stats={} advancements={}",
            tick, journal.size(), now-captureStart, playerBytes, stats, progressBytes);
    }
    private static final ArrayList<WeakReference<PreparedProgress>> previews = new ArrayList<>();
    private static int previousWave;
    private static boolean collecting;

    public static void startTracking() {
        previews.clear();
        previousWave = 0;
        collecting = true;
    }

    public static void observe(PreparedProgress preview) {
        if (collecting) previews.add(new WeakReference<>(preview));
    }

    public static int probes() { return previews.size(); }
    public static int alive(int end) {
        int alive = 0;
        for (int i = 0; i < end; i++) if (!previews.get(i).refersTo(null)) alive++;
        return alive;
    }
    public static void begin() {
        count = 0;
        write = replace = serialize = stats = progress = world = first = matched = 0;
        start = System.nanoTime();
    }
    public static void end(int tick) {
        long total = System.nanoTime() - start;
        start = 0;
        CreateFaults.LOGGER.info("FAULTS_SAVE_DETAIL tick={} total={} users={} first={} serialize={} synced={} replace={} statsJson={} progressTree={} world={} prepared={} matches={} prepNanos={} prepMax={}",
            tick,total,count,first,serialize,write,replace,stats,progress,world,prepared,matched,prepTotal,maxPrep);
        prepTotal = maxPrep = prepared = 0;
        CreateFaults.LOGGER.info("FAULTS_PREVIEW_LIFETIME tick={} probes={} previous={} previousAlive={}",
            tick, probes(), previousWave, alive(previousWave));
        previousWave = probes();
    }
}
