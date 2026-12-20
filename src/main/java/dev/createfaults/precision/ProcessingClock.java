package dev.createfaults.precision;

import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;

/** Scale Create's progress or duration after its own speed checks, leaving shaft RPM untouched. */
public final class ProcessingClock {
    private ProcessingClock() {}

    public static int progress(SmartBlockEntity machine, int amount) {
        return amount <= 0 ? amount : positive(amount * Precision.speed(machine));
    }

    public static float progress(SmartBlockEntity machine, float amount) {
        return amount <= 0 ? amount : (float) (amount * Precision.speed(machine));
    }

    public static int duration(SmartBlockEntity machine, int ticks) {
        return ticks <= 0 ? ticks : positive(ticks / Precision.speed(machine));
    }

    private static int positive(double value) {
        return Math.clamp(Math.round(value), 1, Integer.MAX_VALUE);
    }
}
