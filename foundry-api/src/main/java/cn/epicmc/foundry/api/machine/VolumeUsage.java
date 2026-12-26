package cn.epicmc.foundry.api.machine;

/** Region-local snapshot of physical occupancy and headroom reserved for output expansion. */
public record VolumeUsage(long capacity, long occupied, long reserved) {
    public VolumeUsage {
        if (occupied < 0 || occupied > capacity || reserved < 0 || reserved > capacity - occupied)
            throw new IllegalArgumentException("Invalid shared volume");
    }

    public long available() { return capacity - occupied - reserved; }
}
