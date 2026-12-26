package cn.epicmc.foundry.api.machine;

/** Capacity per tank and per item buffer. One processing step every interval ticks. */
public record MachineSpec(long energyCapacity, long tankCapacity, int itemCapacity, int interval,
                          VolumeBudget sharedVolume) {
    /** Preserve independent item/tank limits unless a volume policy is explicitly requested. */
    public MachineSpec(long energyCapacity, long tankCapacity, int itemCapacity, int interval) {
        this(energyCapacity, tankCapacity, itemCapacity, interval, null);
    }

    public MachineSpec {
        if (energyCapacity < 0 || tankCapacity < 0 || itemCapacity < 0 || interval < 1)
            throw new IllegalArgumentException("Invalid machine capacity or interval");
    }
}
