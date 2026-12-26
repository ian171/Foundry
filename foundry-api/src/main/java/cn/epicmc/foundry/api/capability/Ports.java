package cn.epicmc.foundry.api.capability;

import java.util.Map;

/** A configured layout closes omitted faces, including UNKNOWN. */
public record Ports(Map<Direction, PortMode> fluid, Map<Direction, PortMode> energy) {
    public Ports {
        fluid = Map.copyOf(fluid);
        energy = Map.copyOf(energy);
        if (fluid.containsKey(Direction.UNKNOWN) || energy.containsKey(Direction.UNKNOWN))
            throw new IllegalArgumentException("Expected a block face");
    }
}
