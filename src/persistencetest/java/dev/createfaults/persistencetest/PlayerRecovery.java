package dev.createfaults.persistencetest;

import com.mojang.authlib.GameProfile;
import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.bag.Bags;
import dev.createfaults.integration.PlayerSaveBuffer;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.io.*;
import java.nio.file.*;
import java.util.*;

import static dev.createfaults.persistencetest.PersistenceAcceptance.check;

/** Only used in a freshly created, isolated recovery test server. No writes to a real player's files. */
@EventBusSubscriber(modid = CreateFaults.ID)
public final class PlayerRecovery {
    private static final String PHASE = System.getProperty("faults.persistencePhase", "");
    private static final UUID ID = UUID.fromString("cc0eb2da-e486-4cb9-94d9-80419cad1d16");
    private static int events;
    public static boolean armed;

    @SubscribeEvent public static void saved(PlayerEvent.SaveToFile event) {
        if (ID.equals(event.getEntity().getUUID())) events++;
    }

    private static ItemStack lot(int generation) {
        int grade = 20 + generation * 10;
        ItemStack stack = MaterialPurity.set(new ItemStack(Items.COAL, generation), grade, Map.of(Minerals.IRON, 100 - grade));
        byte[] bytes = new byte[32768];
        new Random(generation).nextBytes(bytes);
        CompoundTag tag = stack.get(DataComponents.CUSTOM_DATA).copyTag();
        tag.putByteArray("Payload", bytes);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    private static ItemStack bag(int generation, boolean product) {
        var bag = product ? Bags.PRODUCT.toStack() : Bags.REINFORCED.toStack();
        for (int i = 1; i <= 48; i++) {
            var grade = 50 + i;
            var stack = MaterialPurity.set(new ItemStack(product ? Items.IRON_INGOT : Items.RAW_IRON, 6 + generation),
                grade, Map.of(Minerals.COAL, 100 - grade));
            check(Bags.insert(bag, stack, false).isEmpty(), "Could not prepare recovery batch");
            if (i % 4 == 0) Bags.setLocked(bag, i - 1, true);
        }
        Bags.setAutomatic(bag, !product);
        return bag;
    }

    private static void verify(FakePlayer player, int generation) {
        var inv = player.getInventory();
        check(ItemStack.matches(bag(generation, false), inv.getItem(5))
            && ItemStack.matches(bag(generation, true), inv.getItem(6))
            && ItemStack.matches(lot(generation), inv.getItem(8)), "Inventory, composition or lock drift");
        CreateFaults.LOGGER.info("FAULTS_BAGS_RECOVERED generation={} lots=96 locked=24 items={}", generation, 96*(6+generation));
    }

    private static void save(PlayerDataStorage storage, FakePlayer player, int generation) {
        player.getInventory().setItem(5, bag(generation, false));
        player.getInventory().setItem(6, bag(generation, true));
        player.getInventory().setItem(8, lot(generation));
        PlayerSaveBuffer.duringAutosave(() -> { storage.save(player); return null; });
    }

    /** Verify publication with an orphaned backup and a non-file at the primary path, in an isolated fixture. */
    private static void orphanedBackup(LevelStorageSource source, PlayerDataStorage seed, FakePlayer player)
        throws IOException {
        var committed = seed.getPlayerDir().toPath().resolve(ID + ".dat");
        try (var isolated = source.createAccess("orphan")) {
            var storage = new PlayerDataStorage(isolated, DataFixers.getDataFixer());
            var dir = storage.getPlayerDir().toPath();
            var backup = Files.copy(committed, dir.resolve(ID + ".dat_old"));
            var primary = Files.createDirectory(dir.resolve(ID + ".dat"));
            save(storage, player, 3);
            check(events == 0 && Files.isDirectory(primary) && Files.mismatch(committed, backup) == -1,
                "Publication changed the last good backup or fired a false success event");
            Files.move(primary, dir.resolve("obstacle"));
            player.getInventory().clearContent();
            storage.load(player).orElseThrow();
            verify(player, 2);
            save(storage, player, 4);
            check(events == 1 && Files.mismatch(committed, backup) == -1, "Lost backup after successful publication");
            player.getInventory().clearContent();
            storage.load(player).orElseThrow();
            verify(player, 4);
            CreateFaults.LOGGER.info("FAULTS_ORPHAN_PASSED failedEvents=0 successfulEvents=1 preserved=true");
        }
    }

    @SubscribeEvent public static void start(ServerStartedEvent event) throws Exception {
        if (!PHASE.startsWith("player_probe_")) return;
        check(event.getServer().isDedicatedServer() && event.getServer().getPlayerCount() == 0
            && Files.readString(Path.of("evidence", "probe.id")).trim().equals(ID.toString()), "Missing isolated test marker");
        var root = Path.of("probe-storage");
        var source = LevelStorageSource.createDefault(root);
        try (var access = source.createAccess("synthetic")) {
            var storage = new PlayerDataStorage(access, DataFixers.getDataFixer());
            var player = new FakePlayer(event.getServer().overworld(), new GameProfile(ID, "RecoveryProbe"));
            if (PHASE.equals("player_probe_seed")) {
                save(storage, player, 1);
                save(storage, player, 2);
                check(events == 2, "Seed events");
            } else {
                storage.load(player).orElseThrow();
                verify(player, 2);
                if (PHASE.equals("player_probe_resume")) {
                    save(storage, player, 4);
                    player.getInventory().clearContent();
                    storage.load(player).orElseThrow();
                    check(events == 1, "Cannot resume saves");
                    verify(player, 4);
                } else {
                    check(Set.of("player_probe_partial", "player_probe_closed", "player_probe_error").contains(PHASE), "Unknown test");
                    armed = true;
                    try { save(storage, player, 3); }
                    finally { armed = false; }
                    check(PHASE.equals("player_probe_error") && events == 0, "Failed save must not emit a success event");
                    storage.load(player).orElseThrow();
                    verify(player, 2);
                    orphanedBackup(source, storage, player);
                }
            }
            CreateFaults.LOGGER.info("FAULTS_PLAYER_RECOVERY_PASSED phase={} events={}", PHASE, events);
        }
        event.getServer().halt(false);
    }

    public static OutputStream interruptible(OutputStream sync) {
        if (PHASE.equals("player_probe_closed")) return sync;
        return new FilterOutputStream(sync) {
            private boolean failed;
            @Override public void write(byte[] bytes, int offset, int count) throws IOException {
                // A close() may retry flush after an IOException. The simulated disk stays full.
                if (failed) throw new IOException("Injected persistent player write failure");
                check(count >= 128, "Expected buffered player payload");
                failed = true;
                out.write(bytes, offset, 128);
                out.flush();
                if (PHASE.equals("player_probe_partial")) Runtime.getRuntime().halt(87);
                throw new IOException("Injected partial player write");
            }
        };
    }

    public static void afterClose() {
        if (PHASE.equals("player_probe_closed")) Runtime.getRuntime().halt(88);
    }
}
