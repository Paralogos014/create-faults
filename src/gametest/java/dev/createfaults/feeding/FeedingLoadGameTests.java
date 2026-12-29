package dev.createfaults.feeding;

import com.mojang.authlib.GameProfile;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.bag.Bags;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class FeedingLoadGameTests {
    private static final int TABLES = 96, ROUNDS = 3, BATCHES = 48, AMOUNT = 10;
    private static final int OFF = 0, REQUEST = 1, PLACE = 2, CRAFT = 3;

    private static ServerPlayer[] workbenches(GameTestHelper h) {
        var players = new ServerPlayer[TABLES];
        var plain = template(h, false);
        var substitute = template(h, true);
        for (int i = 0; i < TABLES; i++) {
            var relative = new BlockPos(i % 8, 1 + (i / 32) * 2, 2 + (i / 8) % 4);
            h.setBlock(relative, Blocks.CRAFTING_TABLE);
            var at = h.absolutePos(relative);
            var player = new FakePlayer(h.getLevel(), new GameProfile(UUID.randomUUID(), "LoadBench" + i));
            player.setPos(at.getX() + .5, at.getY() + 1, at.getZ() + .5);
            var inv = player.getInventory();
            player.containerMenu = new CraftingMenu(i + 1, inv, ContainerLevelAccess.create(h.getLevel(), at));
            inv.setItem(0, (i % 2 == 0 ? plain : substitute).copy());
            inv.setItem(1, new ItemStack(Items.STICK, 2 * ROUNDS));
            players[i] = player;
        }
        return players;
    }

    private record Reply(long tick, ServerPlayer player, Feeding.Preview result) {}

    @GameTest(template = "empty", batch = "bag_preview_burst", timeoutTicks = 160)
    public static void networkPreviewBurstIsCoalescedAndDrainedAcrossTicks(GameTestHelper h) {
        var players = workbenches(h);
        var replies = new ArrayList<Reply>();
        java.util.function.BiConsumer<ServerPlayer, Feeding.Preview> sink = (player, reply) ->
            replies.add(new Reply(h.getLevel().getGameTime(), player, reply));
        long start = h.getLevel().getGameTime();
        for (int i = 0; i < TABLES; i++) {
            Feeding.enqueue(players[i], new Feeding.Request(i + 1, 1, "minecraft:golden_axe", false, false), sink);
        }
        for (int i = TABLES - 1; i >= 0; i--) {
            Feeding.enqueue(players[i], new Feeding.Request(i + 1, 2, "minecraft:iron_pickaxe", i % 2 == 1, false), sink);
        }
        h.assertTrue(replies.isEmpty(), "Recipe work was done inline");
        long[] finished = {-1};
        h.onEachTick(() -> {
            if (replies.size() < TABLES) return;
            long now = h.getLevel().getGameTime();
            if (finished[0] < 0) {
                finished[0] = now;
                var byTick = new java.util.HashMap<Long, Integer>();
                for (int i = 0; i < TABLES; i++) {
                    var reply = replies.get(i);
                    h.assertTrue(reply.player == players[i] && reply.result.serial() == 2
                        && reply.result.minimum() == (i % 2 == 0 ? 41 : 11) && reply.result.token() != 0
                        && reply.result.output().is(Items.IRON_PICKAXE), "Stale or reordered preview " + i);
                    byTick.merge(reply.tick, 1, Integer::sum);
                    h.assertTrue(Bags.total(players[i].getInventory().getItem(0)) == BATCHES * AMOUNT
                        && Feeding.empty((CraftingMenu)players[i].containerMenu), "Queue spent stock " + i);
                }
                int peak = java.util.Collections.max(byTick.values());
                h.assertTrue(replies.size() == TABLES && peak <= 8 && byTick.size() >= 12
                    && now - start <= Feeding.MAX_WAIT + 1, "Preview burst was unbounded or expired");
                CreateFaults.LOGGER.info("FAULTS_FEED_BURST players={} sent={} previews={} peak={} activeTicks={} elapsedTicks={}",
                    TABLES, 2 * TABLES, replies.size(), peak, byTick.size(), now - start);

                // Invalidate requests while waiting, including a new menu reusing the same id.
                for (int i = 0; i < 4; i++) {
                    Feeding.enqueue(players[i], new Feeding.Request(i + 1, 3, "minecraft:iron_pickaxe", true, false), sink);
                }
                players[0].doCloseContainer();
                players[1].containerMenu = new CraftingMenu(2, players[1].getInventory());
                players[2].containerMenu.incrementStateId();
                players[3].disconnect();
                var last = players[TABLES - 1];
                Feeding.enqueue(last, new Feeding.Request(TABLES, 4, "minecraft:iron_pickaxe", true, false), sink);
                h.assertTrue(!Feeding.confirm(last, new Feeding.Confirm(TABLES, replies.getLast().result.token())),
                    "An obsolete preview could still spend stock");
                return;
            }
            if (now - finished[0] <= Feeding.INTERVAL + 2) return;
            h.assertTrue(replies.size() == TABLES + 1 && replies.getLast().result.serial() == 4
                && replies.getLast().result.token() != 0, "Stale menu received a preview or cooldown lost a request");
            for (var player : players) player.doCloseContainer();
            h.succeed();
        });
    }

    @GameTest(template = "empty", batch = "bag_workbench_load", timeoutTicks = 80)
    public static void ninetySixWorkbenchesFullBagsAndReplayGuard(GameTestHelper h) {
        long start = System.nanoTime();
        var players = workbenches(h);
        long setup = System.nanoTime() - start;
        long[] elapsed = new long[4];
        for (int round = 1; round <= ROUNDS; round++) {
            int number = round;
            h.runAtTickTime(2 + (number - 1) * (Feeding.INTERVAL + 1), () -> {
                runRound(h, players, number, elapsed);
                if (number < ROUNDS) return;
                long work = elapsed[REQUEST] + elapsed[PLACE] + elapsed[CRAFT];
                CreateFaults.LOGGER.info("FAULTS_FEED_LOAD tables={} fakePlayers={} batchesPerBag={} rounds={} "
                    + "previews={} confirms={} replayRejected={} crafted={} substitutes={} lockedChecked={} "
                    + "mineralUnits={} setupUs={} previewUs={} commitUs={} craftUs={} workUs={} checksUs={} totalUs={}",
                    TABLES, TABLES, BATCHES, ROUNDS, TABLES * ROUNDS, TABLES * ROUNDS, TABLES * ROUNDS,
                    TABLES * ROUNDS, TABLES * ROUNDS / 2, TABLES * ROUNDS, TABLES * ROUNDS * 3, setup / 1000,
                    elapsed[REQUEST] / 1000, elapsed[PLACE] / 1000, elapsed[CRAFT] / 1000, work / 1000,
                    elapsed[OFF] / 1000, (setup + work + elapsed[OFF]) / 1000);
                h.succeed();
            });
        }
    }

    private static ItemStack template(GameTestHelper h, boolean substitute) {
        var bag = substitute ? Bags.REINFORCED.toStack() : Bags.PRODUCT.toStack();
        for (int slot = 0; slot < BATCHES; slot++)
            h.assertTrue(Bags.insert(bag, sample(substitute, slot).copyWithCount(AMOUNT), false).isEmpty(),
                "Bag did not accept lot " + slot);
        h.assertTrue(Bags.setLocked(bag, 0, true) && Bags.batchCount(bag) == BATCHES, "Failed to prepare locked stock");
        return bag;
    }

    private static ItemStack sample(boolean substitute, int slot) {
        return substitute ? MaterialPurity.set(new ItemStack(Items.COAL), 90 - slot, Map.of(Minerals.IRON, 10 + slot))
            : MaterialPurity.set(new ItemStack(Items.IRON_INGOT), 40 + slot, Map.of(Minerals.REDSTONE, 60 - slot));
    }

    private static void runRound(GameTestHelper h, ServerPlayer[] players, int round, long[] elapsed) {
        var tickets = new Feeding.Confirm[TABLES];
        long start = System.nanoTime();
        for (int i = 0; i < TABLES; i++) {
            var request = new Feeding.Request(i + 1, round, "minecraft:iron_pickaxe", i % 2 == 1, false);
            var preview = Feeding.preview(players[i], request);
            h.assertTrue(preview != null && preview.token() != 0 && preview.minimum() == (i % 2 == 0 ? 41 : 11)
                && preview.output().is(Items.IRON_PICKAXE), "Invalid preview at table " + i);
            tickets[i] = new Feeding.Confirm(i + 1, preview.token());
        }
        elapsed[REQUEST] += System.nanoTime() - start;
        start = System.nanoTime();
        for (int i = 0; i < TABLES; i++) {
            h.assertTrue(!Feeding.confirm(players[i], tickets[(i + 1) % TABLES])
                && Feeding.confirm(players[i], tickets[i]), "Cross-player or rejected ticket " + i);
        }
        elapsed[PLACE] += System.nanoTime() - start;
        start = System.nanoTime();
        for (var player : players) player.containerMenu.clicked(0, 0, ClickType.QUICK_MOVE, player);
        elapsed[CRAFT] += System.nanoTime() - start;
        start = System.nanoTime();
        for (int i = 0; i < TABLES; i++) {
            var player = players[i];
            var inv = player.getInventory();
            h.assertTrue(!Feeding.confirm(player, tickets[i]) && Feeding.empty((CraftingMenu)player.containerMenu)
                && inv.countItem(Items.IRON_PICKAXE) == round && inv.countItem(Items.STICK) == 2 * (ROUNDS - round)
                && inv.countItem(Items.COAL) == 0 && inv.countItem(Items.IRON_INGOT) == 0,
                "Grid leftovers or duplicate at table " + i);
            var lots = Bags.lots(inv.getItem(0));
            h.assertTrue(lots.size() == BATCHES, "Batch disappeared at table " + i);
            for (int slot = 0; slot < BATCHES; slot++) {
                var lot = lots.get(slot);
                h.assertTrue(lot.locked() == (slot == 0) && lot.count() == AMOUNT - (slot == 1 ? 3 * round : 0)
                    && ItemStack.matches(lot.stack(), sample(i % 2 == 1, slot)), "Changed lot " + slot + " at table " + i);
            }
        }
        elapsed[OFF] += System.nanoTime() - start;
    }
}
