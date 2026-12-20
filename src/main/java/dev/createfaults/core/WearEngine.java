package dev.createfaults.core;

import java.util.function.DoubleSupplier;

public final class WearEngine {
    private WearEngine() {}

    /** Exactly one loaded simulation tick. Never uses wall-clock time or the day/night clock. */
    public static void tick(MachineState state, WearPolicy policy, boolean operating,
                            double workUnits, DoubleSupplier random) {
        WearPolicy.requireRange(workUnits, 0, 1e6, "workUnits");
        if (state.destroyed()) return;
        boolean protectedFromFailure = state.graceTicks() > 0;
        state.advanceGrace();
        boolean working = operating && !state.jammed() && workUnits > 0;
        double loss = policy.passivePerSecond() / 20;
        if (working) loss += policy.workingPerSecond() * workUnits / state.robustness() / 20;
        state.wear(loss);
        if (!working || state.destroyed() || protectedFromFailure || state.condition(policy) != Condition.CRITICAL)
            return;
        double severity = 1 - state.ratio() / policy.criticalRatio();
        double rate = policy.minFailureRate() + severity * (policy.maxFailureRate() - policy.minFailureRate());
        double probability = -Math.expm1(-rate / 20);
        if (random.getAsDouble() < probability) state.jam();
    }
}
