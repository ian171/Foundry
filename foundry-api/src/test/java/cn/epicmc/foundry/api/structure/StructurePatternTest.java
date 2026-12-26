package cn.epicmc.foundry.api.structure;

import cn.epicmc.foundry.api.structure.StructurePattern.*;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static cn.epicmc.foundry.api.capability.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class StructurePatternTest {
    private static final NamespacedKey FRAME = new NamespacedKey("test", "frame");
    private static final Sample STONE = new Sample(Material.STONE, Optional.empty());
    private static final Sample CUSTOM = new Sample(Material.STONE, Optional.of(FRAME));
    private final Cell frame = Cell.foundry(0, 0, 0, FRAME);
    private final Cell stone = Cell.vanilla(1, 2, -3, Material.STONE);
    private final StructurePattern pattern = new StructurePattern(List.of(frame, stone));

    @Test void rotatesAroundAnchorOnAllHorizontalAxes() {
        var offset = stone.offset();
        assertEquals(offset, offset.rotate(NORTH));
        assertEquals(new Offset(3, 2, 1), offset.rotate(EAST));
        assertEquals(new Offset(-1, 2, 3), offset.rotate(SOUTH));
        assertEquals(new Offset(-3, 2, -1), offset.rotate(WEST));
        assertThrows(IllegalArgumentException.class, () -> pattern.evaluate(UP, pos -> fail()));
        assertTrue(pattern.evaluate(EAST, pos -> pos.equals(new Offset(3, 2, 1)) ? STONE : CUSTOM).matched());
    }

    @Test void checksIdentityAndReturnsFirstMismatchWithoutReadingFurther() {
        var result = pattern.evaluate(NORTH, pos -> {
            assertEquals(frame.offset(), pos);
            return STONE;
        });
        assertEquals(Status.MISMATCH, result.status());
        assertEquals(frame, result.cell().orElseThrow());
        assertEquals(STONE, result.actual().orElseThrow());
        assertEquals(stone, pattern.evaluate(WEST, pos -> CUSTOM).cell().orElseThrow());
        assertFalse(frame.matches().test(new Sample(Material.STONE, Optional.of(NamespacedKey.minecraft("frame")))));
    }

    @Test void unavailableIsDistinctFromMismatchAndRetryReadsFreshData() {
        for (var status : List.of(Status.NOT_OWNED, Status.UNLOADED, Status.OUT_OF_BOUNDS, Status.STALE_INSTANCE)) {
            var result = pattern.evaluate(SOUTH, pos -> new Unavailable(status));
            assertEquals(status, result.status());
            assertTrue(result.actual().isEmpty());
            assertFalse(result.matched());
        }
        assertTrue(pattern.evaluate(NORTH, pos -> pos.equals(frame.offset()) ? CUSTOM : STONE).matched());
    }

    @Test void validatesAndCopiesSparseCells() {
        var cells = new ArrayList<>(List.of(frame));
        var copy = new StructurePattern(cells);
        cells.clear();
        assertEquals(List.of(frame), copy.cells());
        assertThrows(IllegalArgumentException.class, () -> new StructurePattern(cells));
        assertThrows(IllegalArgumentException.class, () -> new StructurePattern(List.of(frame,
            Cell.vanilla(0, 0, 0, Material.WATER))));
    }

    @Test void rotationOverflowNeverProbesWrappedPosition() {
        var extreme = new StructurePattern(List.of(Cell.foundry(Integer.MIN_VALUE, 0, 0, FRAME)));
        assertEquals(Status.OUT_OF_BOUNDS, extreme.evaluate(WEST, pos -> fail()).status());
    }

    @Test void customRuleCanAcceptMultipleCarriers() {
        var rule = new Cell(new Offset(0, 0, -2), "waterway",
            sample -> sample.material() == Material.WATER || sample.material() == Material.AIR);
        var channel = new StructurePattern(List.of(rule));
        assertTrue(channel.evaluate(NORTH, pos -> new Sample(Material.WATER, Optional.empty())).matched());
        assertFalse(channel.evaluate(NORTH, pos -> STONE).matched());
    }
}
