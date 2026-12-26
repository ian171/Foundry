package cn.epicmc.foundry.api.network;

import cn.epicmc.foundry.api.capability.Direction;
import java.util.*;

/** World-relative openings. Pumps push from the opposite face toward outlet. */
public record Pipe(Set<Direction> openings, Direction outlet, int range, long limit, boolean powered) {
    public Pipe {
        openings = Set.copyOf(openings);
        if (openings.contains(Direction.UNKNOWN) || openings.size() < 2)
            throw new IllegalArgumentException("Invalid pipe openings");
        if (outlet == null) {
            if (range != 0 || limit != 0 || powered) throw new IllegalArgumentException("Passive pipe");
        } else if (outlet == Direction.UNKNOWN || range < 1 || limit < 1 || limit >= (1L << 53)
                || !openings.equals(Set.of(outlet, outlet.getOpposite()))) {
            throw new IllegalArgumentException("Invalid pump");
        }
    }

    public static Pipe junction(Direction... faces) {
        return new Pipe(Set.of(faces), null, 0, 0, false);
    }

    public static Pipe pump(Direction outlet, long limit) {
        return new Pipe(Set.of(outlet, outlet.getOpposite()), outlet, 16, limit, false);
    }

    public Pipe powered(boolean active) {
        return new Pipe(openings, outlet, range, limit, active);
    }
}
