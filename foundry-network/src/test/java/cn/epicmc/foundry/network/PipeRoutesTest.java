package cn.epicmc.foundry.network;

import cn.epicmc.foundry.api.network.Pipe;
import cn.epicmc.foundry.network.PipeRoutes.*;
import org.junit.jupiter.api.Test;
import java.util.*;

import static cn.epicmc.foundry.api.capability.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class PipeRoutesTest {
    private final PipeRoutes graph = new PipeRoutes();
    private final UUID world = UUID.randomUUID();
    private final Pipe straight = Pipe.junction(EAST, WEST);
    private final Pipe pump = Pipe.pump(EAST, 100).powered(true);

    private UUID add(int x, int z, Pipe part) {
        UUID id = UUID.randomUUID();
        graph.add(new Node(id, new Pos(world, x, 0, z), part, null));
        return id;
    }

    @Test void countsPassiveBlocksAndResetsAtPoweredRelay() {
        var source = add(0, 0, null);
        add(1, 0, pump);
        for (int i = 2; i <= 16; i++) add(i, 0, straight);
        UUID at18 = null;
        for (int length : List.of(15, 16, 17)) {
            var end = add(length + 2, 0, null);
            assertEquals(length <= 16, graph.find(source, end) != null);
            graph.remove(end);
            var pipe = add(length + 2, 0, straight);
            if (length == 16) at18 = pipe;
        }
        var relay = add(20, 0, pump);
        var end = add(21, 0, null);
        assertNull(graph.find(source, end));
        graph.remove(relay);
        graph.remove(at18);
        var booster = add(18, 0, Pipe.pump(EAST, 30));
        add(20, 0, straight);
        assertNull(graph.find(source, end));
        graph.power(booster, true);
        var route = graph.find(source, end);
        assertEquals(30, route.limit());
        assertNull(graph.find(end, source));
        graph.power(booster, false);
        graph.power(booster, true);
        assertFalse(graph.intact(route));
    }

    @Test void junctionLoopCannotPowerItselfOrTraverseClosedFaces() {
        var source = add(0, 0, null);
        var end = add(4, 0, null);
        var driver = add(1, 0, straight);
        add(2, 0, Pipe.junction(WEST, EAST, SOUTH));
        add(3, 0, Pipe.junction(WEST, EAST, SOUTH));
        add(2, 1, Pipe.junction(NORTH, EAST));
        add(3, 1, Pipe.junction(NORTH, WEST));
        assertNull(graph.find(source, end));
        graph.remove(driver);
        var reverse = add(1, 0, Pipe.pump(WEST, 1).powered(true));
        assertNull(graph.find(source, end));
        graph.remove(reverse);
        add(1, 0, pump);
        assertEquals(5, graph.find(source, end).path().size());
        assertNull(graph.find(source, add(2, -1, null)));
    }
}
