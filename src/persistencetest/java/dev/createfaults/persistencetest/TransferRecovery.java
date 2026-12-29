package dev.createfaults.persistencetest;

import com.google.gson.JsonObject;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.bag.Bags;
import dev.createfaults.persistencetest.mixin.TransferClock;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static dev.createfaults.persistencetest.PersistenceAcceptance.check;

/**
 * Two real ServerPlayers. Each trade moves both bags and splits stacks in both directions.
 * No shutdown callbacks run at an interruption. The controller inspects all on-disk slots separately.
 */
@EventBusSubscriber(modid = CreateFaults.ID)
public final class TransferRecovery {
    private static final String PHASE = System.getProperty("faults.persistencePhase", "");
    private static final Path EVIDENCE = Path.of("evidence");
    private static final Path DIR = Path.of("world", "playerdata");
    private static final Path PENDING = DIR.resolve("create_faults-save.pending");
    private static final Path JOURNAL = DIR.resolve("create_faults-save.committed");
    private static MinecraftServer server;
    private static final ServerPlayer[] players = new ServerPlayer[2];
    private static final LoadPlayer[] connections = new LoadPlayer[2];
    private static int stage, commits, publications, commitTick, completedTick;
    private static boolean armed, moved;

    private static ItemStack bag(boolean product) {
        var bag = product ? Bags.PRODUCT.toStack() : Bags.REINFORCED.toStack();
        for (int i = 1; i <= 48; i++) {
            int grade = 50 + i;
            var ore = MaterialPurity.set(new ItemStack(product ? Items.IRON_INGOT : Items.RAW_IRON, product ? 9 : 8),
                grade, Map.of(Minerals.COAL, 100 - grade));
            check(Bags.insert(bag, ore, false).isEmpty(), "Could not create bag");
            if (i % 4 == 0) check(Bags.setLocked(bag, i - 1, true), "Could not lock batch");
        }
        check(Bags.setAutomatic(bag, !product), "Unable to set automatic pickup");
        return bag;
    }

    private static ItemStack iron(int count) {
        return count == 0 ? ItemStack.EMPTY :
            MaterialPurity.set(new ItemStack(Items.IRON_INGOT, count), 81, Map.of(Minerals.COAL, 19));
    }

    private static ItemStack diamond(int count) {
        return count == 0 ? ItemStack.EMPTY :
            MaterialPurity.set(new ItemStack(Items.DIAMOND, count), 70, Map.of(Minerals.IRON, 30));
    }

    private static void verify(int generation) {
        int count = 0, locks = 0, batches = 0;
        for (int i = 0; i < players.length; i++) {
            var inv = players[i].getInventory();
            var chest = players[i].getEnderChestInventory();
            boolean inChest = generation >= 8;
            var bag = inChest ? chest.getItem(0) : inv.getItem(1);
            int split = Math.min(8, generation);
            check(ItemStack.matches(bag((generation + i) % 2 != 0), bag)
                && ItemStack.matches(iron(i == 0 ? 57 - 5*split : 5*split), inv.getItem(2))
                && ItemStack.matches(diamond(i == 0 ? 3*split : 38 - 3*split), inv.getItem(3)),
                "Trade changed material, ownership or count " + generation + "/" + i);
            check(players[i].containerMenu.getCarried().isEmpty(), "Unexpected cursor item");
            for (int slot = inChest ? 1 : 0; slot < chest.getContainerSize(); slot++)
                check(chest.getItem(slot).isEmpty(), "Unexpected ender chest item");
            for (int slot = 0; slot < inv.getContainerSize(); slot++) {
                if (slot < (inChest ? 2 : 1) || slot > 3)
                    check(inv.getItem(slot).isEmpty(), "Unexpected extra item in " + slot);
            }
            batches += Bags.batchCount(bag);
            locks += (int)Bags.lots(bag).stream().filter(Bags.Lot::locked).count();
            count += Bags.total(bag) + inv.getItem(2).getCount() + inv.getItem(3).getCount();
        }
        check(count == 911 && locks == 24 && batches == 96, "Wrong total stock");
        CreateFaults.LOGGER.info("FAULTS_TRANSFER_EXACT phase={} generation={} players=2 items=911 lots=96 locked=24",
            PHASE, generation);
    }

    private static void move(Inventory source, Inventory destination, int slot, int count) {
        var part = source.removeItem(slot, count);
        int before = destination.getItem(slot).getCount();
        check(part.getCount() == count && destination.add(slot, part) && part.isEmpty()
            && destination.getItem(slot).getCount() == count + before, "Partial transfer");
    }

    private static void trade() {
        if (stage == 8) {
            // The leaving player's ordinary inventory is byte-for-byte unchanged after this exchange.
            var first = players[0].getEnderChestInventory();
            var second = players[1].getEnderChestInventory();
            var a = first.removeItem(0, 1);
            var b = second.removeItem(0, 1);
            first.setItem(0, b);
            second.setItem(0, a);
            verify(++stage);
            return;
        }
        var a = players[0].getInventory();
        var b = players[1].getInventory();
        var ore = a.removeItem(1, 1);
        var product = b.removeItem(1, 1);
        check(Bags.isBag(ore) && Bags.isBag(product), "Bag missing before swap");
        a.setItem(1, product);
        b.setItem(1, ore);
        move(a, b, 2, 5);
        move(b, a, 3, 3);
        if (stage == 7) {
            for (var player : players)
                player.getEnderChestInventory().setItem(0, player.getInventory().removeItem(1,1));
        }
        verify(++stage);
    }

    @SubscribeEvent public static void start(ServerStartedEvent event) throws Exception {
        if (!PHASE.startsWith("transfer_")) return;
        server = event.getServer();
        check(server.isDedicatedServer() && server.getPlayerCount() == 0
            && PHASE.equals(Files.readString(EVIDENCE.resolve("transfer.id")).trim()),
            "Missing isolated transfer marker");
        check(!Files.exists(JOURNAL), "Committed journal was not resolved before login");
        stage = switch (PHASE) {
            case "transfer_seed", "transfer_prefix", "transfer_commit" -> 0;
            case "transfer_publish" -> 1;
            case "transfer_replay", "transfer_again", "transfer_logout" -> 2;
            case "transfer_manual" -> 4;
            case "transfer_late_a" -> 5;
            case "transfer_late_b" -> 7;
            case "transfer_verify" -> 9;
            default -> throw new AssertionError("Unexpected server start " + PHASE);
        };
        for (int i = 0; i < 2; i++) {
            connections[i] = new LoadPlayer(server.overworld(), i, 2);
            players[i] = server.getPlayerList().getPlayerByName("Bench" + i);
            var inv = players[i].getInventory();
            // Remove only the two benchmark defaults added by LoadPlayer after login.
            inv.setItem(8, ItemStack.EMPTY);
            inv.setItem(39, ItemStack.EMPTY);
            if (PHASE.equals("transfer_seed")) {
                inv.setItem(1, bag(i == 1));
                inv.setItem(i == 0 ? 2 : 3, i == 0 ? iron(57) : diamond(38));
            }
        }
        verify(stage);
        switch (PHASE) {
            case "transfer_seed", "transfer_verify" -> finish();
            case "transfer_replay" -> stop(93, "recovered");
            case "transfer_again" -> stop(96, "idempotent");
            case "transfer_manual" -> {
                trade();
                server.getPlayerList().saveAll();
                check(!Files.exists(JOURNAL), "Manual save left journal behind");
                stop(95, "manual");
            }
            default -> {
                // The first trade takes place after earlier per-player progress preparations.
                ((TransferClock)server).faults$nextTransferSave(5);
                armed = true;
            }
        }
    }

    private static void finish() {
        for (var connection : connections) connection.closePlayer();
        check(server.getPlayerCount() == 0 && !Files.exists(JOURNAL), "Players not completely saved");
        CreateFaults.LOGGER.info("FAULTS_TRANSFER_COMPLETE phase={} generation={}", PHASE, stage);
        server.halt(false);
    }

    @SubscribeEvent public static void before(ServerTickEvent.Pre event) {
        if (!armed) return;
        int tick = event.getServer().getTickCount();
        check(tick <= 20, "Transfer fault injection did not run");
        if (tick == 5) trade();
    }

    @SubscribeEvent public static void after(ServerTickEvent.Post event) throws Exception {
        if (!armed || commits == 0 || moved) return;
        if (PHASE.startsWith("transfer_late_")) {
            if (Files.exists(JOURNAL)) return;
            check(commits == 1 && publications == 2 && server.getTickCount() > commitTick, "Incomplete prior save");
            if (completedTick == 0) {
                completedTick = server.getTickCount();
                return;
            }
            check(server.getTickCount() > completedTick && !Files.exists(PENDING), "Missing post-publication interval");
            moved = true;
            trade();
            int leaving = PHASE.equals("transfer_late_a") ? 0 : 1;
            connections[leaving].closePlayer();
            check(server.getPlayerCount() == 1 && !Files.exists(JOURNAL) && commits == 2 && publications == 4,
                "Logout failed to save both sides of a post-publication trade");
            stop(97+leaving, leaving == 0 ? "late-inventory" : "late-ender");
            return;
        }
        check(commits == 1 && publications == 0 && Files.isRegularFile(JOURNAL), "No inter-tick publish window");
        check(commitTick == server.getTickCount(), "Unexpected commit tick");
        moved = true;
        trade();
        if (PHASE.equals("transfer_logout")) {
            connections[0].closePlayer();
            check(server.getPlayerCount() == 1 && !Files.exists(JOURNAL), "Logout did not finish the journal");
            stop(94, "logout");
        }
    }

    public static void prefix() throws Exception {
        if (armed && PHASE.equals("transfer_prefix")) {
            check(stage == 1 && Files.size(PENDING) > 0 && !Files.exists(JOURNAL), "Expected incomplete journal");
            stop(91, "prefix");
        }
    }

    public static void committed() throws Exception {
        if (!armed) return;
        commits++;
        commitTick = server.getTickCount();
        check(Files.isRegularFile(JOURNAL) && !Files.exists(PENDING), "Missing committed player journal");
        if (PHASE.equals("transfer_commit")) {
            check(stage == 1 && publications == 0, "Invalid journal generation");
            stop(92, "committed");
        }
    }

    public static void published() throws Exception {
        if (!armed) return;
        publications++;
        if (PHASE.equals("transfer_publish")) {
            check(stage == 3 && commits == 1 && publications == 1 && moved && server.getTickCount() > commitTick
                && Files.isRegularFile(JOURNAL), "Expected one write and a second trade in memory");
            marker("published-one");
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
            while (System.nanoTime() < deadline) LockSupport.parkNanos(50_000_000L);
            throw new AssertionError("External controller did not terminate this transfer test JVM");
        }
    }

    private static void stop(int exit, String point) throws IOException {
        marker(point);
        Runtime.getRuntime().halt(exit);
    }

    private static void marker(String point) throws IOException {
        var ready = new JsonObject();
        ready.addProperty("phase", PHASE);
        ready.addProperty("point", point);
        ready.addProperty("pid", ProcessHandle.current().pid());
        ready.addProperty("startedAt", ProcessHandle.current().info().startInstant().orElseThrow().toEpochMilli());
        ready.addProperty("generation", stage);
        ready.addProperty("commits", commits);
        ready.addProperty("published", publications);
        ready.addProperty("commitTick", commitTick);
        ready.addProperty("completedTick", completedTick);
        ready.addProperty("tick", server.getTickCount());
        ready.addProperty("items", 911);
        ready.addProperty("locked", 24);
        Path out = EVIDENCE.resolve(PHASE + "-ready.json");
        Path tmp = out.resolveSibling(out.getFileName() + ".tmp");
        Files.writeString(tmp, ready.toString(), StandardOpenOption.CREATE_NEW);
        try (var file = FileChannel.open(tmp, StandardOpenOption.WRITE)) { file.force(true); }
        Files.move(tmp, out, StandardCopyOption.ATOMIC_MOVE);
    }
}
