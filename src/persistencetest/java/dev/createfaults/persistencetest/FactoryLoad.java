package dev.createfaults.persistencetest;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import com.simibubi.create.content.logistics.depot.DepotBehaviour;
import com.simibubi.create.content.logistics.depot.DepotBlockEntity;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.integration.FaultBehaviour;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.Precision;
import dev.createfaults.workstation.MaterialStationEntity;
import dev.createfaults.workstation.Workstations;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.createfaults.persistencetest.PersistenceAcceptance.check;

/** Dedicated-server stress fixture. Real machine tickers do all processing. Only the automation
 * endpoints are synthetic, with a single batch admitted per machine until its last output leaves. */
public final class FactoryLoad {
    private static final int RPM = 256;
    private static final BlockPos ORIGIN = new BlockPos(1024, 300, 1024);
    private final ServerLevel level;
    private final int lines;
    private final boolean mixtures;
    private final boolean stagger = Boolean.getBoolean("faults.stagger");
    private final List<Cell> cells = new ArrayList<>();
    private final Set<ChunkPos> chunks = new HashSet<>();
    private final Set<Stock> distinct = new HashSet<>();
    private final Map<Stock, Integer> packed = new HashMap<>();
    private int ticks, peakPacked;
    int distinctCount() { return distinct.size(); }
    int pendingCount() { return packed.size(); }
    private long inputItems, outputItems, powderSpent, batches, refined, mixed, diluted, pressed, overflows, checks;

    private record Stock(Item item, int primary, Map<ResourceLocation, Integer> traces) {
        ItemStack make(int size) { return MaterialPurity.set(new ItemStack(item, size), primary, traces); }
    }

    public FactoryLoad(ServerLevel level, int lines, boolean mixtures) {
        if (lines < 0 || lines > 1024) throw new IllegalArgumentException("Invalid line count");
        this.level = level;
        this.lines = lines;
        this.mixtures = mixtures;
    }

    public void setup() {
        check(cells.isEmpty(), "Duplicate load setup");
        int side = (int) Math.ceil(Math.sqrt((lines + 3) / 4));
        for (int line = 0; line < lines; line++) {
            int index = line / 4;
            var p = ORIGIN.offset((index % side) * 16 + 2, 0, (index / side) * 16 + 2 + 3 * (line % 4));
            var chunk = new ChunkPos(p);
            if (chunks.add(chunk)) {
                if (!level.getForcedChunks().contains(chunk.toLong())) level.setChunkForced(chunk.x, chunk.z, true);
                level.getChunk(p);
            }
            cells.add(new Cell(line, p));
        }
    }

    private void place(BlockPos pos, BlockState state) {
        check(level.isEmptyBlock(pos) && level.setBlockAndUpdate(pos, state), "Occupied test volume at " + pos);
    }

    private void motor(BlockPos pos, Direction face) {
        place(pos, AllBlocks.CREATIVE_MOTOR.getDefaultState().setValue(BlockStateProperties.FACING, face));
        ((CreativeMotorBlockEntity) level.getBlockEntity(pos)).generatedSpeed.setValue(RPM);
    }

    private MaterialStationEntity station(BlockPos pos, boolean blend, int setting) {
        place(pos, (blend ? Workstations.BLENDER : Workstations.PURIFIER).get().defaultBlockState());
        var station = (MaterialStationEntity) level.getBlockEntity(pos);
        station.setSetting(setting);
        motor(pos.below(), Direction.UP);
        return station;
    }

    private void insert(IItemHandler io, int slot, ItemStack input, Stock stock) {
        int size = input.getCount();
        if (!io.insertItem(slot, input, false).isEmpty()) throw new AssertionError("Automation refused " + input);
        inputItems += size;
        if (stock != null) {
            distinct.add(stock);
            packed.merge(stock, 1, Integer::sum);
        }
    }

    private void consumed(Stock stock) {
        if (packed.merge(stock, -1, Integer::sum) == 0) packed.remove(stock);
    }

    private void take(IItemHandler io, int slot, ItemStack expected) {
        var actual = io.extractItem(slot, 64, false);
        if (!ItemStack.matches(actual, expected))
            throw new AssertionError("Lot mismatch at tick " + ticks + ", slot " + slot
                + " expected " + expected.saveOptional(level.registryAccess())
                + " got " + actual.saveOptional(level.registryAccess()));
        outputItems += actual.getCount();
        checks++;
    }

    private static final Stock LEFT = new Stock(Items.IRON_INGOT, 61, Map.of(Minerals.REDSTONE, 20, Minerals.COPPER, 19));
    private static final Stock RIGHT = new Stock(Items.IRON_INGOT, 80, Map.of(Minerals.REDSTONE, 10, Minerals.COPPER, 10));
    private static final Stock LOW = new Stock(Items.IRON_INGOT, 74, Map.of(Minerals.REDSTONE, 13, Minerals.COPPER, 13));
    private static final Stock HIGH = new Stock(Items.IRON_INGOT, 75, Map.of(Minerals.REDSTONE, 13, Minerals.COPPER, 12));

    private static ItemStack named(Stock stock, int size, String lane) {
        var stack = stock.make(size);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(lane));
        return stack;
    }

    private final class Cell {
        private final int line;
        private final IItemHandler purifier, blender, diluter, depot;
        private final List<KineticBlockEntity> units;
        private final MaterialStationEntity mixing;
        private Stock ore, alloy, pressFeed;
        private boolean mixingBatch, awaitingSplit;
        private int purifications, blends, dilutions, sheets;
        private int lastPure, lastBlend, lastDilute, lastSheet;

        Cell(int line, BlockPos p) {
            this.line = line;
            var refining = station(p, false, 100);
            mixing = station(p.east(3), true, 3);
            var diluting = station(p.east(6), true, 7);
            var press = p.east(11).above(2);
            place(press.below(2), AllBlocks.DEPOT.getDefaultState());
            check(level.isEmptyBlock(press.below()), "Occupied press gap at " + press);
            place(press, AllBlocks.MECHANICAL_PRESS.getDefaultState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
            motor(press.west(), Direction.EAST);
            purifier = refining.inventory();
            blender = mixing.inventory();
            diluter = diluting.inventory();
            depot = ((DepotBlockEntity) level.getBlockEntity(press.below(2))).getBehaviour(DepotBehaviour.TYPE).itemHandler;
            units = List.of(refining, mixing, diluting, (KineticBlockEntity) level.getBlockEntity(press));
        }

        // 512-step feed cycle. Identities exclude item count, cosmetic names and batch ids.
        private Stock feed(Item item, int round, int low, ResourceLocation other) {
            int code = (line * 37 + round * 17) & 511;
            int grade = low + code % 16;
            int traces = 100 - grade;
            int red = 1 + (code / 16) % (traces - 1);
            return new Stock(item, grade, Map.of(Minerals.REDSTONE, red, other, traces - red));
        }

        private void purify() {
            if (!purifier.getStackInSlot(1).isEmpty()) {
                int grade = ore.primary() + 20;
                int oldCapacity = 100 - ore.primary();
                int zinc = ore.traces().get(Minerals.ZINC) * (100 - grade) / oldCapacity;
                int red = ore.traces().get(Minerals.REDSTONE) * (100 - grade) / oldCapacity;
                take(purifier, 1, MaterialPurity.set(new ItemStack(ore.item()), grade,
                    Map.of(Minerals.ZINC, zinc, Minerals.REDSTONE, red)));
                consumed(ore);
                ore = null;
                lastPure = ticks;
                refined++;
                purifications++;
                batches++;
            }
            if (ore == null) {
                ore = feed(Items.RAW_COPPER, purifications, 40, Minerals.ZINC);
                insert(purifier, 0, ore.make(1), ore);
            }
        }

        private void mix() {
            if (!blender.getStackInSlot(3).isEmpty()) {
                if (awaitingSplit) {
                    // 3*61 + 7*80 = 743; 130 redstone + 127 copper. The high third lot refills B.
                    take(blender, 3, named(HIGH, 3, "B"));
                    awaitingSplit = false;
                    mixingBatch = false;
                    mixed += 3;
                    overflows++;
                    blends++;
                    batches++;
                    lastBlend = ticks;
                } else {
                    take(blender, 2, named(LOW, 3, "A"));
                    take(blender, 3, named(LOW, 4, "B"));
                    consumed(LEFT);
                    consumed(RIGHT);
                    awaitingSplit = true;
                    mixed += 7;
                }
            }
            if (!mixingBatch) {
                insert(blender, 0, named(LEFT, 3, "A"), LEFT);
                insert(blender, 1, named(RIGHT, 7, "B"), RIGHT);
                mixingBatch = true;
            }
        }

        private void dilute() {
            if (!diluter.getStackInSlot(2).isEmpty()) {
                int copper = alloy.traces().get(Minerals.COPPER) * 7 / 10;
                int red = alloy.traces().get(Minerals.REDSTONE) * 7 / 10;
                take(diluter, 2, MaterialPurity.set(new ItemStack(alloy.item(), 7), alloy.primary() * 7 / 10,
                    Map.of(Minerals.COPPER, copper, Minerals.REDSTONE, red)));
                consumed(alloy);
                alloy = null;
                powderSpent += 3;
                diluted += 7;
                dilutions++;
                lastDilute = ticks;
                batches++;
            }
            if (alloy == null) {
                alloy = feed(Items.RAW_IRON, dilutions, 50, Minerals.COPPER);
                insert(diluter, 0, alloy.make(7), alloy);
                insert(diluter, 1, CreateFaults.POWDER.toStack().copyWithCount(3), null);
            }
        }

        // Preserve the original 512 assays and the press cadence. The alternate input swaps
        // copper for coal and changes the carrier, leaving the iron and redstone shares alone.
        private Stock pressStock() {
            var iron = feed(Items.IRON_INGOT, sheets, 51, Minerals.COPPER);
            if (!mixtures) return iron;
            int coal = iron.traces().get(Minerals.COPPER);
            check(coal > 0, "Empty press carrier");
            return new Stock(Items.COAL, coal,
                Map.of(Minerals.IRON, iron.primary(), Minerals.REDSTONE, iron.traces().get(Minerals.REDSTONE)));
        }

        private void press() {
            for (int i = 0; i < depot.getSlots(); i++) {
                var item = depot.getStackInSlot(i);
                if (item.isEmpty()) continue;
                check(pressFeed != null, "Unaccounted press stock");
                if (item.is(pressFeed.item())) continue;
                int grade = mixtures ? pressFeed.traces().get(Minerals.IRON) : pressFeed.primary();
                var traces = mixtures ? Map.of(Minerals.COAL, pressFeed.primary(),
                    Minerals.REDSTONE, pressFeed.traces().get(Minerals.REDSTONE)) : pressFeed.traces();
                if (!item.is(AllItems.IRON_SHEET.asItem()) || item.getCount() != 1
                    || MaterialPurity.get(item) != grade || !MaterialPurity.impurities(item).equals(traces)
                    || Precision.of(item) != 58 + (int) Math.round(12 * (grade / 100d)))
                    throw new AssertionError("Press changed the batch on line " + line + ": " + item.saveOptional(level.registryAccess()));
                take(depot, i, item.copy());
                consumed(pressFeed);
                pressFeed = null;
                pressed++;
                sheets++;
                lastSheet = ticks;
                batches++;
            }
            if (pressFeed == null) {
                pressFeed = pressStock();
                insert(depot, 0, pressFeed.make(1), pressFeed);
            }
        }

        void step() {
            if (stagger && ticks <= line * 17 % 42) return;
            purify();
            mix();
            dilute();
            press();
            if (ticks - Math.min(Math.min(lastPure, lastBlend), Math.min(lastDilute, lastSheet)) > 200)
                throw new AssertionError("Stalled line " + line + " at tick " + ticks + " batches="
                    + purifications + "/" + blends + "/" + dilutions + "/" + sheets);
        }

        int completed() { return Math.min(Math.min(purifications, blends), Math.min(dilutions, sheets)); }

        int running() {
            int running = 0;
            for (var unit : units) {
                var fault = unit.getBehaviour(FaultBehaviour.TYPE);
                if (!unit.isRemoved() && fault != null && fault.state() != null && !fault.state().jammed()
                    && Math.abs(unit.getSpeed()) == RPM) running++;
            }
            return running;
        }

        int pending() {
            int items = 0;
            for (var io : List.of(purifier, blender, diluter, depot))
                for (int i = 0; i < io.getSlots(); i++) items += io.getStackInSlot(i).getCount();
            // A post-tick boundary can fall before the first pickup (7 exposed + 3 queued)
            // or after it (3 refilled into slot 3). Count actual storage, not the pickup flag.
            var registry = level.registryAccess();
            var queue = mixing.saveWithFullMetadata(registry).getCompound("MaterialSlot4");
            var extra = ItemStack.parseOptional(registry, queue);
            if (!extra.isEmpty()) check(ItemStack.matches(extra, named(HIGH, 3, "B")), "Unexpected queued product");
            if (awaitingSplit) {
                var exposed = blender.getStackInSlot(3);
                check(extra.isEmpty() ? ItemStack.matches(exposed, named(HIGH, 3, "B")) : exposed.isEmpty(),
                    "Missing or duplicated refilled product");
            }
            return items + extra.getCount();
        }

        // The station spends powder when it creates the output, one tick before take().
        int uncollectedPowder() { return diluter.getStackInSlot(2).isEmpty() ? 0 : 3; }
    }

    public void tick() {
        ticks++;
        for (var cell : cells) cell.step();
        peakPacked = Math.max(peakPacked, packed.size());
    }

    public CompoundTag stats() {
        var tag = new CompoundTag();
        tag.putBoolean("stagger", stagger);
        tag.putBoolean("mixtures", mixtures);
        int producing = 0, running = 0, least = lines == 0 ? 0 : Integer.MAX_VALUE;
        long pending = 0, uncollectedPowder = 0, partialBlends = 0;
        for (var cell : cells) {
            if (cell.completed() > 0) producing++;
            least = Math.min(least, cell.completed());
            running += cell.running();
            pending += cell.pending();
            uncollectedPowder += cell.uncollectedPowder();
            if (cell.awaitingSplit) partialBlends++;
        }
        long spent = powderSpent + uncollectedPowder;
        check(inputItems == outputItems + pending + spent, "Unbalanced production " + inputItems
            + " in, " + outputItems + " out, " + pending + " pending, " + spent + " spent");
        check(refined + mixed + diluted + pressed == outputItems, "Uncounted output");
        tag.putInt("lines", lines);
        tag.putInt("machines", lines * 4);
        tag.putInt("chunks", chunks.size());
        tag.putInt("ticks", ticks);
        tag.putInt("producingLines", producing);
        tag.putInt("running", running);
        tag.putInt("minPerLine", least);
        tag.putInt("distinctLots", distinct.size());
        tag.putInt("distinctPacked", peakPacked);
        tag.putLong("inputItems", inputItems);
        tag.putLong("outputItems", outputItems);
        tag.putLong("powderSpent", spent);
        tag.putLong("uncollectedPowder", uncollectedPowder);
        tag.putLong("partialBlends", partialBlends);
        tag.putLong("pendingItems", pending);
        tag.putLong("batches", batches);
        tag.putLong("refined", refined);
        tag.putLong("mixed", mixed);
        tag.putLong("diluted", diluted);
        tag.putLong("pressed", pressed);
        tag.putLong("overflows", overflows);
        tag.putLong("checks", checks);
        return tag;
    }
}
