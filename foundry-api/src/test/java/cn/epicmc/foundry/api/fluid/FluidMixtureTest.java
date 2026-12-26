package cn.epicmc.foundry.api.fluid;

import cn.epicmc.foundry.api.machine.VolumeBudget;
import cn.epicmc.foundry.api.item.ItemKey;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.bukkit.Material.*;
import static org.junit.jupiter.api.Assertions.*;

class FluidMixtureTest {
    private static NamespacedKey id(String name) { return new NamespacedKey("demo", name); }
    private static FluidStack metal(String name, long amount) {
        return FluidStack.custom(id(name), LAVA, amount);
    }

    @Test void apiOnlyVesselKeepsRatiosAndNotifiesOncePerActualChange() {
        var changes = new AtomicInteger();
        var vessel = FluidMixture.create(1000, changes::incrementAndGet);
        vessel.fill(metal("zinc", 250), false);
        vessel.fill(metal("copper", 600), false);
        assertEquals(150, vessel.fill(metal("bismuth", 200), true));
        assertEquals(2, changes.get());
        assertEquals(150, vessel.fill(metal("bismuth", 200), false));
        assertEquals(0.6, vessel.fraction(id("copper")));
        assertEquals(0, vessel.remaining());
        assertEquals(0, vessel.fill(metal("copper", 1), false));
        assertEquals(600, vessel.drain(id("copper"), 999, true).getAmount());
        assertEquals(3, changes.get());
        var saved = vessel.contents();
        assertThrows(UnsupportedOperationException.class, saved::clear);
        vessel.drain(id("copper"), 50, false);
        assertEquals(550, vessel.amount(id("copper")));
        assertEquals(600, saved.get(id("copper")).getAmount());
        assertEquals(4, changes.get());
    }

    @Test void snapshotRoundTripsCustomAndVanillaAndRejectsDamagedInputAtomically() {
        var source = FluidMixture.create(1000);
        source.fill(FluidStack.of(WATER, 240), false);
        source.fill(metal("tin", 10), false);
        var changes = new AtomicInteger();
        var target = FluidMixture.create(250, changes::incrementAndGet);
        target.loadSnapshot(source.snapshot());
        assertEquals(source.contents(), target.contents());
        assertEquals(source.snapshot(), target.snapshot());
        target.loadSnapshot(source.snapshot());
        source.fill(metal("tin", 1), false);
        assertThrows(IllegalArgumentException.class, () -> target.loadSnapshot(source.snapshot()));
        assertThrows(IllegalArgumentException.class, () -> target.loadSnapshot("AAAAAQAAAAE="));
        assertThrows(IllegalArgumentException.class, () -> target.restore(List.of(metal("tin", 1), metal("tin", 1))));
        assertEquals(1, changes.get());
        assertEquals(250, target.total());
        assertEquals(10, target.amount(id("tin")));
    }

    @Test void capacityAndCarrierConflictsAreSafeAtLongLimit() {
        var vessel = FluidMixture.create(Long.MAX_VALUE);
        vessel.fill(metal("iron", Long.MAX_VALUE - 1), false);
        assertEquals(0, vessel.fill(FluidStack.custom(id("iron"), WATER, 1), false));
        assertEquals(1, vessel.fill(metal("nickel", Long.MAX_VALUE), false));
        assertEquals(Long.MAX_VALUE, vessel.total());
        assertThrows(IllegalArgumentException.class, () -> vessel.drain(id("iron"), -1, false));
    }

    @Test void sharedMixtureRespectsSolidsDuringTransferAndRestore() {
        var budget = new VolumeBudget(2000, 300, Map.of());
        var solids = new HashMap<ItemKey, Integer>();
        var ore = ItemKey.vanilla(RAW_IRON);
        var tank = FluidMixture.shared(budget, () -> solids, () -> {});
        tank.fill(metal("iron", 1200), false);
        assertEquals(2, budget.acceptedItems(tank.total(), solids, ore, 3));
        solids.put(ore, 2);
        assertEquals(200, tank.fill(metal("tin", 500), true));
        assertThrows(IllegalArgumentException.class, () -> tank.restore(List.of(metal("tin", 1500))));
        assertEquals(1200, tank.amount(id("iron")));
        assertEquals(200, tank.fill(metal("tin", 500), false));
        assertEquals(0, tank.remaining());
        solids.clear();
        assertEquals(600, tank.remaining());
    }

    @Test void volumeUsesCustomIdsBeforeCarrierAndChecksOverflow() {
        var policy = new VolumeBudget(Long.MAX_VALUE, 1, Map.of(PAPER.getKey(), 2L, id("ore"), 3L));
        assertEquals(3, policy.volumeOf(new ItemKey(PAPER, id("ore"), "")));
        assertEquals(2, policy.volumeOf(ItemKey.vanilla(PAPER)));
        assertEquals(1, policy.volumeOf(new ItemKey(PAPER, id("dust"), "")));
        assertEquals(-1, policy.remaining(Long.MAX_VALUE, 1, Map.of(), Map.of()));
        var huge = new VolumeBudget(Long.MAX_VALUE, Long.MAX_VALUE, Map.of());
        assertEquals(-1, huge.remaining(0, Map.of(ItemKey.vanilla(PAPER), 2)));
        assertThrows(IllegalArgumentException.class, () -> new VolumeBudget(1000, 0, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new VolumeBudget(1000, 1, Map.of(id("ore"), -1L)));
    }
}
