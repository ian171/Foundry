package cn.epicmc;

import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.item.ItemKey;
import cn.epicmc.foundry.api.machine.*;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.machine.ProcessingMachine;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.bukkit.Material.*;
import static org.junit.jupiter.api.Assertions.*;

class SharedVolumeTest {
    private static final NamespacedKey FURNACE = new NamespacedKey("demo", "furnace");
    private static final NamespacedKey ORE = new NamespacedKey("demo", "ore");
    private static final ItemKey CHUNK = new ItemKey(PAPER, ORE, "AQ==");
    private static final ItemKey DUST = new ItemKey(PAPER, new NamespacedKey("demo", "dust"), "");

    private ProcessingMachine furnace(long capacity) {
        return new ProcessingMachine(UUID.randomUUID(), FURNACE, new Location(null, 0, 1, 0),
            new MachineSpec(100, 5000, 64, 1, new VolumeBudget(capacity, 100, Map.of(ORE, 300L))));
    }

    private FluidStack copper(long amount) {
        return FluidStack.custom(new NamespacedKey("demo", "copper"), LAVA, amount);
    }

    private Recipe melt(long output) {
        return new Recipe(new NamespacedKey("demo", "melt"), FURNACE, Map.of(RAW_COPPER, 1),
            FluidStack.EMPTY, Map.of(), copper(output), 5, 2);
    }

    @Test void simulationCountsExactVariantsAndNeverMutates() {
        var machine = furnace(2000);
        assertEquals(1200, machine.fluids().fill(copper(1200), false));
        assertEquals(2, machine.insertItem(CHUNK, 8, true));
        assertEquals(800, machine.volumeUsage().orElseThrow().available());
        assertEquals(2, machine.insertItem(CHUNK, 8, false));
        assertEquals(0, machine.insertItem(CHUNK, 1, false));
        assertEquals(2, machine.insertItem(DUST, 8, true));
        assertEquals(200, machine.fluids().fill(copper(300), true));
        assertEquals(200, machine.fluids().fill(copper(300), false));
        assertEquals(0, machine.insertItem(DUST, 1, false));
        assertEquals(1, machine.withdrawItem(CHUNK, 1, false));
        assertEquals(3, machine.insertItem(DUST, 5, false));
        assertEquals(new VolumeUsage(2000, 2000, 0), machine.volumeUsage().orElseThrow());
    }

    @Test void fullVesselCanConvertEqualVolumesAndBothTanksShareTheLimit() {
        var machine = furnace(2000);
        machine.energy().insert(20, false);
        machine.fluids().fill(FluidStack.of(WATER, 1800), false);
        machine.insert(RAW_COPPER, 2, false);
        for (int i = 0; i < 4; i++) machine.tick(List.of(melt(100)));
        assertEquals(copper(200), machine.fluids().getFluidInTank(1));
        assertEquals(0, machine.fluids().fill(FluidStack.of(WATER, 1), true));
        assertEquals(0, machine.insert(COAL, 1, false));
        assertEquals(copper(100), machine.fluids().drain(100, false));
        assertEquals(1, machine.insert(COAL, 2, false));
    }

    @Test void expansionBlocksBeforeChargingAndReservesSpaceUntilCompletion() {
        var machine = furnace(2000);
        machine.energy().insert(20, false);
        machine.insert(RAW_COPPER, 1, false);
        machine.fluids().fill(FluidStack.of(WATER, 1900), false);
        machine.tick(List.of(melt(200)));
        assertEquals(20, machine.energy().getStored());
        assertEquals(0, machine.progress());
        machine.drainInput(100, false);
        machine.tick(List.of(melt(200)));
        assertEquals(new VolumeUsage(2000, 1900, 100), machine.volumeUsage().orElseThrow());
        assertEquals(0, machine.insert(COAL, 1, false));
        assertEquals(0, machine.fluids().fill(FluidStack.of(WATER, 1), false));
        var saved = machine.snapshot();
        var restored = furnace(2000);
        restored.loadSnapshot(saved);
        assertEquals(machine.volumeUsage(), restored.volumeUsage());
        restored.tick(List.of(melt(200)));
        assertEquals(10, restored.energy().getStored());
        assertEquals(new VolumeUsage(2000, 2000, 0), restored.volumeUsage().orElseThrow());
        var smaller = furnace(1950);
        assertThrows(IllegalArgumentException.class, () -> smaller.loadSnapshot(saved));
        assertEquals(0, smaller.volumeUsage().orElseThrow().occupied());
    }

    @Test void solidOutputsConsumeSpaceUntilExtracted() {
        var machine = furnace(500);
        machine.fluids().fill(copper(500), false);
        var cast = new Recipe(new NamespacedKey("demo", "cast"), FURNACE, Map.of(), copper(200),
            Map.of(COPPER_INGOT, 2), FluidStack.EMPTY, 0, 1);
        machine.tick(List.of(cast));
        assertEquals(0, machine.fluids().fill(copper(100), false));
        assertEquals(1, machine.extract(COPPER_INGOT, 1, false));
        assertEquals(100, machine.fluids().fill(copper(300), false));
    }

    @Test void smallerCapacityRejectsSnapshotBeforeChangingLiveState() {
        var source = furnace(5000);
        source.fluids().fill(copper(4700), false);
        source.insertItem(CHUNK, 1, false);
        var target = furnace(2000);
        target.insert(COAL, 1, false);
        var saved = target.snapshot();
        assertThrows(IllegalArgumentException.class, () -> target.loadSnapshot(source.snapshot()));
        assertEquals(saved, target.snapshot());
    }

    @Test void legacyMachinesKeepIndependentLimits() {
        var machine = new ProcessingMachine(UUID.randomUUID(), FURNACE, new Location(null, 0, 1, 0),
            new MachineSpec(0, 1000, 8, 1));
        assertTrue(machine.volumeUsage().isEmpty());
        assertEquals(1000, machine.fluids().fill(copper(1000), false));
        assertEquals(8, machine.insert(COAL, 8, false));
    }
}
