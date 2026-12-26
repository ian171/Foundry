package cn.epicmc.foundry.api.thermal;

/** Whole ql. Stable and warning bounds are inclusive. A game minute is 1200 loaded ticks. */
public record HeatSpec(int capacity, int minimum, int stableThrough, int warningThrough,
                       int lossPerMinute, boolean pauseOverheated) {
    public HeatSpec {
        if (capacity <= 0 || minimum < 0 || minimum > stableThrough || stableThrough > warningThrough
                || warningThrough > capacity || lossPerMinute < 0)
            throw new IllegalArgumentException("Invalid heat bounds or loss rate");
    }

    public enum Band { COLD, STABLE, WARNING, OVERHEATED }

    public Band band(int heat) {
        if (heat < minimum) return Band.COLD;
        if (heat <= stableThrough) return Band.STABLE;
        return heat <= warningThrough ? Band.WARNING : Band.OVERHEATED;
    }
}
