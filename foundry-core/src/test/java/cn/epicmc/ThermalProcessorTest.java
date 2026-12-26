package cn.epicmc;

import cn.epicmc.foundry.api.block.BlockState;
import cn.epicmc.foundry.api.capability.Direction;
import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.item.ItemKey;
import cn.epicmc.foundry.api.machine.*;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.api.thermal.*;
import cn.epicmc.foundry.api.util.UnitCategory;
import cn.epicmc.foundry.common.unit.StandardUnitsRegistration;
import cn.epicmc.foundry.core.block.BlockManager;
import cn.epicmc.foundry.core.event.BlockChunkListener;
import cn.epicmc.foundry.core.registry.SimpleRegistryManager;
import cn.epicmc.foundry.machine.ProcessingMachine;
import cn.epicmc.foundry.machine.ThermalProcessor;
import cn.epicmc.foundry.storage.DatabaseManager;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.logging.Logger;

import static cn.epicmc.foundry.api.capability.FoundryCapabilities.*;
import static cn.epicmc.foundry.api.registry.FoundryRegistries.*;
import static org.bukkit.Material.*;
import static org.junit.jupiter.api.Assertions.*;

class ThermalProcessorTest {
    private static <T> T stub(Class<T> type, Function<String, Object> fn) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
            (proxy, method, args) -> fn.apply(method.getName())));
    }

    static class Furnace extends RegistrationTest.Block implements MachineDefinition {
        public MachineSpec machineSpec() { return new MachineSpec(100, 1000, 16, 5); }
        public HeatSpec heatSpec() { return new HeatSpec(500, 10, 300, 375, 0, true); }
        public RadiatorSpec radiatorSpec() { return new RadiatorSpec(10, 25, 1000, 0, true); }
    }

    private final Logger log = Logger.getAnonymousLogger();
    private final SimpleRegistryManager manager = new SimpleRegistryManager(stub(Plugin.class, name -> log));
    private final Furnace definition = new Furnace();
    private final ItemKey lignite = new ItemKey(COAL, new NamespacedKey("demo", "lignite"), "");

    ThermalProcessorTest() {
        Foundry.createCoreRegistries(manager);
        StandardUnitsRegistration.registerAll(manager);
        manager.getMutableRegistry(BLOCKS).register(definition.getId(), definition);
        manager.getMutableRegistry(FUELS).register(lignite.customId(), new Fuel(20, 10));
    }

    private ProcessingMachine create(Location at) {
        return ThermalProcessor.create(UUID.randomUUID(), definition.getId(), at, definition);
    }

    private HeatBuffer heat(Machine machine) {
        return machine.getCapability(HEAT, Direction.UNKNOWN).orElseThrow();
    }

    @Test void registeredUnitIsIndependentAndFuelAdmissionIsExact() {
        assertEquals(UnitCategory.HEAT, manager.getRegistry(HEAT_UNITS).get(HeatUnit.QL.id()).orElseThrow().getCategory());
        var fuels = manager.getMutableRegistry(FUELS);
        fuels.register(COAL.getKey(), new Fuel(100, 1));
        fuels.register(TNT.getKey(), new Fuel(100, 1));
        fuels.register(DIAMOND.getKey(), new Fuel(100, 1, true));
        var heat = new HeatBuffer(new HeatSpec(15, 0, 10, 12, 0, true));
        assertEquals(0, heat.offerFuel(fuels, ItemKey.vanilla(TNT), false));
        assertEquals(0, heat.offerFuel(fuels, ItemKey.vanilla(DIAMOND), false));
        assertEquals(0, heat.offerFuel(fuels, new ItemKey(COAL, new NamespacedKey("demo", "unknown"), ""), false));
        assertEquals(1, heat.offerFuel(fuels, lignite, true));
        assertEquals(0, heat.remainingFuelHeat());
        assertEquals(1, heat.offerFuel(fuels, lignite, false));
        heat.advance(20);
        assertEquals(15, heat.stored());
        assertEquals(5, heat.remainingFuelHeat());
        assertEquals(0, heat.offerFuel(fuels, lignite, false));
        heat.extract(7, false);
        heat.advance(1);
        assertEquals(13, heat.stored());
        assertEquals(0, heat.remainingFuelHeat());
    }

    @Test void coldAndOverheatedMachinesDoNotChargeOrConsume() {
        var machine = create(new Location(null, 0, 0, 0));
        var heat = heat(machine);
        var fuels = manager.getRegistry(FUELS);
        var recipe = new Recipe(new NamespacedKey("demo", "smelt"), definition.getId(),
            Map.of(RAW_IRON, 1), FluidStack.EMPTY, Map.of(IRON_INGOT, 1), FluidStack.EMPTY, 3, 2);
        machine.energy().insert(10, false);
        machine.insert(RAW_IRON, 1, false);
        machine.tick(List.of(recipe));
        assertEquals(BlockState.PAUSED, machine.getState());
        assertEquals(10, machine.energy().getStored());
        machine.insertItem(lignite, 2, false);
        assertEquals(1, heat.igniteFromInput(fuels, machine, lignite, true));
        assertEquals(2, machine.itemInputs().get(lignite));
        assertEquals(1, heat.igniteFromInput(fuels, machine, lignite, false));
        assertEquals(1, machine.itemInputs().get(lignite));
        machine.tick(List.of(recipe));
        assertEquals(1, machine.progress());
        heat.insert(400, false);
        machine.tick(List.of(recipe));
        assertEquals(7, machine.energy().getStored());
        assertEquals(0, heat.igniteFromInput(fuels, machine, lignite, false));
        assertEquals(1, machine.itemInputs().get(lignite));
        heat.extract(100, false);
        machine.tick(List.of(recipe));
        assertEquals(4, machine.energy().getStored());
        assertEquals(1, machine.extract(IRON_INGOT, 1, false));
    }

    @Test void savedBurnAndCoolantSurviveSqliteReload(@TempDir Path dir) throws Exception {
        UUID uid = UUID.randomUUID();
        var world = stub(World.class, name -> switch (name) {
            case "getUID" -> uid;
            case "getBlockAt" -> stub(Block.class, method -> STONE);
            case "isChunkLoaded" -> true;
            default -> throw new UnsupportedOperationException(name);
        });
        var at = new Location(world, 2, 4, 6);
        var file = dir.resolve("thermal.db");
        try (var store = new DatabaseManager(file, log)) {
            var blocks = new BlockManager(store);
            var machine = create(at);
            heat(machine).offerFuel(manager.getRegistry(FUELS), lignite, false);
            machine.tick(List.of());
            assertEquals(10, heat(machine).stored());
            var cooler = machine.getCapability(RADIATOR, Direction.UP).orElseThrow();
            cooler.fill(FluidStack.of(WATER, 750), false);
            cooler.setPowered(true);
            blocks.registerBlock(machine);
            blocks.unload(uid, 0, 0);
        }
        try (var store = new DatabaseManager(file, log)) {
            var blocks = new BlockManager(store);
            new BlockChunkListener(store, blocks, manager.getRegistry(BLOCKS), log).restore(world, 0, 0);
            var machine = (MachineRuntime) blocks.getBlock(at).orElseThrow();
            assertEquals(10, heat(machine).remainingFuelHeat());
            var cooler = machine.getCapability(RADIATOR, Direction.UP).orElseThrow();
            assertEquals(750, cooler.waterMb());
            assertFalse(cooler.ready());
            machine.tick(List.of());
            assertEquals(20, heat(machine).stored());
            assertEquals(0, heat(machine).remainingFuelHeat());
        }
    }

    @Test void legacySnapshotLoadsColdAndCorruptPayloadDoesNotReplaceLiveState() {
        var at = new Location(null, 0, 0, 0);
        var old = new ProcessingMachine(UUID.randomUUID(), definition.getId(), at, definition.machineSpec());
        old.insert(COAL, 2, false);
        var machine = create(at);
        machine.loadSnapshot(old.snapshot());
        assertEquals(0, heat(machine).stored());
        assertEquals(2, machine.inputs().get(COAL));
        heat(machine).insert(50, false);
        String before = machine.snapshot();
        assertThrows(IllegalArgumentException.class, () -> machine.loadSnapshot("thermal1:AQ==:" + old.snapshot()));
        assertEquals(before, machine.snapshot());
        assertThrows(IllegalArgumentException.class, () -> machine.loadSnapshot(before.substring(0, before.lastIndexOf(':') + 1)));
        assertEquals(before, machine.snapshot());
    }
}
