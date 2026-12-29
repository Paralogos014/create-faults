package dev.createfaults.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class VeinSamplesTest {
    @Test void sparseEntriesRoundTripAndHandleNegativeCoordinates() {
        var samples = new VeinSamples();
        var reference = new HashMap<Integer, Integer>();
        var random = new Random(3481);
        for (int i = 0; i < 3600; i++) {
            int key = random.nextInt(1024) - 512;
            if ((i & 3) == 0) {
                assertEquals(reference.getOrDefault(key, -1).intValue(), samples.remove(key));
                reference.remove(key);
            } else {
                int value = random.nextInt(4096);
                samples.put(key, value);
                reference.put(key, value);
            }
        }
        samples.put(-524288, 0);
        samples.put(524287, 4095);
        int[] bytes = samples.snapshot();
        assertEquals(reference.size() + 2, bytes.length);
        var reloaded = VeinSamples.load(bytes, -2048, 4096);
        assertArrayEquals(bytes, reloaded.snapshot());
        assertEquals(0, reloaded.remove(-524288));
        assertEquals(4095, reloaded.remove(524287));
        reference.forEach((key, sample) -> assertEquals(sample.intValue(), reloaded.get(key)));
        assertArrayEquals(bytes, samples.snapshot());
        var copy = reloaded.copy();
        for (int key : reference.keySet()) assertEquals(copy.remove(key), reloaded.get(key));
        assertEquals(0, copy.snapshot().length);
    }

    @Test void malformedOrAliasingDataIsRejected() {
        var samples = new VeinSamples();
        assertThrows(IllegalArgumentException.class, () -> samples.put(-524289, 0));
        assertThrows(IllegalArgumentException.class, () -> samples.put(524288, 3000));
        assertThrows(IllegalArgumentException.class, () -> samples.put(0, -1));
        assertThrows(IllegalArgumentException.class, () -> samples.put(0, 4096));
        assertThrows(IllegalArgumentException.class, () -> VeinSamples.load(new int[]{0, 31}, -64, 384));
        assertThrows(IllegalArgumentException.class, () -> VeinSamples.load(new int[]{4096, 0}, -64, 384));
        assertThrows(IllegalArgumentException.class, () -> VeinSamples.load(new int[]{320 << 20}, -64, 384));
        assertThrows(IllegalArgumentException.class, () -> VeinSamples.load(new int[]{-65 << 20}, -64, 384));
        assertThrows(IllegalArgumentException.class, () -> VeinSamples.load(new int[257], 0, 1));
    }

    @Test void parallelDecoratorsAndSnapshotsKeepEveryUniquePosition() throws Exception {
        var samples = new VeinSamples();
        try (var pool = Executors.newFixedThreadPool(5)) {
            var futures = new ArrayList<Future<?>>();
            for (int n = 0; n < 4; n++) {
                int offset = n;
                futures.add(pool.submit(() -> {
                    for (int i = 0; i < 512; i++) {
                        int key = (i << 2) | offset;
                        samples.put(key, 0);
                        samples.put(key, key ^ 4095);
                    }
                }));
            }
            futures.add(pool.submit(() -> {
                for (int i = 0; i < 200; i++) VeinSamples.load(samples.snapshot(), -64, 384);
            }));
            for (var future : futures) future.get();
        }
        assertEquals(2048, samples.snapshot().length);
        for (int i = 0; i < 2048; i++) assertEquals(i ^ 4095, samples.get(i));
    }

    @Test void deterministicSamplingSpansTheGradeAndCompanionSpace() {
        var distinct = new HashSet<Integer>();
        for (int i = 0; i < 512; i++) {
            int sample = VeinSamples.sample(1234567890L, -77, i * 12345678901L, 44);
            assertTrue(sample >= 0 && sample <= 4095);
            assertEquals(sample, VeinSamples.sample(1234567890L, -77, i * 12345678901L, 44));
            distinct.add(sample % 15);
        }
        assertEquals(15, distinct.size());
        assertNotEquals(VeinSamples.sample(1, 2, 3, 4), VeinSamples.sample(2, 2, 3, 4));
        assertNotEquals(VeinSamples.sample(1, 2, 3, 4), VeinSamples.sample(1, 1, 3, 4));
        assertNotEquals(VeinSamples.sample(1, 2, 3, 4), VeinSamples.sample(1, 2, 3, 5));
    }
}
