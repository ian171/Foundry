package cn.epicmc;

import cn.epicmc.foundry.api.block.BlockFactory;
import cn.epicmc.foundry.api.block.BlockInstance;
import cn.epicmc.foundry.api.block.BlockState;
import cn.epicmc.foundry.api.mechanical.*;
import cn.epicmc.foundry.common.block.SimpleBlockInstance;
import cn.epicmc.foundry.core.event.FoundryBlockListener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.machine.*;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.core.block.BlockManager;
import cn.epicmc.foundry.core.event.BlockChunkListener;
import cn.epicmc.foundry.core.registry.SimpleRegistryManager;
import cn.epicmc.foundry.machine.ProcessingMachine;
import cn.epicmc.foundry.storage.DatabaseManager;
import io.papermc.paper.threadedregions.scheduler.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static cn.epicmc.foundry.api.capability.Direction.*;
import static cn.epicmc.foundry.api.registry.FoundryRegistries.*;
import static org.bukkit.Material.*;
import static org.junit.jupiter.api.Assertions.*;

class MachineRuntimeTest {
    private static class Press extends RegistrationTest.Block implements MachineDefinition {
        public MachineSpec machineSpec() { return new MachineSpec(20, 500, 16, 2); }
        public BlockFactory getFactory() { return null; }
    }

    private interface Response { Object handle(String method, Object[] args); }
    private static <T> T stub(Class<T> type, Response response) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
            (p, m, args) -> response.handle(m.getName(), args)));
    }

    @Test @SuppressWarnings("unchecked")
    void mechanicalPressPausesWithoutSpendingAndRequiresFreshDriveAfterUnload() {
        var id = UUID.randomUUID();
        var world = stub(World.class, (m, a) -> id);
        var tasks = new ArrayList<Runnable>();
        var region = stub(RegionScheduler.class, (m, a) -> {
            Consumer<ScheduledTask> tick = (Consumer<ScheduledTask>) a[2];
            tasks.add(() -> tick.accept(null));
            return stub(ScheduledTask.class, (name, args) -> null);
        });
        var server = stub(Server.class, (m, a) -> region);
        var plugin = stub(Plugin.class, (m, a) -> m.equals("getLogger") ? Logger.getAnonymousLogger() : server);
        var registry = new SimpleRegistryManager(plugin);
        Foundry.createCoreRegistries(registry);
        class DrivenPress extends Press implements MechanicalDefinition {
            public MechanicalPart mechanicalPart(BlockInstance instance) { return MechanicalPart.load(WEST, 4); }
        }
        class Handle extends RegistrationTest.Block implements MechanicalDefinition {
            public NamespacedKey getId() { return new NamespacedKey("test", "crank"); }
            public MechanicalPart mechanicalPart(BlockInstance instance) { return MechanicalPart.crank(EAST, 4, 2); }
        }
        var press = new DrivenPress();
        var handle = new Handle();
        registry.getMutableRegistry(BLOCKS).register(press.getId(), press);
        registry.getMutableRegistry(BLOCKS).register(handle.getId(), handle);
        var recipe = new Recipe(new NamespacedKey("test", "plate"), press.getId(),
            Map.of(IRON_INGOT, 1), FluidStack.EMPTY, Map.of(IRON_NUGGET, 9), FluidStack.EMPTY, 3, 2);
        registry.getMutableRegistry(RECIPES).register(recipe.id(), recipe);
        var blocks = new BlockManager(null, plugin, registry.getRegistry(RECIPES));
        blocks.enableMechanics(registry.getRegistry(BLOCKS));
        var at = new Location(world, -1, 64, 0);
        var source = new SimpleBlockInstance(handle.getId(), at);
        var machine = new ProcessingMachine(UUID.randomUUID(), press.getId(),
            new Location(world, 0, 64, 0), press.machineSpec());
        machine.energy().insert(10, false);
        machine.insert(IRON_INGOT, 1, false);
        blocks.registerBlock(source);
        blocks.registerBlock(machine);
        var tick = tasks.getFirst();
        tick.run();
        assertEquals(BlockState.PAUSED, machine.getState());
        assertEquals(10, machine.energy().getStored());
        var old = blocks.mechanicalPort(at).orElseThrow();
        var listener = new FoundryBlockListener(blocks, registry, null, plugin.getLogger());
        var clicked = stub(Block.class, (m, a) -> at);
        var denied = new PlayerInteractEvent(null, Action.RIGHT_CLICK_BLOCK, null, clicked,
            org.bukkit.block.BlockFace.UP, EquipmentSlot.HAND);
        denied.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        listener.onCrank(denied);
        listener.onCrank(new PlayerInteractEvent(null, Action.RIGHT_CLICK_BLOCK, null, clicked,
            org.bukkit.block.BlockFace.UP, EquipmentSlot.OFF_HAND));
        assertFalse(old.status().running());
        listener.onCrank(new PlayerInteractEvent(null, Action.RIGHT_CLICK_BLOCK, null, clicked,
            org.bukkit.block.BlockFace.UP, EquipmentSlot.HAND));
        assertTrue(old.status().running());
        tick.run();
        assertEquals(1, machine.progress());
        blocks.unload(id, -1, 0);
        assertTrue(blocks.mechanicalPort(at).isEmpty());
        blocks.registerBlock(source);
        assertEquals(MechanicalPort.State.DETACHED, old.status().state());
        assertFalse(old.turn());
        tick.run();
        assertEquals(1, machine.progress());
        assertEquals(7, machine.energy().getStored());
        var current = blocks.mechanicalPort(at).orElseThrow();
        assertTrue(current.turn());
        tick.run();
        assertEquals(9, machine.extract(IRON_NUGGET, 9, false));
        blocks.registerBlock(new SimpleBlockInstance(handle.getId(), at));
        assertFalse(current.turn());
        var replacement = blocks.mechanicalPort(at).orElseThrow();
        blocks.clear();
        assertFalse(replacement.turn());
    }

    @Test
    void rejectsRecipeRegisteredUnderAnAlias() {
        var registries = new SimpleRegistryManager(stub(Plugin.class, (m, a) -> Logger.getAnonymousLogger()));
        Foundry.createCoreRegistries(registries);
        var recipe = new Recipe(new NamespacedKey("test", "plate"), new Press().getId(),
            Map.of(IRON_INGOT, 1), FluidStack.EMPTY, Map.of(IRON_NUGGET, 9), FluidStack.EMPTY, 3, 2);
        assertThrows(IllegalArgumentException.class, () -> registries.getMutableRegistry(RECIPES)
            .register(new NamespacedKey("test", "alias"), recipe));
    }

    @Test @SuppressWarnings("unchecked")
    void sharedRegionTaskRestoresPartiallyPaidRecipe(@TempDir Path dir) throws Exception {
        var log = Logger.getAnonymousLogger();
        UUID uid = UUID.randomUUID();
        var block = stub(Block.class, (m, a) -> STONE);
        var world = stub(World.class, (m, a) -> switch (m) {
            case "getUID" -> uid;
            case "getBlockAt" -> block;
            case "isChunkLoaded" -> true;
            default -> throw new UnsupportedOperationException(m);
        });
        var tasks = new ArrayList<Runnable>();
        var region = stub(RegionScheduler.class, (m, a) -> {
            assertEquals("runAtFixedRate", m);
            Consumer<ScheduledTask> callback = (Consumer<ScheduledTask>) a[a.length - 3];
            Runnable task = () -> callback.accept(null);
            tasks.add(task);
            return stub(ScheduledTask.class, (name, args) -> { tasks.remove(task); return null; });
        });
        var server = stub(Server.class, (m, a) -> region);
        var plugin = stub(Plugin.class, (m, a) -> m.equals("getLogger") ? log : server);
        var registry = new SimpleRegistryManager(plugin);
        Foundry.createCoreRegistries(registry);
        class RestoredPress extends ProcessingMachine {
            RestoredPress(UUID id, Location location, Press def) {
                super(id, def.getId(), location, def.machineSpec());
            }
        }
        var press = new Press() {
            @Override public MachineRuntime createMachine(UUID id, Location location,
                                                         java.util.function.Supplier<MachineRuntime> standard) {
                return new RestoredPress(id, location, this);
            }
        };
        registry.getMutableRegistry(BLOCKS).register(press.getId(), press);
        var recipe = new Recipe(new NamespacedKey("test", "plate"), press.getId(),
            Map.of(IRON_INGOT, 1), FluidStack.EMPTY, Map.of(IRON_NUGGET, 9), FluidStack.EMPTY, 3, 2);
        registry.getMutableRegistry(RECIPES).register(recipe.id(), recipe);
        Path path = dir.resolve("machines.db");
        var at = new Location(world, 1, 60, 1);
        try (var db = new DatabaseManager(path, log)) {
            var blocks = new BlockManager(db, plugin, registry.getRegistry(RECIPES), registry.getRegistry(BLOCKS));
            var machine = new ProcessingMachine(UUID.randomUUID(), press.getId(), at, press.machineSpec());
            machine.energy().insert(10, false);
            machine.insert(IRON_INGOT, 1, false);
            blocks.registerBlock(machine);
            blocks.registerBlock(new ProcessingMachine(UUID.randomUUID(), press.getId(),
                new Location(world, 3, 60, 1), press.machineSpec()));
            assertEquals(1, tasks.size());
            tasks.getFirst().run();
            assertEquals(1, machine.progress());
            // Replace without changing the count. Both machines share the same scheduler index.
            var replacement = new Recipe(recipe.id(), press.getId(), Map.of(IRON_INGOT, 1),
                FluidStack.EMPTY, Map.of(GOLD_NUGGET, 2), FluidStack.EMPTY, 1, 1);
            registry.reload("test", update -> update.set(RECIPES, Map.of(recipe.id(), replacement)));
            var second = (Machine) blocks.getBlock(new Location(world, 3, 60, 1)).orElseThrow();
            second.energy().insert(1, false);
            second.insert(IRON_INGOT, 1, false);
            machine.setEnabled(false);
            tasks.getFirst().run();
            assertEquals(2, second.extract(GOLD_NUGGET, 2, false));
            machine.setEnabled(true);
            registry.reload("test", update -> {
                update.set(RECIPES, Map.of());
                update.set(BLOCKS, Map.of());
            });
            tasks.getFirst().run();
            assertEquals(1, machine.progress());
            assertEquals(7, machine.energy().getStored());
            registry.reload("test", update -> {
                update.set(BLOCKS, Map.of(press.getId(), press));
                update.set(RECIPES, Map.of(recipe.id(), replacement));
            });
            blocks.unload(uid, 0, 0);
            assertTrue(tasks.isEmpty());
        }
        try (var db = new DatabaseManager(path, log)) {
            var blocks = new BlockManager(db, plugin, registry.getRegistry(RECIPES), registry.getRegistry(BLOCKS));
            new BlockChunkListener(db, blocks, registry.getRegistry(BLOCKS), log).restore(world, 0, 0);
            Machine machine = (Machine) blocks.getBlock(at).orElseThrow();
            assertInstanceOf(RestoredPress.class, machine);
            assertEquals(1, machine.progress());
            tasks.getFirst().run();
            assertEquals(4, machine.energy().getStored());
            assertEquals(9, machine.extract(IRON_NUGGET, 9, false));
            blocks.clear();
            assertTrue(tasks.isEmpty());
        }
    }
}
