package dev.createfaults.core;

/** A fractional work clock. Repeated queries in the same simulation tick are idempotent. */
public final class WorkClock {
    private long lastTick = Long.MIN_VALUE;
    private double credit;
    private boolean allowed;

    public boolean advance(long tick, double efficiency) {
        WearPolicy.requireRange(efficiency, 0, 1, "efficiency");
        if (efficiency == 0) {
            credit = 0;
            allowed = false;
            lastTick = tick;
            return false;
        }
        if (lastTick == tick) return allowed;
        lastTick = tick;
        credit += efficiency;
        allowed = credit >= 1 - 1e-12;
        if (allowed) credit = Math.max(0, credit - 1);
        return allowed;
    }
}
