package dev.createfaults.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WearEngineTest {
    private static final WearPolicy P = WearPolicy.DEFAULT;
    private static final WearPolicy NO_RANDOM = new WearPolicy(.01, 1, .2, .6, 0, 0, 200);
    private static MachineState at(double remaining) { return new MachineState(100, remaining, 1, false, 0); }
    private static void ticks(MachineState s, WearPolicy p, int count, boolean working, double load, double random) {
        for (int i = 0; i < count; i++) WearEngine.tick(s, p, working, load, () -> random);
    }

    @Test void exactStageBoundaries() {
        assertEquals(Condition.HEALTHY, at(50).condition(P));
        assertEquals(Condition.WORN, at(49.999).condition(P));
        assertEquals(Condition.CRITICAL, at(20).condition(P));
        assertEquals(Condition.DESTROYED, at(0).condition(P));
    }

    @Test void efficiencyIsContinuousAtBoundaries() {
        assertEquals(1, at(50).efficiency(P));
        assertEquals(.8, at(35).efficiency(P), 1e-12);
        assertEquals(.6, at(20).efficiency(P));
        assertEquals(.6, at(.01).efficiency(P));
        assertEquals(0, at(0).efficiency(P));
    }

    @Test void idleMachinesStillAge() {
        MachineState s = at(100);
        ticks(s, P, 20, false, 8, 0);
        assertEquals(99.99, s.durability(), 1e-10);
        assertFalse(s.jammed());
    }

    @Test void robustnessOnlyReducesWorkingWear() {
        MachineState ordinary = new MachineState(100, 1);
        MachineState robust = new MachineState(100, 2);
        ticks(ordinary, P, 20, true, 1, 1);
        ticks(robust, P, 20, true, 1, 1);
        assertEquals(98.99, ordinary.durability(), 1e-10);
        assertEquals(99.49, robust.durability(), 1e-10);
    }

    @Test void workloadScalesWear() {
        MachineState s = at(100);
        ticks(s, P, 20, true, 4, 1);
        assertEquals(95.99, s.durability(), 1e-10);
    }

    @Test void criticalMachinesCanJam() {
        MachineState s = at(10);
        ticks(s, P, 1, true, 1, 0);
        assertTrue(s.jammed());
        assertEquals(0, s.efficiency(P));
    }

    @Test void healthyOrIdleMachinesDoNotRollFaults() {
        MachineState healthy = at(100);
        MachineState idle = at(10);
        WearEngine.tick(healthy, P, true, 1, () -> { fail("Healthy machine rolled a fault"); return 0; });
        WearEngine.tick(idle, P, false, 1, () -> { fail("Idle machine rolled a fault"); return 0; });
    }

    @Test void zeroWorkDoesNotWearOrJamAsWorking() {
        MachineState s = at(10);
        ticks(s, P, 20, true, 0, 0);
        assertEquals(9.99, s.durability(), 1e-10);
        assertFalse(s.jammed());
    }

    @Test void jammedMachinesOnlyAgePassively() {
        MachineState s = new MachineState(100, 10, 1, true, 0);
        ticks(s, P, 20, true, 8, 0);
        assertEquals(9.99, s.durability(), 1e-10);
    }

    @Test void wrenchDoesNotRestoreDurability() {
        MachineState s = new MachineState(100, 10, 1, true, 0);
        assertTrue(s.repair(P));
        assertEquals(10, s.durability());
        assertEquals(200, s.graceTicks());
        assertFalse(s.repair(P));
    }

    @Test void allGraceTicksAreProtectedThenFaultsResume() {
        MachineState s = new MachineState(100, 15, 1, true, 0);
        s.repair(P);
        ticks(s, P, 200, true, .01, 0);
        assertFalse(s.jammed());
        assertEquals(0, s.graceTicks());
        ticks(s, P, 1, true, .01, 0);
        assertTrue(s.jammed());
    }

    @Test void destroyedMachinesCannotBeRepairedOrWearFurther() {
        MachineState s = at(.001);
        ticks(s, P, 1, true, 8, 0);
        assertTrue(s.destroyed());
        assertFalse(s.repair(P));
        ticks(s, P, 100, true, 8, 0);
        assertEquals(0, s.durability());
    }

    @Test void idleAgingCanExhaustLifetime() {
        MachineState s = at(.001);
        ticks(s, P, 3, false, 0, 1);
        assertTrue(s.destroyed());
    }

    @Test void zeroFailureRateDoesNotJamEvenWithZeroDraw() {
        MachineState s = at(10);
        ticks(s, NO_RANDOM, 20, true, 1, 0);
        assertFalse(s.jammed());
    }

    @Test void rejectsNonFiniteOrInvalidPersistentState() {
        assertThrows(IllegalArgumentException.class, () -> new MachineState(Double.NaN, 1));
        assertThrows(IllegalArgumentException.class, () -> new MachineState(100, Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> new MachineState(100, 0));
        assertThrows(IllegalArgumentException.class, () -> new MachineState(100, 101, 1, false, 0));
        assertThrows(IllegalArgumentException.class, () -> new MachineState(100, -1, 1, false, 0));
        assertThrows(IllegalArgumentException.class, () -> new MachineState(100, 1, 1, false, -1));
    }

    @Test void rejectsInvalidPolicyAndWorkload() {
        assertThrows(IllegalArgumentException.class, () -> new WearPolicy(-1, 1, .2, .6, .02, .15, 200));
        assertThrows(IllegalArgumentException.class, () -> new WearPolicy(0, 1, .5, .6, .02, .15, 200));
        assertThrows(IllegalArgumentException.class, () -> new WearPolicy(0, 1, .2, .6, .2, .1, 200));
        assertThrows(IllegalArgumentException.class, () -> WearEngine.tick(at(10), P, true, Double.NaN, () -> 0));
    }

    @Test void stateSurvivesReconstructionIncludingRepairGrace() {
        MachineState original = new MachineState(100, 10, 2, true, 0);
        original.repair(P);
        ticks(original, P, 17, true, 1, 0);
        MachineState restored = new MachineState(original.maximum(), original.durability(), original.robustness(), original.jammed(), original.graceTicks());
        ticks(original, P, 250, true, 1, .5);
        ticks(restored, P, 250, true, 1, .5);
        assertEquals(original.durability(), restored.durability());
        assertEquals(original.jammed(), restored.jammed());
        assertEquals(original.graceTicks(), restored.graceTicks());
    }
}
