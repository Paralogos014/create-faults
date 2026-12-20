package dev.createfaults.networktest;

import com.google.gson.GsonBuilder;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.base.HorizontalKineticBlock;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.logistics.depot.DepotBlockEntity;
import com.simibubi.create.content.logistics.depot.DepotBehaviour;
import dev.createfaults.CreateFaults;
import dev.createfaults.gametest.TestTickPacing;
import dev.createfaults.integration.FaultBehaviour;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.io.*;
import java.util.*;

/** Repeatable two-client soak fixture; all load generation and telemetry stay out of the release. */
public final class NetworkSoak {
    private final GameTestHelper h;
    private final BlockPos origin, press;
    private final int minutes;
    private final long startedTick, startedNanos = System.nanoTime();
    private final BufferedWriter csv;
    private final List<BlockPos> grid = new ArrayList<>();
    private final Map<BlockPos, Double> life = new HashMap<>();
    private final List<List<Double>> timings = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
    private final List<Double> saveTimes = new ArrayList<>();
    private int tier = -1, tierChanged, outputs, lastOutputTick, activeShafts, missingPlayers;
    private long peakHeap, startGc;
    public int cycles, rejoins;
    public NetworkSoak(GameTestHelper helper, BlockPos base, int minutes) {
        h = helper; origin = base.offset(10, 0, 12); press = base.offset(6, 2, 0); this.minutes = minutes;
        startedTick = h.getTick(); startGc = gcMillis();
        try { csv = Files.newBufferedWriter(Path.of("faults-soak.csv")); csv.write("seconds,ticks,tier,shafts,players,tick_ms,pacing_ms,heap_mib,gc_ms,outputs,cycles\n"); }
        catch (IOException e) { throw new UncheckedIOException(e); }
        h.getLevel().setBlockAndUpdate(press, AllBlocks.MECHANICAL_PRESS.getDefaultState().setValue(HorizontalKineticBlock.HORIZONTAL_FACING, Direction.EAST));
        // This fixture sits outside the empty template; clear its generated boundary barrier.
        h.getLevel().setBlockAndUpdate(press.below(), Blocks.AIR.defaultBlockState());
        h.getLevel().setBlockAndUpdate(press.below(2), AllBlocks.DEPOT.getDefaultState());
        motor(press.west(), Direction.EAST);
        ((DepotBlockEntity) h.getLevel().getBlockEntity(press.below(2))).setHeldItem(new ItemStack(Items.IRON_INGOT));
        CreateFaults.LOGGER.info("FAULTS_SOAK_STARTED minutes={} loadStages=0,128,512,128", minutes);
    }
    private void motor(BlockPos pos, Direction facing) {
        h.getLevel().setBlockAndUpdate(pos, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, facing));
        ((CreativeMotorBlockEntity) h.getLevel().getBlockEntity(pos)).generatedSpeed.setValue(64);
    }
    public int elapsedTicks() { return (int) (h.getTick() - startedTick); }
    public boolean finished() { return elapsedTicks() >= minutes * 1200; }
    private void load(int next) {
        for (var pos : grid) h.getLevel().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        grid.clear(); life.clear(); tier = next; tierChanged = elapsedTicks();
        int count = new int[]{0, 128, 512, 128}[tier];
        for (int row = 0; row < count / 16; row++) {
            var start = origin.south(row * 2);
            for (int x = -1; x < 16; x++) {
                var pos = start.east(x);
                h.getLevel().setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
                grid.add(pos);
                if (x == -1) motor(pos, Direction.EAST);
                else h.getLevel().setBlockAndUpdate(pos, AllBlocks.SHAFT.getDefaultState().setValue(BlockStateProperties.AXIS, Direction.Axis.X));
            }
        }
        CreateFaults.LOGGER.info("FAULTS_SOAK_LOAD tier={} shafts={} motors={}", tier, count, count / 16);
    }
    public void tick() {
        int elapsed = elapsedTicks();
        int next = Math.min(3, elapsed * 4 / (minutes * 1200));
        if (next != tier) load(next);
        var server = h.getLevel().getServer();
        // GameTest callbacks are inside tickChildren; the current slot is not written yet.
        double active = server.getTickTimesNanos()[(server.getTickCount() + 99) % 100] / 1e6;
        double pacing = TestTickPacing.lastWaitNanos / 1e6;
        if (elapsed - tierChanged > 100) timings.get(tier).add(active);
        int players = server.getPlayerList().getPlayerCount();
        missingPlayers = players == 2 ? 0 : missingPlayers + 1;
        h.assertTrue(missingPlayers < 600, "Clients absent for over 30 seconds during soak");
        var depot = (DepotBlockEntity) h.getLevel().getBlockEntity(press.below(2));
        if (elapsed == 100) {
            var machine = (com.simibubi.create.content.kinetics.press.MechanicalPressBlockEntity) h.getLevel().getBlockEntity(press);
            CreateFaults.LOGGER.info("FAULTS_SOAK_PRODUCTION speed={} space={} recipe={} held={} state={}", machine.getSpeed(),
                    h.getLevel().getBlockState(press.below()), machine.getRecipe(new ItemStack(Items.IRON_INGOT)).isPresent(), depot.getHeldItem(), machine.getBehaviour(FaultBehaviour.TYPE).snapshot());
        }
        // Pressing puts finished items in the depot's output buffer, not necessarily its held stack.
        var inventory = depot.getBehaviour(DepotBehaviour.TYPE).itemHandler;
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (!inventory.getStackInSlot(slot).is(AllItems.IRON_SHEET.asItem())) continue;
            outputs += inventory.extractItem(slot, 64, false).getCount(); lastOutputTick = elapsed;
            h.assertTrue(inventory.insertItem(0, new ItemStack(Items.IRON_INGOT), false).isEmpty(), "Production depot refused fresh input");
        }
        h.assertTrue(elapsed - lastOutputTick < 600, "Press production stopped for over 30 seconds; speed="
                + ((KineticBlockEntity)h.getLevel().getBlockEntity(press)).getSpeed() + " held=" + depot.getHeldItem());
        if (elapsed % 200 == 0 && elapsed - tierChanged > 100) {
            activeShafts = 0;
            for (var pos : grid) {
                var kinetic = (KineticBlockEntity) h.getLevel().getBlockEntity(pos);
                var fault = kinetic.getBehaviour(FaultBehaviour.TYPE);
                h.assertTrue(fault != null && fault.state() != null && !fault.state().jammed(), "Load grid lost valid wear state");
                h.assertTrue(Math.abs(kinetic.getSpeed()) == 64, "Load grid lost its real kinetic drive");
                Double previous = life.put(pos, fault.state().durability());
                if (previous != null) h.assertTrue(fault.state().durability() < previous, "Loaded work did not consume lifetime");
                if (AllBlocks.SHAFT.has(kinetic.getBlockState())) activeShafts++;
            }
        }
        if (elapsed > 0 && elapsed % 6000 == 0) {
            long before = System.nanoTime();
            server.saveEverything(false, true, true);
            double millis = (System.nanoTime() - before) / 1e6; saveTimes.add(millis);
            CreateFaults.LOGGER.info("FAULTS_SOAK_SAVE elapsedTicks={} durationMs={}", elapsed, millis);
        }
        if (elapsed % 20 == 0) {
            long heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(); peakHeap = Math.max(peakHeap, heap);
            try {
                csv.write(String.format(Locale.ROOT, "%.3f,%d,%d,%d,%d,%.6f,%.6f,%.3f,%d,%d,%d%n", (System.nanoTime()-startedNanos)/1e9, elapsed, tier, activeShafts, players, active, pacing, heap/1048576.0, gcMillis()-startGc, outputs, cycles));
                if (elapsed % 1200 == 0) { csv.flush(); CreateFaults.LOGGER.info("FAULTS_SOAK_PROGRESS minute={} cycles={} outputs={} activeShafts={} rejoins={}", elapsed/1200, cycles, outputs, activeShafts, rejoins); }
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
    }
    private static long gcMillis() { return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(b -> Math.max(0, b.getCollectionTime())).sum(); }
    private static double percentile(List<Double> sorted, double fraction) { return sorted.get(Math.min(sorted.size()-1, (int)Math.ceil(sorted.size()*fraction)-1)); }
    public void complete() {
        h.assertTrue(cycles >= minutes / 2 && rejoins >= 1 && outputs > minutes, "Soak did not exercise enough cycles, reconnection or real processing");
        double wall = (System.nanoTime()-startedNanos)/1e9;
        h.assertTrue(wall >= minutes*60*.995, "Soak advanced faster than wall-clock pacing");
        var stages = new ArrayList<Object>();
        for (int i=0; i<4; i++) {
            var sorted = timings.get(i); Collections.sort(sorted);
            h.assertTrue(sorted.size() > 100, "Missing load-stage samples");
            stages.add(Map.of("tier",i,"shafts",new int[]{0,128,512,128}[i],"samples",sorted.size(),"medianMs",percentile(sorted,.5),"p95Ms",percentile(sorted,.95),"p99Ms",percentile(sorted,.99),"maxMs",sorted.getLast(),"over50ms",sorted.stream().filter(n->n>50).count()));
        }
        var result = new LinkedHashMap<String,Object>();
        result.put("passed",true); result.put("requestedMinutes",minutes); result.put("wallSeconds",wall); result.put("simulationTicks",elapsedTicks());
        result.put("cycles",cycles); result.put("rejoins",rejoins); result.put("ironSheetsProduced",outputs); result.put("peakHeapMiB",peakHeap/1048576.0); result.put("gcMillis",gcMillis()-startGc);
        result.put("processors",Runtime.getRuntime().availableProcessors()); result.put("maxHeapMiB",Runtime.getRuntime().maxMemory()/1048576.0); result.put("java",System.getProperty("java.version"));
        result.put("loadStages",stages); result.put("forcedSaveMillis",saveTimes);
        result.put("timingScope","Previous completed MinecraftServer tick, sampled inside the next GameTest callback. Includes gameplay and test scene controls; artificial pacing runs in ServerTickEvent.Post after Minecraft's timer and is excluded. Saves are included and also timed separately. Not incremental mod-only overhead or client FPS.");
        try { csv.close(); Files.writeString(Path.of("faults-soak-result.json"),new GsonBuilder().setPrettyPrinting().create().toJson(result)); }
        catch(IOException e){throw new UncheckedIOException(e);}
        CreateFaults.LOGGER.info("FAULTS_SOAK_PASSED minutes={} cycles={} rejoins={} outputs={}",minutes,cycles,rejoins,outputs);
    }
}
