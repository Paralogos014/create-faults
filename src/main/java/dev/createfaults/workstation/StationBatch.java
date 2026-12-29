package dev.createfaults.workstation;

/** The smallest whole-item batch for a panel setting. */
public record StationBatch(int left, int right) {
    static final StationBatch REFINE = new StationBatch(1, 0);
    static final StationBatch CHARGE = new StationBatch(5, 1);

    public static StationBatch blend(int setting) {
        int tenths = Math.clamp(setting, 1, 9);
        int divisor = tenths == 5 ? 5 : tenths % 2 == 0 ? 2 : 1;
        return new StationBatch(tenths / divisor, (10 - tenths) / divisor);
    }

    public int total() { return left + right; }

    public int average(int purityA, int purityB) {
        return (left * purityA + right * purityB) / total();
    }

    /** Number of products that must receive one extra purity point to conserve composition. */
    public int remainder(int purityA, int purityB) {
        return (left * purityA + right * purityB) % total();
    }

    static int applySignal(int manual, int signal, int maximum) {
        return signal <= 0 ? manual : 1 + ((Math.min(signal, 15) - 1) * (maximum - 1) + 7) / 14;
    }
}
