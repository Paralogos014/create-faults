package dev.createfaults.core;

/** Rates are durability/second and failures/second; work is measured at 64 RPM. */
public record WearPolicy(double passivePerSecond, double workingPerSecond,
                         double criticalRatio, double minimumEfficiency,
                         double minFailureRate, double maxFailureRate, int repairGraceTicks) {
    public static final WearPolicy DEFAULT = new WearPolicy(0.01, 1, 0.2, 0.6, 0.02, 0.15, 200);

    public WearPolicy {
        requireRange(passivePerSecond, 0, 1_000_000, "passivePerSecond");
        requireRange(workingPerSecond, 0, 1_000_000, "workingPerSecond");
        requireRange(criticalRatio, 0.001, 0.499, "criticalRatio");
        requireRange(minimumEfficiency, 0.01, 1, "minimumEfficiency");
        requireRange(minFailureRate, 0, 1_000, "minFailureRate");
        requireRange(maxFailureRate, minFailureRate, 1_000, "maxFailureRate");
        if (repairGraceTicks < 0) throw new IllegalArgumentException("Negative repair grace");
    }

    public static double requireRange(double value, double min, double max, String name) {
        if (!Double.isFinite(value) || value < min || value > max)
            throw new IllegalArgumentException(name + " outside [" + min + ", " + max + "]");
        return value;
    }
}
