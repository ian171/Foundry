package cn.epicmc.foundry.api.thermal;

/** Square footprint at the machine Y. Zero lifetime means continuous powered circulation. */
public record RadiatorSpec(int width, int qlPerBucketMinute, int capacityMb,
                           int lifetimeTicks, boolean requiresPower) {
    public RadiatorSpec {
        if (width < 1 || width > 64 || qlPerBucketMinute <= 0 || capacityMb <= 0
                || lifetimeTicks < 0 || (lifetimeTicks == 0 && !requiresPower)
                || (long) qlPerBucketMinute * capacityMb > 1000L * Integer.MAX_VALUE)
            throw new IllegalArgumentException("Invalid radiator settings");
    }

    public int firstOffset() { return -(width / 2); }
    public int lastOffset() { return firstOffset() + width - 1; }
}
