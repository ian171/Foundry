package cn.epicmc.foundry.api.thermal;

import cn.epicmc.foundry.api.item.ItemKey;
import cn.epicmc.foundry.api.registry.Registry;
import java.util.Optional;

/** One item per charge. Register a distinct immutable definition for each item ID. */
public final class Fuel {
    private final int heat;
    private final int ticks;
    private final boolean explosive;

    public Fuel(int heat, int ticks) { this(heat, ticks, false); }

    public Fuel(int heat, int ticks, boolean explosive) {
        if (heat <= 0 || ticks <= 0) throw new IllegalArgumentException("Invalid fuel yield or duration");
        this.heat = heat;
        this.ticks = ticks;
        this.explosive = explosive;
    }

    public int heat() { return heat; }
    public int ticks() { return ticks; }
    public boolean explosive() { return explosive; }

    /** No fallback from an unknown addon ID to its carrier. Reject marked and vanilla explosives. */
    public static Optional<Fuel> resolve(Registry<Fuel> fuels, ItemKey item) {
        return switch (item.carrier()) {
            case TNT, TNT_MINECART, END_CRYSTAL, FIREWORK_ROCKET, FIREWORK_STAR -> Optional.empty();
            default -> fuels.get(item.customId() == null ? item.carrier().getKey() : item.customId())
                .filter(fuel -> !fuel.explosive);
        };
    }
}
