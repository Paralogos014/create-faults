package dev.createfaults.gametest;

import com.mojang.authlib.GameProfile;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import dev.createfaults.precision.MaterialPurity;
import dev.createfaults.precision.MixtureIndex;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Map;
import java.util.UUID;

import static dev.createfaults.api.Minerals.COPPER;
import static dev.createfaults.api.Minerals.IRON;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class StonecutterMixtureGameTests {
    private record Bench(Player player, StonecutterMenu menu) {
        ItemStack input() { return menu.getSlot(0).getItem(); }
        ItemStack result() { return menu.getSlot(1).getItem(); }
        void set(ItemStack stack) { menu.getSlot(0).set(stack); }

        void select(GameTestHelper h, Item item, int count) {
            for (int i = 0; i < menu.getNumRecipes(); i++) {
                var recipe = menu.getRecipes().get(i).value();
                var display = recipe.getResultItem(h.getLevel().registryAccess());
                if (!display.is(item)) continue;
                h.assertTrue(display.getCount() == count && menu.clickMenuButton(player, i)
                    && menu.getSelectedRecipeIndex() == i && result().is(item) && result().getCount() == count,
                    "Wrong cut preview or result for " + item + ": " + display + " / " + result());
                return;
            }
            throw new IllegalStateException("No selectable cut for " + item + " from " + input());
        }

        void assertCleared(GameTestHelper h) {
            h.assertTrue(menu.getSelectedRecipeIndex() == -1 && result().isEmpty(),
                "Stale selected cut after feed changed: " + result());
        }
    }

    private static Bench bench(GameTestHelper h) {
        var level = h.getLevel();
        var pos = new BlockPos(2, 1, 2);
        h.setBlock(pos, Blocks.STONECUTTER);
        var player = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "CutMixture"));
        var access = ContainerLevelAccess.create(level, h.absolutePos(pos));
        return new Bench(player, new StonecutterMenu(1, player.getInventory(), access));
    }

    private static ItemStack copper(Item item, int percent) {
        return MaterialPurity.set(new ItemStack(item), 100 - percent, Map.of(COPPER, percent));
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void cutsStaySelectableAndChargeOneWholeInput(GameTestHelper h) {
        var bench = bench(h);
        var lot = copper(Items.COAL, 50);
        bench.set(lot.copyWithCount(2));
        h.assertTrue(bench.menu.getNumRecipes() > 1, "Missing alternative copper products");
        bench.select(h, AllBlocks.COPPER_LADDER.asItem(), 1);
        bench.select(h, AllBlocks.COPPER_BARS.asItem(), 2);
        h.assertTrue(ItemStack.matches(bench.input(), lot.copyWithCount(2)), "Selecting a cut consumed feed");
        bench.menu.clicked(1, 0, ClickType.PICKUP, bench.player);
        var taken = bench.menu.getCarried();
        h.assertTrue(taken.is(AllBlocks.COPPER_BARS.asItem()) && taken.getCount() == 2
            && ItemStack.matches(bench.input(), lot) && ItemStack.matches(taken, bench.result()),
            "Picking up bars changed the assay, cost or next preview");
        bench.menu.clicked(1, 0, ClickType.PICKUP, bench.player);
        h.assertTrue(bench.menu.getCarried().getCount() == 4 && bench.input().isEmpty()
            && bench.menu.getNumRecipes() == 0, "Final cut failed to consume the lot");
        bench.assertCleared(h);
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void sameItemNewAssayClearsOldCutsAndRechecksTheThreshold(GameTestHelper h) {
        var bench = bench(h);
        bench.set(copper(Items.REDSTONE, 50));
        bench.select(h, AllBlocks.COPPER_BARS.asItem(), 2);
        bench.set(copper(Items.REDSTONE, 10));
        bench.assertCleared(h);
        bench.select(h, AllBlocks.COPPER_BARS.asItem(), 1);
        var weak = copper(Items.REDSTONE, 9);
        bench.set(weak.copy());
        bench.assertCleared(h);
        h.assertTrue(bench.menu.getNumRecipes() == 0, "Nine percent still offers copper cuts");
        bench.menu.clickMenuButton(bench.player, 0);
        bench.menu.clicked(1, 0, ClickType.QUICK_MOVE, bench.player);
        h.assertTrue(ItemStack.matches(weak, bench.input()) && bench.player.getInventory().isEmpty(),
            "An invalid assay yielded a cached result");
        bench.set(copper(Items.REDSTONE, 50));
        bench.select(h, AllBlocks.COPPER_BARS.asItem(), 2);
        // A component edit by an automation mod may not notify the container.
        MaterialPurity.set(bench.input(), 91, Map.of(COPPER, 9));
        bench.menu.clicked(1, 0, ClickType.PICKUP, bench.player);
        bench.assertCleared(h);
        h.assertTrue(bench.menu.getCarried().isEmpty() && ItemStack.matches(weak, bench.input()),
            "An in-place assay change bypassed the output check");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void shiftClickFeedsAndCollectsMixtureCutsWithoutRefunds(GameTestHelper h) {
        var bench = bench(h);
        var lot = copper(Items.COAL, 50).copyWithCount(3);
        bench.menu.getSlot(2).set(lot.copy());
        bench.menu.clicked(2, 0, ClickType.QUICK_MOVE, bench.player);
        h.assertTrue(ItemStack.matches(bench.input(), lot) && bench.player.getInventory().isEmpty(),
            "Shift click did not transfer the mixture to the input");
        bench.select(h, AllBlocks.COPPER_BARS.asItem(), 2);
        bench.menu.clicked(1, 0, ClickType.QUICK_MOVE, bench.player);
        int count = 0;
        for (var stack : bench.player.getInventory().items) {
            if (stack.isEmpty()) continue;
            h.assertTrue(stack.is(AllBlocks.COPPER_BARS.asItem()), "Unexpected refund " + stack);
            count += stack.getCount();
        }
        h.assertTrue(count == 6 && bench.input().isEmpty() && bench.menu.getCarried().isEmpty(),
            "Wrong shift-click yield or cost: " + count);
        bench.assertCleared(h);
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void shiftClickNeverChargesForPartialOutput(GameTestHelper h) {
        var bench = bench(h);
        var lot = copper(Items.COAL, 50);
        bench.set(lot.copy());
        bench.select(h, AllBlocks.COPPER_BARS.asItem(), 2);
        for (int i = 2; i < 38; i++) bench.menu.getSlot(i).set(new ItemStack(Items.COBBLESTONE, 64));
        var almostFull = bench.result().copyWithCount(bench.result().getMaxStackSize() - 1);
        bench.menu.getSlot(37).set(almostFull);
        bench.menu.clicked(1, 0, ClickType.QUICK_MOVE, bench.player);
        h.assertTrue(ItemStack.matches(bench.input(), lot) && bench.result().getCount() == 2
            && almostFull.getCount() == almostFull.getMaxStackSize() - 1,
            "A partial shift-click charged a whole input or transferred a partial batch");
        almostFull.shrink(1);
        bench.menu.clicked(1, 0, ClickType.QUICK_MOVE, bench.player);
        h.assertTrue(bench.input().isEmpty() && almostFull.getCount() == almostFull.getMaxStackSize(),
            "The whole batch could not fit into an available stack");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30, batch = "stonecutter_reload")
    public static void recipeReloadDiscardsOpenPreviewsBeforeTransfers(GameTestHelper h) {
        var bench = bench(h);
        var manager = h.getLevel().getRecipeManager();
        var lot = copper(Items.COAL, 50);
        var bars = AllBlocks.COPPER_BARS.asItem();
        bench.set(lot.copy());
        bench.select(h, bars, 2);
        MixtureIndex.invalidate(manager);
        bench.menu.broadcastChanges();
        bench.assertCleared(h);
        bench.select(h, bars, 2);
        MixtureIndex.invalidate(manager);
        h.assertTrue(bench.menu.quickMoveStack(bench.player, 1).isEmpty(), "Shift took a stale result");
        bench.assertCleared(h);
        bench.select(h, bars, 2);
        MixtureIndex.invalidate(manager);
        bench.menu.clicked(1, 0, ClickType.PICKUP, bench.player);
        bench.assertCleared(h);
        h.assertTrue(bench.menu.getCarried().isEmpty() && bench.player.getInventory().isEmpty()
            && ItemStack.matches(bench.input(), lot), "Reload invalidation changed stock");
        bench.select(h, bars, 2);
        bench.menu.clicked(1, 0, ClickType.PICKUP, bench.player);
        h.assertTrue(bench.input().isEmpty() && bench.menu.getCarried().is(bars)
            && bench.menu.getCarried().getCount() == 2, "New selection did not work after reload");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 30)
    public static void nativeStonecutsHavePriorityAndRawOreCannotSkipSmelting(GameTestHelper h) {
        var bench = bench(h);
        var level = h.getLevel();
        var feed = MaterialPurity.set(new ItemStack(Items.COPPER_INGOT), 50, Map.of(IRON, 50));
        var nativeCuts = level.getRecipeManager().getRecipesFor(RecipeType.STONECUTTING, new SingleRecipeInput(feed), level);
        bench.set(feed);
        h.assertTrue(!nativeCuts.isEmpty() && nativeCuts.equals(bench.menu.getRecipes()),
            "A secondary component displaced or supplemented native copper cuts");
        bench.select(h, AllBlocks.COPPER_BARS.asItem(), 4);
        for (var item : new Item[] { Items.RAW_IRON, Items.IRON_ORE, Items.IRON_NUGGET, AllItems.IRON_SHEET.asItem() }) {
            bench.set(copper(item, 50));
            bench.assertCleared(h);
            h.assertTrue(bench.menu.getRecipes().stream().noneMatch(r ->
                r.value().getResultItem(level.registryAccess()).is(AllBlocks.COPPER_BARS.asItem())),
                "Non-unit feed supplied copper bars: " + item);
        }
        h.succeed();
    }
}
