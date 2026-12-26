package cn.epicmc.foundry.core.block;

import cn.epicmc.foundry.api.mechanical.MechanicalPort;
import cn.epicmc.foundry.storage.DatabaseManager.Position;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static cn.epicmc.foundry.api.capability.Direction.*;
import static cn.epicmc.foundry.api.mechanical.MechanicalPart.*;
import static cn.epicmc.foundry.api.mechanical.MechanicalPort.State.*;
import static org.junit.jupiter.api.Assertions.*;

class MechanicalGridTest {
    private final MechanicalGrid grid = new MechanicalGrid();
    private final UUID world = UUID.randomUUID();

    private Position at(int x, int z) { return new Position(world, x, 0, z); }

    @Test void combiningSourcesStallsAllLoadsAndRecoversAtExactCapacity() {
        var wind = grid.attach(at(-1, 0), windmill(EAST, 7, 5));
        var hand = grid.attach(at(0, -1), crank(SOUTH, 3, 2));
        var press = grid.attach(at(1, 0), load(WEST, 6));
        var pump = grid.attach(at(0, 1), load(NORTH, 4));
        assertTrue(wind.setWind(7));
        assertEquals(STOPPED, pump.status().state());
        grid.attach(at(0, 0), shaft(EAST, WEST, NORTH, SOUTH));
        assertEquals(OVERLOADED, press.status().state());
        assertFalse(press.powered());
        assertFalse(pump.powered());
        assertTrue(hand.turn());
        assertEquals(new MechanicalPort.Status(RUNNING, 7, 3, 10), pump.status());
        assertTrue(press.powered());
        assertTrue(pump.powered());
        grid.advance();
        assertFalse(hand.turn());
        assertTrue(pump.powered());
        grid.advance();
        assertFalse(pump.powered());
        assertTrue(pump.setDemand(0));
        assertFalse(pump.powered());
        assertTrue(press.powered());
        assertTrue(wind.setWind(0));
        assertFalse(press.powered());
        assertTrue(hand.turn());
        assertTrue(press.setDemand(3));
        assertTrue(press.powered());
    }

    @Test void renewalAndExpiryAreMeasuredFromLastValidSample() {
        var wind = grid.attach(at(0, 0), windmill(EAST, 5, 2));
        var load = grid.attach(at(1, 0), load(WEST, 5));
        assertTrue(wind.setWind(5));
        assertTrue(load.powered());
        grid.advance();
        assertTrue(wind.setWind(5));
        grid.advance();
        assertTrue(load.powered());
        assertFalse(wind.setWind(6));
        assertFalse(wind.setWind(-1));
        assertFalse(load.setDemand(-1));
        assertFalse(load.setDemand(6));
        assertFalse(load.turn());
        assertFalse(load.setWind(1));
        assertFalse(wind.setDemand(1));
        grid.advance();
        assertFalse(load.powered());
        assertTrue(wind.setWind(5));
        assertTrue(load.powered());
    }

    @Test void loopCountsOnceAndSplitInvalidatesBothSides() {
        var wind = grid.attach(at(-1, 0), windmill(EAST, 4, 10));
        var load = grid.attach(at(2, 0), load(WEST, 4));
        grid.attach(at(0, 0), shaft(WEST, EAST, SOUTH));
        grid.attach(at(1, 0), shaft(WEST, EAST, SOUTH));
        grid.attach(at(0, 1), shaft(NORTH, EAST));
        grid.attach(at(1, 1), shaft(NORTH, WEST));
        wind.setWind(4);
        assertEquals(new MechanicalPort.Status(RUNNING, 4, 0, 4), load.status());
        grid.remove(at(0, 1));
        assertTrue(load.powered());
        grid.remove(at(0, 0));
        assertEquals(0, wind.status().demand());
        assertFalse(load.powered());
        grid.attach(at(0, 0), shaft(WEST, NORTH));
        grid.attach(new Position(UUID.randomUUID(), 0, 0, 0), shaft(WEST, EAST));
        assertFalse(load.powered());
        grid.remove(at(0, 0));
        grid.attach(at(0, 0), shaft(WEST, EAST));
        assertTrue(load.powered());
    }

    @Test void validatesGeometryAndUsesLongTotals() {
        assertThrows(IllegalArgumentException.class, () -> shaft(EAST));
        assertThrows(IllegalArgumentException.class, () -> shaft(UNKNOWN, EAST));
        assertThrows(IllegalArgumentException.class, () -> crank(EAST, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> windmill(EAST, -1, 2));
        assertThrows(IllegalArgumentException.class, () -> load(EAST, 0));
        var top = grid.attach(new Position(world, 0, 1, 0), crank(DOWN, Integer.MAX_VALUE, 2));
        var side = grid.attach(at(1, 0), crank(WEST, Integer.MAX_VALUE, 2));
        grid.attach(at(0, 0), shaft(UP, EAST));
        top.turn();
        side.turn();
        assertEquals(2L * Integer.MAX_VALUE, top.status().capacity());
    }
}
