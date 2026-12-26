package cn.epicmc.foundry.machine;

import cn.epicmc.foundry.api.thermal.RadiatorSpec;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TargetTest {
    @Test void evenAndOddFootprintsSkipOriginAndForeignRegionsBeforeLookup() {
        var origin = new Location(null, 0, 60, 0);
        for (int width : List.of(3, 10)) {
            var visited = new HashSet<Location>();
            var spec = new RadiatorSpec(width, 20, 1000, 36000, false);
            ThermalProcessor.localTargets(origin, spec, at -> at.getBlockX() <= 0, at -> {
                assertTrue(at.getBlockX() <= 0);
                assertEquals(60, at.getBlockY());
                assertNotEquals(origin, at);
                assertTrue(visited.add(at));
                return Optional.empty();
            });
            assertEquals(width * (1 + width / 2) - 1, visited.size());
        }
    }
}
