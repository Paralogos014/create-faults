package dev.createfaults.integration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.CRC32C;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class PlayerJournalTest {
    @TempDir Path root;
    final UUID a = new UUID(1,2), b = new UUID(3,4);

    private Path directory() throws IOException {
        Files.createDirectories(root.resolve("stats"));
        Files.createDirectories(root.resolve("advancements"));
        return Files.createDirectories(root.resolve("playerdata"));
    }
    private static byte[] compressed(int value) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var zip = new GZIPOutputStream(out)) { zip.write(value); }
        return out.toByteArray();
    }
    private static PlayerJournal.Entry entry(UUID id, int version) throws IOException {
        return new PlayerJournal.Entry(id, compressed(version), new byte[]{(byte)version}, new byte[]{1,2,3});
    }
    private PlayerJournal seed(Path dir) throws IOException {
        var batch = PlayerJournal.begin(dir,List.of(entry(a,1),entry(b,1)));
        batch.publishNext(false);
        batch.publishNext(false);
        batch.finish();
        return PlayerJournal.begin(dir,List.of(entry(a,2),entry(b,2)));
    }
    @Test void incompleteCommitNeverChangesActiveWorld() throws IOException {
        Path dir = directory();
        Files.write(dir.resolve(a+".dat"),compressed(1));
        Files.write(dir.resolve(PlayerJournal.PENDING),new byte[50]);
        assertEquals(0,PlayerJournal.recover(dir));
        assertArrayEquals(compressed(1),Files.readAllBytes(dir.resolve(a+".dat")));
        assertFalse(Files.exists(dir.resolve(PlayerJournal.PENDING)));
    }
    @Test void neverDiscardCommittedWorkOrFinishEarly() throws IOException {
        var dir = directory();
        var batch = seed(dir);
        assertThrows(IOException.class,batch::finish);
        assertThrows(IOException.class,()-> PlayerJournal.begin(dir,List.of(entry(b,3))));
        assertArrayEquals(compressed(1),Files.readAllBytes(dir.resolve(a+".dat")));
        assertEquals(2,PlayerJournal.recover(dir));
    }
    @Test void tornJournalOrRecomputedInvalidCountRefusesBeforePublishingAnyPlayer() throws IOException {
        var dir = directory();
        seed(dir);
        var file = dir.resolve(PlayerJournal.COMMITTED);
        var valid = Files.readAllBytes(file);
        for (int n : new int[]{0,1,11,12,valid.length/2,valid.length-1,valid.length+1}) {
            byte[] wrong = Arrays.copyOf(valid,n);
            Files.write(file,wrong);
            assertThrows(IOException.class,()-> PlayerJournal.recover(dir));
            assertArrayEquals(wrong,Files.readAllBytes(file));
        }
        for (int n : new int[]{-1,0,1,3,129,Integer.MAX_VALUE}) {
            var data = ByteBuffer.wrap(valid.clone());
            data.putInt(4,n);
            CRC32C crc = new CRC32C();
            crc.update(data.array(),0,valid.length-4);
            data.putInt(valid.length-4,(int)crc.getValue());
            Files.write(file,data.array());
            assertThrows(IOException.class,()-> PlayerJournal.recover(dir));
        }
        for (var id : List.of(a,b)) assertArrayEquals(compressed(1),Files.readAllBytes(dir.resolve(id+".dat")));
    }
    @Test void failureBetweenRotationAndPublicationCanBeReplayedTwice() throws IOException {
        var dir = directory();
        var batch = seed(dir);
        var commit = Files.readAllBytes(dir.resolve(PlayerJournal.COMMITTED));
        batch.publishNext(false);
        Files.move(dir.resolve(b+".dat"),dir.resolve(b+".dat_old"));
        Files.write(dir.resolve("create_faults-"+b+".tmp"),new byte[8]);
        Files.write(root.resolve("stats/create_faults-"+b+".json.tmp"),new byte[8]);
        assertEquals(2,PlayerJournal.recover(dir));
        Files.write(dir.resolve(PlayerJournal.COMMITTED),commit);
        assertEquals(2,PlayerJournal.recover(dir));
        assertEquals(0,PlayerJournal.recover(dir));
        for (var id : List.of(a,b)) {
            assertArrayEquals(compressed(2),Files.readAllBytes(dir.resolve(id+".dat")));
            assertArrayEquals(compressed(1),Files.readAllBytes(dir.resolve(id+".dat_old")));
            assertArrayEquals(new byte[]{2},Files.readAllBytes(root.resolve("stats/"+id+".json")));
        }
    }
    @Test void ambiguousGenerationsFailClosed() throws IOException {
        var dir = directory();
        seed(dir);
        Files.write(dir.resolve(PlayerJournal.PENDING),new byte[1]);
        assertThrows(IOException.class,()-> PlayerJournal.recover(dir));
        assertTrue(Files.exists(dir.resolve(PlayerJournal.COMMITTED)));
        assertTrue(Files.exists(dir.resolve(PlayerJournal.PENDING)));
    }
    @Test void badInputDoesNotCreateEitherJournal() throws IOException {
        var dir = directory();
        assertThrows(IOException.class,()-> PlayerJournal.begin(dir,List.of()));
        assertThrows(IOException.class,()-> PlayerJournal.begin(dir,List.of(entry(a,1),entry(a,2))));
        assertThrows(IOException.class,()-> PlayerJournal.begin(dir,List.of(new PlayerJournal.Entry(
            a,new byte[1],new byte[0],new byte[1]))));
        assertThrows(IOException.class,()-> PlayerJournal.begin(dir, Collections.nCopies(129,entry(a,1))));
        assertFalse(Files.exists(dir.resolve(PlayerJournal.COMMITTED)));
        assertFalse(Files.exists(dir.resolve(PlayerJournal.PENDING)));
    }
    @Test void unavailableSidecarLeavesReplayableBatch() throws IOException {
        var dir = directory();
        var batch = seed(dir);
        Path stats = root.resolve("stats/"+a+".json");
        Files.move(stats,stats.resolveSibling("prior.json"));
        Files.createDirectory(stats);
        assertThrows(IOException.class,()->batch.publishNext(false));
        assertEquals(2,batch.remaining());
        assertTrue(Files.exists(dir.resolve(PlayerJournal.COMMITTED)));
        Files.move(stats,stats.resolveSibling("blocked"));
        assertEquals(2,PlayerJournal.recover(dir));
        assertArrayEquals(compressed(1),Files.readAllBytes(dir.resolve(a+".dat_old")));
        assertArrayEquals(new byte[]{2},Files.readAllBytes(stats));
    }

    @Test void ordinaryPublicationDoesNotRotateCorruptionIntoTheOnlyBackup() throws IOException {
        var dir = directory();
        var batch = seed(dir);
        Files.move(dir.resolve(a+".dat"), dir.resolve(a+".dat_old"));
        Files.write(dir.resolve(a+".dat"), new byte[8]);
        batch.publishNext(false);
        assertArrayEquals(compressed(1),Files.readAllBytes(dir.resolve(a+".dat_old")));
        assertArrayEquals(compressed(2),Files.readAllBytes(dir.resolve(a+".dat")));
    }

    @Test void finalRecordFailurePreventsAnyPublication() throws IOException {
        var dir = directory();
        seed(dir);
        assertThrows(IOException.class, () -> PlayerJournal.recover(dir, r -> {
            if (r.id().equals(b)) throw new IOException("injected invalid UUID");
        }));
        for (var id : List.of(a,b)) assertArrayEquals(compressed(1),Files.readAllBytes(dir.resolve(id+".dat")));
        assertTrue(Files.exists(dir.resolve(PlayerJournal.COMMITTED)));
    }

    @Test void largeProgressBeyondPreviewLimitSurvivesReplay() throws IOException {
        var dir = directory();
        byte[] large = new byte[300000];
        Arrays.fill(large,(byte)'x');
        PlayerJournal.begin(dir,List.of(new PlayerJournal.Entry(a,compressed(2),large,large),entry(b,2)));
        assertEquals(2,PlayerJournal.recover(dir));
        for (var folder : List.of("stats","advancements"))
            assertArrayEquals(large, Files.readAllBytes(root.resolve(folder+"/"+a+".json")));
    }
}
