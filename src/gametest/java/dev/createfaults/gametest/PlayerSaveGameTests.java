package dev.createfaults.gametest;

import dev.createfaults.CreateFaults;
import dev.createfaults.api.Minerals;
import dev.createfaults.integration.PlayerSaveBuffer;
import dev.createfaults.integration.ProgressPreparation;
import dev.createfaults.precision.MaterialPurity;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.PlayerDataStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;

@GameTestHolder("create_faults_crafting")
@PrefixGameTestTemplate(false)
public final class PlayerSaveGameTests {
    @GameTest(template = "empty", timeoutTicks = 60)
    public static void playerAutoSavePreservesRotationsAndLoads(GameTestHelper h) throws IOException {
        var root = Files.createTempDirectory(Path.of("."), "player-rotation-");
        var source = LevelStorageSource.createDefault(root);
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        var before = MaterialPurity.set(new ItemStack(Items.COAL, 7), 30, Map.of(Minerals.IRON, 70));
        var after = MaterialPurity.set(new ItemStack(Items.COAL, 3), 50, Map.of(Minerals.IRON, 50));
        try (var access = source.createAccess("test")) {
            var storage = new PlayerDataStorage(access, DataFixers.getDataFixer());
            Path path = storage.getPlayerDir().toPath().resolve(player.getStringUUID() + ".dat");
            Path backup = path.resolveSibling(path.getFileName() + "_old");
            player.getInventory().setItem(8, before.copy());
            storage.save(player);
            byte[] first = Files.readAllBytes(path);
            player.getInventory().setItem(8, after.copy());
            PlayerSaveBuffer.duringAutosave(() -> { storage.save(player); return null; });
            h.assertTrue(Arrays.equals(first, Files.readAllBytes(backup)), "Previous player file changed");
            byte[] second = Files.readAllBytes(path);
            h.assertTrue(!Arrays.equals(first, second), "No new save");
            player.getInventory().clearContent();
            // An interrupted temporary write is not an eligible player save.
            try {
                PlayerSaveBuffer.writeTemporary(Files.createTempFile(path.getParent(), player.getStringUUID() + "-", ".dat"),
                    out -> { out.write(new byte[16384]); throw new IOException("injected interruption"); });
                h.fail("Expected the write to fail");
            } catch (IOException expected) {
                h.assertTrue("injected interruption".equals(expected.getMessage()), "Unexpected save error");
            }
            h.assertTrue(Arrays.equals(second, Files.readAllBytes(path)) && Arrays.equals(first, Files.readAllBytes(backup)),
                "Partial write affected the last good generations");
        }
        try (var access = source.createAccess("test")) {
            var storage = new PlayerDataStorage(access, DataFixers.getDataFixer());
            storage.load(player).orElseThrow();
            h.assertTrue(ItemStack.matches(after, player.getInventory().getItem(8)), "Wrong player mixture after reload");
            Path path = storage.getPlayerDir().toPath().resolve(player.getStringUUID() + ".dat");
            Files.move(path, path.resolveSibling("detached.dat"));
            player.getInventory().clearContent();
            storage.load(player).orElseThrow();
            h.assertTrue(ItemStack.matches(before, player.getInventory().getItem(8)), "Wrong mixture in vanilla fallback");
            var backup = path.resolveSibling(path.getFileName() + "_old");
            byte[] orphan = Files.readAllBytes(backup);
            player.getInventory().setItem(8, after.copy());
            PlayerSaveBuffer.duringAutosave(() -> { storage.save(player); return null; });
            h.assertTrue(Arrays.equals(orphan, Files.readAllBytes(backup)), "Lost lone backup during new publication");
            player.getInventory().clearContent();
            storage.load(player).orElseThrow();
            h.assertTrue(ItemStack.matches(after, player.getInventory().getItem(8)), "Rebuilt primary not loadable");
        }
        CreateFaults.LOGGER.info("FAULTS_PLAYER_ROTATION_PASSED generations=2 reload=true fallback=true orphanIgnored=true backupRetained=true");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void playerNbtMatchesVanillaEvenAcrossBufferBoundary(GameTestHelper h) throws IOException {
        var dir = Files.createTempDirectory(Path.of("."), "player-nbt-");
        for (int n : new int[]{0, 730, 8191, 8192, 8193, 131072}) {
            var data = new CompoundTag();
            byte[] bytes = new byte[n];
            new Random(n).nextBytes(bytes);
            data.putByteArray("contents", bytes);
            data.putString("label", "混合矿物");
            Path old = Files.createTempFile(dir, "vanilla-", ".dat");
            Path next = Files.createTempFile(dir, "optimized-", ".dat");
            NbtIo.writeCompressed(data, old);
            PlayerSaveBuffer.writeTemporary(next, out -> NbtIo.writeCompressed(data, out));
            Path fresh = dir.resolve("new-" + n + ".dat");
            PlayerSaveBuffer.writeNewTemporary(fresh, out -> NbtIo.writeCompressed(data, out));
            h.assertTrue(Files.mismatch(old, fresh) == -1, "Different exclusive player bytes at " + n);
            h.assertTrue(Files.mismatch(old, next) == -1, "Different player bytes at " + n);
            h.assertTrue(NbtIo.readCompressed(next, NbtAccounter.unlimitedHeap()).equals(data), "Invalid NBT at " + n);
        }
        CreateFaults.LOGGER.info("FAULTS_PLAYER_NBT_PASSED variants=6 identical=true");
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 60)
    public static void playerSidecarsTrackChangesRepairDamageAndSkipIdenticalProgress(GameTestHelper h) throws IOException {
        Path dir = Files.createTempDirectory(Path.of("."), "sidecars-");
        Path path = dir.resolve("advancements/player.json");
        Path counter = dir.resolve("stats/player.json");
        var world = h.getLevel();
        var server = world.getServer();
        var player = new net.neoforged.neoforge.common.util.FakePlayer(world,
            new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "Sidecars"));
        var stats = new net.minecraft.stats.ServerStatsCounter(server, counter.toFile());
        var key = net.minecraft.stats.Stats.CUSTOM.get(net.minecraft.stats.Stats.PLAY_TIME);
        var manager = server.getAdvancements();
        var steps = new net.minecraft.server.PlayerAdvancements(server.getFixerUpper(), server.getPlayerList(),
            manager, path, player);
        try {
            Runnable save = () -> PlayerSaveBuffer.duringAutosave(() -> { stats.save(); steps.save(); return null; });
            stats.setValue(player, key, 1);
            save.run();
            byte[] empty = Files.readAllBytes(path);
            var first = Files.readAllBytes(counter);
            var goal = manager.get(net.minecraft.resources.ResourceLocation.withDefaultNamespace("story/obtain_armor"));
            var preview = (ProgressPreparation)steps;
            preview.faults$prepareProgress();
            h.assertTrue(steps.getOrStartProgress(goal).grantProgress("iron_helmet"), "Missing test criterion");
            stats.setValue(player, key, 2);
            save.run();
            var complete = Files.readAllBytes(path);
            var updated = Files.readAllBytes(counter);
            h.assertTrue(!Arrays.equals(empty, complete) && !Arrays.equals(first, updated), "Missed player update");
            var old = java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L);
            Files.setLastModifiedTime(path, old);
            preview.faults$prepareProgress();
            save.run();
            h.assertTrue(Files.getLastModifiedTime(path).equals(old), "Rewrote identical advancement progress");
            var damaged = complete.clone();
            damaged[0] = '!';
            Files.write(path, damaged);
            Files.setLastModifiedTime(path, old);
            Files.write(counter, new byte[updated.length]);
            preview.faults$prepareProgress();
            save.run();
            h.assertTrue(Arrays.equals(complete, Files.readAllBytes(path)) && Arrays.equals(updated, Files.readAllBytes(counter)),
                "Same-size damage not repaired");
            Files.delete(path);
            Files.delete(counter);
            preview.faults$prepareProgress();
            save.run();
            h.assertTrue(Arrays.equals(complete, Files.readAllBytes(path)) && Arrays.equals(updated, Files.readAllBytes(counter)),
                "Missing files not repaired");
            stats.save();
            steps.save();
            h.assertTrue(Arrays.equals(complete, Files.readAllBytes(path)) && Arrays.equals(updated, Files.readAllBytes(counter)),
                "Unexpected difference from vanilla JSON");
            preview.faults$prepareProgress();
            var progress = steps.getOrStartProgress(goal);
            h.assertTrue(progress.revokeProgress("iron_helmet") && progress.grantProgress("iron_boots"),
                "Expected two interchangeable criteria");
            save.run();
            byte[] swapped = Files.readAllBytes(path);
            steps.save();
            h.assertTrue(!Arrays.equals(swapped, complete) && Arrays.equals(swapped, Files.readAllBytes(path)),
                "Used outdated preview after replacing one criterion with another");
            preview.faults$prepareProgress();
            h.assertTrue(progress.revokeProgress("iron_boots"), "Could not revoke criterion");
            save.run();
            h.assertTrue(Arrays.equals(empty, Files.readAllBytes(path)), "Revoked progress survived save");
        } finally {
            steps.stopListening();
        }
        CreateFaults.LOGGER.info("FAULTS_PLAYER_JSON_PASSED identical=true timestamp=true repaired=true");
        h.succeed();
    }
}
