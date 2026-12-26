package cn.epicmc.foundry.api.mechanical;

import cn.epicmc.foundry.api.capability.Direction;

import java.util.Objects;
import java.util.Set;

/** Sources and consumers have one terminal. Only shafts can join multiple faces. */
public record MechanicalPart(Kind kind, int rating, int durationTicks, Set<Direction> faces) {
    public enum Kind { WINDMILL, CRANK, SHAFT, LOAD }

    public MechanicalPart {
        Objects.requireNonNull(kind);
        faces = Set.copyOf(faces);
        if (faces.contains(Direction.UNKNOWN) || (kind == Kind.SHAFT ? faces.size() < 2 : faces.size() != 1))
            throw new IllegalArgumentException("Invalid mechanical faces");
        if (kind == Kind.SHAFT ? rating != 0 : rating <= 0)
            throw new IllegalArgumentException("Invalid power rating");
        boolean source = kind == Kind.WINDMILL || kind == Kind.CRANK;
        if (source ? durationTicks <= 0 : durationTicks != 0)
            throw new IllegalArgumentException("Invalid drive duration");
    }

    public static MechanicalPart windmill(Direction output, int capacity, int timeoutTicks) {
        return new MechanicalPart(Kind.WINDMILL, capacity, timeoutTicks, Set.of(output));
    }

    public static MechanicalPart crank(Direction output, int capacity, int pulseTicks) {
        return new MechanicalPart(Kind.CRANK, capacity, pulseTicks, Set.of(output));
    }

    public static MechanicalPart shaft(Direction... faces) {
        return new MechanicalPart(Kind.SHAFT, 0, 0, Set.of(faces));
    }

    public static MechanicalPart load(Direction input, int demand) {
        return new MechanicalPart(Kind.LOAD, demand, 0, Set.of(input));
    }
}
