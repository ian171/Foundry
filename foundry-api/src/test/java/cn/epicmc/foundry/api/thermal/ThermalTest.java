package cn.epicmc.foundry.api.thermal;

import cn.epicmc.foundry.api.fluid.FluidStack;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.bukkit.Material.*;
import static org.junit.jupiter.api.Assertions.*;
import static cn.epicmc.foundry.api.thermal.HeatSpec.Band.*;

class ThermalTest {
    private static HeatBuffer hot(int amount) {
        var buffer = new HeatBuffer(new HeatSpec(5000, 0, 300, 375, 0, true));
        buffer.insert(amount, false);
        return buffer;
    }

    @Test void furnaceThresholdsAreInclusiveAndNotificationsOnlyFollowChanges() {
        for (var limits : List.of(new int[]{300, 375}, new int[]{1000, 1375})) {
            var heat = new HeatBuffer(new HeatSpec(2000, 10, limits[0], limits[1], 0, true));
            var changes = new ArrayList<HeatBuffer.Change>();
            heat.onChange(changes::add);
            assertEquals(COLD, heat.band());
            assertEquals(2000, heat.insert(Integer.MAX_VALUE, true));
            assertTrue(changes.isEmpty());
            heat.insert(limits[0], false);
            assertEquals(STABLE, heat.band());
            heat.insert(1, false);
            assertEquals(WARNING, changes.getLast().current());
            heat.insert(limits[1] - heat.stored(), false);
            assertEquals(WARNING, heat.band());
            assertTrue(heat.canProcess());
            heat.insert(1, false);
            assertEquals(OVERHEATED, heat.band());
            assertFalse(heat.canProcess());
            heat.extract(1, false);
            assertTrue(heat.canProcess());
            assertEquals(5, changes.size());
        }
    }

    @Test void decayCarriesFractionAcrossRestartAndNeverUnderflows() {
        var spec = new HeatSpec(100, 0, 50, 80, 7, false);
        var heat = new HeatBuffer(spec);
        heat.insert(100, false);
        heat.advance(171);
        var restored = new HeatBuffer(spec);
        restored.restore(heat.snapshot());
        for (int i = 171; i < 1200; i++) restored.advance(1);
        assertEquals(93, restored.stored());
        assertTrue(restored.canProcess());
        restored.advance(Integer.MAX_VALUE);
        assertEquals(0, restored.stored());
    }

    @Test void transferRespectsBothLimitsWithoutCreatingHeat() {
        var source = hot(60);
        var target = hot(4990);
        assertEquals(10, source.transferTo(target, 100, true));
        assertEquals(60, source.stored());
        assertEquals(10, source.transferTo(target, 100, false));
        assertEquals(5050, source.stored() + target.stored());
        assertEquals(0, source.transferTo(source, 50, false));
    }

    @Test void ordinaryCoolerSharesOneBudgetAndExpiresAfterThirtyActiveMinutes() {
        var spec = new RadiatorSpec(3, 20, 1000, 36000, false);
        assertEquals(-1, spec.firstOffset());
        assertEquals(1, spec.lastOffset());
        var cooler = new Radiator(spec);
        assertEquals(0, cooler.fill(FluidStack.of(LAVA, 1000), false));
        assertEquals(1000, cooler.fill(FluidStack.of(WATER, 1500), true));
        assertFalse(cooler.ready());
        cooler.fill(FluidStack.of(WATER, 1000), false);
        cooler.advance(36000, List.of(hot(0)));
        var a = hot(1000);
        var b = hot(1000);
        assertEquals(20, cooler.advance(1200, List.of(a, b, a)));
        assertEquals(990, a.stored());
        assertEquals(990, b.stored());
        assertEquals(580, cooler.advance(36001, List.of(a, b)));
        assertEquals(0, cooler.waterMb());
        assertEquals(0, cooler.advance(1200, List.of(a, b)));
    }

    @Test void smallCoolingBudgetsRotateAndUnusedSharesAreReassigned() {
        var cooler = new Radiator(new RadiatorSpec(3, 20, 1000, 36000, false));
        cooler.fill(FluidStack.of(WATER, 1000), false);
        var a = hot(2);
        var b = hot(100);
        var targets = List.of(a, b);
        assertEquals(1, cooler.advance(60, targets));
        assertEquals(1, cooler.advance(60, targets));
        assertEquals(1, a.stored());
        assertEquals(99, b.stored());
        assertEquals(20, cooler.advance(1200, targets));
        assertEquals(0, a.stored());
        assertEquals(80, b.stored());
    }

    @Test void poweredCoolingRequiresLivePowerAndPreservesPartialProgress() {
        var spec = new RadiatorSpec(10, 25, 1000, 0, true);
        assertEquals(-5, spec.firstOffset());
        assertEquals(4, spec.lastOffset());
        var cooler = new Radiator(spec);
        cooler.fill(FluidStack.of(WATER, 500), false);
        var targets = List.of(hot(1000));
        assertEquals(0, cooler.advance(1200, targets));
        cooler.setPowered(true);
        assertEquals(12, cooler.advance(1200, targets));
        var restored = new Radiator(spec);
        restored.restore(cooler.snapshot());
        assertFalse(restored.ready());
        restored.setPowered(true);
        assertEquals(13, restored.advance(1200, targets));
        assertEquals(500, restored.waterMb());
    }

    @Test void invalidSettingsAndSnapshotsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Fuel(1, 0));
        assertThrows(IllegalArgumentException.class, () -> new HeatSpec(10, 0, 9, 8, 0, true));
        assertThrows(IllegalArgumentException.class, () -> new RadiatorSpec(0, 10, 1, 20, false));
        assertThrows(IllegalArgumentException.class, () -> new RadiatorSpec(3, 10, 1, 0, false));
        assertThrows(IllegalArgumentException.class, () -> new HeatBuffer.State(0, 0, 10, 20, 2, 8));
        assertThrows(IllegalArgumentException.class, () -> hot(5).extract(-1, true));
        assertThrows(IllegalArgumentException.class, () -> hot(5).restore(new HeatBuffer.State(5001, 0, 0, 0, 0, 0)));
    }
}
