package dev.createfaults.gametest;

import dev.createfaults.precision.MaterialPurity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class FurnacePurityGameTests {
    @GameTest(template = "empty", timeoutTicks = 80)
    public static void furnaceSeparatesIronGrades(GameTestHelper h) {
        checkBatches(h, Blocks.FURNACE, Items.RAW_IRON, Items.IRON_INGOT);
    }

    @GameTest(template = "empty", timeoutTicks = 80)
    public static void blastFurnaceSeparatesCopperGrades(GameTestHelper h) {
        checkBatches(h, Blocks.BLAST_FURNACE, Items.RAW_COPPER, Items.COPPER_INGOT);
    }

    private static boolean matches(ItemStack stack, Item item, int count, int purity) {
        return stack.is(item) && stack.getCount() == count && MaterialPurity.has(stack)
            && MaterialPurity.get(stack) == purity;
    }

    // Keep hopper transfers on world ticks. Advance only the furnace through full recipe cycles
    // using its real server ticker, without shortening recipes or modifying progress.
    private static void cook(GameTestHelper h, AbstractFurnaceBlockEntity furnace, int cycles) {
        int duration = furnace.saveWithoutMetadata(h.getLevel().registryAccess()).getInt("CookTimeTotal");
        h.assertTrue(duration > 0, "Furnace did not select a cooking recipe");
        for (int i = 0; i < cycles * duration; i++)
            AbstractFurnaceBlockEntity.serverTick(h.getLevel(), furnace.getBlockPos(), furnace.getBlockState(), furnace);
    }

    private static void checkBatches(GameTestHelper h, Block block, Item raw, Item ingot) {
        var pos = new BlockPos(2, 2, 2);
        h.setBlock(pos, block);
        h.setBlock(pos.above(), Blocks.HOPPER);
        AbstractFurnaceBlockEntity furnace = h.getBlockEntity(pos);
        HopperBlockEntity feed = h.getBlockEntity(pos.above());
        furnace.setItem(1, new ItemStack(Items.COAL));
        feed.setItem(0, MaterialPurity.set(new ItemStack(raw, 2), 83));
        feed.setItem(1, MaterialPurity.set(new ItemStack(raw), 47));

        h.startSequence().thenExecuteAfter(20, () -> {
            h.assertTrue(matches(furnace.getItem(0), raw, 2, 83) && matches(feed.getItem(1), raw, 1, 47),
                "Top hopper mixed distinct input grades");
            h.assertTrue(furnace.getItem(1).isEmpty(), "Furnace did not ignite");
            cook(h, furnace, 2);
            h.assertTrue(furnace.getItem(0).isEmpty() && matches(furnace.getItem(2), ingot, 2, 83),
                "Two matching grades did not smelt into one stack");
        }).thenExecuteAfter(10, () -> {
            h.assertTrue(feed.isEmpty() && matches(furnace.getItem(0), raw, 1, 47),
                "Second grade did not transfer after the first batch");
            cook(h, furnace, 1);
            h.assertTrue(matches(furnace.getItem(0), raw, 1, 47) && matches(furnace.getItem(2), ingot, 2, 83)
                && furnace.saveWithoutMetadata(h.getLevel().registryAccess()).getInt("CookTime") == 0,
                "Different output grade must block smelting without consuming the second batch");
            h.setBlock(pos.below(), Blocks.HOPPER);
        }).thenExecuteAfter(12, () -> {
            HopperBlockEntity collector = h.getBlockEntity(pos.below());
            h.assertTrue(matches(collector.getItem(0), ingot, 2, 83) && furnace.getItem(2).isEmpty(),
                "Bottom hopper lost the first batch");
            cook(h, furnace, 1);
            h.assertTrue(furnace.getItem(0).isEmpty() && matches(furnace.getItem(2), ingot, 1, 47),
                "Furnace did not resume at the correct purity after output extraction");
        }).thenExecuteAfter(10, () -> {
            HopperBlockEntity collector = h.getBlockEntity(pos.below());
            h.assertTrue(furnace.isEmpty() && matches(collector.getItem(0), ingot, 2, 83)
                && matches(collector.getItem(1), ingot, 1, 47), "Hopper merged different ingot grades");
        }).thenSucceed();
    }
}
