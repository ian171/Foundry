package cn.epicmc;

import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.item.ItemKey;
import cn.epicmc.foundry.api.machine.MachineSpec;
import cn.epicmc.foundry.api.recipe.Batch;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.fluid.MixtureTank;
import cn.epicmc.foundry.fluid.SimpleTank;
import cn.epicmc.foundry.machine.ProcessingMachine;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.bukkit.Material.*;
import static org.junit.jupiter.api.Assertions.*;

class ProcessingTest {
    private static NamespacedKey id(String path) { return new NamespacedKey("test", path); }
    private static FluidStack metal(String name, long amount) {
        return FluidStack.custom(id(name), LAVA, amount);
    }
    private ProcessingMachine machine() {
        return new ProcessingMachine(UUID.randomUUID(), id("mill"), new Location(null, 0, 1, 0),
            new MachineSpec(100, 1000, 16, 1));
    }

    @Test void singleTankNeverMatchesByCarrierAlone() {
        var tank = new SimpleTank(500);
        var iron = metal("iron", 250);
        assertEquals(250, tank.fill(iron, false));
        assertEquals(0, tank.fill(metal("zinc", 10), true));
        assertEquals(0, tank.fill(FluidStack.of(LAVA, 50), false));
        assertTrue(tank.drain(metal("zinc", 50), false).isEmpty());
        assertEquals(iron, tank.drain(500, false));
    }

    @Test void mixedVesselConservesComponentsAndRejectsInvalidRestores() {
        var tank = new MixtureTank(1000);
        assertEquals(250, tank.fill(metal("zinc", 250), false));
        assertEquals(600, tank.fill(metal("copper", 600), false));
        assertEquals(150, tank.fill(metal("bismuth", 200), true));
        assertEquals(850, tank.total());
        assertEquals(150, tank.fill(metal("bismuth", 200), false));
        var copy = new MixtureTank(1000);
        copy.restore(tank.contents().values());
        assertThrows(IllegalArgumentException.class, () -> copy.restore(List.of(metal("iron", 1001))));
        assertEquals(tank.contents(), copy.contents());
        assertEquals(metal("copper", 600), copy.drain(id("copper"), Long.MAX_VALUE, false));
        assertEquals(400, copy.total());
    }

    @Test void vanillaRecipeAndWithdrawalsCannotTakeCustomVariants() {
        var machine = machine();
        var ore = new ItemKey(PAPER, id("ore"), "");
        var recipe = new Recipe(id("plain"), id("mill"), Map.of(PAPER, 1), FluidStack.EMPTY,
            Map.of(IRON_INGOT, 1), FluidStack.EMPTY, 0, 1);
        machine.insertItem(ore, 1, false);
        machine.tick(List.of(recipe));
        assertTrue(machine.outputs().isEmpty());
        assertEquals(0, machine.withdrawInput(PAPER, 1, false));
        assertEquals(1, machine.withdrawItem(ore, 1, false));
    }

    @Test void paidBatchRetainsIdentityAndResultAcrossRestart() {
        var ore = new ItemKey(PAPER, id("ore"), "AQ==");
        var other = new ItemKey(PAPER, id("other"), "AQ==");
        var lowerGrade = new ItemKey(PAPER, id("ore"), "Ag==");
        var blade = new ItemKey(PAPER, id("blade"), ore.data());
        var calls = new AtomicInteger();
        var recipe = Recipe.dynamic(id("cast"), id("mill"), 2, 2, (items, fluid) -> {
            assertThrows(UnsupportedOperationException.class, items::clear);
            calls.incrementAndGet();
            return Optional.of(new Batch(Map.of(ore, 1), metal("tin", 15),
                Map.of(blade, 1), metal("copper", 50)));
        });
        var first = machine();
        first.energy().insert(10, false);
        first.insertItem(other, 1, false);
        first.insertItem(lowerGrade, 1, false);
        first.fluids().fill(metal("tin", 20), false);
        first.tick(List.of(recipe));
        assertEquals(10, first.energy().getStored());
        first.insertItem(ore, 1, false);
        first.tick(List.of(recipe));
        assertEquals(1, first.progress());
        var second = machine();
        second.loadSnapshot(first.snapshot());
        second.tick(List.of(recipe));
        assertEquals(2, calls.get());
        assertEquals(Map.of(other, 1, lowerGrade, 1), second.itemInputs());
        assertEquals(6, second.energy().getStored());
        assertEquals(0, second.extract(PAPER, 1, false));
        assertEquals(1, second.extractItem(blade, 1, false));
        assertEquals(metal("tin", 5), second.drainInput(10, false));
        assertEquals(metal("copper", 50), second.fluids().drain(100, false));
    }

    @Test void blockedOutputDoesNotReRollOrChargeAfterReload() {
        var machine = machine();
        var fill = new Recipe(id("fill"), id("mill"), Map.of(IRON_INGOT, 1), FluidStack.EMPTY,
            Map.of(IRON_NUGGET, 16), FluidStack.EMPTY, 0, 1);
        machine.insert(IRON_INGOT, 1, false);
        machine.tick(List.of(fill));
        var calls = new AtomicInteger();
        var recipe = Recipe.dynamic(id("extra"), id("mill"), 1, 1, (items, fluid) -> {
            calls.incrementAndGet();
            return Optional.of(new Batch(items, FluidStack.EMPTY,
                Map.of(ItemKey.vanilla(GOLD_NUGGET), 1), FluidStack.EMPTY));
        });
        machine.energy().insert(1, false);
        machine.insert(COAL, 1, false);
        machine.tick(List.of(recipe));
        var copy = machine();
        copy.loadSnapshot(machine.snapshot());
        copy.tick(List.of(recipe));
        assertEquals(1, copy.energy().getStored());
        assertEquals(1, copy.extract(IRON_NUGGET, 1, false));
        copy.tick(List.of(recipe));
        assertEquals(1, calls.get());
        assertEquals(0, copy.energy().getStored());
        assertEquals(1, copy.extract(GOLD_NUGGET, 1, false));
    }

    @Test void versionTwoReservationPinsCostOnFirstResumeAndSurvivesAnotherReload() {
        var first = machine();
        first.insert(COAL, 1, false);
        first.energy().insert(10, false);
        Recipe initial = new Recipe(id("old"), id("mill"), Map.of(COAL, 1), FluidStack.EMPTY,
            Map.of(IRON_NUGGET, 3), FluidStack.EMPTY, 2, 3);
        first.tick(List.of(initial));
        // v2 ended immediately before the new cost (long) and step count (int).
        var bytes = Base64.getDecoder().decode(first.snapshot());
        var legacy = Arrays.copyOf(bytes, bytes.length - Long.BYTES - Integer.BYTES);
        java.nio.ByteBuffer.wrap(legacy).putInt(2);
        var second = machine();
        second.loadSnapshot(Base64.getEncoder().encodeToString(legacy));
        second.tick(List.of(initial));
        assertEquals(2, second.progress());
        var last = machine();
        last.loadSnapshot(second.snapshot());
        var replacement = new Recipe(initial.id(), initial.machine(), initial.inputs(), FluidStack.EMPTY,
            Map.of(GOLD_NUGGET, 1), FluidStack.EMPTY, 0, 1);
        last.tick(List.of(replacement));
        assertEquals(4, last.energy().getStored());
        assertEquals(3, last.extract(IRON_NUGGET, 3, false));
        last.insert(COAL, 1, false);
        last.tick(List.of(replacement));
        assertEquals(1, last.extract(GOLD_NUGGET, 1, false));
    }

    @Test void readsVersionOneInProgressBatch() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(1);
            out.writeLong(5);
            for (int tank = 0; tank < 2; tank++) {
                out.writeUTF("AIR");
                out.writeLong(0);
            }
            out.writeInt(1);
            out.writeUTF("IRON_INGOT");
            out.writeInt(1);
            out.writeInt(0);
            out.writeUTF("test:plate");
            out.writeInt(1);
            out.writeUTF("ACTIVE");
        }
        var machine = machine();
        machine.loadSnapshot(Base64.getEncoder().encodeToString(bytes.toByteArray()));
        machine.tick(List.of(new Recipe(id("plate"), id("mill"), Map.of(IRON_INGOT, 1),
            FluidStack.EMPTY, Map.of(IRON_NUGGET, 9), FluidStack.EMPTY, 3, 2)));
        assertEquals(9, machine.extract(IRON_NUGGET, 9, false));
        assertEquals(2, machine.energy().getStored());
    }
}
