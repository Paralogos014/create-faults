package dev.createfaults.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class PlayerJsonFilesTest {
    @Test void singleOpenRepairsDeletesEditsAndTrailingData(@TempDir Path dir) throws IOException {
        var file = dir.resolve("progress.json");
        var expected = "{\"名字\":\"炉火\"}".getBytes(StandardCharsets.UTF_8);
        assertTrue(PlayerJsonFiles.update(file, expected));
        var stamp = java.nio.file.attribute.FileTime.fromMillis(1700000000000L);
        Files.setLastModifiedTime(file, stamp);
        assertFalse(PlayerJsonFiles.update(file, expected));
        assertEquals(stamp, Files.getLastModifiedTime(file));
        for (int len : new int[] {expected.length, expected.length + 1, expected.length - 1, 0}) {
            Files.write(file, new byte[len]);
            Files.setLastModifiedTime(file, stamp);
            assertTrue(PlayerJsonFiles.update(file, expected));
            assertArrayEquals(expected, Files.readAllBytes(file));
        }
        Files.delete(file);
        assertTrue(PlayerJsonFiles.update(file, expected));
        assertArrayEquals(expected, Files.readAllBytes(file));
    }

    @Test void unsupportedUpdatesDoNotTouchTheTarget(@TempDir Path dir) throws IOException {
        var file = dir.resolve("stats.json");
        assertThrows(IOException.class, () -> PlayerJsonFiles.update(file, new byte[0]));
        assertFalse(Files.exists(file));
        var bytes = new byte[65536];
        assertTrue(PlayerJsonFiles.update(file, bytes));
        assertThrows(IOException.class, () -> PlayerJsonFiles.update(file, new byte[65537]));
        assertArrayEquals(bytes, Files.readAllBytes(file));
    }

    @Test void capHugeSingleCriteriaBeforeAnyFileIsOpened() {
        var out = new PlayerJsonFiles.Preview();
        out.write("a".repeat(65536));
        assertEquals(65536, out.utf8().length);
        assertThrows(PlayerJsonFiles.TooLarge.class, () -> out.write('x'));
        assertThrows(PlayerJsonFiles.TooLarge.class, () -> out.write("abc", 1, 2));
        assertThrows(PlayerJsonFiles.TooLarge.class, () -> out.write(new char[100], 0, 100));
        assertEquals(65536, out.getBuffer().length());
        var nonAscii = new PlayerJsonFiles.Preview();
        nonAscii.write("矿".repeat(24000));
        assertThrows(PlayerJsonFiles.TooLarge.class, nonAscii::utf8);
    }

    @Test void fastPathRequiresDefaultProviderAndAParent(@TempDir Path dir) {
        assertTrue(PlayerJsonFiles.local(dir.resolve("player.json")));
        assertFalse(PlayerJsonFiles.local(Path.of("player.json")));
        Path other = FileSystems.getFileSystem(URI.create("jrt:/")).getPath("/modules/java.base");
        assertFalse(PlayerJsonFiles.local(other));
    }

    @Test void sameLengthCorruptionAndDeletionInvalidateTheVeryNextProbe(@TempDir Path dir) throws IOException {
        byte[] expected = "{\"名称\":\"矿样袋\",\"件数\":17}".getBytes(StandardCharsets.UTF_8);
        Path file = Files.write(dir.resolve("progress.json"), expected);
        var timestamp = Files.getLastModifiedTime(file);
        assertTrue(PlayerJsonFiles.unchanged(file, expected));
        byte[] damaged = expected.clone();
        damaged[damaged.length - 2] = '9';
        Files.write(file, damaged);
        Files.setLastModifiedTime(file, timestamp);
        assertFalse(PlayerJsonFiles.unchanged(file, expected));
        assertArrayEquals(damaged, Files.readAllBytes(file));
        Files.delete(file);
        assertFalse(PlayerJsonFiles.unchanged(file, expected));
        assertFalse(Files.exists(file));
        Files.write(file, expected);
        assertTrue(PlayerJsonFiles.unchanged(file, expected));
    }

    @Test void missingTruncatedExtendedAndUnreadableFilesNeverCountAsMatches(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("stats.json");
        byte[] data = "{}".getBytes(StandardCharsets.UTF_8);
        assertFalse(PlayerJsonFiles.unchanged(file, new byte[0]));
        assertFalse(PlayerJsonFiles.unchanged(dir, data));
        Files.writeString(file, "{");
        assertFalse(PlayerJsonFiles.unchanged(file, data));
        Files.writeString(file, "{} ");
        assertFalse(PlayerJsonFiles.unchanged(file, data));
        assertEquals("{} ", Files.readString(file));
    }

    @Test void comparisonIsExactThrough64KiBAndLargerFilesUseTheNormalWritePath(@TempDir Path dir) throws IOException {
        byte[] atLimit = new byte[65_536];
        Arrays.fill(atLimit, (byte) ' ');
        Path file = Files.write(dir.resolve("progress.json"), atLimit);
        assertTrue(PlayerJsonFiles.unchanged(file, atLimit));
        byte[] edit = atLimit.clone();
        edit[edit.length - 1] = '\n';
        assertFalse(PlayerJsonFiles.unchanged(file, edit));
        byte[] larger = Arrays.copyOf(atLimit, atLimit.length + 1);
        Files.write(file, larger);
        assertFalse(PlayerJsonFiles.unchanged(file, larger));
        assertArrayEquals(larger, Files.readAllBytes(file));
    }
}
