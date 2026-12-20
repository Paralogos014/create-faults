package dev.createfaults.core;

/** No world coordinates: this state travels with the machine, including moving structures. */
public final class MachineState {
    private final double maximum;
    private final double robustness;
    private double durability;
    private boolean jammed;
    private int graceTicks;

    public MachineState(double maximum, double robustness) {
        this(maximum, maximum, robustness, false, 0);
    }

    public MachineState(double maximum, double durability, double robustness, boolean jammed, int graceTicks) {
        this.maximum = WearPolicy.requireRange(maximum, 1, 1e12, "maximum");
        this.robustness = WearPolicy.requireRange(robustness, 0.01, 1e6, "robustness");
        this.durability = WearPolicy.requireRange(durability, 0, maximum, "durability");
        this.jammed = jammed && durability > 0;
        if (graceTicks < 0) throw new IllegalArgumentException("Negative grace ticks");
        this.graceTicks = graceTicks;
    }

    public double maximum() { return maximum; }
    public double durability() { return durability; }
    public double robustness() { return robustness; }
    public double ratio() { return durability / maximum; }
    public boolean jammed() { return jammed; }
    public int graceTicks() { return graceTicks; }
    public boolean destroyed() { return durability == 0; }

    public Condition condition(WearPolicy policy) {
        if (destroyed()) return Condition.DESTROYED;
        if (ratio() <= policy.criticalRatio()) return Condition.CRITICAL;
        return ratio() < 0.5 ? Condition.WORN : Condition.HEALTHY;
    }

    public double efficiency(WearPolicy policy) {
        if (destroyed() || jammed) return 0;
        if (ratio() >= 0.5) return 1;
        double progress = Math.max(0, (ratio() - policy.criticalRatio()) / (0.5 - policy.criticalRatio()));
        return policy.minimumEfficiency() + (1 - policy.minimumEfficiency()) * progress;
    }

    public boolean repair(WearPolicy policy) {
        if (!jammed || destroyed()) return false;
        jammed = false;
        graceTicks = policy.repairGraceTicks();
        return true;
    }

    void wear(double loss) {
        durability = Math.max(0, durability - loss);
        if (destroyed()) jammed = false;
    }
    void jam() { if (!destroyed()) jammed = true; }
    void advanceGrace() { if (graceTicks > 0) graceTicks--; }
}
