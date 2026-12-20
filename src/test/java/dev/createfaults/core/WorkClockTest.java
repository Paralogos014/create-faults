package dev.createfaults.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkClockTest {
    @Test void healthyMachinesNeverSkip() {
        WorkClock clock = new WorkClock();
        for (int tick = 0; tick < 100; tick++) assertTrue(clock.advance(tick, 1));
    }
    @Test void fractionalWorkPreservesAverageAndDoesNotRunTwicePerTick() {
        WorkClock clock = new WorkClock();
        int count = 0;
        for (int tick = 0; tick < 100; tick++) {
            boolean work = clock.advance(tick, .6);
            assertEquals(work, clock.advance(tick, .6));
            if (work) count++;
        }
        assertEquals(60, count);
    }
    @Test void faultClearsCreditAndStopsEvenWithinSameTick() {
        WorkClock clock = new WorkClock();
        assertTrue(clock.advance(0, 1));
        assertFalse(clock.advance(0, 0));
        assertFalse(clock.advance(1, .6));
        assertTrue(clock.advance(2, .6));
    }
    @Test void unloadedTimeDoesNotAccumulateWork() {
        WorkClock clock = new WorkClock();
        assertFalse(clock.advance(0, .6));
        assertTrue(clock.advance(10000, .6));
        assertFalse(clock.advance(10001, .6));
    }
}
