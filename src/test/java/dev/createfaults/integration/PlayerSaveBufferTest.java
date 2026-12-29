package dev.createfaults.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class PlayerSaveBufferTest {
    @Test void firstPublicationNeverRotatesAnOrphanedBackup(@TempDir Path dir) throws IOException {
        var backup = Files.writeString(dir.resolve("p.dat_old"), "last good");
        var current = dir.resolve("p.dat");
        var tmp = dir.resolve("p-new.dat");
        assertThrows(IOException.class, () -> PlayerSaveBuffer.publishFirst(tmp, current));
        assertFalse(Files.exists(current));
        assertEquals("last good", Files.readString(backup));
        Files.writeString(tmp, "replacement");
        PlayerSaveBuffer.publishFirst(tmp, current);
        assertEquals("replacement", Files.readString(current));
        assertFalse(Files.exists(tmp));
        Files.writeString(tmp, "collision");
        assertThrows(IOException.class, () -> PlayerSaveBuffer.publishFirst(tmp, current));
        assertThrows(IOException.class, () -> PlayerSaveBuffer.publishFirst(tmp, tmp));
        assertThrows(IOException.class, () -> PlayerSaveBuffer.publishFirst(tmp, dir.resolve("other/p.dat")));
        assertEquals("collision", Files.readString(tmp));
        assertEquals("replacement", Files.readString(current));
        assertEquals("last good", Files.readString(backup));
    }

    private static final class Writes extends ByteArrayOutputStream {
        int calls;
        boolean closed;

        @Override public synchronized void write(byte[] b, int offset, int length) {
            calls++;
            super.write(b, offset, length);
        }

        @Override public void close() { closed = true; }
    }

    // The same close sequence as 1.21.1 NbtIo.createCompressorStream.
    private static void compress(byte[] body, OutputStream sink) throws IOException {
        try (var nbt = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(sink)))) {
            nbt.write(body);
        }
    }

    @Test void oneSynchronousWriteForSmallFilesIncludingTrailer() throws IOException {
        byte[] input = new byte[1536];
        new Random(27).nextBytes(input);
        Writes original = new Writes(), packed = new Writes();
        compress(input, new BufferedOutputStream(original));
        PlayerSaveBuffer.encode(packed, out -> compress(input, out));
        assertTrue(original.calls > 1);
        assertEquals(1, packed.calls);
        assertTrue(packed.closed);
        assertArrayEquals(original.toByteArray(), packed.toByteArray());
    }

    @Test void largeModdedInventoryStreamsWithoutWaitingForClose(@TempDir Path dir) throws IOException {
        byte[] input = new byte[2_000_000];
        new Random(17).nextBytes(input);
        Path temp = Files.createTempFile(dir, "player-", ".dat");
        PlayerSaveBuffer.writeTemporary(temp, out -> {
            try (var zip = new GZIPOutputStream(out)) {
                zip.write(input);
                assertTrue(Files.size(temp) > 0);
            }
        });
        try (var stream = new GZIPInputStream(Files.newInputStream(temp))) {
            assertArrayEquals(input, stream.readAllBytes());
        }
    }

    @Test void missingOrOccupiedFileIsNeverCreatedOrTruncated(@TempDir Path dir) throws IOException {
        var temp = dir.resolve("player.dat");
        assertThrows(IOException.class, () -> PlayerSaveBuffer.writeTemporary(temp, out -> fail()));
        assertFalse(Files.exists(temp));
        Files.writeString(temp, "untouched");
        assertThrows(IOException.class, () -> PlayerSaveBuffer.writeTemporary(temp, out -> fail()));
        assertEquals("untouched", Files.readString(temp));
    }

    @Test void exclusiveWriterProducesTheSameCompressedBytesAsLegacy(@TempDir Path dir) throws IOException {
        byte[] payload = new byte[131_072];
        new Random(15).nextBytes(payload);
        Path legacy = Files.createTempFile(dir, "old-", ".dat");
        Path fresh = dir.resolve("new-save.dat");
        PlayerSaveBuffer.writeTemporary(legacy, out -> compress(payload, out));
        PlayerSaveBuffer.writeNewTemporary(fresh, out -> compress(payload, out));
        assertEquals(-1L, Files.mismatch(legacy, fresh));
        try (var input = new GZIPInputStream(Files.newInputStream(fresh))) {
            assertArrayEquals(payload, input.readAllBytes());
        }
        if (dir.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(fresh)));
        }
    }

    @Test void exclusiveWriterRejectsEvenAnEmptyCollision(@TempDir Path dir) throws IOException {
        Path target = dir.resolve("candidate.dat");
        PlayerSaveBuffer.writeNewTemporary(target, out -> {
            // The first writer owns the name before the first byte reaches the file.
            assertEquals(0L, Files.size(target));
            assertThrows(IOException.class, () -> PlayerSaveBuffer.writeNewTemporary(target,
                other -> fail("A second writer claimed an in-progress save")));
            out.write(42);
        });
        assertThrows(IOException.class, () -> PlayerSaveBuffer.writeNewTemporary(target,
            other -> fail("A second writer reopened a completed save")));
        assertArrayEquals(new byte[]{42}, Files.readAllBytes(target));
    }

    @Test void failedExclusiveSaveCannotOverwriteEitherGenerationOrReusePartial(@TempDir Path dir) throws IOException {
        Path live = Files.writeString(dir.resolve("player.dat"), "current");
        Path previous = Files.writeString(dir.resolve("player.dat_old"), "previous");
        Path temporary = dir.resolve("player-partial.dat");
        byte[] partial = new byte[10_000];
        new Random(21).nextBytes(partial);
        IOException failure = new IOException("injected serialization error");
        assertSame(failure, assertThrows(IOException.class, () ->
            PlayerSaveBuffer.writeNewTemporary(temporary, out -> {
                out.write(partial);
                throw failure;
            })));
        assertThrows(IOException.class, () -> PlayerSaveBuffer.writeNewTemporary(temporary, out -> fail()));
        assertArrayEquals(partial, Files.readAllBytes(temporary));
        assertEquals("current", Files.readString(live));
        assertEquals("previous", Files.readString(previous));
        Files.move(temporary, dir.resolve("quarantined.dat"));
        PlayerSaveBuffer.writeNewTemporary(temporary, out -> out.write(3));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(temporary));
    }

    @Test void missingParentFailsBeforeEncoding(@TempDir Path dir) {
        Path target = dir.resolve("absent/player.dat");
        assertThrows(IOException.class, () -> PlayerSaveBuffer.writeNewTemporary(target, out -> fail()));
        assertFalse(Files.exists(target.getParent()));
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void eachCompatibilityModeDisablesPreparation() {
        var flags = java.util.List.of("create_faults.vanillaPlayerSaves", "create_faults.legacyPlayerBuffer",
            "create_faults.serialPlayerSaves");
        var original = new java.util.HashMap<String, String>();
        flags.forEach(flag -> original.put(flag, System.clearProperty(flag)));
        try {
            assertTrue(PlayerSaveBuffer.preparationsEnabled());
            for (String flag : flags) {
                System.setProperty(flag, "true");
                assertFalse(PlayerSaveBuffer.preparationsEnabled());
                System.clearProperty(flag);
                assertTrue(PlayerSaveBuffer.preparationsEnabled());
            }
        } finally {
            original.forEach((k, v) -> {
                if (v == null) System.clearProperty(k);
                else System.setProperty(k, v);
            });
        }
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void coalescingRequiresTheAutosaveThreadAndHonoursTheLegacySwitch() {
        String key = "create_faults.legacyPlayerBuffer";
        String prior = System.clearProperty(key);
        try {
            assertFalse(PlayerSaveBuffer.coalesced());
            PlayerSaveBuffer.duringAutosave(() -> {
                assertTrue(PlayerSaveBuffer.coalesced());
                assertTrue(PlayerSaveBuffer.duringAutosave(PlayerSaveBuffer::coalesced));
                assertFalse(CompletableFuture.supplyAsync(PlayerSaveBuffer::coalesced).join());
                return null;
            });
            System.setProperty(key, "true");
            assertThrows(IllegalStateException.class, () -> PlayerSaveBuffer.duringAutosave(() -> {
                assertTrue(PlayerSaveBuffer.active());
                assertFalse(PlayerSaveBuffer.coalesced());
                throw new IllegalStateException("interrupted save");
            }));
            System.setProperty(key, "false");
            assertFalse(PlayerSaveBuffer.coalesced());
            assertTrue(PlayerSaveBuffer.duringAutosave(PlayerSaveBuffer::coalesced));
            assertFalse(PlayerSaveBuffer.coalesced());
        } finally {
            if (prior == null) System.clearProperty(key);
            else System.setProperty(key, prior);
        }
    }

    @Test void failedFlushOrCloseCannotReportSuccess() {
        for (String failure : new String[]{"write", "flush", "close"}) {
            var broken = new OutputStream() {
                boolean closed;
                private void maybe(String method) throws IOException {
                    if (failure.equals(method)) throw new IOException(failure);
                }
                @Override public void write(int b) throws IOException { maybe("write"); }
                @Override public void flush() throws IOException { maybe("flush"); }
                @Override public void close() throws IOException { closed = true; maybe("close"); }
            };
            IOException issue = assertThrows(IOException.class,
                () -> PlayerSaveBuffer.encode(broken, out -> compress(new byte[97], out)));
            assertEquals(failure, issue.getMessage());
            assertTrue(broken.closed);
        }
    }

    @Test void encoderFailureLeavesBothCommittedFilesAlone(@TempDir Path dir) throws IOException {
        var live = Files.writeString(dir.resolve("player.dat"), "current");
        var previous = Files.writeString(dir.resolve("player.dat_old"), "previous");
        var temp = Files.createTempFile(dir, "player-", ".dat");
        assertThrows(IOException.class, () -> {
            PlayerSaveBuffer.writeTemporary(temp, out -> {
                out.write(new byte[10_000]);
                throw new IOException("serializer failed");
            });
            fail("Vanilla would have reached safeReplaceFile");
        });
        assertEquals("current", Files.readString(live));
        assertEquals("previous", Files.readString(previous));
        Files.delete(temp); // failed write released its handle
    }

    @Test void autosaveScopeIsThreadLocalAndEndsOnFailure() {
        assertFalse(PlayerSaveBuffer.active());
        assertThrows(IllegalStateException.class, () -> PlayerSaveBuffer.duringAutosave(() -> {
            assertTrue(PlayerSaveBuffer.active());
            assertFalse(CompletableFuture.supplyAsync(PlayerSaveBuffer::active).join());
            assertTrue(PlayerSaveBuffer.duringAutosave(PlayerSaveBuffer::active));
            assertTrue(PlayerSaveBuffer.active());
            throw new IllegalStateException("autosave aborted");
        }));
        assertFalse(PlayerSaveBuffer.active());
        assertTrue(PlayerSaveBuffer.duringAutosave(PlayerSaveBuffer::active));
        assertFalse(PlayerSaveBuffer.active());
    }
}
