package dev.createfaults.logistics;

import dev.createfaults.CreateFaults;
import dev.createfaults.bag.Bags;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Arrays;
import java.util.Map;

import static dev.createfaults.api.Minerals.*;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class FurnaceLoadGameTests {
    private static final int LANES = 96, TICKS = 1200;
    private static final ResourceLocation[] EFFECTS = {IRON, REDSTONE, ZINC, DIAMOND};

    // Measure a complete production line in isolation. These are direct server ticker
    // calls, not wall-clock world ticks. The test never touches another fixture's chunk.
    @GameTest(template = "empty", timeoutTicks = 80)
    public static void ninetySixFurnacesDrainThreeDifferentAssaysIntoSeparateBatches(GameTestHelper h) {
        var level = h.getLevel();
        var furnaces = new AbstractFurnaceBlockEntity[LANES];
        var depots = new DepotEntity[LANES];
        var bags = new ItemStack[LANES];
        var costs = new long[TICKS];
        for (int i = 0; i < LANES; i++) {
            var pos = new BlockPos(1 + i % 6, 1 + 2 * (i / 36), 1 + i / 6 % 6);
            h.setBlock(pos, SortingDepot.BLOCK.get());
            h.setBlock(pos.above(), i % 2 == 0 ? Blocks.FURNACE : Blocks.BLAST_FURNACE);
            depots[i] = h.getBlockEntity(pos);
            furnaces[i] = h.getBlockEntity(pos.above());
            h.assertTrue(depots[i].install(Bags.PRODUCT.toStack()), "Failed to install product bag");
            bags[i] = Bags.SAMPLE.toStack();
            for (int coal = 10; coal <= 30; coal += 10) {
                var feed = MaterialPurity.set(new ItemStack(Items.RAW_IRON, 2), 100 - coal, Map.of(COAL, coal));
                h.assertTrue(Bags.insert(bags[i], feed, false).isEmpty(), "Feed did not fit");
            }
            furnaces[i].setItem(1, MaterialPurity.set(new ItemStack(Items.COAL, 2), 70,
                Map.of(EFFECTS[i / 2 % EFFECTS.length], 30)));
        }
        int inputs = 0, collected = 0;
        for (int tick = 0; tick < TICKS; tick++) {
            long start = System.nanoTime();
            for (int i = 0; i < LANES; i++) {
                var furnace = furnaces[i];
                if (furnace.getItem(0).isEmpty() && Bags.total(bags[i]) > 0) {
                    var preview = Bags.extract(bags[i], 0, 64, true);
                    var feed = Bags.extract(bags[i], 0, 64, false);
                    h.assertTrue(feed.getCount() == 2 && ItemStack.matches(preview, feed), "Sample extraction drift");
                    furnace.setItem(0, feed);
                    inputs += feed.getCount();
                }
                AbstractFurnaceBlockEntity.serverTick(level, furnace.getBlockPos(), furnace.getBlockState(), furnace);
                if (((tick + i) & 7) == 0) {
                    collected += furnace.getItem(2).getCount();
                    depots[i].collect();
                    h.assertTrue(furnace.getItem(2).isEmpty(), "An eligible furnace was blocked");
                }
            }
            costs[tick] = System.nanoTime() - start;
        }
        int outputs = 0;
        for (int i = 0; i < LANES; i++) {
            var furnace = furnaces[i];
            h.assertTrue(furnace.isEmpty() && Bags.total(bags[i]) == 0, "Fuel, feed or output left in lane " + i);
            var ports = depots[i].ports();
            for (int target = 5; target <= 15; target += 5) {
                var preview = ports.extractItem(1, 64, true);
                var item = ports.extractItem(1, 64, false);
                int carbon = MaterialPurity.share(item, COAL);
                h.assertTrue(ItemStack.matches(preview, item) && item.is(Items.IRON_INGOT) && item.getCount() == 2
                    && Math.abs(carbon - target) <= 1 && MaterialPurity.get(item) + carbon == 100,
                    "Wrong extraction count or assay in lane " + i);
                outputs += item.getCount();
            }
            h.assertTrue(ports.extractItem(1, 64, false).isEmpty() && Bags.total(depots[i].uninstall()) == 0,
                "Extra item at depot " + i);
        }
        h.assertTrue(inputs == LANES * 6 && inputs == collected && outputs == inputs, "Unbalanced smelting line");
        Arrays.sort(costs);
        CreateFaults.LOGGER.info("FAULTS_FURNACE_LOAD furnaces=48 blast=48 depots={} steps={} inputs={} collected={} outputs={} meanUs={} p95Us={} maxUs={}",
            LANES, TICKS, inputs, collected, outputs, Arrays.stream(costs).sum() / TICKS / 1000,
            costs[TICKS * 95 / 100 - 1] / 1000, costs[TICKS - 1] / 1000);
        h.succeed();
    }
}
