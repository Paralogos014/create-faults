package dev.createfaults.persistencetest;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.MixtureCraft;
import dev.createfaults.precision.MixtureIndex;
import dev.createfaults.precision.OreVeins;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static dev.createfaults.persistencetest.PersistenceAcceptance.check;

@EventBusSubscriber(modid = CreateFaults.ID)
public final class LoadAcceptance {
    private static final boolean ENABLED = "load_test".equals(System.getProperty("faults.persistencePhase"));
    private static final boolean CONTROL = Boolean.getBoolean("faults.control");
    private static final boolean MIXTURES = Boolean.getBoolean("faults.mixtures");
    static final boolean PROFILE = Boolean.getBoolean("faults.profileLoad");
    private static final boolean VANILLA_SAVES = Boolean.getBoolean("create_faults.vanillaPlayerSaves");
    private static final boolean COMPARE_SAVES = Boolean.getBoolean("faults.comparePlayerSaves");
    private static final boolean COMPARE_BUFFER = Boolean.getBoolean("faults.compareBuffered");
    private static final String BUFFER_ORDER = "NBNNB"; // Cold save, production B/N, frontier N/B
    // Natural autosave intervals in a single process. A is vanilla, B uses the production optimization.
    private static final String SAVE_ORDER = "ABABBABAABBA";
    private static int autoSaves;
    private static TickSample sample;

    @jdk.jfr.Name("createfaults.LoadTick")
    @jdk.jfr.StackTrace(false)
    static final class TickSample extends jdk.jfr.Event {
        String stage;
        int tick;
        long movement, previews, factory, request, busy;
    }
    private static final int USERS = Integer.getInteger("faults.users", 64);
    private static final int LINES = Integer.getInteger("faults.lines", USERS);
    private static final int TICKS = Integer.getInteger("faults.window", 600);
    private static final int REQUEST_TICKS = Integer.getInteger("faults.terrainRequestTicks", (4 * TICKS + 4) / 5);
    private static LoadHealth health;
    private static final int SIZE = Integer.getInteger("faults.terrain", 24);
    private static final int AREA = SIZE * SIZE, ORIGIN = 512;
    private static final java.util.BitSet generated = new java.util.BitSet();
    private static final List<LoadPlayer> online = new ArrayList<>();
    private static final JsonArray phases = new JsonArray();
    private static final StringBuilder csv = new StringBuilder("phase,tick,serverNanos,wallNanos,newChunks,samples,heapBytes,packets,encodedBytes,craftLookups,craftNanos\n");
    private static final List<CraftingInput> brackets = new ArrayList<>();
    private static long tickLookups, tickCraftNanos, measuredLookups, measuredCraftNanos, warmLookups, warmCraftNanos;
    private static ServerLevel level;
    private static FactoryLoad factory;
    private static AviationLoad aviation;
    private static int ticks, requested, completed, samples, frontierTicks;
    private static boolean done;
    private static boolean loggingOut;
    private static Measure measure;
    private static final String[] NAMES = {"players", "production", "frontier"};
    private static int phase;
    private static int warm;

    private static long gcMillis() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(x -> Math.max(0, x.getCollectionTime())).sum();
    }

    @SubscribeEvent public static void start(ServerStartedEvent event) {
        if (!ENABLED) return;
        SaveDetail.prepared = 0;
        SaveDetail.maxPrep = SaveDetail.prepTotal = 0;
        SaveDetail.startTracking();
        level = event.getServer().overworld();
        try {
            check(event.getServer().isDedicatedServer() && event.getServer().getPlayerCount() == 0, "Expected isolated server");
            check(USERS >= 1 && USERS <= 128 && LINES >= USERS && LINES <= 256 && SIZE >= 4 && SIZE <= 48
                && TICKS >= 120 && TICKS <= 60000 && REQUEST_TICKS > 0 && REQUEST_TICKS <= TICKS
                && !Files.exists(Path.of("evidence/ticks.csv")), "Invalid load settings");
            health = new LoadHealth(TICKS);
            factory = new FactoryLoad(level, LINES, MIXTURES);
            int devices = Integer.getInteger("faults.airDevices", 0);
            if (devices != 0) aviation = new AviationLoad(level, devices);
            if (MIXTURES) for (int i = 0; i < USERS; i++) {
                brackets.add(bracket(50));
                brackets.add(bracket(10));
            }
            warm = 160;
            CreateFaults.LOGGER.info("FAULTS_LOAD_START players={} lines={} control={} chunks={} mixtures={}",
                USERS, LINES, CONTROL, AREA, MIXTURES);
        } catch (Throwable error) { fail(error); }
    }

    @SubscribeEvent public static void chunk(ChunkEvent.Load event) {
        if (!ENABLED || level == null || done || !event.isNewChunk() || event.getLevel() != level) return;
        var pos = event.getChunk().getPos();
        if (pos.x < ORIGIN || pos.z < ORIGIN || pos.x >= ORIGIN + SIZE || pos.z >= ORIGIN + SIZE) return;
        int index = (pos.z - ORIGIN) * SIZE + pos.x - ORIGIN;
        if (generated.get(index)) { fail(new AssertionError("Duplicate chunk " + pos)); return; }
        generated.set(index);
        completed++;
        samples += OreVeins.sampleCount(event.getChunk());
    }

    private static void requestTerrain() {
        // A fixed square of untouched terrain, with bounded demand. Tickets schedule work on vanilla's
        // generation executors. Calling getChunkFuture on the server thread would block the tick.
        int due = Math.min(AREA, (AREA * (ticks + 1) + REQUEST_TICKS - 1) / REQUEST_TICKS);
        while (requested < due && requested - completed < 96) {
            var pos = new ChunkPos(ORIGIN + requested % SIZE, ORIGIN + requested / SIZE);
            level.getChunkSource().addRegionTicket(TicketType.FORCED, pos, 0, pos);
            requested++;
        }
    }

    // Stable, independent player grids. Alternate the second iron share to exercise both yields.
    // Only time the manager lookup. Assembly verifies the preview without spawning factory items.
    private static CraftingInput bracket(int rightShare) {
        return CraftingInput.of(3, 2, List.of(new ItemStack(Items.IRON_NUGGET), new ItemStack(Items.IRON_NUGGET),
            new ItemStack(Items.IRON_NUGGET), MaterialPurity.set(new ItemStack(Items.COAL), 50, Map.of(Minerals.IRON, 50)),
            AllItems.ANDESITE_ALLOY.asStack(),
            MaterialPurity.set(new ItemStack(Items.COAL), 100 - rightShare, Map.of(Minerals.IRON, rightShare))));
    }

    private static void previewBrackets(int tick) {
        var manager = level.getRecipeManager();
        tickLookups = tickCraftNanos = 0;
        for (int i = 0; i < online.size(); i++) {
            int variant = (tick + i) & 1;
            var grid = brackets.get(2 * i + variant);
            long start = System.nanoTime();
            var recipe = manager.getRecipeFor(RecipeType.CRAFTING, grid, level);
            tickCraftNanos += System.nanoTime() - start;
            tickLookups++;
            var craft = recipe.orElseThrow().value();
            if (measure != null && i == 0 && ticks % 20 == 0) health.probe(craft);
            var result = craft.assemble(grid, level.registryAccess());
            check(craft instanceof MixtureCraft && result.is(AllBlocks.METAL_BRACKET.asItem())
                && result.getCount() == 2 - variant, "Unexpected metal bracket preview");
        }
        if (measure == null) {
            warmLookups += tickLookups;
            warmCraftNanos += tickCraftNanos;
        }
    }

    @SubscribeEvent public static void pre(ServerTickEvent.Pre event) {
        if (!ENABLED || done || level == null) return;
        try {
            // Select the writer before AutosaveMixin starts preparing progress, even in alternating runs.
            boolean selectMode = event.getServer().getTickCount() % 6000 == 6000 - 129;
            if (COMPARE_BUFFER && autoSaves < BUFFER_ORDER.length() && selectMode) {
                System.setProperty("create_faults.legacyPlayerBuffer", Boolean.toString(BUFFER_ORDER.charAt(autoSaves) == 'B'));
            }
            if (COMPARE_SAVES && autoSaves < SAVE_ORDER.length() && selectMode) {
                System.setProperty("create_faults.vanillaPlayerSaves", Boolean.toString(SAVE_ORDER.charAt(autoSaves) == 'A'));
            }
            if (online.size() < USERS) {
                long joined = System.nanoTime();
                for (int i = 0; i < 4 && online.size() < USERS; i++) online.add(new LoadPlayer(level, online.size(), LINES));
                CreateFaults.LOGGER.info("FAULTS_JOIN_TIMING users={} ns={}", online.size(), System.nanoTime()-joined);
            }
            check(level.getServer().getPlayerCount() == online.size() && level.players().size() == online.size(), "Player count changed");
            if (measure != null) health.begin();
            if (PROFILE && measure != null) {
                sample = new TickSample();
                sample.stage = NAMES[phase];
                sample.tick = ticks + 1;
                sample.begin();
            }
            long start = sample == null ? 0 : System.nanoTime();
            for (var player : online) player.step(event.getServer().getTickCount());
            if (sample != null) sample.movement = System.nanoTime() - start;
            if (MIXTURES) previewBrackets(event.getServer().getTickCount());
            if (sample != null) sample.previews = System.nanoTime() - start - sample.movement;
            if (phase > 0) factory.tick();
            if (sample != null) sample.factory = System.nanoTime() - start - sample.movement - sample.previews;
            if (phase == 2 && measure != null) requestTerrain();
            if (sample != null) sample.request = System.nanoTime() - start - sample.movement - sample.previews - sample.factory;
        } catch (Throwable error) { fail(error); }
    }

    @SubscribeEvent public static void post(ServerTickEvent.Post event) {
        if (!ENABLED || done || level == null) return;
        try {
            if (online.size() < USERS) return;
            if (aviation != null && phase > 0) aviation.afterTick();
            if (warm > 0) {
                if (--warm == 0) {
                    // Sample post-to-post. Setup and inventory inspection stay outside the first busy tick.
                    CreateFaults.LOGGER.info("FAULTS_LOAD_PHASE {} players={} loadedChunks={}", NAMES[phase],
                        level.getServer().getPlayerCount(), level.getChunkSource().getLoadedChunksCount());
                    measure = new Measure();
                }
                return;
            }
            if (measure == null) return;
            ticks++;
            if (phase == 2 && completed == AREA && frontierTicks == 0) frontierTicks = ticks;
            measure.record();
            if (sample != null) {
                sample.busy = measure.times[ticks - 1];
                sample.commit();
                sample = null;
            }
            health.end(NAMES[phase], ticks, level, factory);
            if (ticks % 200 == 0) CreateFaults.LOGGER.info("FAULTS_LOAD_PROGRESS {} tick={} chunks={}/{} samples={}",
                NAMES[phase], ticks, completed, requested, samples);
            int goal = phase == 0 ? Math.max(120, TICKS / 2) : TICKS;
            if (ticks < goal || phase == 2 && completed < AREA) {
                check(ticks < TICKS * 4 + 600, "Generation stalled " + completed + "/" + requested);
                return;
            }
            var stats = measure.finish();
            if (PROFILE) LoadPlayer.dumpPackets(NAMES[phase]);
            phases.add(stats);
            CreateFaults.LOGGER.info("FAULTS_LOAD_MEASURED {}", stats);
            if (phase == 2) {
                check(completed == AREA && (CONTROL ? samples == 0 : samples > AREA * 25), "Invalid generated samples " + samples);
                var report = new JsonObject();
                report.addProperty("format", 3);
                report.addProperty("blendFixture", 2);
                report.addProperty("profileLoad", PROFILE);
                report.addProperty("terrainRequestTicks", REQUEST_TICKS);
                report.addProperty("players", USERS);
                report.addProperty("playerMarkers", true);
                report.addProperty("vanillaPlayerSaves", VANILLA_SAVES);
                report.addProperty("serialPlayerSaves", Boolean.getBoolean("create_faults.serialPlayerSaves"));
                if (COMPARE_SAVES) check(autoSaves == SAVE_ORDER.length(), "Missing autosave pairs");
                if (COMPARE_BUFFER) {
                    check(autoSaves == BUFFER_ORDER.length(), "Missing buffer comparisons");
                    report.addProperty("bufferOrder", BUFFER_ORDER);
                }
                report.addProperty("saveOrder", COMPARE_SAVES ? SAVE_ORDER : (VANILLA_SAVES ? "A" : "B").repeat(autoSaves));
                report.addProperty("lines", LINES);
                report.addProperty("stagger", Boolean.getBoolean("faults.stagger"));
                report.addProperty("control", CONTROL);
                report.addProperty("mixtures", MIXTURES);
                report.addProperty("craftLookups", measuredLookups);
                report.addProperty("craftNanos", measuredCraftNanos);
                report.addProperty("warmupCraftLookups", warmLookups);
                report.addProperty("warmupCraftNanos", warmCraftNanos);
                report.addProperty("aeronautics", net.neoforged.fml.ModList.get().isLoaded("aeronautics"));
                report.addProperty("cores", Runtime.getRuntime().availableProcessors());
                report.addProperty("maxHeapBytes", Runtime.getRuntime().maxMemory());
                report.addProperty("view", event.getServer().getPlayerList().getViewDistance());
                report.addProperty("simulation", event.getServer().getPlayerList().getSimulationDistance());
                report.addProperty("seed", level.getSeed());
                report.addProperty("terrainSide", SIZE);
                report.addProperty("generated", generated.cardinality());
                report.addProperty("samples", samples);
                report.addProperty("terrainTicks", frontierTicks);
                report.addProperty("chunkPackets", online.stream().mapToLong(p -> p.chunks).sum());
                report.add("phases", phases);
                var total = factory.stats();
                report.add("factory", counts(total));
                if (aviation != null) report.add("aviation", aviation.finish(total.getInt("ticks")));
                check(total.getInt("running") == LINES * 4 && total.getInt("producingLines") == LINES
                    && total.getInt("minPerLine") > 0 && total.getInt("distinctPacked") >= LINES * 2
                    && online.stream().allMatch(p -> p.chunks > 0), "Incomplete load " + total);
                var decisions = new TreeMap<String, String>();
                MixtureIndex.get(level).decisions().forEach((id, decision) -> decisions.put(id.toString(), decision));
                check(!decisions.isEmpty(), "Missing mixture recipe decisions");
                var gson = new GsonBuilder().setPrettyPrinting().create();
                report.addProperty("mixtureDecisions", decisions.size());
                Files.writeString(Path.of("evidence/mixtures.json"), gson.toJson(decisions));
                Files.writeString(Path.of("evidence/ticks.csv"), csv);
                health.finish();
                check(SaveDetail.stagedTick==0, "Unfinished player journal");
                report.addProperty("journalProbes", SaveDetail.journals.size());
                report.addProperty("journalAlive", SaveDetail.journalAlive());
                report.addProperty("journalOldAlive", SaveDetail.journalOldAlive);
                report.addProperty("progressProbes", SaveDetail.probes());
                report.addProperty("progressAlive", SaveDetail.alive(SaveDetail.probes()));
                loggingOut = true;
                for (var player : online) player.closePlayer();
                check(savedPlayers.size() == USERS, "Logout saves incomplete");
                savedPlayers.clear();
                check(event.getServer().getPlayerCount() == 0, "Leaked server players");
                report.addProperty("passed", true);
                Files.writeString(Path.of("evidence/result.json"), gson.toJson(report));
                done = true;
                CreateFaults.LOGGER.info("FAULTS_LOAD_PASSED players={} samples={} stats={}", USERS, samples, total);
                event.getServer().halt(false);
                return;
            }
            phase++;
            ticks = 0;
            measure = null;
            if (phase == 1) {
                factory.setup();
                if (aviation != null) aviation.setup();
                warm = 200;
            } else warm = 40;
        } catch (Throwable error) { fail(error); }
    }

    private static final java.util.Set<java.util.UUID> savedPlayers = new java.util.HashSet<>();

    @SubscribeEvent public static void playerSaved(net.neoforged.neoforge.event.entity.player.PlayerEvent.SaveToFile event) {
        if (!ENABLED || done || level == null) return;
        var server = level.getServer();
        var player = event.getEntity();
        boolean optimized = !loggingOut && USERS >= 2 && server.getPlayerCount() == USERS
            && server.getTickCount() % 6000 == 0 && !Boolean.getBoolean("create_faults.vanillaPlayerSaves");
        check(dev.createfaults.integration.PlayerSaveBuffer.active() == optimized, "Unexpected save scope");
        check(bufferedWrites == (optimized || SaveDetail.stagedTick != 0 ? savedPlayers.size() + 1 : 0),
            "Expected exactly one completed player file per optimized event");
        check(server.isSameThread() && server.getPlayerList().getPlayer(player.getUUID()) == player
            && savedPlayers.add(player.getUUID()), "Unexpected or duplicate player save");
    }

    @SubscribeEvent public static void saving(net.neoforged.neoforge.event.level.LevelEvent.Save event) {
        if (ENABLED && !done && health != null && event.getLevel() == level) {
            int tick = level.getServer().getTickCount();
            boolean staged = SaveDetail.stagedTick==tick;
            if (USERS >= 2 && dev.createfaults.integration.PlayerCheckpoints.enabled())
                check(staged, "Checkpoint fallback in fixed load");
            check(savedPlayers.size() == (staged ? 0 : USERS), "Unexpected player events at level save");
            health.saved(tick);
            boolean vanilla = Boolean.getBoolean("create_faults.vanillaPlayerSaves");
            check(tick == (autoSaves + 1) * 6000, "Unexpected autosave interval");
            if (COMPARE_SAVES) check((SAVE_ORDER.charAt(autoSaves) == 'A') == vanilla, "Wrong autosave mode");
            boolean legacy = Boolean.getBoolean("create_faults.legacyPlayerBuffer");
            if (COMPARE_BUFFER) check((BUFFER_ORDER.charAt(autoSaves) == 'B') == legacy, "Wrong buffer mode");
            check(exclusiveWrites == (legacy || vanilla ? 0 : bufferedWrites), "Unexpected temporary file opens");
            CreateFaults.LOGGER.info("FAULTS_WRITER tick={} path={} exclusive={}",
                tick, staged ? "J" : vanilla ? "A" : legacy ? "B" : "N", exclusiveWrites);
            CreateFaults.LOGGER.info("FAULTS_LOAD_AUTOSAVED tick={} users={} events={} mode={} buffered={}{}",
                tick, USERS, savedPlayers.size(), vanilla ? "A" : "B", bufferedWrites, staged ? " staged=true" : "");
            autoSaves++;
            if (COMPARE_SAVES) System.clearProperty("create_faults.vanillaPlayerSaves");
            if (COMPARE_BUFFER) System.clearProperty("create_faults.legacyPlayerBuffer");
            savedPlayers.clear();
            bufferedWrites = 0;
            exclusiveWrites = 0;
        }
    }

    public static int bufferedWrites;
    public static int exclusiveWrites;

    public static void published(int tick, boolean last) {
        long cost = System.nanoTime() - SaveDetail.batchStart;
        SaveDetail.batchMax = Math.max(SaveDetail.batchMax, cost);
        SaveDetail.batchTotal += cost;
        check(++SaveDetail.batches == tick - SaveDetail.stagedTick, "Missed publication tick");
        if (!last) return;
        check(savedPlayers.size() == USERS && bufferedWrites == USERS && exclusiveWrites == USERS,
            "Duplicate or missing file or player event");
        CreateFaults.LOGGER.info("FAULTS_SAVE_PUBLISHED tick={} users={} events={} endTick={} exclusive={} batches={} maxBatchNanos={} totalNanos={}",
            SaveDetail.stagedTick, USERS, savedPlayers.size(), tick, exclusiveWrites, SaveDetail.batches,
            SaveDetail.batchMax, SaveDetail.batchTotal);
        savedPlayers.clear();
        bufferedWrites = exclusiveWrites = SaveDetail.stagedTick = 0;
    }

    private static JsonObject counts(CompoundTag tag) {
        var row = new JsonObject();
        for (String k : tag.getAllKeys()) row.addProperty(k, tag.getLong(k));
        return row;
    }

    private static final class Measure {
        private final long[] times = new long[TICKS * 4 + 602];
        private final long gc = gcMillis();
        private final CompoundTag before = factory.stats();
        private long peak, packets, encoded, movement, over, total;
        private long lookups, craftNanos;
        private long lastPackets, lastBytes;
        private final long start;
        private long last;
        Measure() {
            for (var p : online) { packets += p.packets; encoded += p.encoded; movement += p.movements; }
            lastPackets = packets;
            lastBytes = encoded;
            last = start = System.nanoTime();
        }
        void record() {
            var server = level.getServer();
            long busy = server.getTickTimesNanos()[server.getTickCount() % 100];
            long now = System.nanoTime();
            var vm = Runtime.getRuntime();
            long heap = vm.totalMemory() - vm.freeMemory();
            peak = Math.max(peak, heap);
            times[ticks - 1] = busy;
            total += busy;
            if (busy > 50_000_000) over++;
            long sent = 0, bytes = 0;
            for (var player : online) { sent += player.packets; bytes += player.encoded; }
            check(tickLookups == (MIXTURES ? USERS : 0) && (MIXTURES ? tickCraftNanos > 0 : tickCraftNanos == 0),
                "Missing bracket lookups");
            lookups += tickLookups;
            craftNanos += tickCraftNanos;
            csv.append(NAMES[phase]).append(',').append(ticks).append(',').append(busy).append(',').append(now - last)
                .append(',').append(completed).append(',').append(samples).append(',').append(heap)
                .append(',').append(sent-lastPackets).append(',').append(bytes-lastBytes)
                .append(',').append(tickLookups).append(',').append(tickCraftNanos).append('\n');
            lastPackets = sent;
            lastBytes = bytes;
            last = now;
        }
        double percentile(double p) { return times[(int)Math.ceil(p * ticks) - 1] / 1e6; }
        JsonObject finish() {
            double seconds = (last - start) / 1e9;
            Arrays.sort(times, 0, ticks);
            var row = new JsonObject();
            row.addProperty("name", NAMES[phase]);
            row.addProperty("ticks", ticks);
            row.addProperty("wallSeconds", seconds);
            row.addProperty("tps", Math.min(20, ticks / seconds));
            row.addProperty("meanMs", total / (1e6 * ticks));
            row.addProperty("p50Ms", percentile(.50));
            row.addProperty("p95Ms", percentile(.95));
            row.addProperty("p99Ms", percentile(.99));
            row.addProperty("maxMs", percentile(1));
            row.addProperty("over50", over);
            row.addProperty("gcMs", gcMillis() - gc);
            row.addProperty("peakHeapBytes", peak);
            row.addProperty("packets", lastPackets - packets);
            row.addProperty("encodedBytes", lastBytes - encoded);
            long moves = online.stream().mapToLong(p -> p.movements).sum() - movement;
            check(moves == (long)USERS * ticks && lastBytes > encoded && total > 0, "Missing player activity");
            row.addProperty("moves", moves);
            row.addProperty("craftLookups", lookups);
            row.addProperty("craftNanos", craftNanos);
            measuredLookups += lookups;
            measuredCraftNanos += craftNanos;
            var after = factory.stats();
            row.addProperty("pendingStart", before.getLong("pendingItems"));
            row.addProperty("pendingEnd", after.getLong("pendingItems"));
            row.addProperty("partialStart", before.getLong("partialBlends"));
            row.addProperty("partialEnd", after.getLong("partialBlends"));
            row.addProperty("uncollectedPowderStart", before.getLong("uncollectedPowder"));
            row.addProperty("uncollectedPowderEnd", after.getLong("uncollectedPowder"));
            for (var metric : List.of("inputItems", "outputItems", "powderSpent", "checks", "refined", "mixed", "diluted", "pressed", "batches"))
                row.addProperty(metric, after.getLong(metric) - before.getLong(metric));
            if (phase > 0) check(row.get("outputItems").getAsLong() > 0 && after.getInt("running") == 4 * LINES, "Unproductive window");
            return row;
        }
    }

    private static void fail(Throwable error) {
        done = true;
        CreateFaults.LOGGER.error("FAULTS_LOAD_FAILED", error);
        level.getServer().halt(false);
    }
}
