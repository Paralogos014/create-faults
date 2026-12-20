package dev.createfaults.core;

/** Precision is independent of remaining lifetime. Only manufacturing can change it. */
public final class PrecisionRules {
    public static final int STANDARD = 50;
    public static final int BONUS_START = 80;

    private PrecisionRules() {}

    public static int check(int value) {
        if (value < 0 || value > 100) throw new IllegalArgumentException("Precision outside 0..100");
        return value;
    }

    public static double lifetime(int p) { return .50 + check(p) / 100.0; }
    public static double robustness(int p) { return .60 + check(p) * .008; }
    public static double speed(int p) { return .70 + check(p) * .006; }
    public static int bonusPercent(int p) { return check(p) < BONUS_START ? 0 : 5 + (p - BONUS_START) / 2; }

    /** A fitted bushing acts as an assembly reference. Hand finishing alone never improves it. */
    public static int manufacture(int tool, int part, int bushing, double fit, boolean machine) {
        if (tool != -1) check(tool);
        if (part != -1) check(part);
        if (bushing != -1) check(bushing);
        WearPolicy.requireRange(fit, 0, 1, "material fit");
        int hand = 3 + (int)Math.round(7 * fit);
        int limit = 40 + (int)Math.round(60 * fit);
        if (tool < 0) {
            if (machine && bushing >= 0) return Math.min(limit, Math.max(hand, bushing - 3));
            return Math.min(15, hand + Math.max(part, 0) / 20);
        }
        // A low-grade tool cannot skip the entire progression with a single perfect part.
        int gain = 8 + (int)Math.round(12 * fit);
        int produced = tool + gain;
        if (part >= 0) produced += Math.clamp((part - tool) / 5, -6, 6);
        if (machine && bushing >= 0) produced = Math.max(produced, bushing);
        return Math.clamp(produced, 0, limit);
    }
}
