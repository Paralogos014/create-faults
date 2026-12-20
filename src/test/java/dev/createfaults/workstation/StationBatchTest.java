package dev.createfaults.workstation;

import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StationBatchTest {
    @Test void ratiosUseTheSmallestWholeBatchAndConserveEveryGradePair() {
        int[] sizes = {10, 5, 10, 5, 2, 5, 10, 5, 10};
        for (int setting = 1; setting <= 9; setting++) {
            var batch = StationBatch.blend(setting);
            assertEquals(sizes[setting - 1], batch.total());
            assertEquals(setting * batch.total(), batch.left() * 10);
            for (int a = 0; a <= 100; a++) {
                for (int b = 0; b <= 100; b++) {
                    int grade = batch.average(a, b);
                    int extra = batch.remainder(a, b);
                    assertTrue(grade >= 0 && grade <= 100 && extra >= 0 && extra < batch.total());
                    assertEquals(batch.left() * a + batch.right() * b, grade * batch.total() + extra);
                }
            }
        }
    }

    @Test void redstoneSpansBothRangesAndUnpoweredFallsBackToManual() {
        for (int maximum : List.of(9, 100)) {
            assertEquals(4, StationBatch.applySignal(4, 0, maximum));
            assertEquals(1, StationBatch.applySignal(4, 1, maximum));
            assertEquals(maximum, StationBatch.applySignal(4, 15, maximum));
            for (int signal = 1; signal <= 15; signal++) {
                double ideal = 1 + (maximum - 1) * (signal - 1) / 14.0;
                assertEquals(Math.round(ideal), StationBatch.applySignal(4, signal, maximum));
            }
        }
    }
}
