package dev.createfaults.integration;

import dev.createfaults.CreateFaults;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.neoforged.neoforge.event.EventHooks;

import java.io.*;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.*;

/** Owned by the server's PlayerList, accessed only on the server thread. */
public final class PlayerCheckpoints {
    private PlayerJournal pending;
    private boolean publishing;
    private boolean capturing;
    private boolean failed;
    private boolean warned;
    public boolean failed() { return failed; }

    public boolean pending() { return pending != null; }
    public boolean busy() { return pending != null || publishing || failed || capturing; }
    public static boolean enabled() {
        return PlayerSaveBuffer.preparationsEnabled() && !Boolean.getBoolean("create_faults.immediatePlayerFiles");
    }

    public static void recover(MinecraftServer server) {
        var dir = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        // No pending work on ordinary worlds. Do not alter custom directory layouts.
        if (Files.notExists(dir.resolve(PlayerJournal.COMMITTED), LinkOption.NOFOLLOW_LINKS)
            && Files.notExists(dir.resolve(PlayerJournal.PENDING), LinkOption.NOFOLLOW_LINKS)) return;
        try {
            int count = PlayerJournal.recover(dir, PlayerCheckpoints::validateEntry);
            if (count > 0) CreateFaults.LOGGER.info("Recovered {} players from the committed checkpoint", count);
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Create Faults player journal recovery failed", failure);
        }
    }

    private static void validateEntry(PlayerJournal.Entry entry) throws IOException {
        try (var source = new ByteArrayInputStream(entry.player())) {
            var tag = NbtIo.readCompressed(source, NbtAccounter.create(64L << 20));
            if (!tag.hasUUID("UUID") || !entry.id().equals(tag.getUUID("UUID")) || !tag.contains("Inventory", 9))
                throw new IOException("Player journal UUID or inventory mismatch");
        }
        for (String json : List.of(new String(entry.stats(), java.nio.charset.Charset.defaultCharset()),
                                   new String(entry.progress(), java.nio.charset.StandardCharsets.UTF_8))) {
            if (!com.google.gson.JsonParser.parseString(json).getAsJsonObject().has("DataVersion"))
                throw new IOException("Invalid player JSON checkpoint");
        }
    }

    /** No inventory retained in memory between checkpoints. Unknown or untrusted state always requires a group save. */
    public static boolean inventoryChanged(ServerPlayer player, PlayerDataStorage storage) {
        Path file = storage.getPlayerDir().toPath().resolve(player.getStringUUID()+".dat");
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return true;
        try (var source = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            var prior = NbtIo.readCompressed(source, NbtAccounter.create(16L << 20));
            return player.isPassenger() || prior.contains("RootVehicle") ||
                !prior.hasUUID("UUID") || !prior.getUUID("UUID").equals(player.getUUID())
                || !player.getInventory().save(new ListTag()).equals(prior.get("Inventory"))
                || !player.getEnderChestInventory().createTag(player.registryAccess()).equals(prior.get("EnderItems"));
        } catch (IOException | RuntimeException unreadable) {
            return true;
        }
    }

    private static final class Overflow extends RuntimeException {}
    private static final class Compressed extends ByteArrayOutputStream {
        Compressed() { super(2048); }
        @Override public void write(byte[] b, int off, int len) {
            if (len > PlayerJournal.MAX_PLAYER - count) throw new Overflow();
            super.write(b, off, len);
        }
        @Override public void write(int value) {
            if (count >= PlayerJournal.MAX_PLAYER) throw new Overflow();
            super.write(value);
        }
    }

    private static byte[] playerBytes(ServerPlayer player) throws IOException {
        var stream = new Compressed();
        NbtIo.writeCompressed(player.saveWithoutId(new CompoundTag()), stream);
        return stream.toByteArray();
    }

    private static byte[] statsBytes(ServerPlayer player, Path dir) {
        return ((StatisticsSnapshot)player.getStats()).faults$statsBytes(
            dir.resolveSibling("stats").resolve(player.getStringUUID()+".json"));
    }

    private static byte[] progressBytes(ServerPlayer player, Path dir) throws IOException {
        return ((ProgressPreparation)player.getAdvancements()).faults$progressBytes(
            dir.resolveSibling("advancements").resolve(player.getStringUUID()+".json"));
    }

    private static PlayerJournal capture(PlayerList list, Path dir) throws IOException {
        var players = List.copyOf(list.getPlayers());
        if (players.size() < 2 || players.size() > PlayerJournal.MAX_COUNT || !PlayerJournal.safeFolders(dir))
            return null;
        var records = new ArrayList<PlayerJournal.Entry>(players.size());
        int bytes = 12;
        try {
            for (var player : players) {
                if (player.connection == null || player.isFakePlayer()
                    || player.getStats().getClass() != net.minecraft.stats.ServerStatsCounter.class
                    || player.getAdvancements().getClass() != net.minecraft.server.PlayerAdvancements.class)
                    return null;
                byte[] main = playerBytes(player);
                byte[] stats = statsBytes(player, dir);
                byte[] progress = progressBytes(player, dir);
                if (stats == null || progress == null) return null;
                var record = new PlayerJournal.Entry(player.getUUID(), main, stats, progress);
                if (!record.supported() || (bytes += record.length()) > PlayerJournal.MAX_TOTAL) return null;
                records.add(record);
            }
        } catch (Overflow | PlayerJsonFiles.TooLarge oversized) {
            return null;
        }
        if (!players.equals(list.getPlayers())) throw new IOException("Player list changed while capturing");
        return PlayerJournal.begin(dir, records);
    }

    /** A null result means unsupported before any file was opened. Never fall through after an I/O failure. */
    public boolean checkpoint(PlayerList list, PlayerDataStorage storage) {
        if (publishing || failed || capturing || pending != null) throw new IllegalStateException("Unsafe overlapping player save");
        var dir = storage.getPlayerDir().toPath();
        if (storage.getClass() != PlayerDataStorage.class ||
            !dir.equals(list.getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR))) return unsupported();
        capturing = true;
        try {
            pending = capture(list, dir);
            if (pending == null) return unsupported();
            return true;
        } catch (IOException | RuntimeException e) {
            failed = true;
            throw new IllegalStateException("Cannot commit player checkpoint", e);
        } finally {
            capturing = false;
        }
    }

    private boolean unsupported() {
        if (!warned) {
            warned = true;
            CreateFaults.LOGGER.warn("Player journal unavailable for this list, storage layout or record size. Using immediate player files without group replay.");
        }
        return false;
    }

    public void drain(PlayerList list, PlayerDataStorage storage) {
        if (failed || capturing || publishing) throw new IllegalStateException("Unsafe overlapping player save");
        if (pending != null) publishBatch(list, storage, true);
    }

    public void publishBatch(PlayerList list, PlayerDataStorage storage, boolean flush) {
        if (pending == null) return;
        if (failed || capturing || publishing) throw new IllegalStateException("Cannot resume failed player save");
        publishing = true;
        try {
            long deadline = System.nanoTime() + 6_000_000;
            int count = 0;
            do {
                UUID id = pending.publishNext(false);
                var player = list.getPlayer(id);
                if (player == null) throw new IOException("Player removed before publication " + id);
                try {
                    EventHooks.firePlayerSavingEvent(player, storage.getPlayerDir(), id.toString());
                } catch (RuntimeException listenerFailure) {
                    // A third-party listener must not interrupt publication of other players' committed bytes.
                    CreateFaults.LOGGER.error("Player save listener failed after publication for {}", id, listenerFailure);
                }
                count++;
            } while (pending.remaining() > 0 && (flush || (count < 4 && System.nanoTime() < deadline)));
            if (pending.remaining() == 0) {
                pending.finish();
                pending = null;
            }
        } catch (IOException | RuntimeException e) {
            failed = true;
            throw new IllegalStateException("Cannot publish player checkpoint. Keep the committed journal for restart", e);
        } finally {
            publishing = false;
        }
    }
}
